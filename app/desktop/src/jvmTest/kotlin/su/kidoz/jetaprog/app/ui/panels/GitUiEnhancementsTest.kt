package su.kidoz.jetaprog.app.ui.panels

import su.kidoz.jetaprog.vcs.GitCommit
import kotlin.test.Test
import kotlin.test.assertEquals

class GitUiEnhancementsTest {
    @Test
    fun unifiedDiffParserBuildsHunkSeparatorsAndChangeBlocks() {
        val diff =
            "@@ -1,2 +1,3 @@\n a\n+b\n c\n" +
                "@@ -10,2 +11,3 @@ fun demo()\n x\n-y\n+z\n w\n"
        val (oldLines, newLines) = parseUnifiedDiff(diff)
        val hunk = oldLines.single { it.kind == DiffKind.HUNK }
        assertEquals("⋯ 7 unchanged lines  ·  fun demo()", hunk.text)
        assertEquals(2, changeBlockIndices(oldLines, newLines).size)
        val unified = buildUnifiedDiffRows(oldLines, newLines)
        assertEquals(1, unified.count { it.line.kind == DiffKind.HUNK })
    }

    @Test
    fun filterGitCommitsMatchesMessageAuthorHashAndRefs() {
        val commits =
            listOf(
                GitCommit(
                    hash = "4dcb63d1234567890",
                    shortHash = "4dcb63d",
                    message = "Pass explicit clangd flag",
                    author = "Aleksandr Pavlov",
                    authorEmail = "dev@example.com",
                    relativeDate = "4 hours ago",
                    refs = listOf("main", "origin/main"),
                ),
                GitCommit(
                    hash = "f656b8f9876543210",
                    shortHash = "f656b8f",
                    message = "Release pending LSP requests",
                    author = "Jane Doe",
                    authorEmail = "jane@example.com",
                    relativeDate = "1 day ago",
                    refs = emptyList(),
                ),
            )

        assertEquals(listOf("4dcb63d"), filterGitCommits(commits, "origin/main").map { it.shortHash })
        assertEquals(listOf("f656b8f"), filterGitCommits(commits, "jane").map { it.shortHash })
        assertEquals(listOf("f656b8f"), filterGitCommits(commits, "f656b8f").map { it.shortHash })
    }
}
