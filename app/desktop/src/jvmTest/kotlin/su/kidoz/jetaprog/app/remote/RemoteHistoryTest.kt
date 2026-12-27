package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun ExplorerFixture.commitRevision(
    path: String,
    text: String,
    message: String,
    author: String = "Morgan Lee",
): String {
    remote.resolve(path).writeText(text)
    fixtureGit("add", "--", path)
    fixtureGit("commit", "-qm", message, "--author=$author <author@example.invalid>")
    return fixtureGit("rev-parse", "HEAD").trim()
}

class RemoteHistoryTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.log(intent: ExplorerIntent): HistoryState {
        val explorer = step(intent)
        return assertNotNull(explorer.git?.log, explorer.error)
    }

    private suspend fun RemoteModel.start(): HistoryState {
        step(ExplorerIntent.Open)
        step(GitIntent.Open)
        return log(HistoryIntent.Open)
    }

    @Test
    fun unbornAndDetachedHeadAreReadOnlyAndNeverRequestAStatusScan() =
        withExplorer { scope ->
            initGit()
            val model = model(scope)
            assertTrue(model.start().commits.isEmpty())
            val oid = commitRevision("one", "one", "First")
            fixtureGit("checkout", "-q", "--detach")
            val detached = model.log(HistoryIntent.Search)
            assertTrue(detached.label.startsWith("Detached HEAD"))
            assertEquals(oid, detached.commits.single().id)
            model.step(GitIntent.Apply)
            model.step(GitIntent.Refresh)
            model.step(HistoryIntent.Inspect("0".repeat(40)))
            assertEquals(3, host.requests.size)
            host.requests.drop(1).forEach {
                assertEquals(
                    "HISTORY",
                    it
                        .getValue("git")
                        .jsonObject
                        .getValue("action")
                        .jsonPrimitive.content,
                )
            }
            assertFalse(storage.exists())
            assertTrue(host.reads().isEmpty())
            assertEquals(0, host.uploads)
        }

    @Test
    fun literalFiltersCombineAuthorWithMessageBodyAndClearWithoutTypingRequests() =
        withExplorer { scope ->
            initGit()
            val wanted = commitRevision("a", "1", "Adjust total\n\nFix [Tax].*", "Alex")
            commitRevision("a", "2", "Fix [Tax].*", "Blair")
            commitRevision("a", "3", "Fix Tax", "Alex")
            val model = model(scope)
            assertEquals(3, model.start().commits.size)
            val count = host.requests.size
            model.step(HistoryIntent.Filter("alEX", "[tax].*"))
            assertEquals(count, host.requests.size)
            val filtered = model.log(HistoryIntent.Search)
            assertEquals(wanted, filtered.commits.single().id)
            assertEquals("Adjust total", filtered.commits.single().subject)
            assertEquals("Alex", filtered.commits.single().author)
            model.step(HistoryIntent.Filter("invalid", "no matches"))
            assertTrue(model.log(HistoryIntent.Search).commits.isEmpty())
            assertEquals(3, model.log(HistoryIntent.Reset).commits.size)
        }

    @Test
    fun paginationIsPinnedAndComparisonCanSpanPages() =
        withExplorer { scope ->
            initGit()
            val first = commitRevision("file", "first", "First")
            repeat(19) { fixtureGit("commit", "--allow-empty", "-qm", "Step $it") }
            val latest = commitRevision("file", "latest", "Latest")
            val model = model(scope)
            val page = model.start()
            assertEquals(20, page.commits.size)
            assertTrue(page.more)
            val older = model.log(HistoryIntent.Page(true))
            assertEquals(first, older.commits.single().id)
            assertFalse(older.more)
            model.step(HistoryIntent.Inspect(first))
            model.step(HistoryIntent.SetBase)
            assertEquals(first, model.log(HistoryIntent.Page(false)).base)
            model.step(HistoryIntent.Filter("", "Latest"))
            assertEquals(first, model.log(HistoryIntent.Search).base)
            assertEquals(first, model.log(HistoryIntent.Reset).base)
            assertEquals(first, model.log(HistoryIntent.Inspect(latest)).detail?.parent)
            val diff = assertNotNull(model.log(HistoryIntent.Diff("file")).diff)
            assertEquals("first", diff.left)
            assertEquals("latest", diff.right)
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Back)
            model.step(HistoryIntent.ClearBase)
            val added = commitRevision("file", "later", "Moved")
            val stale = model.step(HistoryIntent.Page(true))
            assertTrue(assertNotNull(stale.error).contains("HEAD changed"))
            assertEquals(
                latest,
                stale.git
                    ?.log
                    ?.query
                    ?.anchor,
            )
            assertEquals(added, model.log(HistoryIntent.Search).query.anchor)
        }

    @Test
    fun rootAndDeletionShowAbsentSidesAndDeletedPathHistoryIsAccessible() =
        withExplorer { scope ->
            initGit()
            val path = "-file [one] '中.txt"
            val first = commitRevision(path, "😀\r\n", "First")
            commitRevision("other", "other", "Unrelated")
            fixtureGit("rm", "-q", "--", path)
            fixtureGit("commit", "-qm", "Remove")
            val model = model(scope)
            val deleted =
                model
                    .start()
                    .commits
                    .first()
                    .id
            val detail = assertNotNull(model.log(HistoryIntent.Inspect(deleted)).detail)
            assertEquals(HistoryFile(path, "D"), detail.files.single())
            val removal = assertNotNull(model.log(HistoryIntent.Diff(path)).diff)
            assertEquals("000000", removal.newMode)
            assertEquals("😀\r\n", removal.left)
            assertEquals("", removal.right)
            model.step(ExplorerIntent.Back)
            val filtered = model.log(HistoryIntent.ShowFile(path))
            assertEquals(listOf(deleted, first), filtered.commits.map { it.id })
            assertEquals("", model.log(HistoryIntent.Inspect(first)).detail?.parent)
            val creation = assertNotNull(model.log(HistoryIntent.Diff(path)).diff)
            assertEquals("000000", creation.oldMode)
            assertEquals("😀\r\n", creation.right)
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Back)
            assertEquals(detail, model.log(ExplorerIntent.Back).detail)
            assertFalse(remote.resolve(path).exists())
        }

    @Test
    fun previewHistoryLeavesLocalIndexAndRemoteWorktreeUntouched() =
        withExplorer { scope ->
            initGit()
            val first = commitRevision("Cart.kt", "old", "Add cart")
            commitRevision("other", "other", "Other")
            val file = remote.resolve("Cart.kt").apply { writeText("staged") }
            fixtureGit("add", "Cart.kt")
            file.writeText("working")
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            val before = model.step(ExplorerIntent.Preview("Cart.kt"))
            val log = model.log(HistoryIntent.Open)
            assertEquals(first, log.commits.single().id)
            assertEquals("Cart.kt", log.query.path)
            model.step(HistoryIntent.Inspect(first))
            assertEquals("old", model.log(HistoryIntent.Diff("Cart.kt")).diff?.right)
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Back)
            val after = model.step(ExplorerIntent.Back)
            assertNull(after.git)
            assertEquals(before.preview, after.preview)
            assertEquals("working", file.readText())
            assertEquals("staged", fixtureGit("show", ":Cart.kt"))
            assertEquals(listOf("Cart.kt"), host.reads())
            assertFalse(storage.exists())
        }

    @Test
    fun mergeInspectionUsesTheFirstParent() =
        withExplorer { scope ->
            initGit()
            commitRevision("common", "base", "Start")
            fixtureGit("checkout", "-qb", "topic")
            commitRevision("topic", "added", "Topic")
            fixtureGit("checkout", "-q", "main")
            val firstParent = commitRevision("main", "main", "Main")
            fixtureGit("merge", "-q", "--no-ff", "-m", "Merge topic", "topic")
            val model = model(scope)
            val merge = model.start().commits.first()
            val detail = assertNotNull(model.log(HistoryIntent.Inspect(merge.id)).detail)
            assertEquals(firstParent, detail.parent)
            assertEquals(listOf(HistoryFile("topic", "A")), detail.files)
        }

    @Test
    fun hiddenPathsAreExcludedAndUnsupportedBlobsNeverReplaceTheDetailView() =
        withExplorer { scope ->
            initGit()
            remote.resolve("binary").writeBytes(byteArrayOf(0, 1))
            remote.resolve("large").writeText("a".repeat(MAX_FILE_BYTES + 1))
            remote.resolve(".hidden").writeText("hidden")
            fixtureGit("add", "--", "binary", "large", ".hidden")
            fixtureGit("commit", "-qm", "Samples")
            val model = model(scope)
            val commit = model.start().commits.single()
            val detail = assertNotNull(model.log(HistoryIntent.Inspect(commit.id)).detail)
            assertEquals(1, detail.skipped)
            assertEquals(listOf("binary", "large"), detail.files.map { it.path })
            val count = host.requests.size
            model.step(HistoryIntent.Diff(".hidden"))
            assertEquals(count, host.requests.size)
            for (file in detail.files) {
                val failed = model.step(HistoryIntent.Diff(file.path))
                assertNotNull(failed.error)
                assertEquals(detail, failed.git?.log?.detail)
                assertNull(failed.git?.log?.diff)
            }
        }

    @Test
    fun fileHistoryFindsAPathBeyondTheRepositoryDetailLimit() =
        withExplorer { scope ->
            initGit()
            val files = List(201) { "item-${it.toString().padStart(3, '0')}" }
            files.forEach { remote.resolve(it).writeText("one") }
            fixtureGit("add", "--", *files.toTypedArray())
            fixtureGit("commit", "-qm", "Many files")
            val model = model(scope)
            val commit =
                model
                    .start()
                    .commits
                    .single()
                    .id
            val all = assertNotNull(model.log(HistoryIntent.Inspect(commit)).detail)
            assertTrue(all.limited)
            assertEquals(200, all.files.size)
            assertFalse(all.files.any { it.path == files.last() })
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Page(true))
            model.step(ExplorerIntent.Preview(files.last()))
            model.step(HistoryIntent.Open)
            val scoped = assertNotNull(model.log(HistoryIntent.Inspect(commit)).detail)
            assertFalse(scoped.limited)
            assertEquals(listOf(HistoryFile(files.last(), "A")), scoped.files)
            assertEquals("one", model.log(HistoryIntent.Diff(files.last())).diff?.right)
        }

    @Test
    fun cancellationPreservesTheCurrentPageAndFilters() =
        withExplorer { scope ->
            initGit()
            commitRevision("file", "text", "Hello")
            val model = model(scope)
            model.start()
            val state = model.log(HistoryIntent.Filter("", "Hello"))
            host.pauseHistory = true
            model.dispatch(HistoryIntent.Search)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertEquals(state, cancelled.git?.log)
            assertNull(cancelled.busy)
            assertFalse(storage.exists())
        }

    @Test
    fun invalidPathsRevisionsAndResponseTypesAreRejected() =
        withExplorer {
            val head = "a".repeat(40)
            val query = HistoryQuery(anchor = head, revision = head)
            val requests =
                listOf(
                    query.copy(path = "../path"),
                    query.copy(file = ".git/config"),
                    query.copy(revision = "--all"),
                    query.copy(offset = -1),
                    query.copy(base = "HEAD"),
                    query.copy(author = "bad\nname"),
                    query.copy(message = "a".repeat(129)),
                )
            for (invalid in requests) {
                assertFailsWith<IllegalArgumentException> {
                    copies.git(target, remote.path, GitRequest(GitAction.HISTORY, history = invalid))
                }
            }
            assertTrue(host.requests.isEmpty())
            val wrong =
                HistoryResult(detail = HistoryDetail(head, "", "test", listOf(HistoryFile("../other", "A")), false, 0))
            assertFailsWith<IllegalStateException> { wrong.validate(query, head) }
            assertFailsWith<IllegalStateException> { HistoryResult(commits = emptyList()).validate(query, head) }
            assertFailsWith<IllegalStateException> { HistoryResult().validate(query, head) }
        }
}
