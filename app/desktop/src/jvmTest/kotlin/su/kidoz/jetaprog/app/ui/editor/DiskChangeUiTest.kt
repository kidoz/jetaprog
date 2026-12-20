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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.ui.RecoveryComparison
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.DiskChange
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.RecoverySource
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import java.awt.datatransfer.DataFlavor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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
    private var clipboardBusy = false
    private val board =
        object : Clipboard {
            @Deprecated("Use awtClipboard")
            override val nativeClipboard: Any = java.awt.datatransfer.Clipboard("compare")

            override suspend fun getClipEntry(): ClipEntry? = null

            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                check(!clipboardBusy)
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

    private fun ComposeUiTest.captureCopy(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts("local-copy-$name")
    }

    private val retry = "Clipboard busy. Press Enter to retry."
    private val chooseCopy = "Clipboard busy. Choose Copy local text to retry."

    @Test
    fun localCopyRecoversTheDraftWithoutReloadingOrMovingTheButtons() =
        runComposeUiTest {
            open(dark = true)
            val button = onNodeWithText("Copy local text")
            val reload = onNodeWithText("Reload…")
            val buttonBounds = button.fetchSemanticsNode().boundsInWindow
            val reloadBounds = reload.fetchSemanticsNode().boundsInWindow
            captureCopy("ready")
            clipboardBusy = true
            button.performMouseInput { click() }
            captureCopy("busy")
            onNodeWithText(retry).assertIsDisplayed()
            button.assertIsFocused()
            assertEquals(buttonBounds, button.fetchSemanticsNode().boundsInWindow)
            assertEquals(reloadBounds, reload.fetchSemanticsNode().boundsInWindow)
            mainClock.advanceTimeBy(5000)
            onNodeWithText(retry).assertIsDisplayed()
            button.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText(retry).assertIsDisplayed()
            assertEquals(emptyList(), copied)
            assertEquals(emptyList(), requests)
            clipboardBusy = false
            button.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Copied").assertIsDisplayed()
            onNodeWithText(retry).assertDoesNotExist()
            assertEquals(listOf(local + suffix), copied)
            assertEquals(buttonBounds, button.assertIsFocused().fetchSemanticsNode().boundsInWindow)
            assertEquals(reloadBounds, reload.fetchSemanticsNode().boundsInWindow)
            captureCopy("success")
            mainClock.advanceTimeBy(2500)
            onNodeWithText("Copied").assertDoesNotExist()
            button.assertIsFocused()
            onNodeWithText("Keep editing").performClick()
            val field = onNode(hasSetTextAction()).assertIsFocused()
            assertEquals(TextRange(7), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            assertEquals(local + suffix, displayedEditorText().text)
            assertEquals(emptyList(), requests)
        }

    @Test
    fun localCopyChangesTheHintWhenReloadHasFocus() =
        runComposeUiTest {
            open(dark = false)
            clipboardBusy = true
            val button = onNodeWithText("Copy local text")
            button.performClick()
            captureCopy("light")
            onNodeWithText(retry).assertIsDisplayed()
            button.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
            val reload = onNodeWithText("Reload…").assertIsFocused()
            onNodeWithText(retry).assertDoesNotExist()
            onNodeWithText(chooseCopy).assertIsDisplayed()
            captureCopy("away")
            reload.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
            onNodeWithText(chooseCopy).assertDoesNotExist()
            onNodeWithText(retry).assertIsDisplayed()
            clipboardBusy = false
            button.assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            onNodeWithText("Copied").assertIsDisplayed()
            assertEquals(listOf(local + suffix), copied)
            assertEquals(emptyList(), requests)
            captureCopy("light-ok")
        }

    @Test
    fun localCopyKeepsSaveDraftAvailableInANarrowDialog() =
        runDesktopComposeUiTest(480, 640) {
            var saves = 0
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CompositionLocalProvider(LocalClipboard provides board) {
                        DiskComparison(
                            "Editor.kt",
                            local + suffix,
                            disk + suffix,
                            draft = true,
                            reload = { error("Unexpected reload") },
                            keep = { error("Unexpected dismissal") },
                            saveCopy = { saves++ },
                        )
                    }
                }
            }
            onNodeWithText("Back").assertIsFocused()
            captureCopy("narrow-ready")
            clipboardBusy = true
            onNodeWithText("Copy local text").performClick()
            captureCopy("narrow")
            onNodeWithText(retry).assertIsDisplayed()
            onNodeWithText("Copy local text").assertIsFocused()
            onNodeWithText("Reload…").assertIsDisplayed()
            onNodeWithText("Back").assertIsDisplayed()
            onNodeWithText("Save draft as…").assertIsDisplayed().performClick()
            waitForIdle()
            assertEquals(1, saves)
            assertEquals(emptyList(), copied)
        }

    @Test
    fun localCopyDoesNotBypassReloadConfirmationAfterFailure() =
        runComposeUiTest {
            open(dark = false)
            clipboardBusy = true
            onNodeWithText("Copy local text").performClick()
            onNodeWithText(retry).assertIsDisplayed()
            onNodeWithText("Reload…").performClick()
            onNodeWithText("Cancel").assertIsFocused()
            onNode(isRoot() and hasAnyDescendant(hasText("Reload from disk?")), useUnmergedTree = true)
                .saveUiArtifacts("local-copy-confirm")
            onNodeWithText("Cancel").performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Keep editing").assertIsFocused()
            onNodeWithText(local, useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Copied").assertDoesNotExist()
            captureCopy("cancel")
            onNodeWithText("Keep editing").performClick()
            assertEquals(local + suffix, displayedEditorText().text)
            assertEquals(emptyList(), copied)
            assertEquals(emptyList(), requests)
        }

    @Test
    fun localCopyDropsOldFeedbackWhenTheComparisonChanges() =
        runComposeUiTest {
            open(dark = true)
            clipboardBusy = true
            onNodeWithText("Copy local text").performClick()
            onNodeWithText(retry).assertIsDisplayed()
            change("another revision")
            onNodeWithText("another revision", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            onNodeWithText("Keep editing").assertIsFocused()
            captureCopy("revision")
            clipboardBusy = false
            onNodeWithText("Copy local text").performClick()
            onNodeWithText("Copied").assertIsDisplayed()
            change("third revision")
            onNodeWithText("third revision", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Copied").assertDoesNotExist()
            onNodeWithText("Keep editing").assertIsFocused()
            assertEquals(listOf(local + suffix), copied)
            assertEquals(emptyList(), requests)
        }

    @Test
    fun localCopyRetriesRawTextAndRestartsTheSuccessTimeout() =
        runDesktopComposeUiTest(600, 640) {
            val raw = "\tval item = 1  \r\n\rnext()\n"
            setContent {
                JetaProgTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalClipboard provides board) {
                        DiskComparison("Retry.kt", raw, "next()", false, {}, {})
                    }
                }
            }
            onNodeWithText("Show whitespace").performClick()
            onNodeWithText("→val·item·=·1··").assertIsDisplayed()
            clipboardBusy = true
            val button = onNodeWithText("Copy local text")
            button.performMouseInput { click() }
            val notice = onNodeWithText(retry).assertIsDisplayed().fetchSemanticsNode()
            assertEquals(LiveRegionMode.Polite, notice.config[SemanticsProperties.LiveRegion])
            val failed = button.assertIsFocused().fetchSemanticsNode().config
            assertEquals("Clipboard busy. Local text was not copied.", failed[SemanticsProperties.StateDescription])
            captureCopy("raw")
            clipboardBusy = false
            button.performMouseInput { click() }
            onNodeWithText("Copied").assertIsDisplayed()
            assertEquals(listOf(raw), copied)
            assertEquals("Local text copied", button.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
            mainClock.advanceTimeBy(1300)
            button.performKeyInput { pressKey(Key.NumPadEnter) }
            waitForIdle()
            mainClock.advanceTimeBy(1100)
            onNodeWithText("Copied").assertIsDisplayed()
            assertEquals(listOf(raw, raw), copied)
            captureCopy("raw-ok")
            mainClock.advanceTimeBy(1200)
            onNodeWithText("Copied").assertDoesNotExist()
            onNodeWithText("→val·item·=·1··").assertIsDisplayed()
        }

    private val notCopied = "Local text was not copied."
    private val retryBeforeReload = "Cancel, then choose Copy local text to retry."

    private fun ComposeUiTest.captureReload(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("Reload from disk?")), useUnmergedTree = true)
            .saveUiArtifacts("reload-copy-$name")
    }

    private fun ComposeUiTest.failCopyAndReview() {
        clipboardBusy = true
        onNodeWithText("Copy local text").performClick()
        onNodeWithText(retry).assertIsDisplayed()
        onNodeWithText("Reload…").performClick()
        onNodeWithText("Cancel").assertIsFocused()
    }

    @Test
    fun reloadCopyWarningSurvivesCancelUntilTheFullDraftIsCopied() =
        runComposeUiTest {
            open(dark = true)
            failCopyAndReview()
            captureReload("busy")
            onNodeWithText(notCopied).assertIsDisplayed()
            onNodeWithText(retryBeforeReload).assertIsDisplayed()
            onNodeWithText("discards the draft and any unsaved edits and clears undo history.", substring = true)
                .assertIsDisplayed()
            onNodeWithText("Cancel").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Keep editing").assertIsFocused()
            onNodeWithText(chooseCopy).assertIsDisplayed()
            captureCopy("review-return")
            onNodeWithText("Reload…").performClick()
            onNodeWithText(notCopied).assertIsDisplayed()
            onNodeWithText("Cancel").performClick()
            clipboardBusy = false
            onNodeWithText("Copy local text").performClick()
            onNodeWithText("Copied").assertIsDisplayed()
            assertEquals(listOf(local + suffix), copied)
            captureCopy("review-retry")
            mainClock.advanceTimeBy(2500)
            onNodeWithText("Reload…").performClick()
            onNodeWithText("Cancel").assertIsFocused()
            onNodeWithText(notCopied).assertDoesNotExist()
            onNodeWithText(retryBeforeReload).assertDoesNotExist()
            captureReload("cleared")
            onNodeWithText("Cancel").performClick()
            onNodeWithText("Keep editing").performClick()
            assertEquals(local + suffix, displayedEditorText().text)
            assertEquals(emptyList(), requests)
        }

    @Test
    fun reloadCopyWarningKeepsReloadExplicitAndTiedToTheReviewedRevision() =
        runComposeUiTest {
            open(dark = false)
            failCopyAndReview()
            captureReload("light")
            mainClock.advanceTimeBy(5000)
            onNodeWithText(notCopied).assertIsDisplayed()
            onNodeWithText("Cancel").assertIsFocused()
            assertEquals(emptyList(), copied)
            assertEquals(emptyList(), requests)
            val revision = checkNotNull(editor.value.activeTab?.diskChange)
            onNodeWithText("Reload from disk").performClick()
            waitForIdle()
            assertEquals(listOf(EditorIntent.ReloadComparedFile(uri, 1, draft, revision)), requests)
            assertEquals(emptyList(), copied)
        }

    @Test
    fun reloadCopyWarningKeepsTheRecoveryPathAndSeparateSave() =
        runDesktopComposeUiTest(480, 520) {
            val changed = tab.copy(diskChange = DiskChange(disk + suffix))
            var saves = 0
            setContent {
                JetaProgTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalClipboard provides board) {
                        RecoveryComparison(
                            RecoverySource(changed, 1),
                            local + suffix,
                            onBack = { error("Unexpected dismissal") },
                            onCopy = { saves++ },
                            onReload = { error("Unexpected reload") },
                        )
                    }
                }
            }
            failCopyAndReview()
            captureReload("recovery")
            onNodeWithText(notCopied).assertIsDisplayed()
            onNodeWithText(retryBeforeReload).assertIsDisplayed()
            onNodeWithText("your draft and unsaved edits", substring = true).assertIsDisplayed()
            onNodeWithText("/project/Editor.kt", substring = true).assertIsDisplayed()
            onNodeWithText("Cancel").performClick()
            onNodeWithText("Back").assertIsFocused()
            onNodeWithText(chooseCopy).assertIsDisplayed()
            captureCopy("review-save")
            onNodeWithText("Save draft as…").performClick()
            waitForIdle()
            assertEquals(1, saves)
            assertEquals(emptyList(), copied)
        }

    @Test
    fun reloadCopyWarningClearsWhenAnIdenticalDiskRevisionArrives() =
        runComposeUiTest {
            open(dark = false)
            failCopyAndReview()
            onNodeWithText(notCopied).assertIsDisplayed()
            change(disk + suffix)
            onNodeWithText("Reload from disk").assertDoesNotExist()
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            onNodeWithText("Keep editing").assertIsFocused()
            captureCopy("review-revision")
            onNodeWithText("Reload…").performClick()
            onNodeWithText("Cancel").assertIsFocused()
            onNodeWithText(notCopied).assertDoesNotExist()
            captureReload("revised")
            assertEquals(emptyList(), requests)
            assertEquals(emptyList(), copied)
        }

    @Test
    fun reloadCopyWarningOnlyFollowsTheLastFailedAttempt() =
        runComposeUiTest {
            open(dark = false)
            onNodeWithText("Reload…").performClick()
            onNodeWithText("Cancel").assertIsFocused()
            onNodeWithText(notCopied).assertDoesNotExist()
            captureReload("untouched")
            onNodeWithText("Cancel").performClick()
            onNodeWithText("Copy local text").performClick()
            onNodeWithText("Copied").assertIsDisplayed()
            onNodeWithText("Reload…").performClick()
            onNodeWithText(notCopied).assertDoesNotExist()
            onNodeWithText("Cancel").performClick()
            failCopyAndReview()
            val notice = onNodeWithText(notCopied).assertIsDisplayed().fetchSemanticsNode()
            assertEquals(LiveRegionMode.Polite, notice.config[SemanticsProperties.LiveRegion])
            onNodeWithText("Cancel").performClick()
            onNodeWithText(chooseCopy).assertIsDisplayed()
            captureCopy("review-light")
            assertEquals(listOf(local + suffix), copied)
            assertEquals(emptyList(), requests)
        }

    @Test
    fun reloadCopyWarningKeepsBothActionsReachableWithALongRecoveryPath() =
        runDesktopComposeUiTest(480, 320) {
            val path = "/project/" + "services/configuration/".repeat(18) + "Editor.kt"
            val changed = EditorTab(DocumentUri.file(path), "Editor.kt", diskChange = DiskChange(disk))
            val current = mutableStateOf(RecoverySource(changed, 1))
            var reloads = 0
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CompositionLocalProvider(LocalClipboard provides board) {
                        RecoveryComparison(current.value, local, {}, {}, { reloads++ })
                    }
                }
            }
            failCopyAndReview()
            onNodeWithText(notCopied).assertIsDisplayed()
            val message = onNodeWithText("your unsaved edits", substring = true).assertIsDisplayed()
            val warning = onNodeWithText(notCopied).fetchSemanticsNode().boundsInWindow
            val reload = onNodeWithText("Reload from disk").assertIsDisplayed()
            val bounds = reload.fetchSemanticsNode().boundsInWindow
            captureReload("long")
            onNodeWithText("PgUp / PgDn").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            val help = onNodeWithText("Up / Down").assertIsDisplayed()
            assertTrue(help.fetchSemanticsNode().boundsInWindow.top > warning.bottom)
            val last = onNodeWithText("Top / bottom").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            assertTrue(last.bottom < bounds.top)
            captureReload("help")
            val range = message.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertTrue(range.maxValue() > 0f)
            val cancel = onNodeWithText("Cancel")
            cancel.performKeyInput { pressKey(Key.DirectionDown) }
            waitForIdle()
            help.assertDoesNotExist()
            val oneLine = range.value()
            assertTrue(oneLine > 0f)
            assertEquals(warning, onNodeWithText(notCopied).assertIsDisplayed().fetchSemanticsNode().boundsInWindow)
            assertEquals(bounds, reload.assertIsDisplayed().fetchSemanticsNode().boundsInWindow)
            captureReload("line")
            cancel.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
            waitForIdle()
            assertEquals(0f, range.value())
            assertEquals(0, reloads)
            cancel.assertIsFocused().performKeyInput { pressKey(Key.PageDown) }
            waitForIdle()
            assertTrue(range.value() > oneLine)
            assertEquals(warning, onNodeWithText(notCopied).assertIsDisplayed().fetchSemanticsNode().boundsInWindow)
            assertEquals(bounds, reload.assertIsDisplayed().fetchSemanticsNode().boundsInWindow)
            cancel.assertIsFocused().performKeyInput { pressKey(Key.PageUp) }
            waitForIdle()
            assertEquals(0f, range.value())
            assertEquals(0, reloads)
            cancel.performKeyInput { pressKey(Key.MoveEnd) }
            waitForIdle()
            assertEquals(range.maxValue(), range.value())
            assertEquals(warning, onNodeWithText(notCopied).assertIsDisplayed().fetchSemanticsNode().boundsInWindow)
            assertEquals(bounds, reload.assertIsDisplayed().fetchSemanticsNode().boundsInWindow)
            captureReload("jump")
            cancel.assertIsFocused().performKeyInput { pressKey(Key.MoveHome) }
            waitForIdle()
            assertEquals(0f, range.value())
            cancel.assertIsFocused()
            assertEquals(0, reloads)
            message.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, range.maxValue()).let { } }
            waitForIdle()
            assertEquals(range.maxValue(), range.value())
            assertEquals(warning, onNodeWithText(notCopied).assertIsDisplayed().fetchSemanticsNode().boundsInWindow)
            assertEquals(bounds, reload.assertIsDisplayed().fetchSemanticsNode().boundsInWindow)
            onNodeWithText("Cancel").assertIsFocused()
            captureReload("end")
            runOnIdle { current.value = RecoverySource(changed.copy(diskChange = DiskChange(disk)), 2) }
            onNodeWithText("Reload from disk").assertDoesNotExist()
            onNodeWithText("Back").assertIsFocused()
            onNodeWithText("Clipboard busy", substring = true).assertDoesNotExist()
            onNodeWithText("Reload…").performClick()
            onNodeWithText(notCopied).assertDoesNotExist()
            onNodeWithText("Cancel").assertIsFocused()
            onNodeWithText("Reload from disk").performClick()
            waitForIdle()
            assertEquals(1, reloads)
        }
}
