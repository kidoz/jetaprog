package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Runs tests with the selected SDK from the same directory as the trusted MSBuild evaluation. */
public class DotNetTestClient(
    private val processes: ProcessExecutor,
    private val tools: DotNetToolchain,
    private val debugger: DotNetTestDebugger? = null,
) {
    /** Use a fresh private directory for discovery and results so a failed run cannot reuse stale reports. */
    public suspend fun execute(
        entry: String,
        target: DotNetTarget,
        request: DotNetTestRequest,
    ): List<DotNetTest> =
        withContext(Dispatchers.IO) {
            val projectExt = target.path.substringAfterLast('.').lowercase()
            require(
                target.test && projectExt in setOf("csproj", "vbproj", "fsproj", "dplproj"),
            ) { "Select a .NET test project." }
            val root = File(entry).canonicalFile.parentFile
            val directory = Files.createTempDirectory("jetaprog-tests-").toRealPath().toFile()
            try {
                val platform = usesPlatform(root)
                val tests =
                    if (!platform && request == DotNetTestRequest.Discover) {
                        discover(root, directory, target)
                    } else {
                        test(root, directory, target, request, platform)
                    }
                tests.sortedBy { it.name.lowercase() }
            } finally {
                Files.walk(directory.toPath()).use { paths ->
                    paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
                }
            }
        }

    private suspend fun discover(
        root: File,
        directory: File,
        target: DotNetTarget,
    ): List<DotNetTest> {
        val assembly = requireNotNull(target.output) { "Sync .NET to resolve the test assembly." }
        build(root, target)
        // --list-tests prints short display names for NUnit and MSTest. VSTest can export filterable IDs.
        val file = directory.resolve("tests.txt")
        val discovery =
            invoke(root, listOf("vstest", assembly, "--ListFullyQualifiedTests", "--ListTestsTargetPath:$file"))
        check(discovery.isSuccess && file.isFile) { discovery.errorText() }
        return file
            .readLines()
            .map { it.removePrefix("\uFEFF").trim() }
            .filter(String::isNotBlank)
            .distinct()
            .map { DotNetTest(it) }
    }

    private suspend fun test(
        root: File,
        directory: File,
        target: DotNetTarget,
        request: DotNetTestRequest,
        platform: Boolean,
    ): List<DotNetTest> {
        val structured = (target.sdkVersion?.substringBefore('.')?.toIntOrNull() ?: 0) >= JSON_DISCOVERY_SDK
        val debug = request is DotNetTestRequest.Selected && request.debug
        val prolog = platform && target.path.endsWith(".dplproj", true)
        val args =
            buildList {
                if (debug && platform) {
                    // The SDK multiplexer buffers the attach prompt. Run the built test module directly.
                    add(requireNotNull(target.output) { "Sync .NET to resolve the test assembly." })
                    add("--debug")
                } else {
                    add("test")
                    if (platform) add("--project")
                    add(target.path)
                    addAll(target.frameworkArgs())
                }
                if (request == DotNetTestRequest.Discover) {
                    add("--list-tests")
                    if (structured) add("json")
                } else {
                    if (prolog) {
                        // The DotProlog test template has no TRX reporter.
                        addAll(listOf("--output", "Detailed"))
                    } else {
                        addAll(listOf("--results-directory", directory.path))
                        if (platform) add("--report-trx") else addAll(listOf("--logger", "trx"))
                    }
                    if (request is DotNetTestRequest.Selected) addAll(testFilter(request.tests, platform))
                }
            }
        val result =
            if (debug) {
                val attach = checkNotNull(debugger) { "Test debugging is unavailable." }
                if (platform) build(root, target)
                debugTest(processes, command(root, args), platform, attach)
            } else {
                invoke(root, args)
            }
        if (request == DotNetTestRequest.Discover) {
            check(result.isSuccess) { result.errorText() }
            val discovered = platformTests(result.stdout, structured)
            if (!prolog || structured) return discovered
            return discovered.map { it.copy(selector = prologSelector(it.name)) }
        }
        val tests =
            if (prolog) {
                prologTestResults(result.stdout)
            } else {
                readReports(directory, platform, result)
            }
        val failureCode = if (platform) PLATFORM_TEST_FAILURE else VSTEST_FAILURE
        check(result.isSuccess || (result.exitCode == failureCode && tests.any { it.outcome == TestOutcome.FAILED })) {
            result.errorText()
        }
        if (request is DotNetTestRequest.Selected) {
            val selected = request.tests.map { it.selector }.toSet()
            check(tests.map { it.selector }.toSet() == selected) {
                "The adapter returned a different set of tests. Discover tests again."
            }
        }
        return tests
    }

    private fun readReports(
        directory: File,
        platform: Boolean,
        result: ProcessResult,
    ): List<DotNetTest> {
        val reports =
            Files.walk(directory.toPath()).use { paths ->
                paths
                    .filter {
                        it.toString().endsWith(
                            ".trx",
                            true,
                        ) && Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS)
                    }.toList()
            }
        check(reports.isNotEmpty()) {
            "No TRX report produced. Check the test adapter and TRX reporter.\n${result.errorText()}"
        }
        return reports.flatMap { parseTestReport(Files.readString(it), platform) }
    }

    private suspend fun invoke(
        root: File,
        args: List<String>,
    ): ProcessResult = processes.executeRaw(command(root, args)).getOrThrow()

    private suspend fun build(
        root: File,
        target: DotNetTarget,
    ) {
        val result = invoke(root, listOf("build", target.path) + target.frameworkArgs())
        check(result.isSuccess) { result.errorText() }
    }

    private fun command(
        root: File,
        args: List<String>,
    ): ProcessConfig =
        ProcessConfig(
            command = listOf(tools.cli) + args,
            workingDirectory = root.path,
            environment = tools.environment + mapOf("DOTNET_CLI_UI_LANGUAGE" to "en", "DOTNET_NOLOGO" to "1"),
            timeoutMillis = TIMEOUT_MS,
        )

    private fun DotNetTarget.frameworkArgs(): List<String> = framework?.let { listOf("--framework", it) }.orEmpty()

    private fun ProcessResult.errorText(): String =
        (stdout + "\n" + stderr).trim().takeLast(ERROR_LIMIT).ifBlank { "dotnet exited with code $exitCode." }

    private companion object {
        const val JSON_DISCOVERY_SDK = 11
        const val VSTEST_FAILURE = 1
        const val PLATFORM_TEST_FAILURE = 2
        const val TIMEOUT_MS = 900_000L
        const val ERROR_LIMIT = 4000
    }
}

