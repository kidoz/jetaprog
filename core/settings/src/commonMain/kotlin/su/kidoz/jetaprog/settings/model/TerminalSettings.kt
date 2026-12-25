package su.kidoz.jetaprog.settings.model

import kotlinx.serialization.Serializable

/** Machine-local choices for newly opened terminal sessions. */
@Serializable
public data class TerminalSettings(
    val defaultProfileId: String = TerminalProfile.AUTOMATIC,
    val profiles: List<TerminalProfile> = emptyList(),
    val useConPty: Boolean = true,
    val options: TerminalOptions = TerminalOptions(),
) {
    public fun defaultProfile(): TerminalProfile =
        profiles.firstOrNull { it.id == defaultProfileId } ?: TerminalProfile()

    public fun withProfile(profile: TerminalProfile): TerminalSettings {
        val index = profiles.indexOfFirst { it.id == profile.id }
        val next = if (index < 0) profiles + profile else profiles.toMutableList().apply { set(index, profile) }
        return copy(profiles = next)
    }

    public fun issue(): String? {
        if (options.scrollbackLines !in 0..100_000) return "Scrollback must be between 0 and 100,000 lines."
        for (profile in profiles) {
            if (profile.name.isBlank()) return "Enter a profile name."
            if (profile.id != TerminalProfile.AUTOMATIC &&
                profile.executable
                    .trim()
                    .removeSurrounding("\"")
                    .isBlank()
            ) {
                return "Choose an executable for ${profile.name}."
            }
            val entries = profile.environment.lines().filter { it.isNotBlank() }
            if (entries.any { !it.contains('=') || it.substringBefore('=').isBlank() }) {
                return "Use NAME=value for each environment variable in ${profile.name}."
            }
            val fields = listOf(profile.executable, profile.arguments, profile.directory, profile.environment)
            if (fields.any { '\u0000' in it }) return "Remove null characters from ${profile.name}."
        }
        return null
    }
}

@Serializable
public enum class TerminalCursor {
    BLOCK,
    BAR,
    UNDERLINE,
}

@Serializable
public enum class TerminalTabTitle {
    AUTOMATIC,
    APPLICATION_TITLE,
    RUNNING_PROGRAM,
    SHELL_AND_DIRECTORY,
}

@Serializable
public data class TerminalOptions(
    val scrollbackLines: Int = 10_000,
    val cursor: TerminalCursor = TerminalCursor.BLOCK,
    val blinkCursor: Boolean = false,
    val useEditorFont: Boolean = true,
    val copyOnSelection: Boolean = false,
    val pasteOnRightClick: Boolean = false,
    val ctrlCopy: Boolean = false,
    val ctrlPaste: Boolean = false,
    val confirmClose: Boolean = true,
    val shellIntegration: Boolean = true,
    val tabTitle: TerminalTabTitle = TerminalTabTitle.AUTOMATIC,
    /** Request single-use Gradle builds and local Codex sessions in new terminals. */
    val avoidDaemons: Boolean = false,
)

/** One argument or environment entry per line preserves spaces, quotes and Windows paths. */
@Serializable
public data class TerminalProfile(
    val id: String = AUTOMATIC,
    val name: String = "Automatic",
    val executable: String = "",
    val arguments: String = "",
    val directory: String = "",
    val environment: String = "",
) {
    public companion object {
        public const val AUTOMATIC: String = "auto"
    }
}
