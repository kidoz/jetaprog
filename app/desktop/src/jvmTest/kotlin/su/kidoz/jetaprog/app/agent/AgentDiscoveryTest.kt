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
            setOf("claude", "codex", "zcode", "claude-agent-acp", "zcode-acp-server", "node", "npx")
                .map { bin.resolve(it).path }
        val rows =
            discoverAgentCatalog(
                bin.path,
                File.pathSeparator,
                emptyList(),
                files::contains,
                zcodeBin = null,
                claudeAdapter = "standalone",
                codexAdapter = "npm",
                zcodeAdapter = "bridge",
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
        ) = discoverAgentCatalog("/tools", ":", emptyList(), files::contains, null, claude, codex)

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
        val rows = discoverAgentCatalog(path = "/tools", fileExists = files::contains, zcodeBin = null)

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
        val launch = discoverInstalledAgents(path = "/tools", fileExists = files::contains, zcodeBin = null).single()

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
                file(bin, "zcode"),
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
                zcodeBin = null,
            )

        val retired = setOf("npx", "node", "claude-agent-acp", "codex-acp", "zcode-acp-server")
        assertEquals(emptySet(), probes.intersect(retired))
        assertEquals(listOf("claude", "codex", "grok", "kimi", "zcode"), found.map { it.id })
        assertEquals(AgentBackend.CLAUDE_NATIVE, found.first().backend)
        assertEquals(AgentBackend.CODEX_APP_SERVER, found[1].backend)
        assertEquals(listOf(file(bin, "codex")), found[1].command)
        assertEquals(listOf(file(bin, "grok"), "agent", "stdio"), found[2].command)
        assertEquals(listOf(file(bin, "kimi"), "acp"), found[3].command)
        assertEquals(AgentBackend.ZCODE_APP_SERVER, found[4].backend)
        assertEquals(listOf(file(bin, "zcode")), found[4].command)
        assertTrue(found[4].environment.isEmpty())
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
                zcodeBin = null,
            )

        assertEquals(listOf("grok", "kimi"), found.map { it.id })
        assertEquals(file("/usr/bin", "grok"), found.first().command.first())
        assertEquals(file("/opt/homebrew/bin", "kimi"), found[1].command.first())
    }

    @Test
    fun explicitZCodePathsTakePriorityAndRequireMatchingRuntimeFiles() {
        val bin = File("tools").absolutePath
        val executable = File("custom tools/zcode").absolutePath
        val cli = file(bin, "zcode")
        val files = setOf(executable, cli, "relative-cli")

        fun scan(
            path: String?,
            mode: String? = null,
        ) = zcodeCatalogEntry(path, mode, { name -> file(bin, name).takeIf(files::contains) }, files::contains)

        assertEquals(listOf(cli), scan(null).launch?.command)
        assertNull(scan("/missing").launch)
        assertNull(scan("relative-cli").launch)
        assertEquals(listOf(executable), scan(executable).launch?.command)
        assertNull(scan(executable, "desktop").launch)
    }

    @Test
    fun standaloneZCodeScriptsAreDisabledEvenWhenNodeIsInstalled() {
        val script = File("custom tools/zcode.cjs").absoluteFile
        val files = setOf(script.path, script.parentFile.resolve("provider/zcode-builtin.json").path)
        val row = zcodeCatalogEntry(script.path, null, { name -> file("/tools", name) }, files::contains)

        assertNull(row.launch)
        assertFalse(row.countsAsInstalled)
        assertEquals(ZCODE_RUNTIME_MISSING_DETAIL, row.detail)
    }

    @Test
    fun aDesktopExecutableUsesItsSiblingCliAndProviderConfiguration() {
        val root = File("Program Files/ZCode").absoluteFile
        val runtime = root.resolve("zcode.exe").path
        val meta = root.resolve("resources/glm/.node-bundle-meta.json").path
        val bundle = root.resolve("resources/glm/zcode.cjs").path
        val config = root.resolve("resources/config/provider/zcode-builtin.json").path
        val files = setOf(runtime, meta, bundle, config)
        val rows = discoverAgentCatalog(root.path, File.pathSeparator, emptyList(), files::contains, null)
        val launch = requireNotNull(rows.last().launch)
        assertEquals(listOf(runtime, bundle), launch.command)
        assertEquals("1", launch.environment["ELECTRON_RUN_AS_NODE"])
        assertEquals(config, launch.environment["ZCODE_BUILTIN_PROVIDER_CONFIG_FILE"])
    }

    @Test
    fun desktopBundleWorksWithoutNodeAndCanBeSelectedExplicitly() {
        val app = File("Example Apps/ZCode.app").absoluteFile
        val bin = app.resolve("Contents/MacOS/ZCode").path
        val script = app.resolve("Contents/Resources/glm/zcode.cjs").path
        val config = app.resolve("Contents/Resources/config/provider/zcode-builtin.json").path
        val meta = app.resolve("Contents/Resources/glm/.node-bundle-meta.json").path
        val files = mutableSetOf(bin, script, config, meta)

        fun scan(path: String) = zcodeCatalogEntry(path, "desktop", { null }, files::contains)
        val launch = requireNotNull(scan(app.path).launch)
        assertEquals(AgentBackend.ZCODE_APP_SERVER, launch.backend)
        assertEquals(listOf(bin, script), launch.command)
        assertEquals("1", launch.environment["ELECTRON_RUN_AS_NODE"])
        assertEquals(config, launch.environment["ZCODE_BUILTIN_PROVIDER_CONFIG_FILE"])
        assertEquals(launch, scan(bin).launch)
        assertEquals(launch, scan(script).launch)
        val helper = app.resolve("Contents/Frameworks/ZCode Helper.app/Contents/MacOS/ZCode Helper").path
        files.add(helper)
        listOf(app.path, bin, script).forEach { path ->
            assertEquals(launch.copy(command = listOf(helper, script)), scan(path).launch)
        }
        files.remove(config)
        assertNull(scan(app.path).launch)
        files.add(config)
        files.remove(meta)
        assertNull(scan(app.path).launch)
        files.remove(script)
        assertNull(scan(bin).launch)
    }

    @Test
    fun standardDesktopTakesPriorityAndNativeCanSelectThePathCli() {
        val root = File("/Applications/ZCode.app/Contents")
        val cli = file("/tools", "zcode")
        val files =
            setOf(
                cli,
                "/Applications/ZCode.app/Contents/Resources/glm/zcode.cjs",
                root.resolve("Resources/glm/.node-bundle-meta.json").path,
                root.resolve("Resources/config/provider/zcode-builtin.json").absolutePath,
                root.resolve("MacOS/ZCode").path,
            )

        fun scan(mode: String?) =
            discoverAgentCatalog("/tools", ":", emptyList(), files::contains, null, zcodeAdapter = mode).last()
        assertTrue(scan(null).detail.startsWith("ZCode Desktop"))
        assertEquals("1", scan(null).launch?.environment?.get("ELECTRON_RUN_AS_NODE"))
        assertEquals(listOf(cli), scan("native").launch?.command)
        assertEquals(scan(null).launch, scan("desktop").launch)
    }

    @Test
    fun aBlankSavedIdLaunchesClaudeAndAMissingIdDoesNotChangeAgent() {
        val claude = AgentLaunch("claude", "Claude", listOf("/bin/claude"))
        val grok = AgentLaunch(id = "grok", label = "Grok", command = listOf("/bin/grok", "agent", "stdio"))
        val fallback = AgentChoice().launch
        val installed = listOf(claude, grok)

        assertEquals(claude, defaultLaunch(null, installed, fallback))
        assertEquals(grok, defaultLaunch("grok", installed, fallback))
        assertEquals(claude, restoredLaunch(null, installed))
        assertEquals(claude, restoredLaunch("claude", installed))
        assertEquals(grok, restoredLaunch("grok", installed))
        assertNull(restoredLaunch("kimi", installed))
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
                "/Applications/ZCode.app/Contents/Resources/glm/zcode.cjs",
            )
        val rows =
            discoverAgentCatalog(
                path = "/opt/bin",
                pathSeparator = ":",
                extraDirectories = emptyList(),
                fileExists = files::contains,
                zcodeBin = null,
            )

        assertEquals(listOf("claude", "codex", "grok", "kimi", "zcode"), rows.map { it.id })
        assertEquals(file("/opt/bin", "claude"), rows[0].detail)
        assertTrue(rows[0].countsAsInstalled)
        assertEquals(AgentBackend.CLAUDE_NATIVE, rows[0].launch?.backend)
        assertEquals(CODEX_MISSING_DETAIL, rows[1].detail)
        assertEquals("${file("/opt/bin", "grok")} agent stdio", rows[2].detail)
        assertTrue(rows[2].countsAsInstalled)
        assertEquals(KIMI_MISSING_DETAIL, rows[3].detail)
        assertEquals(ZCODE_RUNTIME_MISSING_DETAIL, rows[4].detail)
        assertNull(rows[4].launch)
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
                zcodeBin = null,
            )

        val claude = rows.first()
        assertEquals(CLAUDE_MISSING_DETAIL, claude.detail)
        assertFalse(claude.warning)
        assertFalse(claude.countsAsInstalled)
        assertNull(claude.launch)
        assertEquals("App Server · ${file("/opt/bin", "codex")}", rows[1].detail)
        assertTrue(rows[1].countsAsInstalled)
        assertEquals(ZCODE_APP_MISSING_DETAIL, rows.last().detail)
    }

    private fun file(
        directory: String,
        name: String,
    ): String = File(directory, name).path
}
