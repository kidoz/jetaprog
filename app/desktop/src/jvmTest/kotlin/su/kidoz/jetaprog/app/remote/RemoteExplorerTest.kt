package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fail on a full workspace scan, including during retry. */
internal class ExplorerHost(
    private val host: TestHost,
) : ProcessExecutor by host {
    val requests = CopyOnWriteArrayList<JsonObject>()
    val waiting = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    var pauseStatus = false
    var failStatus = false
    var pauseListing = false
    var pauseSearch = false
    var beforeUpload: suspend (Int) -> Unit = {}
    var allowUpload = false
    var allowChanges = false
    var allowWorktree = false
    var pauseWorktree = false
    var allowIntegration = false
    var pauseIntegration = false
    var allowResolution = false
    var pauseResolution = false
    var allowStash = false
    var pauseStash = false
    var allowCommit = false
    var pauseCommit = false
    var allowGitSync = false
    var pauseGitSync = false
    var allowBranchChange = false
    var pauseBranchChange = false
    var allowIndexChange = false
    var pauseIndexChange = false
    var pauseHistory = false
    var loseReply = false
    val uploads get() = requests.count { it["upload"] is JsonObject }

    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
        val request = Json.parseToJsonElement(checkNotNull(config.standardInput)).jsonObject
        requests.add(request)
        val checking = request["checkPath"]?.jsonPrimitive?.isString == true
        val git = request["git"] as? JsonObject
        val applying = git?.get("action")?.jsonPrimitive?.content == "APPLY"
        val branching = git?.get("action")?.jsonPrimitive?.content in setOf("CREATE_BRANCH", "SWITCH_BRANCH")
        val syncing = git?.get("action")?.jsonPrimitive?.content in setOf("FETCH", "PULL", "PUSH")
        val committing = git?.get("action")?.jsonPrimitive?.content == "COMMIT"
        val stashing =
            git?.get("action")?.jsonPrimitive?.content in
                setOf("STASH_CREATE", "STASH_APPLY", "STASH_POP", "STASH_DROP")
        val worktree = git?.get("action")?.jsonPrimitive?.content in setOf("ADD_WORKTREE", "REMOVE_WORKTREE")
        check(!worktree || allowWorktree)
        if (worktree && pauseWorktree) {
            waiting.complete(Unit)
            release.await()
        }
        val integrating =
            git?.get("action")?.jsonPrimitive?.content in
                setOf("MERGE", "REBASE", "CONTINUE_INTEGRATION", "ABORT_INTEGRATION", "CHERRY_PICK", "REVERT")
        check(!integrating || allowIntegration)
        if (integrating && pauseIntegration) {
            waiting.complete(Unit)
            release.await()
        }
        val resolving = git?.get("action")?.jsonPrimitive?.content == "RESOLVE"
        check(!resolving || allowResolution)
        if (resolving && pauseResolution) {
            waiting.complete(Unit)
            release.await()
        }
        check(!stashing || allowStash)
        if (stashing && pauseStash) {
            waiting.complete(Unit)
            release.await()
        }
        check(!committing || allowCommit)
        if (committing && pauseCommit) {
            waiting.complete(Unit)
            release.await()
        }
        check(!syncing || allowGitSync)
        if (syncing && pauseGitSync) {
            waiting.complete(Unit)
            release.await()
        }
        check(!branching || allowBranchChange)
        if (branching && pauseBranchChange) {
            waiting.complete(Unit)
            release.await()
        }
        check(!applying || allowIndexChange)
        val listing = request["listing"] is JsonObject
        val searching = request["search"] is JsonObject
        val uploading = request["upload"] is JsonObject
        val managing = request["change"] is JsonObject
        check(!managing || allowChanges)
        check(!uploading || allowUpload)
        check(
            git != null || checking || listing || searching || uploading ||
                request.getValue("paths").jsonArray.isNotEmpty() ||
                request.getValue("verify").jsonObject.isNotEmpty(),
        )
        if (pauseHistory && git?.get("action")?.jsonPrimitive?.content == "HISTORY") {
            waiting.complete(Unit)
            release.await()
        }
        if (applying && pauseIndexChange) {
            waiting.complete(Unit)
            release.await()
        }
        if (checking && failStatus) return Result.failure(IllegalStateException("Disconnected"))
        if ((checking && pauseStatus) || (listing && pauseListing) || (searching && pauseSearch)) {
            waiting.complete(Unit)
            release.await()
        }
        if (uploading) beforeUpload(uploads)
        val result = host.executeRaw(config)
        if ((
                uploading || managing || applying || branching || syncing || committing || stashing || resolving ||
                    integrating || worktree
            ) &&
            loseReply
        ) {
            return Result.failure(IllegalStateException("Lost acknowledgement"))
        }
        return result
    }

    fun reads(): List<String> =
        requests.flatMap { it.getValue("paths").jsonArray.map { path -> path.jsonPrimitive.content } }
}

