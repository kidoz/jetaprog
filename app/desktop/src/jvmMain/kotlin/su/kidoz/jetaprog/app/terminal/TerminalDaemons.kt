package su.kidoz.jetaprog.app.terminal

import java.io.File
import kotlin.io.path.createTempDirectory

/** Apply defaults to this PTY only. Explicit client options and remote sessions take precedence. */
internal fun avoidTerminalDaemons(
    command: List<String>,
    environment: MutableMap<String, String>,
): List<String> {
    val windows = TerminalProcessConfiguration.isWindows()
    val key = environment.keys.firstOrNull { it.equals("GRADLE_OPTS", ignoreCase = windows) } ?: "GRADLE_OPTS"
    val options = environment[key].orEmpty()
    if ("-Dorg.gradle.daemon=" !in options) {
        environment[key] = if (options.isBlank()) SINGLE_USE else "$options $SINGLE_USE"
    }

    val executable = File(command.first()).name.lowercase().removeSuffix(".exe")
    val args = command.drop(1)
    if (executable == "codex" && args.none { it == "--no-daemon" || it == "--remote" || it.startsWith("--remote=") }) {
        return listOf(command.first(), "--no-daemon") + args
    }
    // Never inject a function into scripts or replace a profile's explicit startup command.
    if (args.any { it !in setOf("-l", "--login", "-i") }) return command
    when (executable) {
        "bash" -> {
            val hook = environment["PROMPT_COMMAND"].orEmpty()
            environment["PROMPT_COMMAND"] = listOf(hook, installCodex).filter(String::isNotEmpty).joinToString("\n")
        }

        "zsh" -> {
            val original = environment.put("ZDOTDIR", zshStartup.path)
            if (original == null) environment.remove(ORIGINAL_ZDOTDIR) else environment[ORIGINAL_ZDOTDIR] = original
        }
    }
    return command
}

private const val SINGLE_USE = "-Dorg.gradle.daemon=false"
private const val ORIGINAL_ZDOTDIR = "JETAPROG_ORIGINAL_ZDOTDIR"

// Resolve the executable through the shell's final PATH, preserving argument boundaries and exit status.
private val installCodex =
    $$"""
    if ! typeset -f codex >/dev/null && ! alias codex >/dev/null 2>&1; then
        function codex {
            local arg
            for arg in "$@"; do
                case "$arg" in
                    --no-daemon|--remote|--remote=*) command codex "$@"; return ;;
                esac
            done
            command codex --no-daemon "$@"
        }
    fi
    """.trimIndent()

// Zsh loads .zshenv first. Restore ZDOTDIR before loading any user files so login and history work normally.
private val zshStartup by lazy {
    val directory = createTempDirectory("jetaprog-zsh").toFile()
    directory.deleteOnExit()
    val startup = directory.resolve(".zshenv")
    startup.deleteOnExit()
    startup.writeText(
        $$"""
        if (( ${+JETAPROG_ORIGINAL_ZDOTDIR} )); then
            export ZDOTDIR="$JETAPROG_ORIGINAL_ZDOTDIR"
        else
            unset ZDOTDIR
        fi
        unset JETAPROG_ORIGINAL_ZDOTDIR
        if [[ -r "${ZDOTDIR-$HOME}/.zshenv" ]]; then
            source "${ZDOTDIR-$HOME}/.zshenv"
        fi
        """.trimIndent() + "\n" + installCodex,
    )
    directory
}