@OptIn(ExperimentalSerializationApi::class)
private val globalJson =
    Json {
        allowComments = true
        allowTrailingComma = true
    }

private fun usesPlatform(root: File): Boolean {
    val global =
        generateSequence(root) { it.parentFile }
            .map { it.resolve("global.json") }
            .firstOrNull { it.isFile } ?: return false
    val settings = globalJson.parseToJsonElement(global.readText().removePrefix("\uFEFF")).jsonObject
    return settings["test"]
        ?.jsonObject
        ?.get(
            "runner",
        )?.jsonPrimitive
        ?.content
        .equals("Microsoft.Testing.Platform", true)
}

internal fun testFilter(
    tests: List<DotNetTest>,
    platform: Boolean,
): List<String> {
    require(tests.isNotEmpty() && tests.all { it.platform == platform }) { "Discover tests again." }
    val ids =
        tests
            .map { test ->
                val id = requireNotNull(test.selector) { "Run the target first to obtain test identifiers." }
                require(id.isNotBlank() && id.none(Char::isISOControl)) { "Invalid test identifier." }
                id
            }.distinct()
    if (platform) {
        require(ids.none { it.startsWith('-') || it.startsWith('@') }) { "Invalid platform test identifier." }
        return listOf("--filter-uid") + ids
    }
    val expression =
        ids.joinToString("|") { id ->
            buildString {
                append("FullyQualifiedName=")
                for (char in id) {
                    if (char in "\\&|()=~!") append('\\')
                    append(char)
                }
            }
        }
    return listOf("--filter", expression)
}
