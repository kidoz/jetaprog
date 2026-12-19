package su.kidoz.jetaprog.plugins.just

import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintContext
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A command no machine has, so that the tests need no `just` to pass. */
private const val NO_JUST = "just-that-is-not-installed"

class JustPluginActivationTest {
    private val justfile = "# Builds it.\nbuild target:\n  echo {{ target }}\ntest: build"

    @Test
    fun servesTheFeaturesOfTheLanguageOverTheProjectOfADocument() =
        runTest {
            val (context, _) = activated("/p", "/p/justfile" to justfile)
            assertEquals(listOf(LanguageId.JUST), context.registeredLanguages.map { it.id })
            assertEquals(listOf(':', '[', '{'), context.completionTriggers)
            val document = FakeDocument(DocumentUri.file("/p/justfile"), justfile)

            // A dependency names the other recipes, and what is typed of one is replaced.
            val items = context.completion!!.provideCompletionItems(document, TextPosition(3, 11), INVOKED)!!.items
            assertEquals(listOf("build"), items.map { it.label })
            assertEquals(TextRange(TextPosition(3, 6), TextPosition(3, 11)), items.single().range)

            val hover = context.hover!!.provideHover(document, TextPosition(3, 7))!!
            assertEquals(
                listOf(MarkedString.Code("just", "build target:"), MarkedString.Markdown("Builds it.")),
                hover.contents,
            )

            val name = TextRange(TextPosition(1, 0), TextPosition(1, 5))
            val use = TextRange(TextPosition(3, 6), TextPosition(3, 11))
            assertEquals(
                listOf(Location("file:///p/justfile", name)),
                context.definition!!.provideDefinition(document, TextPosition(3, 7)),
            )
            assertEquals(
                listOf(Location("file:///p/justfile", name), Location("file:///p/justfile", use)),
                context.references!!.provideReferences(document, TextPosition(1, 2), true),
            )
            assertEquals(
                listOf(Location("file:///p/justfile", use)),
                context.references!!.provideReferences(document, TextPosition(1, 2), false),
            )
            // The shell text of a recipe has nothing to navigate to.
            assertEquals(emptyList(), context.definition!!.provideDefinition(document, TextPosition(2, 4)))
            assertNull(context.hover!!.provideHover(document, TextPosition(2, 4)))
        }

    @Test
    fun contributesTheChecksJustMakesToTheLintService() =
        runTest {
            val (context, _) = activated("/p", "/p/justfile" to justfile)
            val provider = context.lintProviders.single()

            assertEquals(JustIssueKind.entries.size, provider.getRules().size)
            val rule = provider.getRules().first { it.descriptor.id.value == "just/unknown-dependency" }
            val results = rule.check(DefaultLintContext("file:///p/justfile", "just", "a: nope", LintConfiguration()))
            assertEquals(listOf("recipe `a` has unknown dependency `nope`"), results.map { it.message })
            assertEquals(TextPosition(0, 3), results.single().range.start)
            assertEquals(LintSeverity.ERROR, results.single().severity)
        }

    @Test
    fun formatsWithJustAndLeavesTheFileAloneWithoutIt() =
        runTest {
            val (context, _) = activated("/p", "/p/justfile" to justfile)
            // The formatter is the one Format Document uses for the language.
            assertTrue(context.formatters.getFormatter(LanguageId.JUST) != null)
            val document = FakeDocument(DocumentUri.file("/p/justfile"), justfile)
            assertEquals(
                emptyList(),
                context.formatting!!.provideDocumentFormattingEdits(document, FormattingOptions()),
            )
            // Disposing the plugin's registrations takes the formatter with them.
            context.subscriptions.dispose()
            assertNull(context.formatters.getFormatter(LanguageId.JUST))
        }

    @Test
    fun runsRecipesInTheDirectoryOfTheirJustfile() =
        runTest {
            val (context, _) = activated("/p", "/p/justfile" to justfile, "/q/justfile" to "all:\n  echo")
            context.execute(JustPlugin.COMMAND_RUN, "build", "a b")
            context.execute(JustPlugin.COMMAND_LIST)
            context.execute(JustPlugin.COMMAND_SUMMARY)
            context.execute(JustPlugin.COMMAND_EVALUATE, "version")
            assertEquals(
                listOf("build 'a b'" to "/p", "--list" to "/p", "--summary" to "/p", "--evaluate version" to "/p"),
                context.commands(),
            )

            // A variable to evaluate may be asked for.
            context.inputs += "target"
            context.execute(JustPlugin.COMMAND_EVALUATE)
            assertEquals("--evaluate target" to "/p", context.commands().last())

            // Without a recipe named, the recipes are offered, and one that takes arguments asks for them.
            context.pick = 1
            context.execute(JustPlugin.COMMAND_RUN)
            assertEquals(listOf("build", "test"), context.picks.map { it.label })
            assertEquals("test" to "/p", context.commands().last())
            context.pick = 0
            context.inputs += "'x y' z"
            context.execute(JustPlugin.COMMAND_RUN)
            assertEquals("build 'x y' z" to "/p", context.commands().last())

            // Dismissing the offer runs nothing.
            val before = context.executed.size
            context.pick = null
            context.execute(JustPlugin.COMMAND_RUN)
            assertEquals(before, context.executed.size)

            // The commands run in the project of the open document, wherever the workspace is.
            context.show("/q/tools/deploy.just", "package:\n  echo")
            context.execute(JustPlugin.COMMAND_RUN, "package")
            assertEquals("package" to "/q", context.commands().last())
        }

