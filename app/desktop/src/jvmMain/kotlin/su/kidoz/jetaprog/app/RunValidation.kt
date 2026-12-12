package su.kidoz.jetaprog.app

import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.RunConfiguration

/** Shared by the editor and every entry point, including previously saved configurations. */
internal val RunConfiguration.launchProblem: String?
    get() = type.unavailableReason ?: validationProblem

internal val RunConfiguration.validationProblem: String?
    get() = (settings as? ConfigurationSettings.Application)?.pathProblem

internal val ConfigurationSettings.Application.pathProblem: String?
    get() = if (executablePath.isBlank()) "Enter an executable path to run this application." else null

/** A stopped process has no exit code. Keep it distinct from a launch error (-1). */
internal const val CANCELLED_EXECUTION_EXIT_CODE: Int = Int.MIN_VALUE
