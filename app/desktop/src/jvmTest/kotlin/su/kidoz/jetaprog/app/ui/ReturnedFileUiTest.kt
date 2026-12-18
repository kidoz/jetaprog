package su.kidoz.jetaprog.app.ui

import androidx.compose.runtime.rememberCoroutineScope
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
import su.kidoz.jetaprog.app.PendingProjectTransition
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.DiskChange
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.RecoverySource
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ReturnedFileUiTest {
    private val disk = "package atlas\n\nval retries = 5\nval delay = 300"
    private val local = "package atlas\n\nval retries = 3\nval delay = 100"
    private val changed =
        EditorTab(
            DocumentUri.file("/atlas/src/Retry.kt"),
            "Retry.kt",
            isDirty = true,
            diskChange = DiskChange(disk),
        )

    @Test
    fun mixedRecoveryRequiresIndividualReview() =
        runComposeUiTest {
            val missing =
                EditorTab(DocumentUri.file("/atlas/test/Retry.kt"), "Retry.kt", isMissing = true, isDirty = true)
            val picked = mutableListOf<EditorTab>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    MissingFileTransitionDialog(
                        "Close all tabs?",
                        null,
                        listOf(changed, missing).map { RecoverySource(it, 2) },
                        { picked += it.tab },
                        {},
                        {},
                        { error("Unexpected discard") },
                    )
                }
            }
            onNodeWithText("Cancel").assertIsFocused()
            onNodeWithText("Discard all…").assertDoesNotExist()
            onNodeWithText("Save All").assertDoesNotExist()
            onNode(isRoot() and hasAnyDescendant(hasText("Close all tabs?")), useUnmergedTree = true)
                .saveUiArtifacts("returned-list")
            onNodeWithText("Compare").performClick()
            onNodeWithText("Save As…").performClick()
            runOnIdle { assertEquals(listOf(changed, missing), picked) }
        }

    @Test
    fun compareAndConfirmWithoutDiscardingOnCancel() =
        runComposeUiTest {
            var reloads = 0
            setContent {
                JetaProgTheme(darkTheme = false) {
                    RecoveryComparison(RecoverySource(changed, 2), local, {}, {}, { reloads++ })
                }
            }
            onNodeWithText("Back").assertIsFocused()
            onNodeWithText("Compare · /atlas/src/Retry.kt").assertIsDisplayed()
            onNodeWithText("First difference at line 3").assertIsDisplayed()
            onNode(isRoot() and hasAnyDescendant(hasText("Copy local text")), useUnmergedTree = true)
                .saveUiArtifacts("returned-compare")
            onNodeWithText("Reload…").performClick()
            onNodeWithText("Cancel").assertIsFocused()
            onNode(isRoot() and hasAnyDescendant(hasText("Reload from disk?")), useUnmergedTree = true)
                .saveUiArtifacts("returned-reload")
            onNodeWithText("Cancel").performClick()
            onNodeWithText("Back").assertIsFocused()
            runOnIdle { assertEquals(0, reloads) }
        }

    @Test
    fun draftComparisonOffersSeparateSave() =
        runComposeUiTest {
            val offset = local.indexOf('3')
            val draft = ReplacementPreview(offset, offset + 1, "3", offset + 1, offset + 1)
            val source = RecoverySource(changed.copy(replacementPreview = draft), 2)
            var copied = false
            setContent {
                JetaProgTheme(darkTheme = true) {
                    RecoveryComparison(source, local, {}, { copied = true }, {})
                }
            }
            onNodeWithText("Editor with draft").assertIsDisplayed()
            onNode(isRoot() and hasAnyDescendant(hasText("Save draft as…")), useUnmergedTree = true)
                .saveUiArtifacts("returned-draft")
            onNodeWithText("Save draft as…").performClick()
            runOnIdle { assertTrue(copied) }
        }

    @Test
    fun fileReturnsDuringPickerThenSecondEditRevokesReload() {
        val root = Files.createTempDirectory("returned-tabs").toRealPath().toFile()
        val settings = mockk<SettingsService>()
        val manual = AllSettings(editor = EditorSettings(autoSave = false))
        every { settings.getCurrentSettings() } returns manual
        every { settings.settings } returns MutableStateFlow(manual)
        val fs = JvmFileSystem()
        val editor = EditorViewModel(fs, settings, workspacePath = root.path)
        try {
            val file = root.resolve("Retry.kt").apply { writeText("original") }
            runBlocking {
                editor.perform(EditorIntent.OpenFile(file.path))
                editor.perform(EditorIntent.UpdateContent(local))
                check(file.delete())
                editor.perform(EditorIntent.CloseTab(0))
            }
            runComposeUiTest {
                setContent { JetaProgTheme { TabRecoveryHost(fs, editor) } }
                onNodeWithText("Save As…").performClick()
                waitUntilExactlyOneExists(hasText("Save"), timeoutMillis = 5_000)
                file.writeText(disk)
                onNodeWithText("Save").performClick()
                waitUntilExactlyOneExists(hasText("Compare"), timeoutMillis = 5_000)
                assertFalse(root.resolve("Retry-recovered.kt").exists())
                onNodeWithText("Discard…").assertDoesNotExist()
                onNodeWithText("Compare").performClick()
                onNodeWithText("Reload…").performClick()
                onNodeWithText("Cancel").assertIsFocused()
                file.writeText("new version")
                editor.dispatch(EditorIntent.RecheckPath(file.path))
                waitUntilExactlyOneExists(hasText("Compare"), timeoutMillis = 5_000)
                assertEquals(local, editor.state.value.content)
                onNodeWithText("Reload from disk").assertDoesNotExist()
                onNodeWithText("Compare").performClick()
                onNodeWithText("Reload…").performClick()
                onNodeWithText("Reload from disk").performClick()
                waitUntilExactlyOneExists(hasText("Close tab"), timeoutMillis = 5_000)
                assertEquals("new version", editor.state.value.content)
                onNodeWithText("Cancel").performClick()
                assertEquals(1, editor.state.value.tabs.size)
                assertEquals("new version", file.readText())
            }
        } finally {
            editor.dispose()
            root.deleteRecursively()
        }
    }

    @Test
    fun quitKeepsDraftAndDiskUntilSeparateCopySucceeds() {
        val root = Files.createTempDirectory("returned-quit").toRealPath().toFile()
        val windows = ProjectWindows()
        val window = windows.open.single()
        val app = window.app
        try {
            val file = root.resolve("Entry.kt").apply { writeText("old value") }
            val saved = root.resolve("Entry-recovered.kt")
            runBlocking {
                window.initialize()
                window.requestOpen(root.path)
                val editor = assertNotNull(app.session.value).editorViewModel
                editor.perform(EditorIntent.OpenFile(file.path))
                val draft = ReplacementPreview(0, 3, "new", 3, 3)
                editor.perform(EditorIntent.SetReplacementPreview(DocumentUri.file(file.path), 1, draft))
                check(file.delete())
                editor.perform(EditorIntent.RecheckPath(file.path))
                windows.requestQuit()
                file.writeText("disk edit")
                editor.perform(EditorIntent.RecheckPath(file.path))
            }
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        PendingProjectDialog(window, PendingProjectTransition.Exit, true, rememberCoroutineScope())
                    }
                }
                onNodeWithText("Compare").performClick()
                onNodeWithText("Save draft as…").performClick()
                waitUntilExactlyOneExists(hasText("Save draft"), timeoutMillis = 5_000)
                onNodeWithText("Save draft").performClick()
                waitUntilExactlyOneExists(hasText("Exit JetaProg"), timeoutMillis = 5_000)
                assertEquals("new value", saved.readText())
                assertEquals("disk edit", file.readText())
                assertTrue(window.quitting)
                assertEquals(PendingProjectTransition.Exit, app.pendingProjectTransition.value)
                onNodeWithText("Cancel").performClick()
                assertFalse(window.quitting)
                assertNotNull(app.session.value)
            }
        } finally {
            runBlocking { app.shutdown() }
            root.deleteRecursively()
        }
    }
}
