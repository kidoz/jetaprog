package su.kidoz.jetaprog.app.library

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.syntax.BuiltinLexers
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class LibraryPanelUiTest {
    @Test
    fun editPreviewAndInsertInBothThemes() =
        runComposeUiTest {
            BuiltinLexers.registerAll()
            val dark = mutableStateOf(true)
            val note =
                LibraryItem(
                    LibraryKind.NOTE,
                    "note",
                    1,
                    title = "Release checklist",
                    body = "# Release\n\n- Check version\n- Run tests",
                    language = "markdown",
                    pinned = true,
                )
            val snippet =
                LibraryItem(
                    LibraryKind.SNIPPET,
                    "snippet",
                    2,
                    title = "Log request",
                    body = "println(\"Request: \$1\")",
                    language = "kotlin",
                    scope = LibraryScope.GLOBAL,
                )
            val scratch = LibraryItem(LibraryKind.SCRATCH, "scratch", 3, title = "API response", language = "json")
            val state = mutableStateOf(LibraryState(items = listOf(note, snippet, scratch), active = note))
            var inserted: String? = null
            val actions = mutableListOf<LibraryIntent>()
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    LibraryPanel(state.value, { actions += it }, { inserted = it }, { _, _ -> })
                }
            }
            onNodeWithText("Preview").performClick()
            waitUntilExactlyOneExists(hasText("Release"), 5_000)
            onNodeWithText("Release").assertIsDisplayed()
            onRoot().saveUiArtifacts("library-dark")
            onNodeWithText("Edit").performClick()
            onNodeWithText("Log request").performClick()
            assertEquals(LibraryIntent.Pick("snippet"), actions.last())
            state.value = state.value.copy(active = snippet, editorKey = 1)
            dark.value = false
            onNodeWithContentDescription("Item text").performTextInput("test")
            val changed = (actions.last() as LibraryIntent.Edit).change(snippet)
            onNodeWithText("Insert").performClick()
            assertEquals(changed.body, inserted)
            onRoot().saveUiArtifacts("library-light")
        }
}
