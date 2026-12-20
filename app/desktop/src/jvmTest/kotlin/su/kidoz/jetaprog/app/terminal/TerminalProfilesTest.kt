package su.kidoz.jetaprog.app.terminal

import su.kidoz.jetaprog.settings.model.TerminalSettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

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
    fun unavailableShellsAreOmitted() {
        val profiles = windowsProfiles(emptyMap(), "pwsh.exe", { false }, { error("No WSL installed") })
        assertEquals(emptyList(), profiles)
    }
}
