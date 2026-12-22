package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class SessionDoc(
    private val content: String,
    private val filePath: String,
    override val languageId: LanguageId,
) : TextDocument {
    private val lines = content.lines()
    override val uri: DocumentUri = DocumentUri(fileUri(filePath))
    override val fileName: String = File(filePath).name
    override val version: Int = 1
    override val isDirty: Boolean = false
    override val isUntitled: Boolean = false
    override val lineCount: Int = lines.size

    override fun getText(): String = content

    override fun getText(range: TextRange): String = content.substring(offsetAt(range.start), offsetAt(range.end))

    override fun getLine(lineNumber: Int): String = lines.getOrElse(lineNumber) { "" }

    override fun offsetAt(position: TextPosition): Int {
        var off = 0
        for (i in 0 until position.line.coerceAtMost(lines.size)) off += lines[i].length + 1
        return (off + position.column).coerceIn(0, content.length)
    }

    override fun positionAt(offset: Int): TextPosition {
        val safe = offset.coerceIn(0, content.length)
        val before = content.take(safe)
        val lastNl = before.lastIndexOf('\n')
        return TextPosition(before.count { it == '\n' }, safe - (lastNl + 1))
    }

    override suspend fun save(): Boolean = true
}

class PythonFrameworkSessionIntegrationTest {
    @Test
    fun pythonPluginActivationServesFrameworkIntelligenceAndDotEnvCompletion() =
        runBlocking {
            val root = Files.createTempDirectory("framework-session").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                File(root, "pyproject.toml").writeText("[project]\nname = 'demo'\nversion = '0.1.0'\n")
                val mainFile = File(root, "main.py")
                val mainCode =
                    """
                    from fastapi import Depends, FastAPI
                    from structguru import configure

                    configure(level="")

                    def get_db() -> Session:
                        yield Session()

                    def handler(db = Depends(get_db)):
                        return db
                    """.trimIndent()
                mainFile.writeText(mainCode)
                val envFile = File(root, ".env").apply { writeText("STRUCTGURU_SERVICE=demo\n") }

                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                session.editorViewModel.perform(EditorIntent.OpenFile(mainFile.path))
                val mainUri = fileUri(mainFile.path)
                withTimeout(15_000) { session.languageRegistry.openDocuments.first { mainUri in it } }
                withTimeout(15_000) {
                    session.pluginReports.first { report ->
                        report.plugins.any { it.id == "su.kidoz.jetaprog.python" && it.active }
                    }
                }
                // Providers register on activation; poll briefly until contributions are visible.
                val pythonDoc = SessionDoc(mainCode, mainFile.path, LanguageId.PYTHON)
                val levelCol = "configure(level=\"".length
                val levels =
                    withTimeout(10_000) {
                        var found: List<String> = emptyList()
                        while ("INFO" !in found) {
                            val list =
                                session.languageRegistry.provideCompletions(
                                    pythonDoc,
                                    TextPosition(3, levelCol),
                                    CompletionContext(CompletionTriggerKind.Invoked),
                                )
                            found = list.items.map { it.label }
                            if ("INFO" !in found) kotlinx.coroutines.delay(100)
                        }
                        found
                    }
                assertTrue("INFO" in levels)

                val depLine = mainCode.lines().indexOfFirst { "db = Depends" in it }
                val depColumn = mainCode.lines()[depLine].indexOf("db = Depends") + 1
                val depOffset = mainCode.lines().take(depLine).sumOf { it.length + 1 } + depColumn
                val depDoc = SessionDoc(mainCode, mainFile.path, LanguageId.PYTHON)
                val depRange = TextRange(depDoc.positionAt(depOffset), depDoc.positionAt(depOffset))
                val actions =
                    withTimeout(10_000) {
                        var result =
                            session.languageRegistry.provideCodeActions(
                                depDoc,
                                depRange,
                                CodeActionContext(emptyList()),
                            )
                        while (result.none { "type annotation" in it.title }) {
                            kotlinx.coroutines.delay(100)
                            result =
                                session.languageRegistry.provideCodeActions(
                                    depDoc,
                                    depRange,
                                    CodeActionContext(emptyList()),
                                )
                        }
                        result
                    }
                assertTrue(actions.any { "Session" in it.title })
                assertNotEquals(
                    su.kidoz.jetaprog.app.ui.theme.IntelliJColors.iconFile,
                    su.kidoz.jetaprog.app.ui.components
                        .fileBadgeFor(
                            ".env",
                            su.kidoz.jetaprog.app.ui.theme.IntelliJColors,
                        ).first,
                )

                val envUri = fileUri(envFile.path)
                session.editorViewModel.perform(EditorIntent.OpenFile(envFile.path))
                withTimeout(15_000) { session.languageRegistry.openDocuments.first { envUri in it } }
                assertEquals("dotenv", session.languageRegistry.openDocuments.value[envUri])

                val envDoc = SessionDoc("STRUCTGURU_LEV", envFile.path, LanguageId.DOTENV)
                val envKeys =
                    withTimeout(10_000) {
                        var labels = emptyList<String>()
                        while ("STRUCTGURU_LEVEL" !in labels) {
                            val list =
                                session.languageRegistry.provideCompletions(
                                    envDoc,
                                    TextPosition(0, 13),
                                    CompletionContext(CompletionTriggerKind.Invoked),
                                )
                            labels = list.items.map { it.label }
                            if ("STRUCTGURU_LEVEL" !in labels) kotlinx.coroutines.delay(100)
                        }
                        labels
                    }
                assertTrue("STRUCTGURU_LEVEL" in envKeys)
            } finally {
                app.closeProject()
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
