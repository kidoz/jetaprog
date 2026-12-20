package su.kidoz.jetaprog.app.build

import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import java.io.File

/** Reuse compatible launch settings without changing the saved startup project or toolbar selection. */
internal data class CSharpApplication(
    val label: String,
    val run: ConfigurationSettings.DotNetRun,
    val debug: ConfigurationSettings.DotNetDebug,
) {
    fun configuration(debugging: Boolean): RunConfiguration =
        RunConfiguration(
            ConfigurationId.generate(),
            label,
            if (debugging) ConfigurationType.DOTNET_DEBUG else ConfigurationType.DOTNET_RUN,
            isTemporary = true,
            settings = if (debugging) debug else run,
        )
}

internal fun DotNetTarget.launchLabel(root: String): String =
    listOfNotNull(File(path).relativeToOrSelf(File(root)).path, framework).joinToString(" · ")

internal fun DotNetTarget.applications(
    root: String,
    directory: String,
    state: ConfigurationState,
): List<CSharpApplication> {
    fun matches(
        project: String?,
        tfm: String?,
    ): Boolean =
        project != null && File(root).resolve(project).normalize() == File(path).normalize() &&
            (tfm.isNullOrBlank() || tfm == framework)

    val runs =
        state.configurations.filter {
            val run = it.settings as? ConfigurationSettings.DotNetRun ?: return@filter false
            matches(run.projectPath, run.targetFramework)
        }
    val debug =
        state.configurations.filter {
            val settings = it.settings as? ConfigurationSettings.DotNetDebug ?: return@filter false
            settings.programPath.isNullOrBlank() && matches(settings.projectPath, settings.targetFramework)
        }
    val preferred = runs.singleOrNull { it.id == state.activeConfigurationId }
    val selectedDebug = debug.singleOrNull { it.id == state.activeConfigurationId } ?: debug.singleOrNull()
    val choices = preferred?.let { listOf(it) } ?: runs
    return choices.ifEmpty { listOf(null) }.map { config ->
        val run =
            (
                config?.settings as? ConfigurationSettings.DotNetRun
                    ?: ConfigurationSettings.DotNetRun(workingDirectory = directory)
            ).copy(projectPath = path, targetFramework = framework)
        val debugSettings =
            (selectedDebug?.settings as? ConfigurationSettings.DotNetDebug)
                ?.copy(projectPath = path, targetFramework = framework)
                ?: ConfigurationSettings.DotNetDebug(
                    projectPath = path,
                    targetFramework = framework,
                    configuration = run.configuration,
                    programArguments = run.programArguments,
                    workingDirectory = run.workingDirectory,
                    environment = run.environment,
                )
        val suffix = if (runs.size > 1) config?.name else run.launchProfile
        CSharpApplication(listOfNotNull(launchLabel(root), suffix).joinToString(" · "), run, debugSettings)
    }
}
