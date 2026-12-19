package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The editor's context menu: the text field's own Cut, Copy, Paste and Select All
 * next to the editor actions, on the IDE's shared menu. The right-click places the
 * selection as IntelliJ does, so the text actions always act on what the user aimed at.
 */
@OptIn(ExperimentalTestApi::class)
class CodeEditorContextMenuUiTest {
    /** Lines are 21px tall at the headless test density, below 4px of padding. */
    private fun yForLine(line: Int): Float = 4f + line * 21f + 10f

    private fun ComposeUiTest.menu(): SemanticsNodeInteraction = onNode(isRoot() and hasAnyDescendant(hasText("Copy")))

    /** One menu row: its label, every text it shows and whether it can be chosen. */
    private data class Row(
        val label: String,
        val texts: List<String>,
        val enabled: Boolean,
    )

    /** The menu's rows, top to bottom. */
    private fun ComposeUiTest.rows(): List<Row> =
        onAllNodes(hasClickAction() and hasAnyAncestor(isPopup()))
            .fetchSemanticsNodes()
            .map { node ->
                val texts =
                    node.config
                        .getOrNull(SemanticsProperties.Text)
                        .orEmpty()
                        .map { it.text }
                Row(
                    label = texts.first(),
                    texts = texts,
                    enabled = !node.config.contains(SemanticsProperties.Disabled),
                )
            }

    private fun ComposeUiTest.field() = onNode(hasSetTextAction())

    private fun ComposeUiTest.rightClick(
        x: Float,
        line: Int,
    ) {
        field().performMouseInput { click(Offset(x, yForLine(line)), button = MouseButton.Secondary) }
        waitForIdle()
    }

    /** Closes the menu with Escape and checks it is gone. */
    private fun ComposeUiTest.escapeMenu() {
        menu().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onAllNodesWithText("Copy").assertCountEquals(0)
    }

