package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.just.JustPlugin
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** Opt-in test requiring the just executable. */
class JustLiveTest {
    @Test
    fun runRecipesBeforeOpeningAJustDocument() =
        runBlocking {
            val root = Files.createTempDirectory("just recipes").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val recipe = "check input:\n    @echo '{{input}}' > result.txt\n"
                root.resolve(".justfile").writeText(recipe)
                val child = root.resolve("child").apply { mkdir() }
                val justfile = child.resolve("Justfile").apply { writeText(recipe) }
                val notes = child.resolve("notes.txt").apply { writeText("notes") }
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val registry = session.languageRegistry
                session.runRecipe(root, "first run")
                session.editorViewModel.perform(EditorIntent.OpenFile(notes.path))
                withTimeout(10_000) { registry.openDocuments.first { fileUri(notes.path) in it } }
                session.runRecipe(child, "second run")
                assertEquals("first run", root.resolve("result.txt").readText().trim())
                assertFalse(LanguageId.JUST in registry.formatters.getAllFormatters())

                session.editorViewModel.perform(EditorIntent.OpenFile(justfile.path))
                withTimeout(10_000) {
                    while (LanguageId.JUST !in registry.formatters.getAllFormatters()) delay(25)
                }
                val formatter = assertNotNull(registry.formatters.getAllFormatters()[LanguageId.JUST])
                val result =
                    formatter.formatDocument(
                        "check:\n  echo hello\n",
                        FormattingOptions(documentUri = fileUri(justfile.path)),
                    )
                assertEquals("check:\n    echo hello", assertIs<FormattingResult.Success>(result).formattedText.trim())
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private suspend fun ProjectSession.runRecipe(
        directory: File,
        argument: String,
    ) {
        commandService.executeCommand(JustPlugin.COMMAND_RUN, "check", argument)
        val marker = directory.resolve("result.txt")
        withTimeout(10_000) {
            while (!marker.isFile || marker.readText().trim() != argument) delay(50)
        }
    }
}
