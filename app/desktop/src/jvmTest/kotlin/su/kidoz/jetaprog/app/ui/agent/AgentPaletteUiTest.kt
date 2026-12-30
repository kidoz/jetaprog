package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.CompletableDeferred
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentPaletteUiTest {
    private val tree = AgentCheckoutSummary(AgentCheckout.WORKTREE, "Worktree", "fix/tax", "/projects/checkout", true)
    private val main = AgentCheckoutSummary(AgentCheckout.MAIN, "Main", "main", "/main")
    private val state = AgentUiState(workspacePath = tree.path, activeRecordId = "tax", composerInput = "Review taxes")
    private val switcher = AgentWorkspaceSwitcherState(main, tree)
    private val actions = AgentWorkspaceSwitcherActions(onSelectCheckout = {})
    private val field = "Search agent workspace"

    @Test
    fun earlyFileStaysSelectedAcrossIndexCompletionAndAttachmentRestoresFocus() {
        for (dark in listOf(true, false)) {
            val layout = AgentTaskSidebarState { _, _ -> }.apply { palette = true }
            val intents = mutableListOf<AgentIntent>()
            val finish = CompletableDeferred<Unit>()
            val root = MentionMatch("Order.kt", "Order.kt")
            runDesktopComposeUiTest(if (dark) 960 else 380, 600) {
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        AgentSurfaceContent(
                            state,
                            { intents += it },
                            true,
                            workspaceSwitcher = switcher,
                            workspaceSwitcherActions = actions,
                            taskSidebar = layout,
                            fileSearch = { _, show ->
                                show(listOf(root))
                                finish.await()
                                PaletteFiles(listOf(root, MentionMatch("Order.kt", "/projects/checkout/src/Order.kt")))
                            },
                        )
                    }
                }
                onNodeWithContentDescription("File search checkout").assert(hasStateDescription(tree.path))
                onNodeWithText("Worktree · fix/tax").assertIsDisplayed()
                val search = onNodeWithContentDescription(field)
                search.assertIsFocused().performTextReplacement("Order.kt")
                mainClock.advanceTimeBy(140)
                onNodeWithText("Searching files…").assertIsDisplayed()
                search.performKeyInput { pressKey(Key.DirectionDown) }
                search.assert(hasStateDescription("2 of 2, Context, Order.kt, Attach to draft"))
                finish.complete(Unit)
                waitForIdle()
                search.assert(hasStateDescription("2 of 4, Context, Order.kt, Attach to draft"))
                onNodeWithContentDescription("Context, Order.kt, Attach to draft").assertIsSelected()
                onNode(isRoot() and hasAnyDescendant(hasContentDescription(field)))
                    .saveUiArtifacts("palette-scope-$dark")
                search.performKeyInput { pressKey(Key.NumPadEnter) }
                onNodeWithContentDescription("Agent prompt").assertIsFocused()
                assertEquals(
                    listOf(AgentIntent.AttachPaths(listOf("Order.kt"), "tax")),
                    intents.filterIsInstance<AgentIntent.AttachPaths>(),
                )
                assertTrue(intents.none { it is AgentIntent.Send })
            }
        }
    }

    @Test
    fun switchingCheckoutsDropsPendingResultsAndRoutesTheSameNameToTheNewDraft() =
        runDesktopComposeUiTest(780, 560) {
            val layout = AgentTaskSidebarState { _, _ -> }.apply { palette = true }
            val intents = mutableListOf<AgentIntent>()
            val active = mutableStateOf(state)
            val finish = CompletableDeferred<Unit>()
            setContent {
                val current = active.value
                val inMain = current.workspacePath == main.path
                JetaProgTheme {
                    AgentSurfaceContent(
                        current,
                        { intents += it },
                        true,
                        workspaceSwitcher =
                            AgentWorkspaceSwitcherState(main.copy(active = inMain), tree.copy(active = !inMain)),
                        workspaceSwitcherActions = actions,
                        taskSidebar = layout,
                        fileSearch = { _, show ->
                            val match = MentionMatch("Order.kt", "${current.workspacePath}/Order.kt")
                            show(listOf(match))
                            if (!inMain) finish.await()
                            PaletteFiles(listOf(match))
                        },
                    )
                }
            }
            val search = onNodeWithContentDescription(field)
            search.performTextReplacement("Order.kt")
            mainClock.advanceTimeBy(150)
            onNodeWithText("Attach to draft").assertIsDisplayed()
            runOnIdle { active.value = state.copy(workspacePath = main.path, activeRecordId = "main") }
            waitForIdle()
            finish.complete(Unit)
            onNodeWithContentDescription("File search checkout").assert(hasStateDescription(main.path))
            onNodeWithText("Attach to draft").assertDoesNotExist()
            search.assertIsFocused().performTextReplacement("Order.kt")
            mainClock.advanceTimeBy(150)
            onNodeWithText("Attach to draft").performClick()
            assertEquals(
                listOf(AgentIntent.AttachPaths(listOf("/main/Order.kt"), "main")),
                intents.filterIsInstance<AgentIntent.AttachPaths>(),
            )
        }

    @Test
    fun pageNavigationClearAndEscapeNeverExecuteACommand() =
        runDesktopComposeUiTest(520, 400) {
            val layout = AgentTaskSidebarState { _, _ -> }.apply { palette = true }
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme {
                    AgentSurfaceContent(
                        state,
                        { intents += it },
                        true,
                        workspaceSwitcher = switcher,
                        workspaceSwitcherActions = actions,
                        taskSidebar = layout,
                        fileSearch = { query, _ ->
                            when (query) {
                                "missing" -> PaletteFiles()
                                "error" -> PaletteFiles(incomplete = true)
                                else -> PaletteFiles(List(8) { MentionMatch("Shop.kt", "lib$it/Shop.kt") })
                            }
                        },
                    )
                }
            }
            val search = onNodeWithContentDescription(field)
            search.performTextReplacement("Shop.kt")
            mainClock.advanceTimeBy(150)
            repeat(4) { search.performKeyInput { pressKey(Key.PageDown) } }
            onNodeWithContentDescription("Context, lib7/Shop.kt, Attach to draft")
                .assertIsSelected()
                .assertIsDisplayed()
            repeat(4) { search.performKeyInput { pressKey(Key.PageUp) } }
            onNodeWithContentDescription("File, lib0/Shop.kt, Open").assertIsSelected().assertIsDisplayed()
            search.performTextReplacement("error")
            mainClock.advanceTimeBy(150)
            onNodeWithText("File search incomplete").assertIsDisplayed()
            search.performTextReplacement("missing")
            mainClock.advanceTimeBy(150)
            onNodeWithText("No results").assertIsDisplayed()
            onNodeWithContentDescription("Clear workspace search").performClick()
            search.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription(field).assertDoesNotExist()
            onNodeWithContentDescription("Agent prompt").assertIsFocused()
            assertTrue(
                intents.none {
                    it is AgentIntent.Send || it is AgentIntent.AttachPaths || it is AgentIntent.OpenFileLocation
                },
            )
        }
}
