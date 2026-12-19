package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapSettings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class KeymapEditorUiTest {
    @Test
    fun editorSequenceTakesPriorityOverClipboardAndRetainsPrimaryBinding() =
        runComposeUiTest {
            val manager = KeymapManager(mac = false)
            val shortcut = KeyboardShortcut(Key.K, ctrl = true, second = KeyboardShortcut(Key.C, ctrl = true))
            manager.setShortcuts(EditorActions.FIND, manager.getShortcuts(EditorActions.FIND) + shortcut)
            val requests = mutableListOf<EditorIntent>()
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalKeymapManager provides manager) {
                        Box(Modifier.onPreviewKeyEvent { manager.sequence.preview(it, manager.bindings.value) }) {
                            CodeEditor(
                                state = EditorState(content = "hello"),
                                onContentChange = {},
                                onIntent = { if (it is EditorIntent.OpenFindBar) requests.add(it) },
                            )
                        }
                    }
                }
            }
            onNode(hasSetTextAction()).requestFocus().performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    pressKey(Key.K)
                    pressKey(Key.C)
                    pressKey(Key.F)
                }
            }
            runOnIdle { assertEquals(2, requests.size) }
        }

    @Test
    fun focusedEditorUsesAppliedPresetAndDropsReplacedKeys() =
        runComposeUiTest {
            val manager = KeymapManager(mac = false)
            val requests = mutableListOf<Boolean>()
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalKeymapManager provides manager) {
                        CodeEditor(
                            state = EditorState(content = "hello"),
                            onContentChange = {},
                            onIntent = { if (it is EditorIntent.OpenFindBar) requests.add(it.withReplace) },
                        )
                    }
                }
            }
            val field = onNode(hasSetTextAction()).requestFocus()
            field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.R) } }
            runOnIdle { manager.applyFromSettings(KeymapSettings(preset = KeymapPreset.VS_CODE)) }
            field.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    pressKey(Key.R)
                    pressKey(Key.H)
                }
            }
            runOnIdle { manager.setShortcut(EditorActions.REPLACE, KeyboardShortcut(Key.F4)) }
            field.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.H) }
                pressKey(Key.F4)
            }
            runOnIdle { assertEquals(listOf(true, true, true), requests) }
        }
}
