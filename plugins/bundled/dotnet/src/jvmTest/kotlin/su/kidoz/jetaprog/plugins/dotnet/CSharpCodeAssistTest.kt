package su.kidoz.jetaprog.plugins.dotnet

import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CSharpCodeAssistTest {
    private fun documentOf(
        text: String,
        languageId: LanguageId = LanguageId.CSHARP,
    ): TextDocument =
        object : TextDocument {
            override val uri =
                su.kidoz.jetaprog.editor.document.DocumentUri
                    .fromPath("/tmp/Demo.cs")
            override val fileName = "Demo.cs"
            override val languageId = languageId
            override val version = 1
            override val isDirty = true
            override val isUntitled = false
            override val lineCount = text.count { it == '\n' } + 1

            override fun getText(): String = text

            override fun getText(range: su.kidoz.jetaprog.common.text.TextRange): String {
                val start = offsetAt(range.start)
                val end = offsetAt(range.end)
                return text.substring(start, end)
            }

            override fun getLine(lineNumber: Int): String = text.lines().getOrElse(lineNumber) { "" }

            override fun offsetAt(position: TextPosition): Int {
                val lines = text.lines()
                var total = 0
                for (i in 0 until position.line) total += lines.getOrElse(i) { "" }.length + 1
                return (total + position.column).coerceIn(0, text.length)
            }

            override fun positionAt(offset: Int): TextPosition {
                val safe = offset.coerceIn(0, text.length)
                val before = text.take(safe)
                val line = before.count { it == '\n' }
                val lastNl = before.lastIndexOf('\n')
                return TextPosition(line, safe - lastNl - 1)
            }

            override suspend fun save(): Boolean = true
        }

    private fun applyEdit(
        text: String,
        edit: su.kidoz.jetaprog.plugins.api.services.TextEdit,
        doc: TextDocument,
    ): String {
        val start = doc.offsetAt(edit.range.start)
        val end = doc.offsetAt(edit.range.end)
        return text.substring(0, start) + edit.newText + text.substring(end)
    }

    @Test
    fun addUsingInsertsSortedPositionAndSkipsAlreadyImportedOrLocalTypes() {
        val source = "using System;\n\nnamespace Demo;\n\npublic class Foo { List<string> items; Task t; }\n"
        val doc = documentOf(source)
        val pos = TextPosition(4, 23)
        val actions = CSharpCodeAssist.addUsingAction(doc, pos)
        assertTrue(actions.isNotEmpty(), "expected using action for List")
        val textEdit =
            actions
                .single()
                .edit!!
                .changes.values
                .single()
                .single()
        val updated = applyEdit(source, textEdit, doc)
        assertEquals(
            "using System;\nusing System.Collections.Generic;\n\nnamespace Demo;\n\npublic class Foo { List<string> items; Task t; }\n",
            updated,
        )

        val alreadyImported = "using System.Threading.Tasks;\nclass C { Task t; }"
        assertTrue(CSharpCodeAssist.addUsingAction(documentOf(alreadyImported), TextPosition(1, 11)).isEmpty())
        val localType = "class List { }\nclass C { List x; }"
        assertTrue(CSharpCodeAssist.addUsingAction(documentOf(localType), TextPosition(1, 11)).isEmpty())
    }

    @Test
    fun razorCompletionOffersDirectivesAndTags() {
        val directives = CSharpCodeAssist.razorCompletion(documentOf("@pa", LanguageId.RAZOR), TextPosition(0, 3))
        assertTrue(directives!!.items.any { it.label == "page" })

        val tags = CSharpCodeAssist.razorCompletion(documentOf("<but", LanguageId.RAZOR), TextPosition(0, 4))
        assertTrue(tags!!.items.any { it.label == "button" })
        assertTrue(
            CSharpCodeAssist.razorCompletion(documentOf("plain text", LanguageId.RAZOR), TextPosition(0, 5)) == null,
        )
    }

    @Test
    fun dotNetPluginPassesRoslynFlagsLanguageIdsOverridesAndInitOptions() =
        runBlocking {
            val context = mockk<PluginContext>(relaxed = true)
            val captured = slot<LanguageServerConfig>()
            coEvery { context.languages.startLanguageServer(capture(captured)) } returns
                mockk<LanguageClient>(relaxed = true)

            val entry = File("/tmp/sln-test/App.slnx").absolutePath
            val project = File("/tmp/sln-test/App/App.csproj").absolutePath
            val target =
                DotNetTarget(
                    project,
                    "net10.0",
                    true,
                    false,
                    "App",
                    null,
                    sources = setOf("/tmp/sln-test/App/Thing.cs"),
                )
            val workspace = DotNetWorkspace(entry = entry, targets = listOf(target), evaluated = true)
            val host =
                DotNetToolchain(
                    roslyn = "/opt/tools/roslyn-language-server",
                    logDirectory = "/tmp/roslyn-logs-test",
                    roslynLogLevel = "Debug",
                )
            val plugin = DotNetPlugin(tools = { host }, selection = { workspace })
            plugin.activate(context)
            try {
                plugin.synchronize(workspace, documentScope = entry)
                val config = captured.captured
                assertEquals(listOf("/opt/tools/roslyn-language-server"), config.command)
                assertTrue("--stdio" in config.args)
                val telemetryIdx = config.args.indexOf("--telemetryLevel")
                assertTrue(telemetryIdx >= 0 && config.args[telemetryIdx + 1] == "off")
                val levelIdx = config.args.indexOf("--logLevel")
                assertTrue(levelIdx >= 0 && config.args[levelIdx + 1] == "Debug")
                val logIdx = config.args.indexOf("--extensionLogDirectory")
                assertTrue(logIdx >= 0 && config.args[logIdx + 1] == "/tmp/roslyn-logs-test")
                assertEquals("visualbasic", config.languageIdOverrides["vb"])
                assertEquals(0, config.initializationOptions["autoLoadProjects"])
                assertTrue(config.settings.isNotEmpty())
                val languages = config.documentSelector.languages.map { it.value }
                assertTrue("csharp" in languages && "razor" in languages && "vb" in languages, "$languages")
            } finally {
                plugin.deactivate()
            }
        }
}