    @Test
    fun commandsFindExistingJustfilesWithoutAnEditor() =
        runTest {
            for (name in listOf("Justfile", ".justfile")) {
                val path = "/p/$name"
                val (context, disk) = activated("/p", path to justfile)
                context.execute(JustPlugin.COMMAND_LIST)
                context.pick = 1
                context.execute(JustPlugin.COMMAND_RUN)
                context.execute(JustPlugin.COMMAND_INIT)
                assertEquals(listOf("--list" to "/p", "test" to "/p"), context.commands())
                assertEquals(listOf(path), context.opened)
                assertEquals(mapOf(path to justfile), disk)
            }
        }

    @Test
    fun commandsStopAtWorkspaceRootAndIgnoreMissingFiles() =
        runTest {
            val (context, _) = activated("/repo/sub", "/repo/justfile" to justfile)
            context.show("/repo/sub/notes.txt", "hello")
            context.execute(JustPlugin.COMMAND_LIST)
            context.execute(JustPlugin.COMMAND_RUN)
            context.show("/repo/sub/justfile", justfile)
            context.execute(JustPlugin.COMMAND_RUN, "test")
            assertEquals(emptyList(), context.executed)
            assertEquals(3, context.messages.size)
        }

    @Test
    fun saysSoWhenThereIsNoJustfileToRunIn() =
        runTest {
            val (context, _) = activated("/empty")
            context.execute(JustPlugin.COMMAND_RUN)
            context.execute(JustPlugin.COMMAND_LIST)
            assertEquals(emptyList(), context.executed)
            assertEquals(2, context.messages.size)
            assertTrue(context.messages.all { "No justfile was found" in it })
        }

    @Test
    fun failedDirectoryLookupDoesNotOverwriteAJustfile() =
        runTest {
            val disk = mutableMapOf("/p/justfile" to justfile)
            val context = FakePluginContext(disk, "/p")
            val unreadable =
                object : FileSystem by InMemoryFileSystem(disk) {
                    override suspend fun listDirectory(path: String): Result<List<FileEntry>> =
                        Result.failure(IllegalStateException("Cannot list directory"))
                }
            JustPlugin(unreadable, justCommand = NO_JUST).activate(context)
            context.execute(JustPlugin.COMMAND_INIT)
            assertEquals(justfile, disk["/p/justfile"])
            assertTrue(context.opened.isEmpty())
            assertTrue("Cannot list directory" in context.messages.single())
        }

    @Test
    fun commandOnlyActivationCancelsPendingEditingOnUnload() =
        runTest {
            val disk = mutableMapOf("/p/justfile" to justfile)
            val context = FakePluginContext(disk, "/p")
            val waiting = Job()
            val plugin = JustPlugin(InMemoryFileSystem(disk), justCommand = NO_JUST) { waiting }
            plugin.activate(context)
            context.execute(JustPlugin.COMMAND_LIST)
            assertEquals(listOf("--list" to "/p"), context.commands())
            assertTrue(context.registeredLanguages.isEmpty())
            assertTrue(context.lintProviders.isEmpty())
            assertNull(context.completion)
            assertNull(context.formatters.getFormatter(LanguageId.JUST))
            plugin.deactivate()
            assertTrue(waiting.isCancelled)
        }

    @Test
    fun createsAJustfileAtTheRootOfTheWorkspace() =
        runTest {
            val (context, disk) = activated("/empty")
            context.execute(JustPlugin.COMMAND_INIT)
            assertEquals(listOf("/empty/justfile"), context.opened)
            assertTrue("@just --list" in disk.getValue("/empty/justfile"))

            // A second call opens what is there instead of replacing it.
            context.execute(JustPlugin.COMMAND_INIT)
            assertEquals(listOf("/empty/justfile", "/empty/justfile"), context.opened)
            assertEquals(listOf("The workspace already has a justfile."), context.messages)
        }

    /** Activates the plugin over [files], with no `just` to run. */
    private suspend fun activated(
        directory: String,
        vararg files: Pair<String, String>,
    ): Pair<FakePluginContext, MutableMap<String, String>> {
        val disk = files.toMap().toMutableMap()
        val context = FakePluginContext(disk, directory)
        JustPlugin(InMemoryFileSystem(disk), justCommand = NO_JUST).activate(context)
        return context to disk
    }

    /** What was run in a terminal, without the name of the `just` executable. */
    private fun FakePluginContext.commands(): List<Pair<String, String?>> =
        executed.map {
            it.first.substringAfter(' ') to
                it.second
        }

    private companion object {
        val INVOKED = CompletionContext(CompletionTriggerKind.Invoked)
    }
}
