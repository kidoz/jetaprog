package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.DiskChange
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import java.awt.datatransfer.DataFlavor
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class DiskChangeUiTest {
    private val source = "import demo.A\nimport demo.B\nimport demo.C"
    private val suffix = "\n\nfun main() {}"
    private val local = "import demo.tools.*"
    private val disk = "import demo.New"
    private val uri = DocumentUri.file("/project/Editor.kt")
    private val draft = ReplacementPreview(source.length, 0, local, 7, 7)
    private val tab = EditorTab(uri, "Editor.kt", replacementPreview = draft)
    private val editor =
        mutableStateOf(
            EditorState(
                tabs = listOf(tab),
                activeDocumentUri = uri,
                activeTabIndex = 0,
                content = source + suffix,
                languageId = LanguageId.KOTLIN,
            ),
        )
    private val copied = mutableListOf<String>()
    private val requests = mutableListOf<EditorIntent.ReloadComparedFile>()
    private val board =
        object : Clipboard {
            @Deprecated("Use awtClipboard")
            override val nativeClipboard: Any = java.awt.datatransfer.Clipboard("compare")

            override suspend fun getClipEntry(): ClipEntry? = null

            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                copied += checkNotNull(clipEntry?.asAwtTransferable).getTransferData(DataFlavor.stringFlavor) as String
            }
        }

    private fun ComposeUiTest.change(text: String) {
        runOnIdle { editor.value = editor.value.copy(tabs = listOf(tab.copy(diskChange = DiskChange(text)))) }
    }

    private fun ComposeUiTest.open(dark: Boolean) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalClipboard provides board) {
                    CodeEditor(
                        state = editor.value,
                        onContentChange = { error("Unexpected edit") },
                        onIntent = { if (it is EditorIntent.ReloadComparedFile) requests += it },
                    )
                }
            }
        }
        onNodeWithText("Compare").assertDoesNotExist()
        change(disk + suffix)
        onNodeWithText("Compare").assertIsDisplayed()
        assertEquals(local + suffix, displayedEditorText().text)
        if (dark) onRoot().saveUiArtifacts("disk-change-bar")
        onNodeWithText("Compare").performClick()
        onNodeWithText("Keep editing").assertIsFocused()
        onNodeWithText(local, useUnmergedTree = true).assertIsDisplayed()
        onNodeWithText(disk, useUnmergedTree = true).assertIsDisplayed()
        val mode = if (dark) "dark" else "light"
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts("disk-change-$mode")
    }

    @Test
    fun copyAndKeepReturnToTheDraftCaret() =
        runComposeUiTest {
            open(dark = true)
            onNodeWithText("Copy local text").performClick()
            onNodeWithText("Copied").assertIsDisplayed()
            assertEquals(listOf(local + suffix), copied)
            onNodeWithText("Keep editing").performClick()
            val field = onNode(hasSetTextAction()).assertIsFocused()
            assertEquals(TextRange(7), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            field.performKeyInput { pressKey(Key.Escape) }
            assertEquals(source + suffix, displayedEditorText().text)
            assertEquals(
                TextRange(source.length, 0),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
            assertEquals(emptyList(), requests)
        }

    @Test
    fun reloadRequiresSeparateConfirmation() =
        runComposeUiTest {
            open(dark = false)
            onNodeWithText("Reload…").performClick()
            onNodeWithText("Cancel").assertIsFocused()
            onNode(isRoot() and hasAnyDescendant(hasText("Reload from disk?")), useUnmergedTree = true)
                .saveUiArtifacts("disk-change-confirm")
            onNodeWithText("Cancel").performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Keep editing").assertIsFocused()
            assertEquals(emptyList(), requests)
            onNodeWithText("Reload…").performClick()
            onNodeWithText("Reload from disk").performClick()
            runOnIdle {
                val revision = checkNotNull(editor.value.activeTab?.diskChange)
                assertEquals(EditorIntent.ReloadComparedFile(uri, 1, draft, revision), requests.single())
                editor.value =
                    editor.value.copy(
                        tabs = listOf(EditorTab(uri, tab.name)),
                        content = revision.content,
                        documentVersion = 2,
                    )
            }
            onNodeWithText("Compare").assertDoesNotExist()
            onNodeWithText("Replace (Enter)").assertDoesNotExist()
            assertEquals(disk + suffix, displayedEditorText().text)
        }

    @Test
    fun confirmedReloadClearsDraftEvenWhenDiskMatchesTheUnderlyingEditorText() =
        runComposeUiTest {
            open(dark = false)
            change(source + suffix)
            onNodeWithText("Reload…").performClick()
            onNodeWithText("Reload from disk").performClick()
            runOnIdle {
                assertEquals(source + suffix, requests.single().change.content)
                editor.value = editor.value.copy(tabs = listOf(EditorTab(uri, tab.name)), documentVersion = 2)
            }
            onNodeWithText("Replace (Enter)").assertDoesNotExist()
            assertEquals(source + suffix, displayedEditorText().text)
        }

    @Test
    fun secondChangeInvalidatesDiscardAndUpdatesComparison() =
        runComposeUiTest {
            open(dark = true)
            onNodeWithText("Reload…").performClick()
            onNodeWithText("Cancel").assertIsFocused()
            change("new revision")
            onNodeWithText("Reload from disk").assertDoesNotExist()
            onNodeWithText("new revision", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Keep editing").assertIsFocused()
            assertEquals(emptyList(), requests)
        }

    @Test
    fun copyExcludesAllWhitespaceMarkers() =
        runComposeUiTest {
            val raw = "\tval item = 1  \r\n\rnext()\n"
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CompositionLocalProvider(LocalClipboard provides board) {
                        DiskComparison("Retry.kt", raw, "next()", true, {}, {})
                    }
                }
            }
            onNodeWithText("Show whitespace").performClick()
            onNodeWithText("→val·item·=·1··").assertIsDisplayed()
            onNodeWithText("Copy local text").performClick()
            onNodeWithText("Copied").assertIsDisplayed()
            assertEquals(listOf(raw), copied)
        }
}
