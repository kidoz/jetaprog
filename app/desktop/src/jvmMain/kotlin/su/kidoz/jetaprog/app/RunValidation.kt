package su.kidoz.jetaprog.app

import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.execution.cargoProblem
import su.kidoz.jetaprog.configuration.pythonProblem
import su.kidoz.jetaprog.configuration.tomcatProblem

/** Shared by the editor and every entry point, including previously saved configurations. */
internal val RunConfiguration.launchProblem: String?
    get() = type.unavailableReason ?: validationProblem

internal val RunConfiguration.validationProblem: String?
    get() =
        (settings as? ConfigurationSettings.Application)?.pathProblem ?: settings.pythonProblem
            ?: settings.cargoProblem ?: settings.tomcatProblem()

internal fun RunConfiguration.nameProblem(configurations: List<RunConfiguration>): String? =
    when {
        name.isBlank() -> "Enter a configuration name."
        configurations.any { it.id != id && it.name == name } -> "This name is already in use. Choose another name."
        else -> null
    }

internal val ConfigurationSettings.Application.pathProblem: String?
    get() = if (executablePath.isBlank()) "Enter an executable path to run this application." else null

/** A stopped process has no exit code. Keep it distinct from a launch error (-1). */
internal const val CANCELLED_EXECUTION_EXIT_CODE: Int = Int.MIN_VALUE
