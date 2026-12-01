package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.toolbar.BranchSelector
import su.kidoz.jetaprog.app.ui.toolbar.filterBranches
import su.kidoz.jetaprog.vcs.GitBranch
import su.kidoz.jetaprog.vcs.GitCommit
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class GitUiEnhancementsTest {
    @Test
    fun fileBadgeHandlesDotfilesWithoutShowingLiteralDot() =
        runComposeUiTest {
            var gitignoreLabel = ""
            var editorConfigLabel = ""
            var unknownDotfileLabel = ""
            setContent {
                JetaProgTheme {
                    gitignoreLabel = badgeFor(".gitignore").second
                    editorConfigLabel = badgeFor(".editorconfig").second
                    unknownDotfileLabel = badgeFor(".customrc").second
                }
            }
            assertEquals("G", gitignoreLabel)
            assertEquals("C", editorConfigLabel)
            assertEquals("C", unknownDotfileLabel)
        }

    @Test
    fun branchSelectorExposesBranchNameAndFiltersBranches() =
        runComposeUiTest {
            val branches =
                listOf(
                    GitBranch("main", isCurrent = true),
                    GitBranch("design/application-branding", isCurrent = false),
                    GitBranch("feature/git-ui", isCurrent = false),
                )
            setContent {
                JetaProgTheme {
                    BranchSelector(
                        branchName = "main",
                        branches = branches,
                        onCheckoutBranch = {},
                        onCreateBranch = {},
                        onDeleteBranch = {},
                        onRenameBranch = { _, _ -> },
                    )
                }
            }

            onNodeWithContentDescription("Branch: main").assertIsDisplayed().performClick()
            onNodeWithText("Search branches…").assertIsDisplayed()
            onNodeWithText("design/application-branding").assertIsDisplayed()
            assertEquals(listOf("feature/git-ui"), filterBranches(branches, "git").map { it.name })
        }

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
