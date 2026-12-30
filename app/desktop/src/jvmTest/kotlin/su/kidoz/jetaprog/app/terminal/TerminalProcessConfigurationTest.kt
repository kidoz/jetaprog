package su.kidoz.jetaprog.app.terminal

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TerminalProcessConfigurationTest {
    @Test
    fun integrationPreservesExplicitScriptsAndExistingPromptHooks() {
        val script = listOf("pwsh.exe", "-File", "my startup.ps1")
        val env = mutableMapOf("Prompt" to "my prompt", "PROMPT_COMMAND" to "my hook")
        assertEquals(script, integrateShell(script, env))
        integrateShell(listOf("cmd.exe"), env)
        integrateShell(listOf("bash", "-l"), env)
        assertEquals(mapOf("Prompt" to "my prompt", "PROMPT_COMMAND" to "my hook"), env)
    }

    @Test
    fun profileEnvironmentOverridesWindowsKeysInPlaceAndPreservesEquals() {
        val env =
            TerminalProcessConfiguration.environment(
                mapOf("Path" to "a"),
                "Windows 11",
                "PATH=b\nEMPTY=\nVALUE=one=two",
            )
        assertEquals("b", env["Path"])
        assertTrue("PATH" !in env)
        assertEquals("", env["EMPTY"])
        assertEquals("one=two", env["VALUE"])
    }

    @Test
    fun zshStartsAsLoginShellOnUnix() {
        val command =
            TerminalProcessConfiguration.shellCommands(
                osName = "Mac OS X",
                shell = "/bin/zsh",
                comspec = null,
            )

        assertEquals(listOf("/bin/zsh", "-l"), command.single())
    }

    @Test
    fun fishStartsAsLoginShellOnUnix() {
        val command =
            TerminalProcessConfiguration.shellCommands(
                osName = "Linux",
                shell = "/usr/local/bin/fish",
                comspec = null,
            )

        assertEquals(listOf("/usr/local/bin/fish", "--login"), command.single())
    }

    @Test
    fun windowsPrefersPowerShellThenWindowsPowerShellThenCmd() {
        val commands =
            TerminalProcessConfiguration.shellCommands(
                osName = "Windows 11",
                shell = "/bin/zsh",
                comspec = "C:\\Windows\\System32\\cmd.exe",
                systemRoot = "C:\\Windows",
                resolve = { "C:\\Program Files\\PowerShell\\7\\$it" },
            )

        assertEquals(
            listOf(
                listOf("C:\\Program Files\\PowerShell\\7\\pwsh.exe", "-NoLogo"),
                listOf("C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe", "-NoLogo"),
                listOf("C:\\Windows\\System32\\cmd.exe"),
            ),
            commands,
        )
    }

    @Test
    fun windowsFallsBackToCmdWithoutPowerShellPaths() {
        val commands =
            TerminalProcessConfiguration.shellCommands(
                osName = "Windows 11",
                comspec = null,
                systemRoot = null,
                resolve = { it },
            )

        assertEquals(listOf("cmd.exe"), commands.single())
    }

    @Test
    fun windowsRespectsCustomCommandProcessor() {
        val commands =
            TerminalProcessConfiguration.shellCommands(
                osName = "Windows 11",
                comspec = "custom.exe",
                systemRoot = "C:\\Windows",
                resolve = { it },
            )
        assertEquals(listOf("custom.exe"), commands.first())
        assertEquals(listOf("C:\\Windows\\System32\\cmd.exe"), commands.last())
    }

    @Test
    fun explicitShellTakesPriorityAndPathsWithSpacesRemainOneArgument() {
        val commands =
            TerminalProcessConfiguration.shellCommands(
                osName = "Windows 11",
                configuredShell = "\"C:\\Program Files\\Git\\bin\\bash.exe\"",
                comspec = "D:\\Custom\\cmd.exe",
                systemRoot = "C:\\Windows",
                resolve = { it },
            )
        assertEquals(listOf("C:\\Program Files\\Git\\bin\\bash.exe"), commands.first())
        assertEquals(listOf("D:\\Custom\\cmd.exe"), commands[1])
        assertEquals(listOf("C:\\Windows\\System32\\cmd.exe"), commands.last())
    }

    @Test
    fun explicitCmdUsesSystemDirectoryOnceEvenWithoutComspec() {
        val commands =
            TerminalProcessConfiguration.shellCommands(
                osName = "Windows 11",
                configuredShell = "CMD.EXE",
                comspec = null,
                systemRoot = "C:\\Windows",
                resolve = { it },
            )
        assertEquals(listOf("C:\\Windows\\System32\\cmd.exe"), commands.first())
        assertEquals(2, commands.size)
    }

    @Test
    fun missingComspecUsesSystemCmdAfterWindowsPowerShell() {
        val commands =
            TerminalProcessConfiguration.shellCommands(
                osName = "Windows 11",
                comspec = null,
                systemRoot = "C:\\Windows",
                resolve = { it },
            )
        assertEquals(listOf("C:\\Windows\\System32\\cmd.exe"), commands.last())
        assertEquals("-NoLogo", commands.first().last())
    }

    @Test
    fun windowsKeepsTheOriginalPathWithoutAddingASecondPathVariable() {
        val path = "C:\\Windows\\System32;C:\\Tools"
        val environment = TerminalProcessConfiguration.environment(mapOf("Path" to path), osName = "Windows 11")
        assertEquals(mapOf("Path" to path), environment.filterKeys { it.equals("PATH", ignoreCase = true) })
    }

    @Test
    fun environmentSetsTerminalTypeAndAugmentsPath() {
        val environment =
            TerminalProcessConfiguration.environment(
                osName = "Linux",
                source =
                    mapOf(
                        "PATH" to "/custom/bin",
                        "TERM" to "dumb",
                    ),
            )
        val pathEntries = environment.getValue("PATH").split(File.pathSeparatorChar)

        assertEquals("xterm-256color", environment["TERM"])
        assertEquals("truecolor", environment["COLORTERM"])
        assertEquals("/custom/bin", pathEntries.first())
        assertTrue("/opt/homebrew/bin" in pathEntries)
        assertTrue("/usr/local/bin" in pathEntries)
    }

    @Test
    fun regularTabsAdvertiseCodexPreviewsUnlessTheProfileOverridesTheTerminal() {
        for (os in listOf("Mac OS X", "Linux", "Windows 11")) {
            val key = if (os == "Windows 11") "Term_Program" else "TERM_PROGRAM"
            val source = mapOf(key to "other", "TERM" to "xterm-256color")
            val regular = TerminalProcessConfiguration.environment(source, os)
            assertEquals("JetaProg-kitty-graphics", regular["TERM_PROGRAM"])
            assertEquals(1, regular.keys.count { it.equals("TERM_PROGRAM", ignoreCase = true) })
            assertEquals("xterm-256color", regular["TERM"])
            val custom = TerminalProcessConfiguration.environment(source, os, "TERM_PROGRAM=custom")
            assertEquals("custom", custom["TERM_PROGRAM"])
        }
    }
}
