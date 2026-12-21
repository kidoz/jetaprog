package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.ui.dialogs.RepositorySetupDialog
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.app.viewmodel.RepositorySetupIntent
import su.kidoz.jetaprog.app.viewmodel.RepositorySetupState
import su.kidoz.jetaprog.app.viewmodel.VcsState
import su.kidoz.jetaprog.vcs.VcsSystem
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RepositorySetupUiTest {
    @Test
    fun emptyProjectOpensSetupAndSupportsBrowseAndProviderChoice() =
        runComposeUiTest {
            val model = mockk<GitViewModel>()
            every { model.state } returns MutableStateFlow(VcsState(isRepository = false, repositoryChecked = true))
            val state = mutableStateOf(RepositorySetupState())
            var action: RepositorySetupIntent? = null
            var browsed: String? = null
            setContent {
                JetaProgTheme(darkTheme = true) {
                    VcsHistoryPanel(
                        model,
                        Modifier.size(680.dp, 420.dp),
                        onInitialize = { state.value = RepositorySetupState(directory = "/work/demo") },
                    )
                    RepositorySetupDialog(state.value, { action = it }) { browsed = it }
                }
            }
            onNodeWithText("Initialize Repository…").performClick()
            onNodeWithText("/work/demo").assertIsDisplayed()
            onNodeWithText("Initialize Git").assertIsDisplayed()
            onAllNodes(isRoot())[1].saveUiArtifacts("initialize-repository")
            onNodeWithText("Browse…").performClick()
            assertEquals("/work/demo", browsed)
            onNodeWithContentDescription("Version control system, Git, collapsed").performClick()
            onNodeWithText("Mercurial").performClick()
            assertEquals(RepositorySetupIntent.System(VcsSystem.MERCURIAL), action)
            runOnIdle { state.value = state.value.copy(system = VcsSystem.MERCURIAL, directory = "/work/new") }
            onNodeWithText("/work/new").assertIsDisplayed()
            onNodeWithText("Initialize Mercurial").performClick()
            assertEquals(RepositorySetupIntent.Initialize, action)
            runOnIdle { state.value = state.value.copy(busy = true) }
            onNodeWithText("Initializing…").assertIsNotEnabled()
            onNodeWithText("Browse…").assertIsNotEnabled()
            runOnIdle {
                state.value = state.value.copy(busy = false, directoryError = "Already under Git version control")
            }
            onNodeWithText("Already under Git version control").assertIsDisplayed()
            onNodeWithText("Initialize Mercurial").assertIsNotEnabled()
            onNodeWithText("Cancel").performClick()
            assertEquals(RepositorySetupIntent.Cancel, action)
        }

    @Test
    fun narrowChangesPanelOffersSetup() =
        runComposeUiTest {
            val model = mockk<GitViewModel>()
            every { model.state } returns MutableStateFlow(VcsState(isRepository = false, repositoryChecked = true))
            var opened = false
            setContent {
                JetaProgTheme {
                    GitPanel(model, Modifier.size(260.dp, 420.dp), onShowHistory = {}, onInitialize = { opened = true })
                }
            }
            onNodeWithText("Initialize Repository…").performClick()
            assertTrue(opened)
        }

    @Test
    fun contextMenuTargetsTheChosenFolder() {
        val root = Files.createTempDirectory("initialize-menu").toFile()
        try {
            var selected: String? = null
            val folder = root.resolve("child").apply { mkdir() }
            val entries =
                buildProjectTreeMenu(
                    file = folder,
                    relativePath = folder.name,
                    isRoot = false,
                    isIgnored = false,
                    gitStatus = null,
                    hasChangedChild = false,
                    enabled = true,
                    onAction = {},
                    onRename = {},
                    onAddToGit = null,
                    onAddToGitignore = null,
                    onShowGitDiff = null,
                    onInitializeRepository = { selected = it },
                )
            entries.single { it.label == "Initialize Repository…" }.onClick()
            assertEquals(folder.absolutePath, selected)
        } finally {
            root.deleteRecursively()
        }
    }
}
