package su.kidoz.jetaprog.app.terminal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.CommandResolver
import su.kidoz.jetaprog.settings.model.TerminalProfile
import su.kidoz.jetaprog.settings.model.TerminalSettings
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

internal fun TerminalSettings.availableProfiles(detected: List<TerminalProfile>): List<TerminalProfile> {
    val saved = profiles.associateBy { it.id }
    return (listOf(TerminalProfile()) + detected + profiles).distinctBy { it.id }.map { saved[it.id] ?: it }
}

internal suspend fun detectTerminalProfiles(): List<TerminalProfile> =
    withContext(Dispatchers.IO) {
        val shells =
            if (TerminalProcessConfiguration.isWindows()) {
                windowsProfiles(System.getenv(), CommandResolver.resolve("pwsh.exe"), File::isFile, ::wslDistributions)
            } else {
                val paths =
                    listOfNotNull(System.getenv("SHELL")) +
                        listOf("/bin/zsh", "/bin/bash", "/bin/sh", "/usr/bin/fish", "/opt/homebrew/bin/fish")
                paths.distinct().filter { File(it).canExecute() }.map { path ->
                    val args = TerminalProcessConfiguration.shellCommands(shell = path).single().drop(1)
                    TerminalProfile("unix:$path", File(path).name, path, args.joinToString("\n"))
                }
            }
        val codex = codexTerminalProfile(TerminalProcessConfiguration.environment())
        if (codex == null) shells else shells + codex
    }

// Codex 0.179 checks TERM_PROGRAM for "kitty" before trying a graphics query.
// Limit the compatibility hint to the dedicated profile, preserving the identity of ordinary shells.
internal fun codexTerminalProfile(environment: Map<String, String>): TerminalProfile? {
    val path = environment.entries.firstOrNull { it.key.equals("PATH", ignoreCase = true) }?.value ?: return null
    val name = if (TerminalProcessConfiguration.isWindows()) "codex.exe" else "codex"
    val executable =
        path
            .split(File.pathSeparatorChar)
            .asSequence()
            .map { File(it.trim('"')) }
            .filter { it.isAbsolute }
            .map { File(it, name) }
            .firstOrNull { it.isFile && it.canExecute() } ?: return null
    return TerminalProfile(
        id = "codex",
        name = "Codex",
        executable = executable.path,
        // A shared server can outlive the terminal and keep JetaProg in the macOS Dock.
        arguments = "--no-daemon",
        environment = "TERM_PROGRAM=JetaProg-kitty-graphics",
    )
}

internal fun windowsProfiles(
    environment: Map<String, String>,
    pwsh: String,
    exists: (File) -> Boolean,
    distributions: (File) -> List<String>,
): List<TerminalProfile> =
    buildList {
        fun env(key: String) = environment.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
        val system = File(env("SystemRoot") ?: "C:\\Windows", "System32")
        val powershell = File(system, "WindowsPowerShell/v1.0/powershell.exe")
        val cmd = File(system, "cmd.exe")
        if (pwsh != "pwsh.exe" && exists(File(pwsh))) {
            add(TerminalProfile("pwsh", "PowerShell 7", pwsh, "-NoLogo"))
        }
        if (exists(powershell)) add(TerminalProfile("powershell", "Windows PowerShell", powershell.path, "-NoLogo"))
        if (exists(cmd)) add(TerminalProfile("cmd", "Command Prompt", cmd.path))
        val gitRoots =
            listOfNotNull(
                env("ProgramFiles")?.let { File(it, "Git") },
                env("LOCALAPPDATA")?.let { File(it, "Programs/Git") },
                env("USERPROFILE")?.let { File(it, "scoop/apps/git/current") },
                env("SCOOP")?.let { File(it, "apps/git/current") },
            ) + env("PATH").orEmpty().split(';').mapNotNull { File(it.trim('"')).parentFile }
        gitRoots.firstOrNull { exists(File(it, "cmd/git.exe")) && exists(File(it, "bin/bash.exe")) }?.let {
            add(TerminalProfile("git-bash", "Git Bash", File(it, "bin/bash.exe").path, "--login\n-i"))
        }
        val wsl = File(system, "wsl.exe")
        if (exists(wsl)) {
            distributions(wsl).forEach { name ->
                add(TerminalProfile("wsl:$name", "WSL — $name", wsl.path, "--distribution\n$name"))
            }
        }
    }

private fun wslDistributions(wsl: File): List<String> {
    try {
        val process =
            ProcessBuilder(wsl.path, "--list", "--quiet")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
        process.outputStream.close()
        process.inputStream.use { input ->
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return emptyList()
            }
            if (process.exitValue() != 0) return emptyList()
            val bytes = input.readBytes()
            val charset = if (0.toByte() in bytes) Charsets.UTF_16LE else Charsets.UTF_8
            return bytes
                .toString(charset)
                .removePrefix("\uFEFF")
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }
    } catch (_: IOException) {
        return emptyList()
    }
}
