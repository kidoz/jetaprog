package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalAppearance
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.app.viewmodel.VcsReviewModel
import su.kidoz.jetaprog.app.viewmodel.VcsState
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import su.kidoz.jetaprog.vcs.VcsChange
import su.kidoz.jetaprog.vcs.VcsChangeType
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DiffEditorUiTest {
    private val root = Files.createTempDirectory("diff-edit").toFile()
    private val file = root.resolve("demo.kt").apply { writeText("prefix\r\nnew\r\nhidden\r\nextra\r\nend") }
    private val change = VcsChange(file.name, VcsChangeType.MODIFIED, staged = false)
    private val state =
        MutableStateFlow(
            VcsState(
                selected = change,
                isDiffLoaded = true,
                diff = "@@ -2 +2 @@\n-old\n+new\n@@ -3,0 +4 @@\n+extra\n",
            ),
        )
    private val model =
        mockk<VcsReviewModel>(relaxed = true).apply {
            every { state } returns
                this@DiffEditorUiTest.state
        }
    private val files = JvmFileSystem()
    private val preferences = AllSettings(editor = EditorSettings(autoSave = false))
    private val settings =
        mockk<SettingsService>().apply {
            every { getCurrentSettings() } returns preferences
            every { settings } returns MutableStateFlow(preferences)
        }
    private val editor = EditorViewModel(files, settings)
    private val appearance = mutableStateOf(AppearanceSettings.DEFAULT)

    @AfterTest
    fun cleanup() {
        editor.dispose()
        root.deleteRecursively()
    }

    private fun ComposeUiTest.show(
        dark: Boolean = true,
        review: VcsReviewModel = model,
    ) {
        setContent {
            val current =
                review.state
                    .collectAsState()
                    .value.selected
            val editing = rememberDiffEditor(root.path, review, current, files, editor, rememberCoroutineScope())
            JetaProgTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalAppearance provides appearance.value) {
                    VcsMainArea(review, Modifier.size(920.dp, 380.dp), diffEditor = editing)
                }
            }
        }
    }

    private fun ComposeUiTest.action(name: String) = onNodeWithContentDescription(name)

    private fun ComposeUiTest.awaitAction(name: String) {
        waitUntil(timeoutMillis = 5000) { onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun cppDiffAndWorkingTreeEditsFollowLigatureChanges() =
        runComposeUiTest {
            val before = "if (p == nullptr) return;"
            val after = "if (p->id != 0) return;"
            val cpp = root.resolve("demo.cpp").apply { writeText("$after\n") }
            state.value =
                state.value.copy(selected = change.copy(path = cpp.name), diff = "@@ -1 +1 @@\n-$before\n+$after\n")
            show()

            fun SemanticsNodeInteraction.features(): String? {
                val layouts = mutableListOf<TextLayoutResult>()
                performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
                return layouts
                    .single()
                    .layoutInput.style.fontFeatureSettings
            }

            assertEquals("liga 0, calt 0", onNodeWithText(before).features())
            assertEquals("liga 0, calt 0", onNodeWithText(after).features())
            runOnIdle { appearance.value = appearance.value.copy(fontLigatures = true) }
            assertEquals("liga 1, calt 1", onNodeWithText(after).features())
            action("Switch to unified diff").performClick()
            assertEquals("liga 1, calt 1", onNodeWithText(before).features())
            onNodeWithText(after).performClick()
            awaitAction("Working tree line 1")
            val field = action("Working tree line 1")
            assertEquals("liga 1, calt 1", field.features())
            runOnIdle { appearance.value = appearance.value.copy(fontLigatures = false) }
            assertEquals("liga 0, calt 0", field.features())
            assertEquals("liga 0, calt 0", onNodeWithText(before).features())
        }

    @Test
    fun clickingAfterPanningANewFileUsesTheVisibleColumn() =
        runComposeUiTest {
            val long = "abcdefghij".repeat(24)
            file.writeText("$long\nshort\n")
            state.value =
                state.value.copy(
                    selected = change.copy(type = VcsChangeType.UNTRACKED),
                    diff = "@@ -0,0 +1,2 @@\n+$long\n+short\n",
                )
            show()
            onNodeWithText("short").performMouseInput {
                updatePointerTo(center)
                scroll(500f, ScrollWheel.Horizontal)
            }
            waitForIdle()
            onNodeWithText(long).performMouseInput { click(Offset(width - 1f, center.y)) }
            awaitAction("Working tree line 1")
            val selection =
                action(
                    "Working tree line 1",
                ).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            assertEquals(long.length, selection.start)
        }

    @Test
    fun editingPartiallyStagedFileRefreshesOnlyWorkingTree() =
        runComposeUiTest {
            val executor = JvmProcessExecutor()

            fun git(vararg args: String): String =
                runBlocking {
                    val result = executor.execute(listOf("git", *args), workingDirectory = root.path).getOrThrow()
                    check(result.isSuccess) { result.stderr }
                    result.stdout
                }

            git("init")
            file.writeText("staged\n")
            git("add", "--", file.name)
            file.writeText("working\n")
            val gitModel = GitViewModel(executor, root.path)
            try {
                show(review = gitModel)
                runOnIdle { gitModel.select(change) }
                awaitAction("Edit working tree")
                onNodeWithText("working").performMouseInput { click() }
                awaitAction("Working tree line 1")
                action("Working tree line 1").performTextInput(" copy")
                action("Save diff edits").performClick()
                waitUntil(timeoutMillis = 5000) { "+working copy" in gitModel.state.value.diff }
                assertEquals("working copy\n", file.readText())
                assertEquals("staged", git("show", ":${file.name}").trimEnd())
            } finally {
                gitModel.dispose()
            }
        }

    @Test
    fun savesAcrossHunksAndLayoutsAndReloadsTheOpenTab() =
        runComposeUiTest {
            runBlocking { editor.perform(EditorIntent.OpenFile(file.path)) }
            show()
            onNodeWithText("new").performClick()
            awaitAction("Working tree line 2")
            action("Working tree line 2").performTextReplacement("first\nsecond")
            onNodeWithText("old").assertIsDisplayed()
            onNode(isRoot() and hasAnyDescendant(hasText(file.name))).saveUiArtifacts("diff-edit-dark")
            action("Switch to unified diff").performClick()
            action("Delete line 4").performClick()
            action("Save diff edits").performClick()
            awaitAction("Edit working tree")
            val expected = "prefix\r\nfirst\r\nsecond\r\nhidden\r\nend"
            assertEquals(expected, file.readText())
            assertEquals(expected, editor.openDocumentContent(file.path))
            verify { model.refresh() }
        }

    @Test
    fun cancelDoesNotWriteAndStagedAndBinaryFilesStayReadOnly() =
        runComposeUiTest {
            show(dark = false)
            val before = file.readText()
            action("Switch to unified diff").performClick()
            action("Edit working tree").performClick()
            awaitAction("Working tree line 2")
            action("Working tree line 2").performTextReplacement("draft")
            onNode(isRoot() and hasAnyDescendant(hasText(file.name))).saveUiArtifacts("diff-edit-light")
            runOnIdle { state.value = state.value.copy(selected = change.copy(staged = true)) }
            action("Edit working tree").assertDoesNotExist()
            action("Save diff edits").assertDoesNotExist()
            runOnIdle { state.value = state.value.copy(selected = change) }
            onNodeWithText("draft").assertIsDisplayed()
            action("Cancel diff edits").performClick()
            onNodeWithText("new").assertIsDisplayed()
            assertEquals(before, file.readText())
            runOnIdle { state.value = state.value.copy(diff = "Binary files a/demo.kt and b/demo.kt differ") }
            action("Edit working tree").assertDoesNotExist()
            runOnIdle { state.value = state.value.copy(selected = change.copy(type = VcsChangeType.DELETED)) }
            action("Edit working tree").assertDoesNotExist()
        }

    @Test
    fun externalWriteLeavesDraftIntact() =
        runComposeUiTest {
            show()
            action("Edit working tree").performClick()
            awaitAction("Working tree line 2")
            action("Working tree line 2").performTextReplacement("mine")
            file.writeText("external")
            action("Save diff edits").performClick()
            waitUntilExactlyOneExists(hasText("File changed on disk", substring = true), timeoutMillis = 5000)
            onNodeWithText("File changed on disk", substring = true).assertIsDisplayed()
            onNodeWithText("mine").assertIsDisplayed()
            assertEquals("external", file.readText())
        }

    @Test
    fun dirtyEditorAfterStartingAnEditBlocksSave() =
        runComposeUiTest {
            show()
            action("Edit working tree").performClick()
            awaitAction("Working tree line 2")
            action("Working tree line 2").performTextReplacement("draft")
            val before = file.readText()
            runBlocking {
                editor.perform(EditorIntent.OpenFile(file.path))
                editor.perform(EditorIntent.UpdateContent("unsaved"))
            }
            action("Save diff edits").performClick()
            onNodeWithText("Save or resolve changes in the editor first.").assertIsDisplayed()
            assertEquals("unsaved", editor.openDocumentContent(file.path))
            assertEquals(before, file.readText())
            onNodeWithText("draft").assertIsDisplayed()
        }

    @Test
    fun editsEmptyUntrackedFile() =
        runComposeUiTest {
            file.writeText("")
            state.value =
                state.value.copy(selected = change.copy(type = VcsChangeType.UNTRACKED), diff = "new file mode 100644")
            show()
            action("Edit working tree").performClick()
            awaitAction("Working tree line 1")
            action("Working tree line 1").performTextReplacement("content")
            action("Save diff edits").performClick()
            awaitAction("Edit working tree")
            assertEquals("content", file.readText())
        }
}
