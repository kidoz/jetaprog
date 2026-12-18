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
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.PendingProjectTransition
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.RecoverySource
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

@OptIn(ExperimentalTestApi::class)
class MissingFileTransitionUiTest {
    private val source =
        EditorTab(DocumentUri.file("/atlas/src/Entry.kt"), "Entry.kt", isDirty = true, isMissing = true)
    private val other = EditorTab(DocumentUri.file("/atlas/test/Entry.kt"), "Entry.kt", isDirty = true)

    @Test
    fun draftRequiresExplicitRecoveryOrReview() =
        runComposeUiTest {
            val draft = other.copy(isMissing = true, replacementPreview = ReplacementPreview(0, 1, "private", 7, 7))
            val recovered = mutableListOf<EditorTab>()
            var reviewed = false
            setContent {
                JetaProgTheme(darkTheme = true) {
                    MissingFileTransitionDialog(
                        "Exit JetaProg?",
                        null,
                        listOf(source, draft).map { RecoverySource(it, 1) },
                        { recovered += it.tab },
                        { reviewed = true },
                        { error("Unexpected cancel") },
                        { error("Unexpected discard") },
                    )
                }
            }
            onNodeWithText("Cancel").assertIsFocused()
            onNodeWithText("private", substring = true).assertDoesNotExist()
            onNodeWithText("Discard all…").assertDoesNotExist()
            onNodeWithText("Save All").assertDoesNotExist()
            onNode(isRoot() and hasAnyDescendant(hasText("Exit JetaProg?")), useUnmergedTree = true)
                .saveUiArtifacts("missing-quit-draft")
            onNodeWithText("Save draft as…").performClick()
            onNodeWithText("Save As…").performClick()
            onNodeWithText("Review draft").performClick()
            runOnIdle {
                assertSame(draft, recovered.first())
                assertSame(source, recovered.last())
                assertEquals(true, reviewed)
            }
        }

    @Test
    fun discardListsEveryAffectedPathAndDefaultsToCancel() =
        runComposeUiTest {
            var discarded: List<EditorTab>? = null
            setContent {
                JetaProgTheme(darkTheme = false) {
                    MissingFileTransitionDialog(
                        "Open project?",
                        "/work/meridian",
                        listOf(other, source).map { RecoverySource(it, 1) },
                        {},
                        {},
                        { error("Unexpected cancel") },
                        { discarded = it.map { file -> file.tab } },
                    )
                }
            }
            onNodeWithText("Opening /work/meridian").assertIsDisplayed()
            onNode(isRoot() and hasAnyDescendant(hasText("Open project?")), useUnmergedTree = true)
                .saveUiArtifacts("missing-switch")
            onNodeWithText("Discard all…").performClick()
            onNodeWithText("Cancel").assertIsFocused()
            onNodeWithText("/atlas/src/Entry.kt", substring = true).assertIsDisplayed()
            onNodeWithText("/atlas/test/Entry.kt", substring = true).assertIsDisplayed()
            onNode(isRoot() and hasAnyDescendant(hasText("Discard all unsaved changes?")), useUnmergedTree = true)
                .saveUiArtifacts("missing-discard")
            onNodeWithText("Cancel").performClick()
            runOnIdle { assertNull(discarded) }
            onNodeWithText("Discard all…").performClick()
            onNodeWithText("Discard all").performClick()
            runOnIdle { assertEquals(listOf(other, source), discarded) }
        }

    @Test
    fun pickerCancelReturnsToRecoveryAndSaveWaitsForExplicitClose() {
        val root = Files.createTempDirectory("picker-transition").toRealPath().toFile()
        val window = ProjectWindows().open.single()
        val app = window.app
        try {
            val file = root.resolve("Entry.kt").apply { writeText("original") }
            val saved = root.resolve("Entry-recovered.kt")
            runBlocking {
                window.initialize()
                window.requestOpen(root.path)
                val editor = assertNotNull(app.session.value).editorViewModel
                editor.perform(EditorIntent.OpenFile(file.path))
                editor.perform(EditorIntent.UpdateContent("edited"))
                check(file.delete())
                editor.perform(EditorIntent.RecheckPath(file.path))
                app.closeProject()
            }
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        PendingProjectDialog(
                            window,
                            PendingProjectTransition.CloseProject,
                            true,
                            rememberCoroutineScope(),
                        )
                    }
                }
                onNodeWithText("Save As…").performClick()
                waitUntilExactlyOneExists(hasText("Save as a new file"), timeoutMillis = 5_000)
                onNodeWithText("Cancel").performClick()
                onNodeWithText("Save As…").performClick()
                waitUntilExactlyOneExists(hasText("Save"), timeoutMillis = 5_000)
                onNodeWithText("Save").performClick()
                waitUntilExactlyOneExists(hasText("No unsaved changes remain."), timeoutMillis = 5_000)
                assertEquals("edited", saved.readText())
                assertFalse(file.exists())
                assertEquals(PendingProjectTransition.CloseProject, app.pendingProjectTransition.value)
                onNodeWithText("Cancel").assertIsFocused()
                onNode(isRoot() and hasAnyDescendant(hasText("Close project?")), useUnmergedTree = true)
                    .saveUiArtifacts("missing-continue")
                onNodeWithText("Close project").performClick()
                waitUntil(timeoutMillis = 5_000) { app.session.value == null }
            }
        } finally {
            runBlocking { app.shutdown() }
            root.deleteRecursively()
        }
    }
}
