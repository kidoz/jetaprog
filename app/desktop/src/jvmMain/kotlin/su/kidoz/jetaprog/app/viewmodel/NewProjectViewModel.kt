package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.project.BuildTool
import su.kidoz.jetaprog.app.project.License
import su.kidoz.jetaprog.app.project.ProjectConfig
import su.kidoz.jetaprog.app.project.ProjectCreator
import su.kidoz.jetaprog.app.project.ProjectLanguage
import su.kidoz.jetaprog.app.project.availableBuildTools
import su.kidoz.jetaprog.app.ui.dialogs.newproject.NewProjectEffect
import su.kidoz.jetaprog.app.ui.dialogs.newproject.NewProjectIntent
import su.kidoz.jetaprog.app.ui.dialogs.newproject.NewProjectState
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.process.ProcessExecutor

/**
 * ViewModel for the New Project wizard dialog.
 */
public class NewProjectViewModel(
    private val fileSystem: FileSystem,
    processExecutor: ProcessExecutor,
) : MviViewModel<NewProjectIntent, NewProjectState, NewProjectEffect>(NewProjectState()) {
    private val projectCreator = ProjectCreator(fileSystem, processExecutor)

    override suspend fun handleIntent(intent: NewProjectIntent) {
        when (intent) {
            is NewProjectIntent.Show -> show()
            is NewProjectIntent.Hide -> hide()
            is NewProjectIntent.NextStep -> nextStep()
            is NewProjectIntent.PreviousStep -> previousStep()
            is NewProjectIntent.SetProjectName -> setProjectName(intent.name)
            is NewProjectIntent.SetProjectLocation -> setProjectLocation(intent.path)
            is NewProjectIntent.SetLanguage -> setLanguage(intent.language)
            is NewProjectIntent.SetBuildTool -> setBuildTool(intent.buildTool)
            is NewProjectIntent.SetPackageName -> setPackageName(intent.packageName)
            is NewProjectIntent.SetGitInit -> setGitInit(intent.enabled)
            is NewProjectIntent.SetCreateReadme -> setCreateReadme(intent.enabled)
            is NewProjectIntent.SetLicense -> setLicense(intent.license)
            is NewProjectIntent.SetSdkVersion -> setSdkVersion(intent.version)
            is NewProjectIntent.BrowseLocation -> browseLocation()
            is NewProjectIntent.LocationSelected -> setProjectLocation(intent.path)
            is NewProjectIntent.Create -> createProject()
        }
    }

    private fun show() {
        updateState {
            NewProjectState(
                isVisible = true,
                projectLocation = System.getProperty("user.home") + "/Projects",
            )
        }
    }

    private fun hide() {
        updateState { copy(isVisible = false) }
    }

    private suspend fun nextStep() {
        if (currentState.currentStep == 0 && currentState.isCurrentStepValid) {
            val issue = destinationError(currentState)
            if (issue != null) {
                updateState { copy(validationErrors = mapOf("projectLocation" to issue)) }
                return
            }
        }
        if (currentState.isCurrentStepValid && currentState.currentStep < currentState.totalSteps - 1) {
            updateState {
                val newStep = currentStep + 1
                // Auto-generate package name if moving to step 1 and it's empty
                val newPackageName =
                    if (newStep == 1 && needsPackage && packageName.isBlank()) {
                        generatePackageName(projectName)
                    } else {
                        packageName
                    }
                // Auto-select first SDK version if empty
                val newSdkVersion =
                    if (sdkVersion.isBlank()) {
                        availableSdkVersions.firstOrNull() ?: ""
                    } else {
                        sdkVersion
                    }
                copy(
                    currentStep = newStep,
                    packageName = newPackageName,
                    sdkVersion = newSdkVersion,
                )
            }
        }
    }

    private fun previousStep() {
        if (currentState.currentStep > 0) {
            updateState { copy(currentStep = currentStep - 1, creationError = null) }
        }
    }

    private fun setProjectName(name: String) {
        updateState {
            copy(
                projectName = name,
                validationErrors = validationErrors - "projectLocation",
                packageName = if (packageName == generatePackageName(projectName)) "" else packageName,
            )
        }
    }

    private fun setProjectLocation(path: String) {
        updateState {
            copy(
                projectLocation = path,
                validationErrors = validationErrors - "projectLocation",
            )
        }
    }

    private fun setLanguage(language: ProjectLanguage) {
        updateState {
            copy(
                language = language,
                packageName =
                    if (language == this.language ||
                        (language in JVM_LANGUAGES && this.language in JVM_LANGUAGES)
                    ) {
                        packageName
                    } else {
                        ""
                    },
                buildTool = language.availableBuildTools().first(), // Reset to first available build tool
                sdkVersion = "", // Reset SDK version when language changes
            )
        }
    }

    private fun setBuildTool(buildTool: BuildTool) {
        updateState { copy(buildTool = buildTool) }
    }

    private fun setPackageName(packageName: String) {
        updateState {
            copy(packageName = packageName)
        }
    }

    private fun setGitInit(enabled: Boolean) {
        updateState { copy(initGit = enabled) }
    }

    private fun setCreateReadme(enabled: Boolean) {
        updateState { copy(createReadme = enabled) }
    }

    private fun setLicense(license: License) {
        updateState { copy(license = license) }
    }

    private fun setSdkVersion(version: String) {
        updateState { copy(sdkVersion = version) }
    }

    private suspend fun browseLocation() {
        emitEffect(NewProjectEffect.OpenDirectoryPicker(currentState.projectLocation))
    }

    private suspend fun destinationError(state: NewProjectState): String? =
        try {
            when {
                fileSystem.exists(state.projectPath) -> {
                    "This folder already exists. Change the name or location."
                }

                fileSystem.exists(state.projectLocation) && !fileSystem.isDirectory(state.projectLocation) -> {
                    "Choose a folder for the project location."
                }

                else -> {
                    null
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            "Could not check this folder. Check the path and access permissions."
        }

    private suspend fun createProject() {
        if (!currentState.isVisible || currentState.isCreating) return
        if (currentState.nameError != null || currentState.locationError != null) {
            updateState { copy(currentStep = 0) }
            return
        }
        if (currentState.packageError != null) {
            updateState { copy(currentStep = 1) }
            return
        }

        updateState { copy(isCreating = true, creationError = null) }

        try {
            val config =
                ProjectConfig(
                    name = currentState.projectName,
                    location = currentState.projectLocation,
                    template = currentState.selectedTemplate,
                    packageName = currentState.packageName,
                    initGit = currentState.initGit,
                    createReadme = currentState.createReadme,
                    license = currentState.license,
                    sdkVersion = currentState.sdkVersion,
                )

            val result =
                withContext(Dispatchers.IO) {
                    projectCreator.createProject(config)
                }

            result.fold(
                onSuccess = { path ->
                    updateState { copy(isCreating = false, isVisible = false) }
                    emitEffect(NewProjectEffect.ProjectCreated(path))
                },
                onFailure = { error ->
                    showCreationError(error)
                },
            )
        } catch (e: CancellationException) {
            updateState { copy(isCreating = false) }
            throw e
        } catch (e: Exception) {
            showCreationError(e)
        }
    }

    private suspend fun showCreationError(failure: Throwable) {
        val message = failure.message?.takeIf { it.isNotBlank() } ?: "Could not create the project."
        updateState { copy(isCreating = false, creationError = message) }
        emitEffect(NewProjectEffect.ShowError(message))
    }

    private fun generatePackageName(projectName: String): String {
        val sanitized = projectName.lowercase().replace(Regex("[^a-z0-9]"), "")
        return when (currentState.language) {
            ProjectLanguage.GO -> "example.com/$sanitized"
            ProjectLanguage.VALA, ProjectLanguage.DOTPROLOG -> sanitized.replaceFirstChar { it.uppercase() }
            else -> "com.example.$sanitized"
        }
    }

    private companion object {
        val JVM_LANGUAGES = setOf(ProjectLanguage.JAVA, ProjectLanguage.KOTLIN)
    }
}