    private fun ComposeUiTest.selection(): TextRange? =
        field().fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange)

    /** An editor wired the way the shell wires it, with its callbacks recorded. */
    private class Harness {
        val content = mutableStateOf("fun main() {}\nval x = 1\n")
        val intents = mutableListOf<EditorIntent>()
        val declarations = mutableListOf<TextPosition>()
        val usages = mutableListOf<TextPosition>()
        var formats = 0
    }

    @Composable
    private fun Harness.editor() {
        JetaProgTheme(darkTheme = true) {
            CodeEditor(
                state = EditorState(content = content.value, languageId = LanguageId.KOTLIN),
                onContentChange = { content.value = it },
                onIntent = intents::add,
                onGoToDefinition = declarations::add,
                onFindUsages = usages::add,
                goToDeclarationShortcut = "Ctrl+B",
                findUsagesShortcut = "Alt+F7",
                onFormatDocument = { formats++ },
            )
        }
    }

    @Test
    fun hoverDoesNotMislabelMembersOrCommentsAsLocals() {
        val lines = EditorLineIndex("obj.count // count")
        val tokens = EditorSyntaxTokens(TokenList(listOf(Token(TokenType.COMMENT_LINE, 10, 8))))
        val debug = EditorDebugInfo(emptySet(), 1, mapOf("count" to "41"), false, {})
        assertNull(localInspection(lines, tokens, TextPosition(0, 5), debug))
        assertNull(localInspection(lines, tokens, TextPosition(0, 14), debug))
    }

    @Test
    fun pausedCSharpHoverUsesLocalsAndTheMenuForwardsTheSelectedExpression() =
        runComposeUiTest {
            val requests = mutableListOf<String>()
            val watches = mutableListOf<String>()
            val disabled = mutableListOf<String>()
            val focused = mutableListOf<String>()
            val hovered = mutableListOf<TextPosition>()
            val debug =
                EditorDebugInfo(
                    breakpointLines = emptySet(),
                    executionLine = 1,
                    variableValues = mapOf("count" to "41"),
                    showInlineValues = false,
                    onToggleBreakpoint = {},
                    quickEvaluate = requests::add,
                    addWatch = watches::add,
                    addDisabledWatch = disabled::add,
                    focusWatch = focused::add,
                    variableTypes = mapOf("count" to "int"),
                )
            val active = mutableStateOf<EditorDebugInfo?>(debug)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CodeEditor(
                        state = EditorState(content = "var count = 41;", languageId = LanguageId.CSHARP),
                        onContentChange = { error("Unexpected edit") },
                        debug = active.value,
                        onHoverRequest = hovered::add,
                    )
                }
            }
            field().performMouseInput {
                moveTo(Offset(5f, yForLine(0)))
                moveTo(Offset(60f, yForLine(0)))
            }
            waitForIdle()
            assertTrue((hovered.lastOrNull()?.column ?: -1) in 4..8, hovered.toString())
            mainClock.advanceTimeBy(600)
            waitForIdle()
            onAllNodesWithText("int count = 41").assertCountEquals(1)
            assertTrue(requests.isEmpty())
            rightClick(x = 60f, line = 0)
            onNodeWithText("Quick Evaluate…").performClick()
            waitForIdle()
            assertEquals(listOf("count"), requests)
            assertTrue(watches.isEmpty())
            rightClick(x = 60f, line = 0)
            menu().saveUiArtifacts("disabled-watch-dark")
            onNodeWithText("Add as Disabled Watch").performClick()
            assertEquals(listOf("count"), disabled)
            assertEquals(listOf("count"), requests)
            assertTrue(watches.isEmpty())
            rightClick(x = 60f, line = 0)
            onNodeWithText("Add to Watches").performClick()
            assertEquals(listOf("count"), watches)
            active.value = debug.copy(watchedExpressions = watches.toSet())
            waitForIdle()
            rightClick(x = 60f, line = 0)
            onAllNodesWithText("Add to Watches").assertCountEquals(0)
            onAllNodesWithText("Add as Disabled Watch").assertCountEquals(0)
            menu().saveUiArtifacts("focus-existing-dark")
            onNodeWithText("Focus Existing Watch").performClick()
            assertEquals(listOf("count"), focused)
            assertEquals(listOf("count"), watches)
            assertEquals(listOf("count"), disabled)
            assertEquals(listOf("count"), requests)
            active.value = null
            waitForIdle()
            onAllNodesWithText("int count = 41").assertCountEquals(0)
            rightClick(x = 60f, line = 0)
            onAllNodesWithText("Quick Evaluate…").assertCountEquals(0)
            onAllNodesWithText("Focus Existing Watch").assertCountEquals(0)
            onAllNodesWithText("Add to Watches").assertCountEquals(0)
            onAllNodesWithText("Add as Disabled Watch").assertCountEquals(0)
        }

    @Test
    fun addWatchBeforeLaunchUsesTheWholeSelectionWithoutEditingIt() =
        runComposeUiTest {
            val watches = mutableListOf<String>()
            val disabled = mutableListOf<String>()
            val focused = mutableListOf<String>()
            val existing = mutableStateOf(emptySet<String>())
            val content = "  count + 1  "
            setContent {
                JetaProgTheme(darkTheme = false) {
                    CodeEditor(
                        state = EditorState(content = content, languageId = LanguageId.CSHARP),
                        onContentChange = { error("Unexpected edit") },
                        debug =
                            EditorDebugInfo(
                                emptySet(),
                                null,
                                emptyMap(),
                                false,
                                {},
                                addWatch = watches::add,
                                addDisabledWatch = disabled::add,
                                watchedExpressions = existing.value,
                                focusWatch = focused::add,
                            ),
                    )
                }
            }
            rightClick(x = 600f, line = 0)
            onNodeWithText("Add to Watches").assertIsNotEnabled()
            onNodeWithText("Add as Disabled Watch").assertIsNotEnabled()
            onAllNodesWithText("Quick Evaluate…").assertCountEquals(0)
            onNodeWithText("Select All").performClick()
            waitForIdle()
            rightClick(x = 30f, line = 0)
            menu().saveUiArtifacts("disabled-watch-light")
            onNodeWithText("Add as Disabled Watch").performClick()
            assertEquals(listOf(content.trim()), disabled)
            assertTrue(watches.isEmpty())
            rightClick(x = 30f, line = 0)
            onNodeWithText("Add to Watches").performClick()
            assertEquals(listOf(content.trim()), watches)
            existing.value = watches.toSet()
            waitForIdle()
            rightClick(x = 30f, line = 0)
            menu().saveUiArtifacts("focus-existing-light")
            onNodeWithText("Focus Existing Watch").performClick()
            assertEquals(listOf(content.trim()), focused)
            field().assertTextEquals(content)
        }

    @Test
    fun rightClickListsTheTextActionsThenTheEditorActions() =
        runComposeUiTest {
            setContent { Harness().editor() }

            rightClick(x = 60f, line = 0)

            val rows = rows()
            assertEquals(
                listOf(
                    "Cut",
                    "Copy",
                    "Paste",
                    "Select All",
                    "Go to Declaration",
                    "Find Usages",
                    "Format Document",
                    "Toggle Line Comment",
                    "Duplicate Line",
                    "Delete Line",
                ),
                rows.map { it.label },
            )
            assertEquals(
                listOf("Go to Declaration", "Ctrl+B"),
                rows[4].texts,
                "the keymap's hint, as the menus print it",
            )
            assertEquals(listOf("Find Usages", "Alt+F7"), rows[5].texts)
            assertEquals(listOf("Cut", if (DefaultKeymap.isMac) "⌘X" else "Ctrl+X"), rows[0].texts)
            assertEquals(listOf("Format Document", if (DefaultKeymap.isMac) "⌥⌘L" else "Ctrl+Alt+L"), rows[6].texts)
            assertEquals(listOf("Toggle Line Comment", if (DefaultKeymap.isMac) "⌘/" else "Ctrl+/"), rows[7].texts)
            assertEquals(listOf("Duplicate Line", if (DefaultKeymap.isMac) "⌘D" else "Ctrl+D"), rows[8].texts)
            assertEquals(listOf("Delete Line", if (DefaultKeymap.isMac) "⌘Y" else "Ctrl+Y"), rows[9].texts)
        }

    @Test
    fun libraryActionsReceiveTheSelectionWithoutChangingSource() =
        runComposeUiTest {
            var captured: Pair<String, Int>? = null
            var opened = false
            val content = "first\nfun main() {}"
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CodeEditor(
                        state = EditorState(content = content, languageId = LanguageId.KOTLIN),
                        onContentChange = { error("Unexpected edit") },
                        onSaveSelection = { text, line -> captured = text to line },
                        onInsertSnippet = { opened = true },
                    )
                }
            }
            rightClick(x = 600f, line = 0)
            onAllNodesWithText("Save Selection As…").assertCountEquals(0)
            onNodeWithText("Insert Snippet…").performClick()
            waitForIdle()
            assertTrue(opened)
            rightClick(x = 60f, line = 1)
            onNodeWithText("Save Selection As…").performClick()
            waitForIdle()
            assertEquals("main" to 2, captured)
            field().assertTextEquals(content)
        }

    @Test
    fun cutAndCopyAreDisabledWithoutASelection() =
        runComposeUiTest {
            setContent { Harness().editor() }

            // Past the end of the short first line: there is no word under the pointer.
            rightClick(x = 600f, line = 0)
            assertTrue(selection()?.collapsed ?: false, "nothing is selected")
            onNodeWithText("Cut").assertIsNotEnabled()
            onNodeWithText("Copy").assertIsNotEnabled()

            escapeMenu()

            // On a word instead: it is selected, so there is something to cut or copy.
            rightClick(x = 60f, line = 0)
            assertEquals(TextRange(4, 8), selection(), "the word under the pointer, 'main', is selected")
            onNodeWithText("Cut").assertIsEnabled()
            onNodeWithText("Copy").assertIsEnabled()
        }

    @Test
    fun aRightClickInsideTheSelectionKeepsIt() =
        runComposeUiTest {
            val harness = Harness()
            setContent { harness.editor() }

            // First select a word with a right-click elsewhere on the line.
            rightClick(x = 60f, line = 0)
            escapeMenu()

            // "main" spans x 4..8 characters; about 8.4px each: the click lands inside it.
            rightClick(x = 50f, line = 0)
            assertEquals(TextRange(4, 8), selection(), "a right-click inside the selection leaves it alone")
        }

    @Test
    fun choosingToggleLineCommentChangesTheText() =
        runComposeUiTest {
            val harness = Harness()
            setContent { harness.editor() }

            rightClick(x = 60f, line = 0)
            onNodeWithText("Toggle Line Comment").performClick()
            waitForIdle()

            assertEquals("// fun main() {}\nval x = 1\n", harness.content.value)
            onAllNodesWithText("Copy").assertCountEquals(0)
            field().assertTextEquals("// fun main() {}\nval x = 1\n")
        }

    @Test
    fun formatDocumentRunsTheSameCallbackAsItsShortcut() =
        runComposeUiTest {
            val harness = Harness()
            setContent { harness.editor() }
            val field = field()

            // The shortcut needs the field focused, as it does for the user.
            field.performMouseInput { click(Offset(600f, yForLine(1))) }
            field.assertIsFocused()
            field.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    withKeyDown(Key.AltLeft) { pressKey(Key.L) }
                }
            }
            waitForIdle()
            assertEquals(1, harness.formats, "Ctrl+Alt+L formats the document")

            rightClick(x = 60f, line = 0)
            onNodeWithText("Format Document").performClick()
            waitForIdle()

            assertEquals(2, harness.formats, "the menu item runs the very same callback")
            onAllNodesWithText("Copy").assertCountEquals(0)
            field.assertIsFocused()
        }

    @Test
    fun navigationItemsActAtTheCaretTheRightClickLeft() =
        runComposeUiTest {
            val harness = Harness()
            setContent { harness.editor() }

            rightClick(x = 60f, line = 0)
            onNodeWithText("Go to Declaration").performClick()
            waitForIdle()
            onAllNodesWithText("Copy").assertCountEquals(0)

            rightClick(x = 60f, line = 0)
            onNodeWithText("Find Usages").performClick()
            waitForIdle()

            // 'main' is selected and the caret is at its end, where the shortcut would act too.
            assertEquals(listOf(TextPosition(0, 8)), harness.declarations)
            assertEquals(listOf(TextPosition(0, 8)), harness.usages)
        }

    @Test
    fun escapeClosesTheMenuAndHandsTheKeyboardBackToTheEditor() =
        runComposeUiTest {
            setContent { Harness().editor() }
            val field = field()

            field.performMouseInput { click(Offset(600f, yForLine(1))) }
            field.assertIsFocused()

            rightClick(x = 60f, line = 0)
            assertFalse(rows().isEmpty(), "the menu is open")

            escapeMenu()

            field.assertIsFocused()
        }

    @Test
    fun actionsWithoutAHandlerHaveNoRow() =
        runComposeUiTest {
            // No navigation or formatting wired: only the text actions and the line actions.
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CodeEditor(
                        state = EditorState(content = "fun main() {}\n", languageId = LanguageId.KOTLIN),
                        onContentChange = {},
                        onIntent = {},
                    )
                }
            }

            rightClick(x = 60f, line = 0)

            assertEquals(
                listOf("Cut", "Copy", "Paste", "Select All", "Toggle Line Comment", "Duplicate Line", "Delete Line"),
                rows().map { it.label },
            )
        }
}
