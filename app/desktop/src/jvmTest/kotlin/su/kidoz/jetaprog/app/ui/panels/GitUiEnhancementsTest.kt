package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.toolbar.BranchSelector
import su.kidoz.jetaprog.app.ui.toolbar.filterBranches
import su.kidoz.jetaprog.app.viewmodel.GitChangesViewMode
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.app.viewmodel.gitignoreRuleFor
import su.kidoz.jetaprog.vcs.GitBranch
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType
import su.kidoz.jetaprog.vcs.GitCommit
import su.kidoz.jetaprog.vcs.GitPushPreview
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class GitUiEnhancementsTest {
    @Test
    fun forcePushIsOptInAndOnlyTheConfirmationSubmits() =
        runComposeUiTest {
            val preview = mockk<GitPushPreview>()
            every { preview.branch } returns "main"
            every { preview.destination } returns "origin/main"
            every { preview.remoteTip } returns "1234abcd"
            every { preview.outgoing } returns 1
            every { preview.remoteOnly } returns 0
            every { preview.commits } returns
                listOf(
                    GitCommit("abcdef12", "abcdef1", "Update the preview", "Ada", "ada@example.test", "now"),
                )
            var confirmed: Boolean? = null
            setContent {
                JetaProgTheme {
                    PushDialog(preview, "/work/project", false, {}, { confirmed = it })
                }
            }
            onNodeWithText("main → origin/main").assertIsDisplayed()
            onNodeWithText("Update the preview").assertIsDisplayed()
            onNodeWithText("Force push").assertIsOff().performClick()
            onNodeWithText("Force push").assertIsOn()
            assertEquals(null, confirmed)
            onNodeWithText("Force Push").performClick()
            assertEquals(true, confirmed)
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
                        onCheckoutRemote = { _, _ -> },
                        onCreateBranch = {},
                        onOverwriteBranch = {},
                        onDeleteBranch = {},
                        onRenameBranch = { _, _ -> },
                    )
                }
            }

            onNodeWithContentDescription("Branch: main").assertIsDisplayed().performClick()
            onNodeWithText("Search branches…").assertIsDisplayed()
            onNodeWithText("design").performClick()
            onNodeWithText("application-branding").assertIsDisplayed()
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

    @Test
    fun gitPanelSeparatesUnversionedFilesAndProtectsTrackedStageAll() =
        runComposeUiTest {
            val tracked = GitChange("src/App.kt", GitChangeType.MODIFIED, staged = false)
            val untracked = GitChange("notes/draft.md", GitChangeType.UNTRACKED, staged = false)
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns MutableStateFlow(GitState(unstaged = listOf(tracked, untracked)))
            setContent { JetaProgTheme { GitPanel(vm) } }

            onNodeWithText("Unstaged Changes").assertIsDisplayed()
            onNodeWithText("Unversioned Files").assertIsDisplayed()
            onNodeWithContentDescription("Stage all changes").performClick()
            verify(exactly = 1) { vm.setStaged(listOf(tracked), true) }
            onNodeWithContentDescription("Stage all unversioned files").performClick()
            verify(exactly = 1) { vm.setStaged(listOf(untracked), true) }
        }

    @Test
    fun untrackedNewFilesRenderSinglePanePreviewAndEmptyFileMessage() =
        runComposeUiTest {
            val newFile = GitChange("src/NewFile.kt", GitChangeType.UNTRACKED, staged = false)
            val emptyFile = GitChange("empty.txt", GitChangeType.UNTRACKED, staged = false)
            val state =
                MutableStateFlow(
                    GitState(
                        selected = newFile,
                        diff = "@@ -0,0 +1,2 @@\n+package demo\n+val x = 1\n",
                    ),
                )
            val vm = mockk<GitViewModel>(relaxed = true)
            every { vm.state } returns state
            setContent { JetaProgTheme { VcsMainArea(vm) } }

            onNodeWithText("New file — Working tree").assertIsDisplayed()
            onNodeWithText("Before — Index").assertDoesNotExist()
            runOnIdle { state.value = state.value.copy(selected = emptyFile, diff = "") }
            onNodeWithText("New empty file (0 bytes).").assertIsDisplayed()
        }

    @Test
    fun flatChangesDistinguishDuplicateNamesButKeepPartialStagingOnOneLine() =
        runComposeUiTest {
            val vm = mockk<GitViewModel>(relaxed = true)
            val readme = GitChange("docs/README.md", GitChangeType.MODIFIED, false)
            val client = GitChange("src/client/NotificationSubscriptionPreferences.kt", GitChangeType.MODIFIED, false)
            val server = client.copy(path = "src/server/NotificationSubscriptionPreferences.kt")
            every { vm.state } returns
                MutableStateFlow(
                    GitState(staged = listOf(readme.copy(staged = true)), unstaged = listOf(readme, client, server)),
                )
            setContent { JetaProgTheme { GitPanel(vm) } }
            onNodeWithText("src/client", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("src/server", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("1 staged · 3 total").assertIsDisplayed()
        }

    @Test
    fun trailingSlashPathsKeepValidDisplayNames() {
        val dirEntry = GitChange("new-dir/", GitChangeType.UNTRACKED, staged = false)
        assertEquals("new-dir", dirEntry.fileName())
        assertEquals("", dirEntry.parentPath())
    }

    @Test
    fun gitignoreRuleFormatsDirectoriesWithTrailingSlash() {
        val tempRoot = Files.createTempDirectory("jetaprog-gitignore-rule").toFile()
        try {
            val realDir = File(tempRoot, "generated/cache").apply { mkdirs() }
            val realFile = File(tempRoot, "notes.txt").apply { writeText("hi") }
            assertEquals("/generated/cache/", gitignoreRuleFor(tempRoot.absolutePath, "generated/cache"))
            assertEquals("/scratch/", gitignoreRuleFor(tempRoot.absolutePath, "scratch/"))
            assertEquals("/notes.txt", gitignoreRuleFor(tempRoot.absolutePath, realFile.name))
            assertEquals(true, realDir.isDirectory)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun projectTreeDirectoryMenuExposesAddToGitAndAddToGitignore() {
        val tempRoot = Files.createTempDirectory("jetaprog-tree-menu").toFile()
        try {
            val dir = File(tempRoot, "new-dir").apply { mkdirs() }
            val added = mutableListOf<String>()
            val ignored = mutableListOf<String>()

            val withChanges =
                buildProjectTreeMenu(
                    file = dir,
                    relativePath = "new-dir",
                    isRoot = false,
                    isIgnored = false,
                    gitStatus = null,
                    hasChangedChild = true,
                    enabled = true,
                    onAction = {},
                    onRename = {},
                    onAddToGit = { added += it },
                    onAddToGitignore = { ignored += it },
                    onShowGitDiff = {},
                )
            withChanges.single { it.label == "Add to Git" }.onClick()
            withChanges.single { it.label == "Add to .gitignore" }.onClick()
            assertEquals(listOf("new-dir"), added)
            assertEquals(listOf("new-dir/"), ignored)

            val ignoredDirMenu =
                buildProjectTreeMenu(
                    file = dir,
                    relativePath = "new-dir",
                    isRoot = false,
                    isIgnored = true,
                    gitStatus = null,
                    hasChangedChild = true,
                    enabled = true,
                    onAction = {},
                    onRename = {},
                    onAddToGit = {},
                    onAddToGitignore = {},
                    onShowGitDiff = {},
                )
            assertEquals(false, ignoredDirMenu.any { it.label == "Add to Git" || it.label == "Add to .gitignore" })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun gitPanelDirectoryContextMenuSupportsAddAndIgnoreForUnversionedDirectories() {
        val unversionedDir =
            GitChangeTreeItem.Directory(
                path = "zz-dir",
                name = "zz-dir",
                depth = 0,
                changes =
                    listOf(
                        GitChange("zz-dir/a.kt", GitChangeType.UNTRACKED, staged = false),
                        GitChange("zz-dir/b.txt", GitChangeType.UNTRACKED, staged = false),
                    ),
            )
        val unversionedMenu =
            buildDirectoryRowMenu(
                directory = unversionedDir,
                canStage = true,
                canRevert = true,
                onToggleStage = {},
                onIgnore = {},
                onRollback = {},
            )
        assertEquals(listOf("Add to Git", "Add to .gitignore", "Delete…"), unversionedMenu.map { it.label })

        val trackedDir =
            GitChangeTreeItem.Directory(
                path = "src",
                name = "src",
                depth = 0,
                changes = listOf(GitChange("src/Main.kt", GitChangeType.MODIFIED, staged = false)),
            )
        val trackedMenu =
            buildDirectoryRowMenu(
                directory = trackedDir,
                canStage = true,
                canRevert = true,
                onToggleStage = {},
                onIgnore = {},
                onRollback = {},
            )
        assertEquals(listOf("Stage", "Revert…"), trackedMenu.map { it.label })
        assertEquals(GitChangesViewMode.DIRECTORY_TREE, GitChangesViewMode.DIRECTORY_TREE)
    }
}
