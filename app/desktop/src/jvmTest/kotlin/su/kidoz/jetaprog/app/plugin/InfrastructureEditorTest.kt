package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.syntax.TokenType
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class InfrastructureEditorTest {
    @Test
    fun nativeTerraformUsesTheUnsavedSiblingWithoutStartingTools() =
        runBlocking {
            val root = Files.createTempDirectory("tf-native").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val declarations = root.resolve("variables.tf").apply { writeText("variable \"saved\" {}") }
                val main = root.resolve("main.tf").apply { writeText("output \"where\" {\n  value = var.re\n}") }
                val vars = root.resolve("dev.auto.tfvars").apply { writeText("re") }
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val editor = session.editorViewModel
                editor.perform(EditorIntent.OpenFile(declarations.path))
                withTimeout(10_000) {
                    session.pluginReports.first { report -> report.plugins.any { it.name == "Terraform" && it.active } }
                }
                editor.perform(EditorIntent.UpdateContent("variable \"region\" { type = string }"))
                editor.perform(EditorIntent.OpenFile(main.path))
                val opened =
                    withTimeout(5_000) { editor.state.first { it.tokens.tokenAt(0)?.type == TokenType.KEYWORD } }
                assertEquals(LanguageId.TERRAFORM, opened.languageId)
                editor.perform(EditorIntent.MoveCursor(TextPosition(1, 16)))
                editor.perform(EditorIntent.RequestCompletion(filterText = "re"))
                val result =
                    withTimeout(5_000) {
                        editor.state.first {
                            !it.completionState.isLoading &&
                                it.completionState.isVisible
                        }
                    }
                val item = result.completionState.items.single { it.label == "var.region" }
                editor.perform(EditorIntent.ApplyCompletion(item))
                assertTrue("value = var.region\n" in editor.state.value.content)
                editor.perform(EditorIntent.OpenFile(vars.path))
                assertEquals(LanguageId.TERRAFORM_VARS, editor.state.value.languageId)
                editor.perform(EditorIntent.MoveCursor(TextPosition(0, 2)))
                editor.perform(EditorIntent.RequestCompletion(filterText = "re"))
                val ready =
                    withTimeout(5_000) {
                        editor.state.first {
                            !it.completionState.isLoading &&
                                it.completionState.isVisible
                        }
                    }
                val variable = ready.completionState.items.single { it.label == "region" }
                editor.perform(EditorIntent.ApplyCompletion(variable))
                assertEquals("region = \"\"", editor.state.value.content)
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
