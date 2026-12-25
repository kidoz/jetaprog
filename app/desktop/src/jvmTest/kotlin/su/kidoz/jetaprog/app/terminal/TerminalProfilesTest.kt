package su.kidoz.jetaprog.app.terminal

import su.kidoz.jetaprog.settings.model.TerminalSettings
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TerminalProfilesTest {
    @Test
    fun detectsInstalledShellsAndKeepsWslDistributionNamesIntact() {
        val profiles =
            windowsProfiles(
                mapOf("SystemRoot" to "windows", "ProgramFiles" to "programs"),
                "tools/pwsh.exe",
                exists = { it.name != "powershell.exe" },
                distributions = { listOf("Ubuntu", "My distro") },
            )
        assertEquals(listOf("pwsh", "cmd", "git-bash", "wsl:Ubuntu", "wsl:My distro"), profiles.map { it.id })
        assertEquals(File("programs/Git/bin/bash.exe").path, profiles[2].executable)
        assertEquals("--distribution\nMy distro", profiles.last().arguments)
        val custom = profiles[1].copy(directory = "work")
        val available = TerminalSettings().withProfile(custom).availableProfiles(profiles)
        assertEquals(listOf(custom), available.filter { it.id == "cmd" })
    }

    @Test
    fun detectedCodexProfileEnablesGraphicsAndSkipsTheSharedDaemon() {
        val dir = Files.createTempDirectory("terminal profile").toFile()
        val name = if (TerminalProcessConfiguration.isWindows()) "codex.exe" else "codex"
        val file = File(dir, name)
        try {
            val environment = mapOf("PATH" to dir.path)
            assertNull(codexTerminalProfile(environment))
            file.createNewFile()
            file.setExecutable(true)
            val profile = checkNotNull(codexTerminalProfile(environment))
            assertEquals(file.path, profile.executable)
            assertEquals("--no-daemon", profile.arguments)
            val launch = TerminalProcessConfiguration.environment(environment, overrides = profile.environment)
            assertEquals("JetaProg-kitty-graphics", launch["TERM_PROGRAM"])
            assertEquals("JetaProg", TerminalProcessConfiguration.environment(environment)["TERM_PROGRAM"])
            val custom = profile.copy(arguments = "--no-alt-screen", environment = "TERM_PROGRAM=custom")
            val profiles = TerminalSettings().withProfile(custom).availableProfiles(listOf(profile))
            assertEquals(custom, profiles.single { it.id == profile.id })
        } finally {
            file.delete()
            dir.delete()
        }
    }

    @Test
    fun unavailableShellsAreOmitted() {
        val profiles = windowsProfiles(emptyMap(), "pwsh.exe", { false }, { error("No WSL installed") })
        assertEquals(emptyList(), profiles)
    }
}
