package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.acp.client.StdioAcpTransport
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.platform.PlatformType
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentDiscoveryTest {
    @Test
    fun retiredAdapterOverridesCannotLaunchExternalToolsOrSwitchBackends() {
        val bin = File("tools").absoluteFile
        val files =
            setOf("claude", "codex", "claude-agent-acp", "node", "npx")
                .map { bin.resolve(it).path }
        val rows =
            discoverAgentCatalog(
                bin.path,
                File.pathSeparator,
                emptyList(),
                files::contains,
                claudeAdapter = "standalone",
                codexAdapter = "npm",
            )

        assertTrue(rows.installedLaunches().isEmpty())
        assertTrue(rows.all { it.launch == null })
    }

    @Test
    fun claudeAndCodexUseBuiltInAdaptersAndRejectNpmOverrides() {
        val files = setOf(file("/tools", "codex"), file("/tools", "claude"))

        fun scan(
            claude: String?,
            codex: String?,
        ) = discoverAgentCatalog("/tools", ":", emptyList(), files::contains, claude, codex)

        val native = scan(null, null)[1].launch!!
        assertEquals("codex", native.id)
        assertEquals(AgentBackend.CODEX_APP_SERVER, native.backend)
        assertEquals(listOf(file("/tools", "codex")), native.command)
        assertEquals(AgentBackend.CLAUDE_NATIVE, scan("native", null).first().launch?.backend)
        val selected = scan("text", "native")
        assertEquals(AgentBackend.CLAUDE_TEXT, selected.first().launch?.backend)
        assertEquals(native, selected[1].launch)
        assertTrue(scan("npm", "npm").take(2).all { it.launch == null })
        assertEquals(AgentBackend.CLAUDE_NATIVE, scan(null, null).first().launch?.backend)
    }

    @Test
    fun platformFallbacksUseAbsoluteUserDirectories() {
        val home = File("Example User").absoluteFile
        val appData = home.resolve("AppData/Roaming")
        val local = home.resolve(".local/bin").path
        assertEquals(
            listOf(local, appData.resolve("npm").path),
            extraAgentDirectories(PlatformType.WINDOWS, home.path, appData.path),
        )
        assertTrue(extraAgentDirectories(PlatformType.WINDOWS, "", "relative").isEmpty())
        val linux = extraAgentDirectories(PlatformType.LINUX, home.path, null)
        assertTrue(local in linux)
        assertTrue("/home/linuxbrew/.linuxbrew/bin" in linux)
    }

    @Test
    fun nativeClaudeIsFoundWhenTheDesktopPathOmitsTheUserBin() {
        val bin = File(System.getProperty("user.home"), ".local/bin").path
        val claude = file(bin, if (File.separatorChar == '\\') "claude.exe" else "claude")
        val files = setOf(claude, file(bin, "kimi"))
        val rows = discoverAgentCatalog(path = "/tools", fileExists = files::contains)

        val row = rows.first { it.id == "claude" }
        assertEquals(claude, row.detail)
        assertTrue(row.countsAsInstalled)
        assertFalse(row.warning)
        assertEquals(AgentBackend.CLAUDE_NATIVE, row.launch?.backend)
        assertEquals(listOf(claude), row.launch?.command)
        assertEquals(listOf("claude", "kimi"), rows.installedLaunches().map { it.id })
    }

    @Test
    fun pathTakesPrecedenceOverTheUserBinForDiscoveryAndLaunch() {
        val bin = File(System.getProperty("user.home"), ".local/bin").path
        val cli = file("/tools", "claude")
        val files = setOf(cli, file(bin, "claude"))
        val launch = discoverInstalledAgents(path = "/tools", fileExists = files::contains).single()

        assertEquals(listOf(cli), launch.command)
        if (File.pathSeparatorChar == ':') {
            val config = StdioAgentConfig(launch.command, "/project").withAgentSearchPath("/tools")
            val directories = config.environment.getValue("PATH").split(File.pathSeparator)
            assertEquals("/tools", directories.first())
            assertTrue(bin in directories)
        }
    }

    @Test
    fun agentScriptsCanFindTheirInterpreterOutsideTheGuiPath() {
        if (File.pathSeparatorChar != ':') return
        val bin = createTempDirectory("agent-bin").toFile()
        try {
            val script = File(bin, "kimi")
            script.writeText("#!/usr/bin/env test-interpreter\n")
            assertTrue(script.setExecutable(true))
            val interpreter = File(bin, "test-interpreter")
            interpreter.writeText("#!/bin/sh\necho ready\n")
            assertTrue(interpreter.setExecutable(true))
            val guiPath = "/usr/bin:/bin:/usr/sbin:/sbin"
            val program = script.absolutePath
            val config =
                StdioAgentConfig(listOf(program, "acp"), environment = mapOf("AGENT_MODE" to "test"))
                    .withAgentSearchPath(guiPath, listOf(bin.path, "/usr/bin"))
            assertEquals("$guiPath:${bin.path}", config.environment["PATH"])
            assertEquals("test", config.environment["AGENT_MODE"])
            assertEquals(listOf(script.absolutePath, "acp"), config.command)
            runBlocking {
                val transport = StdioAcpTransport(config)
                try {
                    transport.start()
                    assertEquals("ready", withTimeout(5_000) { transport.incoming.first() })
                } finally {
                    transport.close()
                }
            }
        } finally {
            bin.deleteRecursively()
        }
    }

    @Test
    fun explicitAgentPathTakesPrecedenceOverDiscovery() {
        val config = StdioAgentConfig(listOf("/custom/agent"), environment = mapOf("PATH" to "/custom"))
        assertEquals(config, config.withAgentSearchPath("/usr/bin"))
    }

    @Test
    fun installedAgentsKeepTheRecipeOrderAndAbsolutePaths() {
        val bin = File("provider tools").absolutePath
        val files =
            setOf(
                file(bin, "claude"),
                file(bin, "codex"),
                file(bin, "grok"),
                file(bin, "kimi"),
            )
        val probes = mutableSetOf<String>()
        val found =
            discoverInstalledAgents(
                path = bin,
                pathSeparator = File.pathSeparator,
                extraDirectories = listOf("/opt/homebrew/bin"),
                fileExists = { candidate ->
                    probes.add(File(candidate).nameWithoutExtension)
                    candidate in files
                },
            )

        val retired = setOf("npx", "node", "claude-agent-acp", "codex-acp")
        assertEquals(emptySet(), probes.intersect(retired))
        assertEquals(listOf("claude", "codex", "grok", "kimi"), found.map { it.id })
        assertEquals(AgentBackend.CLAUDE_NATIVE, found.first().backend)
        assertEquals(AgentBackend.CODEX_APP_SERVER, found[1].backend)
        assertEquals(listOf(file(bin, "codex")), found[1].command)
        assertEquals(listOf(file(bin, "grok"), "agent", "stdio"), found[2].command)
        assertEquals(listOf(file(bin, "kimi"), "acp"), found[3].command)
        assertTrue(found.all { it.environment.isEmpty() })
    }

    @Test
    fun pathWinsAndHomebrewFillsWhatPathMisses() {
        val files =
            setOf(file("/usr/bin", "grok"), file("/opt/homebrew/bin", "grok"), file("/opt/homebrew/bin", "kimi"))
        val found =
            discoverInstalledAgents(
                path = "/usr/bin",
                pathSeparator = ":",
                extraDirectories = listOf("/opt/homebrew/bin", "/usr/local/bin"),
                fileExists = files::contains,
            )

        assertEquals(listOf("grok", "kimi"), found.map { it.id })
        assertEquals(file("/usr/bin", "grok"), found.first().command.first())
        assertEquals(file("/opt/homebrew/bin", "kimi"), found[1].command.first())
    }

    @Test
    fun aBlankSavedIdLaunchesClaudeAndAMissingIdDoesNotChangeAgent() {
        val claude = AgentLaunch("claude", "Claude", listOf("/bin/claude"))
        val grok = AgentLaunch(id = "grok", label = "Grok", command = listOf("/bin/grok", "agent", "stdio"))
        val fallback = AgentChoice().launch
        val installed = listOf(claude, grok)

        assertEquals(claude, defaultLaunch(null, installed, fallback))
        assertEquals(grok, defaultLaunch("grok", installed, fallback))
        assertEquals(claude, defaultLaunch("retired", installed, fallback))
        assertEquals(claude, restoredLaunch(null, installed))
        assertEquals(claude, restoredLaunch("claude", installed))
        assertEquals(grok, restoredLaunch("grok", installed))
        assertNull(restoredLaunch("kimi", installed))
        assertNull(restoredLaunch("retired", installed))
        assertNull(restoredLaunch(null, listOf(grok)))
        assertEquals("Kimi", agentLabel("kimi"))
        assertEquals("Kimi is not installed.", agentUnavailableNotice("Kimi"))
    }

    @Test
    fun catalogKeepsEveryAgentAndDescribesWhatTheScanFound() {
        val files =
            setOf(
                file("/opt/bin", "claude"),
                file("/opt/bin", "grok"),
            )
        val rows =
            discoverAgentCatalog(
                path = "/opt/bin",
                pathSeparator = ":",
                extraDirectories = emptyList(),
                fileExists = files::contains,
            )

        assertEquals(listOf("claude", "codex", "grok", "kimi"), rows.map { it.id })
        assertEquals(file("/opt/bin", "claude"), rows[0].detail)
        assertTrue(rows[0].countsAsInstalled)
        assertEquals(AgentBackend.CLAUDE_NATIVE, rows[0].launch?.backend)
        assertEquals(CODEX_MISSING_DETAIL, rows[1].detail)
        assertEquals("${file("/opt/bin", "grok")} agent stdio", rows[2].detail)
        assertTrue(rows[2].countsAsInstalled)
        assertEquals(KIMI_MISSING_DETAIL, rows[3].detail)
        assertNull(rows[3].launch)
    }

    @Test
    fun aMissingClaudeRowIsDisabledEvenWithNpxInstalled() {
        val files = setOf(file("/opt/bin", "npx"), file("/opt/bin", "claude-agent-acp"), file("/opt/bin", "codex"))
        val rows =
            discoverAgentCatalog(
                path = "/opt/bin",
                pathSeparator = ":",
                extraDirectories = emptyList(),
                fileExists = files::contains,
            )

        val claude = rows.first()
        assertEquals(CLAUDE_MISSING_DETAIL, claude.detail)
        assertFalse(claude.warning)
        assertFalse(claude.countsAsInstalled)
        assertNull(claude.launch)
        assertEquals("App Server · ${file("/opt/bin", "codex")}", rows[1].detail)
        assertTrue(rows[1].countsAsInstalled)
    }

    private fun file(
        directory: String,
        name: String,
    ): String = File(directory, name).path
}
