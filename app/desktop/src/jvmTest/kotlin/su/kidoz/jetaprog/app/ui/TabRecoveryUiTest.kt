package su.kidoz.jetaprog.app.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.RecoverySource
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class TabRecoveryUiTest {
    private val source =
        EditorTab(DocumentUri.file("/atlas/src/Entry.kt"), "Entry.kt", isDirty = true, isMissing = true)
    private val draft = ReplacementPreview(0, 3, "private", 7, 7)
    private val test = EditorTab(DocumentUri.file("/atlas/test/Entry.kt"), "Entry.kt", isDirty = true)

    @Test
    fun singleTabDiscardRequiresAnExplicitSecondDecision() =
        runComposeUiTest {
            var discarded: List<RecoverySource>? = null
            val files = listOf(RecoverySource(source, 2))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    MissingFileTransitionDialog(
                        "Close tab?",
                        null,
                        files,
                        {},
                        {},
                        { error("Unexpected cancel") },
                        { discarded = it },
                        single = true,
                    )
                }
            }
            onNodeWithText("Cancel").assertIsFocused()
            onNode(isRoot() and hasAnyDescendant(hasText("Close tab?")), useUnmergedTree = true)
                .saveUiArtifacts("tabs-single")
            onNodeWithText("Discard…").performClick()
            onNodeWithText("Cancel").assertIsFocused()
            onNode(isRoot() and hasAnyDescendant(hasText("Discard unsaved changes?")), useUnmergedTree = true)
                .saveUiArtifacts("tabs-discard")
            onNodeWithText("Cancel").performClick()
            runOnIdle { assertNull(discarded) }
            onNodeWithText("Discard…").performClick()
            onNodeWithText("Discard").performClick()
            runOnIdle { assertEquals(files, discarded) }
        }

    @Test
    fun closeOthersSeparatesKeptPathFromDiscardTargets() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = false) {
                    MissingFileTransitionDialog(
                        "Close other tabs?",
                        null,
                        listOf(source, test).map { RecoverySource(it, 1) },
                        {},
                        {},
                        {},
                        {},
                        kept = "Keep open · /atlas/tools/Entry.kt",
                    )
                }
            }
            onNodeWithText("Keep open · /atlas/tools/Entry.kt").assertIsDisplayed()
            onNode(isRoot() and hasAnyDescendant(hasText("Close other tabs?")), useUnmergedTree = true)
                .saveUiArtifacts("tabs-others")
            onNodeWithText("Discard listed…").performClick()
            onNodeWithText("tools/Entry.kt", substring = true).assertDoesNotExist()
            onNodeWithText("src/Entry.kt", substring = true).assertIsDisplayed()
            onNodeWithText("test/Entry.kt", substring = true).assertIsDisplayed()
        }

    @Test
    fun closeAllDraftHidesDiscardAndKeepsFileChoicesSeparate() =
        runComposeUiTest {
            val proposed = test.copy(isMissing = true, replacementPreview = draft)
            var picked: RecoverySource? = null
            setContent {
                JetaProgTheme(darkTheme = true) {
                    MissingFileTransitionDialog(
                        "Close all tabs?",
                        null,
                        listOf(source, proposed).map { RecoverySource(it, 1) },
                        { picked = it },
                        {},
                        {},
                        {},
                    )
                }
            }
            onNodeWithText("Discard all…").assertDoesNotExist()
            onNodeWithText("private", substring = true).assertDoesNotExist()
            onNode(isRoot() and hasAnyDescendant(hasText("Close all tabs?")), useUnmergedTree = true)
                .saveUiArtifacts("tabs-all")
            onNodeWithText("Save draft as…").performClick()
            runOnIdle { assertEquals(proposed, picked?.tab) }
            onNodeWithText("Save As…").performClick()
            runOnIdle { assertEquals(source, picked?.tab) }
        }

    @Test
    fun realPickerPreservesTheKeptTabThroughCancelAndClose() =
        withEditor { root, fs, editor ->
            val lost = root.resolve("Lost.kt").apply { writeText("old value") }
            val saved = root.resolve("Lost-recovered.kt")
            val keep = root.resolve("Keep.kt").apply { writeText("keep") }
            runBlocking {
                editor.perform(EditorIntent.OpenFile(keep.path))
                editor.perform(EditorIntent.UpdateContent("local edit"))
                editor.perform(EditorIntent.OpenFile(lost.path))
                editor.perform(EditorIntent.SetReplacementPreview(DocumentUri.file(lost.path), 1, draft))
                check(lost.delete())
                editor.perform(EditorIntent.RecheckPath(lost.path))
                editor.perform(EditorIntent.CloseOtherTabs(0))
            }
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = false) {
                        TabRecoveryHost(fs, editor)
                    }
                }
                onNodeWithText("Keep open · ${keep.path}").assertIsDisplayed()
                onNodeWithText("Save draft as…").performClick()
                waitUntilExactlyOneExists(hasText("Save draft as a new file"), timeoutMillis = 5_000)
                onNodeWithText("Cancel").performClick()
                assertFalse(saved.exists())
                onNodeWithText("Save draft as…").performClick()
                waitUntilExactlyOneExists(hasText("Save draft"), timeoutMillis = 5_000)
                onNodeWithText("Save draft").performClick()
                waitUntilExactlyOneExists(hasText("Close other tabs"), timeoutMillis = 5_000)
                assertEquals("private value", saved.readText())
                assertEquals(2, editor.state.value.tabs.size)
                onNodeWithText("Cancel").assertIsFocused()
                onNodeWithText("Close other tabs").performClick()
                waitUntil(timeoutMillis = 5_000) { editor.state.value.tabs.size == 1 }
                assertEquals("local edit", editor.state.value.content)
                assertEquals("keep", keep.readText())
                assertFalse(lost.exists())
            }
        }

    @Test
    fun finishSavingRemainingFilesAfterTheRecoveryDialogCloses() =
        withEditor { root, fs, editor ->
            val lost = root.resolve("Lost.kt").apply { writeText("old") }
            val other = root.resolve("Other.kt").apply { writeText("other") }
            runBlocking {
                editor.perform(EditorIntent.OpenFile(other.path))
                editor.perform(EditorIntent.UpdateContent("edited"))
                editor.perform(EditorIntent.OpenFile(lost.path))
                check(lost.delete())
                editor.perform(EditorIntent.CloseAllTabs())
            }
            runComposeUiTest {
                setContent { JetaProgTheme { TabRecoveryHost(fs, editor) } }
                onNodeWithText("Save As…").performClick()
                waitUntilExactlyOneExists(hasText("Save"), timeoutMillis = 5_000)
                onNodeWithText("Save").performClick()
                waitUntilExactlyOneExists(hasText("Save and close"), timeoutMillis = 5_000)
                assertEquals("other", other.readText())
                onNodeWithText("Save and close").performClick()
                waitUntil(timeoutMillis = 5_000) {
                    editor.state.value.tabs
                        .isEmpty()
                }
                assertEquals("edited\n", other.readText())
                assertEquals("old", root.resolve("Lost-recovered.kt").readText())
                assertFalse(lost.exists())
            }
        }

    private fun withEditor(block: (File, JvmFileSystem, EditorViewModel) -> Unit) {
        val root = Files.createTempDirectory("recover-tabs").toRealPath().toFile()
        val settings = mockk<SettingsService>()
        val manual = AllSettings(editor = EditorSettings(autoSave = false))
        every { settings.getCurrentSettings() } returns manual
        every { settings.settings } returns MutableStateFlow(manual)
        val fs = JvmFileSystem()
        val editor = EditorViewModel(fs, settings, workspacePath = root.path)
        try {
            block(root, fs, editor)
        } finally {
            editor.dispose()
            root.deleteRecursively()
        }
    }
}
