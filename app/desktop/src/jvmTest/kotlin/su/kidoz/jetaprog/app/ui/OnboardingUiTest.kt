package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.mockk.coEvery
import io.mockk.mockk
import su.kidoz.jetaprog.app.AppVersion
import su.kidoz.jetaprog.app.project.ProjectLanguage
import su.kidoz.jetaprog.app.ui.dialogs.newproject.NewProjectDialog
import su.kidoz.jetaprog.app.ui.dialogs.newproject.NewProjectIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.welcome.ProjectOpening
import su.kidoz.jetaprog.app.ui.welcome.ProjectOpeningStage
import su.kidoz.jetaprog.app.ui.welcome.RecentProject
import su.kidoz.jetaprog.app.ui.welcome.WelcomeContent
import su.kidoz.jetaprog.app.ui.welcome.WelcomeIntent
import su.kidoz.jetaprog.app.ui.welcome.WelcomeState
import su.kidoz.jetaprog.app.viewmodel.NewProjectViewModel
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class OnboardingUiTest {
    private val projects =
        listOf("atlas", "atlas-desktop", "parser-kit", "reader", "samples").mapIndexed { i, name ->
            RecentProject(name, "/projects/$name", 1000000000L - 3600000L * i, i)
        }

    @Test
    fun firstLaunchAndWizardValidateBeforeAdvancing() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val state = mutableStateOf(WelcomeState())
                val wizard = NewProjectViewModel(mockk(relaxed = true), mockk())
                val intents = mutableListOf<WelcomeIntent>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(980.dp, 610.dp)) {
                            WelcomeContent(state.value, SettingsState(), 1000000000L, { intents += it }, {}, {})
                            NewProjectDialog(wizard, {})
                        }
                    }
                }
                onNodeWithText("${AppVersion.current} · Desktop").assertIsDisplayed()
                onNodeWithText("New Project").assertIsFocused()
                onRoot().saveUiArtifacts("hub-empty-$dark")
                listOf("New Project", "Open", "Clone Repository").forEach { onNodeWithText(it).performClick() }
                runOnIdle {
                    assertEquals(
                        listOf(WelcomeIntent.NewProject, WelcomeIntent.OpenProject, WelcomeIntent.Clone),
                        intents,
                    )
                }
                runOnIdle { state.value = WelcomeState(recents = projects) }
                onRoot().saveUiArtifacts("hub-list-$dark")
                runOnIdle { state.value = state.value.copy(query = "missing") }
                onRoot().saveUiArtifacts("hub-filter-$dark")
                runOnIdle {
                    state.value = WelcomeState()
                    wizard.dispatch(NewProjectIntent.Show)
                    wizard.dispatch(NewProjectIntent.SetProjectLocation("/projects"))
                    wizard.dispatch(NewProjectIntent.SetProjectName("atlas demo"))
                }
                waitUntil {
                    wizard.state.value.projectName
                        .isNotBlank()
                }
                onRoot().saveUiArtifacts("hub-name-$dark")
                onNodeWithText("Next").assertIsNotEnabled()
                onNodeWithText("Spaces aren’t allowed. Try atlas-demo.").assertIsDisplayed()
                val name = onNodeWithContentDescription("Project Name")
                name.performTextReplacement("atlas")
                waitUntil { wizard.state.value.projectName == "atlas" }
                name.performKeyInput { pressKey(Key.Enter) }
                waitUntil { wizard.state.value.currentStep == 1 }
                val field = onNodeWithContentDescription("Package Name")
                field.assertIsFocused().performTextReplacement("Bad package")
                waitUntil { wizard.state.value.packageName == "Bad package" }
                onNodeWithText("Next").assertIsNotEnabled()
                onRoot().saveUiArtifacts("hub-package-$dark")
                field.performTextReplacement("dev.demo.atlas")
                waitUntil { wizard.state.value.packageName == "dev.demo.atlas" }
                field.performKeyInput { pressKey(Key.Enter) }
                waitUntil { wizard.state.value.currentStep == 2 }
                onNodeWithText("Create").assertIsEnabled()
                onNodeWithText("/projects/atlas").assertIsDisplayed()
                onRoot().saveUiArtifacts("hub-options-$dark")
                runOnIdle { wizard.dispose() }
            }
        }
    }

    @Test
    fun searchSelectsVisibleResultAndRecoversFromEmptySearch() =
        runComposeUiTest {
            val state = mutableStateOf(WelcomeState(recents = projects))
            val opened = mutableListOf<String>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Box(Modifier.size(640.dp, 360.dp)) {
                        WelcomeContent(state.value, SettingsState(), 1000000000L, { action ->
                            when (action) {
                                is WelcomeIntent.Search -> state.value = state.value.copy(query = action.query)
                                is WelcomeIntent.Open -> opened += action.path
                                else -> Unit
                            }
                        }, {}, {})
                    }
                }
            }
            val search = onNodeWithContentDescription("Search recent projects")
            search.assertIsFocused().performTextInput(" /projects/ATLAS ")
            onNodeWithText("Recent projects · 2 of 5").assertIsDisplayed()
            search.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("atlas-desktop").assertIsSelected()
            onRoot().saveUiArtifacts("hub-compact")
            search.performKeyInput { pressKey(Key.Enter) }
            search.performTextReplacement("missing")
            search.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals(listOf("/projects/atlas-desktop"), opened) }
            onNodeWithText("Show all projects").performClick()
            search.assertIsFocused().performTextInput("parser")
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Recent projects · 5").assertIsDisplayed()
            search.performKeyInput { repeat(4) { pressKey(Key.DirectionDown) } }
            onNodeWithText("samples").assertIsSelected().assertIsDisplayed()
        }

    @Test
    fun projectListAndActionsStayAvailableAtDoubleScale() =
        runComposeUiTest {
            val intents = mutableListOf<WelcomeIntent>()
            setContent {
                Box(Modifier.size(640.dp, 360.dp)) {
                    JetaProgTheme(darkTheme = true, uiScale = 2f) {
                        WelcomeContent(
                            WelcomeState(recents = projects),
                            SettingsState(),
                            1000000000L,
                            { intents += it },
                            {},
                            {},
                        )
                    }
                }
            }
            onNodeWithText("atlas").assertIsDisplayed()
            onRoot().saveUiArtifacts("hub-scaled")
            onNodeWithContentDescription("Project actions").performClick()
            onNodeWithText("Open").performClick()
            runOnIdle { assertEquals(listOf<WelcomeIntent>(WelcomeIntent.OpenProject), intents) }
        }

    @Test
    fun projectOpeningShowsTheLatestStageWithoutFlashingEveryStep() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                mainClock.autoAdvance = false
                val path = if (dark) projects.first().path else "/projects/workspaces/clients/desktop/atlas"
                val attempt = ProjectOpening(path, stage = ProjectOpeningStage.LOADING_PLUGINS)
                val state = mutableStateOf(WelcomeState(recents = projects, opening = attempt))
                setContent {
                    Box(Modifier.size(640.dp, 360.dp)) {
                        JetaProgTheme(darkTheme = dark, uiScale = if (dark) 1f else 2f) {
                            WelcomeContent(state.value, SettingsState(), 0L, {}, {}, {})
                        }
                    }
                }
                mainClock.advanceTimeBy(80)
                onNodeWithText("Opening atlas…").assertIsDisplayed()
                onNodeWithText(path).assertIsDisplayed()
                onNodeWithText("Preparing project…").assertIsDisplayed()
                onNodeWithText("Loading project plugins…").assertDoesNotExist()
                mainClock.advanceTimeBy(500)
                onNodeWithText("Loading project plugins…").assertIsDisplayed()
                runOnIdle {
                    val restoring = attempt.copy(stage = ProjectOpeningStage.RESTORING_WORKSPACE)
                    state.value = state.value.copy(opening = restoring)
                }
                mainClock.advanceTimeBy(48)
                onNodeWithText("Restoring workspace…").assertIsDisplayed()
                onNodeWithText("Loading project plugins…").assertDoesNotExist()
                onRoot().saveUiArtifacts("hub-restoring-$dark")
                mainClock.autoAdvance = true
                runOnIdle { state.value = WelcomeState(recents = projects) }
                onNodeWithText("Opening atlas…").assertDoesNotExist()
                onNodeWithText("atlas").assertIsDisplayed()
            }
        }
    }

    @Test
    fun failedOpenCanRetryBrowseOrReturn() =
        runComposeUiTest {
            val attempt = ProjectOpening("/projects/atlas")
            val state = mutableStateOf(WelcomeState(recents = projects, opening = attempt))
            val intents = mutableListOf<WelcomeIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(640.dp, 360.dp)) {
                        WelcomeContent(state.value, SettingsState(), 1000000000L, { intents += it }, {}, {})
                    }
                }
            }
            onNodeWithText("Opening atlas…").assertIsDisplayed()
            onNodeWithText("New Project").assertDoesNotExist()
            onRoot().saveUiArtifacts("hub-opening")
            runOnIdle {
                state.value =
                    state.value.copy(
                        opening =
                            attempt.copy(
                                failure = "This folder is unavailable. Check its location or reconnect the drive.",
                            ),
                    )
            }
            onNodeWithText("Retry").assertIsFocused()
            onRoot().saveUiArtifacts("hub-failure")
            listOf("Retry", "Open another folder", "Back to projects").forEach { onNodeWithText(it).performClick() }
            runOnIdle {
                assertEquals(
                    listOf(
                        WelcomeIntent.Open(attempt.path),
                        WelcomeIntent.OpenProject,
                        WelcomeIntent.OpeningChanged(null),
                    ),
                    intents,
                )
            }
        }

    @Test
    fun creationFailureIsVisibleInWizardAndPreservesOptions() =
        runComposeUiTest {
            val fs = mockk<FileSystem>()
            coEvery { fs.exists(any()) } returns false
            coEvery { fs.createDirectory(any()) } returns
                Result.failure(IOException("Folder is read-only. Choose another location."))
            val wizard = NewProjectViewModel(fs, mockk())
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Box(Modifier.size(640.dp, 560.dp)) { NewProjectDialog(wizard, {}) }
                }
            }
            runOnIdle {
                wizard.dispatch(NewProjectIntent.Show)
                wizard.dispatch(NewProjectIntent.SetLanguage(ProjectLanguage.RUST))
                wizard.dispatch(NewProjectIntent.SetProjectLocation("/projects"))
                wizard.dispatch(NewProjectIntent.SetProjectName("atlas"))
                wizard.dispatch(NewProjectIntent.SetGitInit(false))
                wizard.dispatch(NewProjectIntent.NextStep)
            }
            waitUntil { wizard.state.value.currentStep == 1 }
            onNodeWithText("Create").performClick()
            waitUntil { wizard.state.value.creationError != null }
            onNodeWithText("Folder is read-only.", substring = true).assertIsDisplayed()
            onNodeWithText("Retry").assertIsEnabled()
            onRoot().saveUiArtifacts("hub-create-failed")
            onNodeWithText("Back").performClick()
            waitUntil { wizard.state.value.currentStep == 0 }
            runOnIdle {
                assertEquals(false, wizard.state.value.initGit)
                assertEquals("atlas", wizard.state.value.projectName)
                wizard.dispose()
            }
        }
}
