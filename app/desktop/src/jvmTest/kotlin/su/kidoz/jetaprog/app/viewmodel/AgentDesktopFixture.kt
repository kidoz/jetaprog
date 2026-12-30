package su.kidoz.jetaprog.app.viewmodel

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.ui.agent.AgentCheckoutSummary
import su.kidoz.jetaprog.app.ui.agent.AgentFileDrag
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.AgentSurfaceContent
import su.kidoz.jetaprog.app.ui.agent.AgentTaskSidebarState
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherActions
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherState
import su.kidoz.jetaprog.app.ui.agent.LocalAgentFileDrag
import su.kidoz.jetaprog.app.ui.panels.ProjectPanel
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.WindowConstants
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The real project tree and composer share a disposable window for layout and manual gesture checks. */
class AgentDesktopFixture {
    @Test
    fun projectTreeToComposer() =
        runBlocking {
            val root = createTempDirectory("agent-desktop").toFile().canonicalFile
            val disk = JvmFileSystem()
            val vm = AgentSessionViewModel(root.path, disk, discoverCatalog = { emptyList() })
            val draft = "Check order totals before merging."
            val layout = AgentTaskSidebarState { _, _ -> }
            val main = AgentCheckoutSummary(AgentCheckout.MAIN, "Main", "main", root.path, active = true)
            val switcher = AgentWorkspaceSwitcherState(main, isGitRepository = false)
            val actions = AgentWorkspaceSwitcherActions(onSelectCheckout = {})
            val closed = AtomicBoolean()
            val drag = AgentFileDrag()
            val smoke = java.lang.Boolean.getBoolean("jetaprog.agent.window.smoke")
            var window: ComposeWindow? = null
            try {
                root.resolve("Order total.kt").writeText("val total = 42")
                root.resolve("src").mkdir()
                vm.dispatch(AgentIntent.SetComposerInput(draft))
                withTimeout(10000) { vm.state.first { it.composerInput == draft } }
                withContext(Dispatchers.Main) {
                    val frame = ComposeWindow()
                    window = frame
                    frame.title = "JetaProg Agent desktop validation"
                    frame.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
                    frame.addWindowListener(
                        object : WindowAdapter() {
                            override fun windowClosing(e: WindowEvent) {
                                closed.set(true)
                            }
                        },
                    )
                    frame.setSize(
                        Dimensions.dialogSettingsWidth + Dimensions.projectPanelWidth,
                        Dimensions.dialogSettingsHeight,
                    )
                    frame.setLocationRelativeTo(null)
                    frame.setContent {
                        val state by vm.state.collectAsState()
                        JetaProgTheme(darkTheme = true) {
                            CompositionLocalProvider(LocalAgentFileDrag provides drag) {
                                Row(Modifier.fillMaxSize()) {
                                    val panel = Modifier.width(Dimensions.projectPanelWidth.dp).fillMaxHeight()
                                    ProjectPanel(root.path, {}, panel, disk)
                                    AgentSurfaceContent(
                                        state,
                                        vm::dispatch,
                                        true,
                                        Modifier.weight(1f),
                                        workspaceSwitcher = switcher,
                                        workspaceSwitcherActions = actions,
                                        taskSidebar = layout,
                                        fileSearch = vm::paletteFiles,
                                    )
                                }
                            }
                        }
                    }
                    frame.isVisible = true
                    if (!smoke) frame.toFront()
                }
                if (smoke) {
                    verifyResize(checkNotNull(window), drag)
                    val result = vm.state.value
                    assertEquals(draft, result.composerInput)
                    assertTrue(result.turns.isEmpty() && result.composerAttachments.isEmpty())
                    println("DESKTOP resize=true draftPreserved=true sent=false")
                    return@runBlocking
                }
                println(
                    "DESKTOP Drag the file icon and the src folder icon into the draft. Close the window to verify.",
                )
                withTimeout(300000) {
                    while (!closed.get()) delay(150)
                }
                val result = vm.state.value
                assertEquals(draft, result.composerInput)
                assertTrue(result.turns.isEmpty())
                assertEquals(listOf("Order total.kt", "src/"), result.composerAttachments.map { it.path }.sorted())
                assertTrue(!layout.palette)
                println("DESKTOP file=true folder=true draftPreserved=true sent=false")
            } finally {
                withContext(Dispatchers.Main) { window?.dispose() }
                vm.shutdown()
                root.deleteRecursively()
            }
        }

    private suspend fun verifyResize(
        frame: ComposeWindow,
        drag: AgentFileDrag,
    ) = withContext(Dispatchers.Main) {
        withTimeout(30000) {
            while (!frame.isShowing || drag.target?.bounds?.isEmpty != false) delay(50)
            val original = checkNotNull(drag.target).bounds
            frame.setSize(Dimensions.dialogSettingsWidth, Dimensions.dialogSettingsHeight)
            while (true) {
                val current = drag.target?.bounds
                if (current != null && !current.isEmpty && current.width < original.width) break
                delay(50)
            }
            val width = Dimensions.dialogSettingsWidth + Dimensions.projectPanelWidth
            frame.setSize(width, Dimensions.dialogSettingsHeight)
            while (drag.target?.bounds?.width != original.width) delay(50)
        }
    }
}
