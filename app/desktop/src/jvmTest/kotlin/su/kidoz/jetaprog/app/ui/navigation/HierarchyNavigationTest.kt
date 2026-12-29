package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.ui.input.key.Key
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.keyDown
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HierarchyNavigationTest {
    private val service = mockk<NavigationService>()
    private val vm = NavigationViewModel(service)
    private val file = "/w/main.go"
    private val caret = TextPosition(2, 4)
    private val target = NavigationTarget("Read", "Read", NavigationSymbolKind.METHOD, file, caret)
    private val other = target.copy(filePath = "/w/io.go", position = TextPosition(7, 1))

    @Test
    fun impactKeepsBothDiamondEdgesAndTerminatesACycle() =
        runTest {
            val root = HierarchyNode(target)
            val left = HierarchyNode(other)
            val right = HierarchyNode(target.copy(filePath = "/w/right.go"))
            val shared = HierarchyNode(target.copy(filePath = "/w/base.go"))
            val nodes =
                listOf(
                    root.copy(children = listOf(left, right)),
                    left.copy(children = listOf(shared)),
                    right.copy(children = listOf(shared)),
                    shared.copy(children = listOf(root)),
                )
            for (node in nodes) {
                coEvery { service.getCallHierarchy(node.target.filePath, node.target.position, true) } returns node
            }
            vm.processIntent(NavigationIntent.ShowHierarchy(file, caret, HierarchyMode.CALLERS))
            vm.processIntent(NavigationIntent.ShowImpact)
            val impact =
                assertNotNull(
                    vm.state.value.hierarchy
                        ?.impact,
                )
            assertEquals(listOf(1, 1, 2, 2, 3), impact.map { it.depth })
            assertEquals(2, impact.count { it.node.target == shared.target })
            vm.processIntent(NavigationIntent.HierarchyBack)
            assertNull(
                vm.state.value.hierarchy
                    ?.impact,
            )
        }

    @Test
    fun ideaShortcutsRespectPlatformModifiersAndReleaseReboundKeys() {
        for (mac in listOf(false, true)) {
            val keys =
                mapOf(
                    NavigationActions.GOTO_SUPER to keyDown(Key.U, isCtrlPressed = !mac, isMetaPressed = mac),
                    NavigationActions.TYPE_HIERARCHY to keyDown(Key.H, isCtrlPressed = true),
                    NavigationActions.CALL_HIERARCHY to keyDown(Key.H, isCtrlPressed = true, isAltPressed = true),
                    NavigationActions.SELECT_IN to keyDown(Key.F1, isAltPressed = true),
                    NavigationActions.NAVIGATION_BAR to keyDown(Key.MoveHome, isAltPressed = true),
                )
            for ((action, event) in keys) {
                val manager = KeymapManager(mac)
                assertEquals(action, manager.findAction(event))
                manager.setShortcut(action, KeyboardShortcut(Key.F4, shift = true, alt = true))
                assertNull(manager.findAction(event))
                assertEquals(action, manager.findAction(keyDown(Key.F4, isShiftPressed = true, isAltPressed = true)))
            }
        }
    }

    @Test
    fun reboundSuperKeyJumpsToOneParentAndMultipleParentsUseTheChooser() =
        runTest {
            val manager = KeymapManager(mac = false)
            manager.setShortcut(NavigationActions.GOTO_SUPER, KeyboardShortcut(Key.F4))
            coEvery { service.getSuperSymbols(file, caret) } returns listOf(other)
            assertFalse(handleNavigationKeyEvent(keyDown(Key.U, true), vm, file, "main.go", 2, 4, this, manager))
            assertTrue(handleNavigationKeyEvent(keyDown(Key.F4), vm, file, "main.go", 2, 4, this, manager))
            assertEquals(NavigationEffect.NavigateTo(other.filePath, 7, 1), vm.effects.first())
            coEvery { service.getSuperSymbols(file, caret) } returns listOf(other, target)
            vm.processIntent(NavigationIntent.GoToSuper(file, caret))
            assertTrue(vm.state.value.isUsagesPopupVisible)
            assertEquals(UsagesPopupMode.SUPER_CHOOSER, vm.state.value.usagesPopupMode)
        }

    @Test
    fun switchDirectionExploreReturnAndOpen() =
        runTest {
            val root = HierarchyNode(target)
            val outgoing = root.copy(children = listOf(HierarchyNode(other)))
            coEvery { service.getCallHierarchy(file, caret, true) } returns root
            coEvery { service.getCallHierarchy(file, caret, false) } returns outgoing
            coEvery { service.getCallHierarchy(other.filePath, other.position, false) } returns HierarchyNode(other)
            vm.processIntent(NavigationIntent.ShowHierarchy(file, caret, HierarchyMode.CALLERS))
            assertEquals(
                root,
                vm.state.value.hierarchy
                    ?.root,
            )
            vm.processIntent(NavigationIntent.ToggleCallDirection)
            val page = assertNotNull(vm.state.value.hierarchy)
            assertEquals(HierarchyMode.CALLEES, page.mode)
            assertEquals(outgoing, page.root)
            vm.processIntent(NavigationIntent.ExploreHierarchy(other))
            assertEquals(
                other,
                vm.state.value.hierarchy
                    ?.root
                    ?.target,
            )
            vm.processIntent(NavigationIntent.HierarchyBack)
            assertEquals(page, vm.state.value.hierarchy)
            vm.processIntent(NavigationIntent.OpenHierarchyTarget(other))
            assertNull(vm.state.value.hierarchy)
            assertEquals(NavigationEffect.NavigateTo(other.filePath, 7, 1), vm.effects.first())
        }

    @Test
    fun missingProviderAndMissingFileGiveFeedback() =
        runTest {
            val intent = NavigationIntent.ShowHierarchy(file, caret, HierarchyMode.TYPES)
            vm.processIntent(intent.copy(filePath = ""))
            assertIs<NavigationEffect.ShowNotification>(vm.effects.first())
            coEvery { service.getTypeHierarchy(file, caret) } returns null
            vm.processIntent(intent)
            assertNotNull(
                vm.state.value.hierarchy
                    ?.message,
            )
        }

    @Test
    fun dismissedHierarchyStaysClosedWhenTheServerAnswersLate() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val answer = CompletableDeferred<HierarchyNode>()
            coEvery { service.getTypeHierarchy(file, caret) } coAnswers {
                started.complete(Unit)
                answer.await()
            }
            val job = launch { vm.processIntent(NavigationIntent.ShowHierarchy(file, caret, HierarchyMode.TYPES)) }
            started.await()
            vm.processIntent(NavigationIntent.HideHierarchy)
            answer.complete(HierarchyNode(target))
            job.join()
            assertNull(vm.state.value.hierarchy)
        }
}
