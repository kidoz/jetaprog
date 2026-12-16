package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.settings.model.EditorSettings
import java.awt.datatransfer.StringSelection
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FoldedReplacementUiTest {
    private val imports = "import demo.A\nimport demo.B\nimport demo.C"
    private val suffix = "\n\nfun main() {}"
    private var paste = "import demo.tools.*"
    private val editor =
        mutableStateOf(
            EditorState(
                content = imports + suffix,
                languageId = LanguageId.KOTLIN,
                cursor = Cursor(TextPosition(2, "import demo.C".length)),
            ),
        )
    private val changes = mutableListOf<String>()
    private lateinit var input: PlatformTextInputMethodRequest

    private var clipboardGate: CompletableDeferred<Unit>? = null
    private val clipboard =
        object : Clipboard {
            @Deprecated("Use awtClipboard")
            override val nativeClipboard: Any = java.awt.datatransfer.Clipboard("folds")

            override suspend fun getClipEntry(): ClipEntry {
                clipboardGate?.await()
                return ClipEntry(StringSelection(paste))
            }

            override suspend fun setClipEntry(clipEntry: ClipEntry?): Unit = error("Unexpected clipboard write")
        }

    private fun ComposeUiTest.open(
        dark: Boolean = true,
        autoClose: Boolean = true,
    ) {
        setContent {
            InterceptPlatformTextInput(
                interceptor = { request, _ ->
                    input = request
                    awaitCancellation()
                },
            ) {
                JetaProgTheme(darkTheme = dark) {
                    CompositionLocalProvider(LocalClipboard provides clipboard) {
                        CodeEditor(
                            editor.value,
                            modifier = if (dark) Modifier else Modifier.fillMaxWidth(0.35f),
                            onContentChange = { error("Replacement must have a separate undo step") },
                            onClipboardChange = changes::add,
                            settings = EditorSettings.DEFAULT.copy(autoCloseBrackets = autoClose),
                        )
                    }
                }
            }
        }
        onNode(hasSetTextAction()).requestFocus()
    }

    private fun ComposeUiTest.selectFold(then: () -> Unit = {}) {
        val root = checkNotNull(onNode(hasSetTextAction()).fetchSemanticsNode().root)
        runOnIdle {
            root.sendKeyEvent(
                KeyEvent(
                    Key.DirectionLeft,
                    KeyEventType.KeyDown,
                    isShiftPressed = true,
                    isAltPressed = DefaultKeymap.isMac,
                    isCtrlPressed = !DefaultKeymap.isMac,
                ),
            )
            then()
        }
    }

    @Test
    fun escapeRestoresExpandedSourceAndBackwardsSelection() =
        runComposeUiTest {
            open()
            selectFold()
            val field = onNode(hasSetTextAction())
            field.performTextInput("x")
            field.performTextInput("y")
            assertEquals("xy$suffix", displayedEditorText().text)
            field.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Replace (Enter)").assertDoesNotExist()
            assertEquals(imports + suffix, displayedEditorText().text)
            val range = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            assertEquals(TextRange(imports.length, 0), range)
            assertEquals(emptyList(), changes)
        }

    @Test
    fun pasteWaitsForConfirmationInDarkTheme() = checkPaste(true)

    @Test
    fun pasteWaitsForConfirmationInLightTheme() = checkPaste(false)

    private fun checkPaste(dark: Boolean) =
        runComposeUiTest {
            open(dark)
            selectFold()
            onNode(hasSetTextAction()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
            waitUntilExactlyOneExists(hasText("Replace (Enter)"), timeoutMillis = 3000)
            onNodeWithText("Replace (Enter)").assertIsDisplayed()
            assertEquals(emptyList(), changes)
            assertEquals(paste + suffix, displayedEditorText().text)
            onRoot().saveUiArtifacts("folded-replacement-" + if (dark) "dark" else "light")
            onNodeWithText("Replace (Enter)").performClick()
            onNodeWithText("Replace (Enter)").assertDoesNotExist()
            assertEquals(listOf(paste + suffix), changes)
        }

    @Test
    fun rapidCompositionCommitsOnlyTheLastCandidateOnConfirmation() =
        runComposeUiTest {
            open()
            selectFold { input.editText { setComposingText("き", 1) } }
            onNodeWithText("Replace (Enter)").assertIsNotEnabled()
            runOnIdle { input.editText { setComposingText("きょう", 1) } }
            assertEquals("きょう$suffix", displayedEditorText().text)
            runOnIdle { input.editText { commitText("京都", 1) } }
            assertEquals("京都$suffix", displayedEditorText().text)
            assertEquals(emptyList(), changes)
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(listOf("京都$suffix"), changes) }
        }

    @Test
    fun enterInTheSameBatchAsInputDoesNotAcceptAnUnseenPreview() =
        runComposeUiTest {
            open()
            val root = checkNotNull(onNode(hasSetTextAction()).fetchSemanticsNode().root)
            selectFold {
                input.editText { commitText("abc", 1) }
                root.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            }
            onNodeWithText("Replace (Enter)").assertIsDisplayed()
            assertEquals("abc$suffix", displayedEditorText().text)
            assertEquals(emptyList(), changes)
        }

    @Test
    fun queuedEnterCannotConfirmAnUnseenPaste() =
        runComposeUiTest {
            open()
            val gate = CompletableDeferred<Unit>()
            clipboardGate = gate
            val root = checkNotNull(onNode(hasSetTextAction()).fetchSemanticsNode().root)
            selectFold {
                root.sendKeyEvent(KeyEvent(Key.V, KeyEventType.KeyDown, isCtrlPressed = true))
                root.sendKeyEvent(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            }
            runOnIdle { gate.complete(Unit) }
            waitUntilExactlyOneExists(hasText("Replace (Enter)"), timeoutMillis = 3000)
            assertEquals(paste + suffix, displayedEditorText().text)
            onNodeWithText("Cancel (Esc)").performClick()
            assertEquals(imports + suffix, displayedEditorText().text)
            assertEquals(emptyList(), changes)
        }

    @Test
    fun enterRevealsBeforeReplacingTheBackwardSelection() = checkEnter(Key.Enter)

    @Test
    fun keypadEnterUsesTheSameRevealBoundary() = checkEnter(Key.NumPadEnter)

    private fun checkEnter(key: Key) =
        runComposeUiTest {
            open()
            val field = onNode(hasSetTextAction())
            val root = checkNotNull(field.fetchSemanticsNode().root)
            selectFold {
                root.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                root.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            }
            assertEquals(imports + suffix, displayedEditorText().text)
            assertEquals(
                TextRange(imports.length, 0),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
            assertEquals(emptyList(), changes)
            field.performKeyInput { pressKey(key) }
            assertEquals("\n$suffix", displayedEditorText().text)
            assertEquals(listOf("\n$suffix"), changes)
        }

    @Test
    fun pairAndSkipStayInTheDraftUntilConfirmed() =
        runComposeUiTest {
            open()
            selectFold()
            val field = onNode(hasSetTextAction())
            field.performTextInput("(")
            assertEquals("()$suffix", displayedEditorText().text)
            assertEquals(TextRange(1), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            field.performTextInput("x")
            field.performTextInput(")")
            assertEquals("(x)$suffix", displayedEditorText().text)
            assertEquals(TextRange(3), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            assertEquals(emptyList(), changes)
            field.performKeyInput { pressKey(Key.Enter) }
            assertEquals(listOf("(x)$suffix"), changes)
        }

    @Test
    fun cancellingPairedQuotesRestoresTheDirectedSelection() =
        runComposeUiTest {
            open()
            selectFold()
            val field = onNode(hasSetTextAction())
            field.performTextInput("\"")
            assertEquals("\"\"$suffix", displayedEditorText().text)
            field.performKeyInput { pressKey(Key.Escape) }
            assertEquals(imports + suffix, displayedEditorText().text)
            assertEquals(
                TextRange(imports.length, 0),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
            assertEquals(emptyList(), changes)
        }

    @Test
    fun disablingPairingAlsoAppliesToThePreview() =
        runComposeUiTest {
            open(autoClose = false)
            selectFold()
            onNode(hasSetTextAction()).performTextInput("[")
            assertEquals("[$suffix", displayedEditorText().text)
            assertEquals(emptyList(), changes)
        }

    @Test
    fun aPastedOpenerRemainsLiteral() =
        runComposeUiTest {
            paste = "{"
            open()
            selectFold()
            onNode(hasSetTextAction()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
            waitUntilExactlyOneExists(hasText("Replace (Enter)"), timeoutMillis = 3000)
            assertEquals("{$suffix", displayedEditorText().text)
            assertEquals(emptyList(), changes)
        }

    @Test
    fun composingAnOpenerDoesNotPairIt() =
        runComposeUiTest {
            open()
            selectFold()
            runOnIdle { input.editText { setComposingText("(", 1) } }
            onNodeWithText("Replace (Enter)").assertIsNotEnabled()
            assertEquals("($suffix", displayedEditorText().text)
            assertEquals(emptyList(), changes)
        }

    @Test
    fun externalEditInvalidatesThePreview() =
        runComposeUiTest {
            open()
            selectFold()
            onNode(hasSetTextAction()).performTextInput("x")
            onNodeWithText("Replace (Enter)").assertIsDisplayed()
            runOnIdle { editor.value = editor.value.copy(content = "new source", documentVersion = 2) }
            onNodeWithText("Replace (Enter)").assertDoesNotExist()
            assertEquals("new source", displayedEditorText().text)
            assertEquals(emptyList(), changes)
        }
}
