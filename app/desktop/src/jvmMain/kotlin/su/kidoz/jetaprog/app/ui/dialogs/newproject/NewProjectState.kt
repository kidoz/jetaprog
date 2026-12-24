package su.kidoz.jetaprog.app.ui.dialogs.newproject

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.app.project.BuildTool
import su.kidoz.jetaprog.app.project.License
import su.kidoz.jetaprog.app.project.ProjectLanguage
import su.kidoz.jetaprog.app.project.ProjectTemplate
import su.kidoz.jetaprog.app.project.ProjectTemplateVersions
import su.kidoz.jetaprog.app.project.availableBuildTools
import su.kidoz.jetaprog.app.project.getTemplate
import su.kidoz.jetaprog.common.mvi.State

/**
 * State for the New Project wizard dialog.
 *
 * @property creationError Last failure shown alongside the options until the user retries or goes back.
 */
@Immutable
public data class NewProjectState(
    val isVisible: Boolean = false,
    val currentStep: Int = 0,
    val projectName: String = "",
    val projectLocation: String = System.getProperty("user.home") + "/Projects",
    val language: ProjectLanguage = ProjectLanguage.KOTLIN,
    val buildTool: BuildTool = BuildTool.GRADLE,
    val packageName: String = "",
    val initGit: Boolean = true,
    val createReadme: Boolean = true,
    val license: License = License.MIT,
    val sdkVersion: String = "",
    val isCreating: Boolean = false,
    val validationErrors: Map<String, String> = emptyMap(),
    val creationError: String? = null,
) : State {
    /**
     * Available build tools for the selected language.
     */
    val availableBuildTools: List<BuildTool>
        get() = language.availableBuildTools()

    /**
     * Currently selected template based on language and build tool.
     */
    val selectedTemplate: ProjectTemplate
        get() = getTemplate(language, buildTool)

    /**
     * Available SDK versions based on language.
     */
    val availableSdkVersions: List<String>
        get() =
            when (language) {
                ProjectLanguage.KOTLIN -> ProjectTemplateVersions.supportedKotlinVersions
                ProjectLanguage.JAVA -> ProjectTemplateVersions.supportedJavaVersions
                ProjectLanguage.RUST -> listOf("stable", "beta", "nightly", "1.85.0", "1.83.0")
                ProjectLanguage.C -> listOf("C23", "C17", "C11", "C99")
                ProjectLanguage.CPP -> listOf("C++23", "C++20", "C++17", "C++26")
                ProjectLanguage.VALA -> listOf("0.56", "0.54", "0.52", "0.48")
                ProjectLanguage.DOTPROLOG -> ProjectTemplateVersions.dotPrologFrameworks
                ProjectLanguage.GO -> listOf("1.25", "1.24", "1.23", "1.22")
            }

    /** Rust, C, and C++ templates use the project name directly. */
    internal val needsPackage: Boolean
        get() = language != ProjectLanguage.RUST && language != ProjectLanguage.C && language != ProjectLanguage.CPP

    /** Total number of steps for the selected template. */
    val totalSteps: Int get() = if (needsPackage) 3 else 2

    internal val projectPath: String get() = "$projectLocation/$projectName"

    internal val nameError: String? get() =
        when {
            projectName.isBlank() -> {
                "Enter a project name."
            }

            projectName.first() !in 'a'..'z' && projectName.first() !in 'A'..'Z' -> {
                "Start with a letter (A–Z)."
            }

            projectName.any { it.isWhitespace() } -> {
                val suggestion = projectName.trim().replace(Regex("""\s+"""), "-")
                if (suggestion.matches(PROJECT_NAME)) "Spaces aren’t allowed. Try $suggestion." else NAME_CHARACTERS
            }

            !projectName.matches(PROJECT_NAME) -> {
                NAME_CHARACTERS
            }

            else -> {
                null
            }
        }

    internal val locationError: String?
        get() = if (projectLocation.isBlank()) "Choose a project location." else validationErrors["projectLocation"]

    internal val packageError: String? get() =
        when (language) {
            ProjectLanguage.RUST, ProjectLanguage.C, ProjectLanguage.CPP -> {
                null
            }

            ProjectLanguage.GO -> {
                if (packageName.matches(MODULE)) null else "Enter a module path such as example.com/atlas."
            }

            ProjectLanguage.VALA, ProjectLanguage.DOTPROLOG -> {
                if (packageName.matches(NAMESPACE)) null else "Enter a namespace such as AtlasApp."
            }

            else -> {
                if (packageName.matches(PACKAGE)) null else "Use lowercase package names such as com.example.atlas."
            }
        }

    /** Whether the current step is valid. */
    val isCurrentStepValid: Boolean
        get() =
            currentStep in 0 until totalSteps && nameError == null && locationError == null &&
                (currentStep == 0 || packageError == null)

    /** Whether the wizard can create the project. */
    val canCreate: Boolean
        get() = isCurrentStepValid && currentStep == totalSteps - 1 && !isCreating

    private companion object {
        const val NAME_CHARACTERS = "Use letters (A–Z), digits, hyphens or underscores."
        val PROJECT_NAME = Regex("[a-zA-Z][a-zA-Z0-9_-]*")
        val MODULE = Regex("[a-z0-9][a-z0-9._-]*(/[a-z0-9][a-z0-9._-]*)*")
        val NAMESPACE = Regex("[a-zA-Z_][a-zA-Z0-9_]*")
        val PACKAGE = Regex("[a-z][a-z0-9]*([.][a-z][a-z0-9]*)*")
    }
}
