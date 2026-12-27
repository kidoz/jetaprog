package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteBlameTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.log(intent: ExplorerIntent): HistoryState {
        val explorer = step(intent)
        assertNull(explorer.error)
        return assertNotNull(explorer.git?.log)
    }

    private suspend fun RemoteModel.preview(name: String = "file"): ExplorerState {
        step(ExplorerIntent.Open)
        return step(ExplorerIntent.Preview(name))
    }

    @Test
    fun annotationsShowCommittedTextAndPreserveIndexWorktreeAndPreview() =
        withExplorer { scope ->
            initGit()
            val name = "dev's π.kt"
            val first = commitRevision(name, "one\r\ntwo\r\n\r\nthree", "Start")
            val second = commitRevision(name, "one\r\n\tπ\r\n\r\nthree", "Replace two", "Taylor Chen")
            val file = remote.resolve(name)
            file.writeText("staged")
            fixtureGit("add", "--", name)
            file.writeText("working")
            val model = model(scope)
            val before = assertNotNull(model.preview(name).preview)
            val state = model.log(HistoryIntent.Blame)
            val page = assertNotNull(state.blame)
            assertEquals(second, state.query.anchor)
            assertEquals(listOf(first, second, first, first), page.rows.map { it.commit.id })
            assertEquals(listOf("one", "\tπ", "", "three"), page.rows.map { it.text })
            assertEquals("Taylor Chen", page.rows[1].commit.author)
            assertEquals("Replace two", page.rows[1].commit.subject)
            assertEquals(fixtureGit("log", "-1", "--format=%aI").trim(), page.rows[1].commit.date)
            assertTrue(before.hash != page.digest)
            val count = host.requests.size
            model.step(GitIntent.Apply)
            model.step(HistoryIntent.SelectLine(5))
            assertEquals(1, model.log(HistoryIntent.SelectLine(0)).selected)
            val selected = model.log(HistoryIntent.SelectLine(2))
            assertEquals(count, host.requests.size)
            val detail = model.log(HistoryIntent.InspectLine)
            assertEquals(second, detail.detail?.revision)
            assertEquals("Back to blame", detail.backLabel)
            assertEquals("one\r\ntwo\r\n\r\nthree", model.log(HistoryIntent.Diff(name)).diff?.left)
            assertEquals(detail, model.log(ExplorerIntent.Back))
            assertEquals(selected, model.log(ExplorerIntent.Back))
            assertEquals(before, model.step(ExplorerIntent.Back).preview)
            assertEquals("working", file.readText())
            assertEquals("staged", fixtureGit("show", ":$name"))
            assertFalse(storage.exists())
            assertEquals(0, host.uploads)
        }

    @Test
    fun tracingFollowsTheSelectedLineAcrossInsertionsAndOmitsUnrelatedChanges() =
        withExplorer { scope ->
            initGit()
            val first = commitRevision("file", "before\nold\nafter\n", "Original")
            commitRevision("file", "extra\nbefore\nold\nafter\n", "Insert above")
            val last = commitRevision("file", "extra\nbefore\nnew\nafter\n", "Update")
            commitRevision("file", "extra\nbefore\nnew\nend\n", "Unrelated")
            val model = model(scope)
            model.preview()
            model.log(HistoryIntent.Blame)
            val selected = model.log(HistoryIntent.SelectLine(3))
            val log = model.log(HistoryIntent.LineHistory)
            assertEquals(3, log.query.line)
            assertEquals(listOf(last, first), log.commits.map { it.id })
            assertEquals("Line history", log.title)
            model.step(HistoryIntent.Filter("", "Original"))
            assertEquals(
                first,
                model
                    .log(HistoryIntent.Search)
                    .commits
                    .single()
                    .id,
            )
            model.log(HistoryIntent.Inspect(first))
            model.log(HistoryIntent.SetBase)
            model.log(HistoryIntent.Reset)
            assertEquals(first, model.log(HistoryIntent.Inspect(last)).detail?.parent)
            assertEquals("extra\nbefore\nnew\nafter\n", model.log(HistoryIntent.Diff("file")).diff?.right)
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Back)
            assertEquals(selected, model.log(ExplorerIntent.Back))
        }

    @Test
    fun pagesPinHeadAndDetectChangesUntilExplicitRefresh() =
        withExplorer { scope ->
            initGit()
            val text = (1..101).joinToString("\n", postfix = "\n")
            commitRevision("file", text, "Long file")
            val model = model(scope)
            model.preview()
            val first = model.log(HistoryIntent.Blame)
            assertEquals(100, first.blame?.rows?.size)
            assertEquals(101, first.blame?.total)
            assertEquals(text.digest(), first.blame?.digest)
            val last = model.log(HistoryIntent.Page(true))
            assertEquals(101, last.selected)
            assertEquals(
                "101",
                last.blame
                    ?.rows
                    ?.single()
                    ?.text,
            )
            assertEquals(101, model.log(HistoryIntent.LineHistory).query.line)
            model.step(ExplorerIntent.Back)
            assertEquals(first, model.log(HistoryIntent.Page(false)))
            commitRevision("file", "replacement", "Moved")
            for (intent in listOf(HistoryIntent.Page(true), HistoryIntent.InspectLine, HistoryIntent.LineHistory)) {
                val stale = model.step(intent)
                assertTrue(stale.error.orEmpty().contains("HEAD changed"))
                assertEquals(first, stale.git?.log)
            }
            assertEquals(
                "replacement",
                model
                    .log(HistoryIntent.Search)
                    .blame
                    ?.rows
                    ?.single()
                    ?.text,
            )
        }

    @Test
    fun jumpOnlyLoadsAnotherPageWhenNeededAndKeepsTheSelectedLine() =
        withExplorer { scope ->
            initGit()
            commitRevision("file", (1..300).joinToString("\n"), "Three pages")
            val model = model(scope)
            model.preview()
            model.log(HistoryIntent.Blame)
            val count = host.requests.size
            for (invalid in listOf("0", "301", "-1", "foo")) {
                model.step(HistoryIntent.JumpInput(invalid))
                assertEquals(1, model.log(HistoryIntent.Jump).selected)
            }
            model.step(HistoryIntent.JumpInput("100"))
            assertEquals(100, model.log(HistoryIntent.Jump).selected)
            assertEquals(count, host.requests.size)
            model.step(HistoryIntent.JumpInput("250"))
            val jumped = model.log(HistoryIntent.Jump)
            assertEquals(250, jumped.selected)
            assertEquals(49, jumped.selectedIndex)
            assertEquals(
                "250",
                jumped.blame
                    ?.rows
                    ?.get(jumped.selectedIndex)
                    ?.text,
            )
            assertEquals(count + 1, host.requests.size)
            assertEquals(250, model.log(HistoryIntent.LineHistory).query.line)
            assertEquals(jumped, model.log(ExplorerIntent.Back))
        }

    @Test
    fun lineHistoryPagesAndInspectsACommitOutsideTheFirstPage() =
        withExplorer { scope ->
            initGit()
            val name = "a file"
            val commits = (1..21).map { commitRevision(name, "$it\n", "Revision $it") }
            val model = model(scope)
            model.preview(name)
            model.log(HistoryIntent.Blame)
            val first = model.log(HistoryIntent.LineHistory)
            assertTrue(first.more)
            assertEquals(commits.reversed().take(20), first.commits.map { it.id })
            val second = model.log(HistoryIntent.Page(true))
            assertEquals(commits.first(), second.commits.single().id)
            assertFalse(second.more)
            assertEquals(commits.first(), model.log(HistoryIntent.Inspect(commits.first())).detail?.revision)
            assertEquals(second, model.log(ExplorerIntent.Back))
            assertEquals(first, model.log(HistoryIntent.Page(false)))
        }

    @Test
    fun emptyUntrackedAndUnbornFilesKeepAnExitToThePreview() =
        withExplorer { scope ->
            initGit()
            remote.resolve("file").writeText("new")
            val model = model(scope)
            val before = model.preview()
            assertTrue(
                model
                    .step(HistoryIntent.Blame)
                    .error
                    .orEmpty()
                    .contains("No commits"),
            )
            commitRevision("other", "other", "First")
            val missing = model.step(HistoryIntent.Blame)
            assertTrue(missing.error.orEmpty().contains("not tracked"))
            assertEquals(before.preview, missing.preview)
            commitRevision("file", "", "Empty")
            val empty = model.log(HistoryIntent.Blame)
            assertEquals(0, empty.blame?.total)
            assertEquals(empty, model.log(HistoryIntent.LineHistory))
            assertEquals(empty, model.log(HistoryIntent.InspectLine))
            assertEquals(before.preview, model.step(ExplorerIntent.Back).preview)
        }

    @Test
    fun unsupportedCommittedBlobsAreRejectedEvenWithReadablePreviews() =
        withExplorer { scope ->
            initGit()
            val model = model(scope)
            for (text in listOf("x\u0000y", "x".repeat(MAX_FILE_BYTES + 1))) {
                commitRevision("file", text, "Unsupported")
                remote.resolve("file").writeText("preview")
                model.preview()
                val state = model.step(HistoryIntent.Blame)
                assertNotNull(state.error)
                assertNull(state.git)
                assertEquals("preview", state.preview?.text)
                model.step(ExplorerIntent.Back)
                model.dispatch(ExplorerIntent.Back)
            }
        }

    @Test
    fun cancellationPreservesTheAnnotationSelection() =
        withExplorer { scope ->
            initGit()
            commitRevision("file", "a\nb\n", "Two lines")
            val model = model(scope)
            model.preview()
            model.log(HistoryIntent.Blame)
            val selected = model.log(HistoryIntent.SelectLine(2))
            host.pauseHistory = true
            model.dispatch(HistoryIntent.LineHistory)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertEquals(selected, cancelled.git?.log)
            assertNull(cancelled.busy)
        }

    @Test
    fun requestAndResponseValidationRejectMixedModesAndInvalidRanges() {
        val head = "b".repeat(40)
        val query = HistoryQuery(path = "file", anchor = head, blame = true)
        val row = BlameRow(HistoryCommit(head, "Author", "date", "Subject"), "text")
        val page = BlamePage(1, 0, listOf(row), "text".digest())
        assertTrue(query.valid())
        for (invalid in listOf(
            query.copy(path = ".git/config"),
            query.copy(path = ""),
            query.copy(offset = 1),
            query.copy(offset = 100, anchor = ""),
            query.copy(revision = head),
            query.copy(line = 1),
            query.copy(blame = false, line = -1),
            query.copy(blame = false, line = 1, anchor = ""),
        )) {
            assertFalse(invalid.valid())
        }
        HistoryResult(blame = page).validate(query, head)
        for (bad in listOf(
            page.copy(offset = 100),
            page.copy(total = 0),
            page.copy(digest = "bad"),
            page.copy(rows = listOf(row.copy(text = "two\nlines"))),
            page.copy(rows = listOf(row.copy(commit = row.commit.copy(id = "HEAD")))),
        )) {
            assertFailsWith<IllegalStateException> { HistoryResult(blame = bad).validate(query, head) }
        }
        assertFailsWith<IllegalStateException> { HistoryResult(commits = emptyList()).validate(query, head) }
        assertFailsWith<IllegalStateException> { HistoryResult(blame = page).validate(query.copy(blame = false), head) }
    }
}