internal class ExplorerFixture(
    val root: File,
    config: String?,
) {
    val remote = root.resolve("shop").apply { mkdir() }
    val target = SshEndpoint("fixture", remote.path)
    val storage = root.resolve("cache")
    val host = ExplorerHost(TestHost(config))
    val copies = RemoteCopies(SshTransport(host), storage)
    val local = copies.directory(target)
    val dirty = mutableSetOf<String>()
    val reloaded = mutableListOf<String>()
    var opened: File? = null

    fun model(scope: CoroutineScope) =
        RemoteModel(copies, scope, { it.name in dirty }, { _, files -> reloaded.addAll(files.map { it.name }) }) {
            folder,
            _,
            ->
            opened = folder
        }.also { it.dispatch(RemoteIntent.Edit(target)) }

    suspend fun folder(
        path: String = "",
        offset: Int = 0,
    ): RemoteSnapshot = copies.browse(target, FolderQuery(path, offset, FOLDER_PAGE_SIZE), remote.path)
}

internal fun withExplorer(block: suspend ExplorerFixture.(CoroutineScope) -> Unit) {
    val config = testConfig()
    val root = createTempDirectory("explorer-ssh").toFile().canonicalFile
    try {
        runBlocking { withTimeout(45000) { ExplorerFixture(root, config).block(this) } }
    } finally {
        root.deleteRecursively()
    }
}

class RemoteExplorerTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    @Test
    fun metadataOnlyPagesSkipUnrelatedLargeTreesAndUnsafeEntries() =
        withExplorer {
            val large = remote.resolve("large").apply { mkdir() }
            repeat(13) { large.resolve("$it.txt").writeText("a".repeat(MAX_FILE_BYTES)) }
            val nested = remote.resolve("dev's space").apply { mkdir() }
            repeat(FOLDER_PAGE_SIZE + 1) { nested.resolve("file" + it.toString().padStart(3, '0')).writeText("π") }
            remote.resolve("hello.kt").writeText("hello")
            remote.resolve("huge").writeText("a".repeat(MAX_FILE_BYTES + 1))
            remote.resolve(".env").writeText("hidden")
            remote.resolve("id_rsa").writeText("excluded")
            remote.resolve("out").mkdir()
            Files.createSymbolicLink(remote.resolve("linked").toPath(), nested.toPath())
            val result = folder()
            assertTrue(result.files.isEmpty())
            assertEquals(5, result.skipped)
            assertEquals(listOf("dev's space", "large", "hello.kt"), result.page?.entries?.map { it.name })
            val first = checkNotNull(folder(nested.name).page)
            val next = checkNotNull(folder(nested.name, FOLDER_PAGE_SIZE).page)
            assertEquals(FOLDER_PAGE_SIZE + 1, first.total)
            assertEquals(FOLDER_PAGE_SIZE, first.entries.size)
            assertEquals(2, next.entries.single().bytes)
            assertTrue(host.reads().isEmpty())
            assertFalse(storage.exists())
            val path = nested.name + "/" + next.entries.single().name
            val preview = copies.preview(target, remote.path, path)
            assertEquals("π", preview.text)
            assertEquals(listOf(path), host.reads())
            assertFalse(storage.exists())
            val plan = copies.selection(target, remote.path, listOf(path, "hello.kt"))
            copies.download(plan) { false }
            assertEquals("π", local.resolve(path).readText())
            assertEquals("hello", local.resolve("hello.kt").readText())
            assertFalse(local.resolve("large").exists())
            assertNull(copies.overview().single().summary)
        }

    @Test
    fun rejectsInvalidPathsBinaryLinksAndMovedFolders() =
        withExplorer {
            val outside = root.resolve("elsewhere").apply { mkdir() }
            outside.resolve("name").writeText("other")
            val nested = remote.resolve("src").apply { mkdir() }
            nested.resolve("name").writeText("inside")
            remote.resolve("binary").writeBytes(byteArrayOf(0, 1))
            remote.resolve("bad").writeBytes(byteArrayOf(0xff.toByte()))
            val selection = copies.selection(target, remote.path, listOf("src/name"))
            assertTrue(nested.renameTo(root.resolve("old")))
            Files.createSymbolicLink(nested.toPath(), outside.toPath())
            assertFailsWith<IllegalStateException> { folder("src") }
            for (path in listOf("src/name", "binary", "bad")) {
                assertFailsWith<IllegalStateException> { copies.preview(target, remote.path, path) }
            }
            assertFailsWith<IllegalStateException> { copies.download(selection) { false } }
            assertFalse(local.exists())
            val count = host.requests.size
            for (name in listOf("../name", "/absolute", ".git/config", "secret.pem", "a//b", "build/out")) {
                assertFailsWith<IllegalArgumentException> { copies.preview(target, remote.path, name) }
            }
            assertEquals(count, host.requests.size)
            assertFailsWith<IllegalStateException> { copies.preview(target, outside.path, "binary") }
            assertFailsWith<IllegalStateException> {
                FolderPage(listOf(FolderEntry("../file", false, 1)), 1).validate(0)
            }
        }

    @Test
    fun protectsLocalChangesAndRejectsPreviewAndTransferDrift() =
        withExplorer { scope ->
            val file = remote.resolve("a.kt").apply { writeText("one") }
            remote.resolve("b.kt").writeText("two")
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(ExplorerIntent.Preview("a.kt"))
            model.step(ExplorerIntent.Pick("a.kt", true))
            model.step(ExplorerIntent.Back)
            file.writeText("modified")
            assertNotNull(model.step(ExplorerIntent.Review).error)
            assertFalse(local.exists())
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Preview("a.kt"))
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Pick("b.kt", true))
            dirty.add("b.kt")
            assertEquals(setOf("a.kt"), model.step(ExplorerIntent.Review).eligible)
            file.writeText("changed after review")
            assertNotNull(model.step(ExplorerIntent.Download).error)
            assertFalse(local.exists())
            assertTrue(target in model.state.value.saved)
            file.writeText("modified")
            val entry = copies.pending(target).single()
            assertEquals("a.kt", copies.retryDownload(target, entry) { false }.single().name)
            assertFalse(local.resolve("b.kt").exists())
            local.resolve("a.kt").writeText("local edit")
            file.writeText("another version")
            dirty.clear()
            assertEquals(setOf("b.kt"), model.step(ExplorerIntent.Review).eligible)
            model.step(ExplorerIntent.Download)
            assertEquals("local edit", local.resolve("a.kt").readText())
            assertEquals("another version", file.readText())
            assertEquals("two", local.resolve("b.kt").readText())
            assertEquals(listOf("b.kt"), reloaded)
        }

    @Test
    fun selectionCannotExceedLocalCapacity() =
        withExplorer {
            local.mkdirs()
            repeat(12) { local.resolve("$it.txt").writeText("a".repeat(MAX_FILE_BYTES)) }
            remote.resolve("extra.txt").writeText("extra")
            val plan = copies.selection(target, remote.path, listOf("extra.txt"))
            val failure = assertFailsWith<IllegalStateException> { copies.download(plan) { false } }
            assertTrue(failure.message.orEmpty().contains("local limit"))
            assertFalse(local.resolve("extra.txt").exists())
            assertTrue(copies.pending(target).isEmpty())
        }

    @Test
    fun cancellationAndEmptyFoldersAllowRetryWithoutWriting() =
        withExplorer { scope ->
            val model = model(scope)
            host.pauseListing = true
            model.dispatch(ExplorerIntent.Open)
            host.waiting.await()
            assertNotNull(model.step(ExplorerIntent.Cancel).error)
            host.release.complete(Unit)
            val result = model.step(ExplorerIntent.Refresh)
            assertEquals(0, result.page?.total)
            assertNull(result.error)
            assertFalse(storage.exists())
        }
}
