package su.kidoz.jetaprog.app.dotnet

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.completion.smart.SmartFilterResult
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.File
import java.nio.file.Files

/** One lazily built SDK helper per session, with at most one loaded MSBuild project graph. */
internal class CSharpSmartCompletion(
    private val scope: CoroutineScope,
    private val processes: ProcessExecutor,
    private val workspace: () -> DotNetWorkspace,
    private val tools: () -> DotNetToolchain,
    private val dirtySources: () -> Map<String, String>,
) {
    private val log = KotlinLogging.logger {}
    private val lock = Mutex()
    private var worker: Worker? = null
    private var idle: Job? = null
    private var directory: File? = null
    private var builtWith: DotNetToolchain? = null
    private var build: Deferred<Boolean>? = null

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion { directory?.deleteRecursively() }
    }

    private class Worker(
        val model: DotNetWorkspace,
        val target: DotNetTarget,
        val process: RunningProcess,
        val replies: ReceiveChannel<ProcessOutput.Stdout>,
        val loaded: Deferred<Boolean>,
    )

    suspend fun rank(
        state: EditorState,
        offset: Int,
        items: List<CompletionItem>,
    ): SmartFilterResult? =
        withContext(Dispatchers.IO) {
            val path = state.activeDocumentUri?.value?.filePath() ?: return@withContext null
            val model = workspace()
            if (!model.evaluated || model.loading || !scope.isActive) return@withContext null
            val target = model.compilation(path) ?: return@withContext null
            val candidates =
                items
                    .asSequence()
                    .filter { it.providerId == "roslyn-language-server" && it.kind in valueKinds }
                    .take(128)
                    .toList()
            if (candidates.isEmpty()) return@withContext null
            val request =
                buildJsonObject {
                    put("Path", path)
                    put("Offset", offset)
                    put("Version", state.documentVersion)
                    put(
                        "Buffers",
                        JsonObject((dirtySources() + (path to state.content)).mapValues { JsonPrimitive(it.value) }),
                    )
                    putJsonArray("Candidates") {
                        for (item in candidates) {
                            add(
                                buildJsonObject {
                                    put("Name", item.filterText)
                                    put("Method", item.kind == CompletionItemKind.Method)
                                },
                            )
                        }
                    }
                }
            try {
                val result =
                    lock.withLock {
                        if (!scope.isActive || model !== workspace()) return@withLock null
                        val host = tools()
                        val current = worker
                        if (current == null || current.model !== model || current.target != target ||
                            builtWith != host || !current.process.isAlive
                        ) {
                            stop()
                            worker = start(model, target, host)
                        }
                        val active = worker ?: return@withLock null
                        idle?.cancel()
                        idle =
                            scope.launch(Dispatchers.IO) {
                                delay(90_000)
                                lock.withLock { if (worker === active) stop() }
                            }
                        // Keystrokes can cancel an obsolete lookup without rebuilding the SDK helper
                        // or interrupting the initial load of the same project graph.
                        if (!active.loaded.await()) {
                            stop()
                            return@withLock null
                        }
                        var answered = false
                        try {
                            val response =
                                withTimeoutOrNull(12_000) {
                                    active.process.writeStdin("$request\n")
                                    active.replies.receive().line
                                } ?: return@withLock null
                            answered = true
                            Json.parseToJsonElement(response) as? JsonObject
                        } finally {
                            // A late reply must never be consumed by the next document version.
                            if (!answered) stop()
                        }
                    } ?: return@withContext null
                if (model !== workspace()) return@withContext null
                val scores = result.getValue("matches").jsonObject
                if (scores.isEmpty()) return@withContext null
                val compatible =
                    candidates
                        .filter { it.filterText in scores }
                        .sortedByDescending { scores.getValue(it.filterText).jsonPrimitive.int }
                SmartFilterResult(compatible, true, result.getValue("type").jsonPrimitive.content)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                log.debug(failure) { "C# semantic ranking unavailable" }
                null
            }
        }

    private suspend fun start(
        model: DotNetWorkspace,
        target: DotNetTarget,
        host: DotNetToolchain,
    ): Worker? {
        val dir = directory ?: Files.createTempDirectory("jetaprog-ranking-").toFile().also { directory = it }
        if (builtWith != host) {
            build?.join()
            builtWith = host
            build = scope.async(Dispatchers.IO) { buildHelper(dir, host) }
        }
        if (build?.await() != true) return null
        // Attach the process to the session before a cancelled keystroke can drop its handle.
        return withContext(NonCancellable) {
            val process =
                processes
                    .start(
                        ProcessConfig(
                            listOf(host.cli, dir.resolve("out/Ranking.dll").path, target.path, target.output.orEmpty()),
                            File(target.path).parent,
                            host.environment,
                        ),
                    ).getOrThrow()
            val replies = process.output.filterIsInstance<ProcessOutput.Stdout>().produceIn(scope)
            val loaded =
                scope.async {
                    withTimeoutOrNull(30_000) { replies.receiveCatching().getOrNull()?.line == "ready" } == true
                }
            if (!scope.isActive) {
                process.kill()
                return@withContext null
            }
            Worker(model, target, process, replies, loaded)
        }
    }

    private suspend fun buildHelper(
        dir: File,
        host: DotNetToolchain,
    ): Boolean {
        for (file in listOf("Ranking.cs", "Ranking.csproj")) {
            val source = checkNotNull(javaClass.getResourceAsStream("/dotnet/$file.txt"))
            source.use { dir.resolve(file).writeBytes(it.readBytes()) }
        }
        val build =
            processes
                .executeRaw(
                    ProcessConfig(
                        listOf(host.cli, "build", "Ranking.csproj", "-o", "out", "--verbosity", "quiet"),
                        dir.path,
                        host.environment,
                        timeoutMillis = 30_000,
                    ),
                ).getOrThrow()
        if (!build.isSuccess) {
            log.debug { "SDK does not provide the Roslyn workspace tools for smart completion" }
            return false
        }
        return true
    }

    private fun stop() {
        worker?.loaded?.cancel()
        worker?.replies?.cancel()
        worker?.process?.kill()
        worker = null
    }

    private companion object {
        val valueKinds =
            setOf(
                CompletionItemKind.Variable,
                CompletionItemKind.Field,
                CompletionItemKind.Property,
                CompletionItemKind.Method,
                CompletionItemKind.Constant,
                CompletionItemKind.EnumMember,
            )
    }
}
