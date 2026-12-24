package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Requires Terraform and terraform-ls on PATH. The fixture uses only the built-in provider. */
class TerraformServerLiveTest {
    @Test
    fun providerCompletionAndExplicitValidation() =
        runBlocking {
            val root = Files.createTempDirectory("terraform editor").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val file = root.resolve("main.tf")
                val source = "resource \"terraform_data\" \"demo\" {\n  inpt = \"hello\" # keep\n}\n"
                file.writeText(source)
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val editor = session.editorViewModel
                val yaml = root.resolve("pod.yaml")
                yaml.writeText("apiVersion: v1\nkind: Pod\nspec:\n  containrs: []")
                editor.perform(EditorIntent.OpenFile(yaml.path))
                withTimeout(10000) { editor.state.first { it.diagnostics.any { d -> "containrs" in d.message } } }
                editor.perform(EditorIntent.MoveCursor(TextPosition(3, 5)))
                editor.perform(EditorIntent.RequestCompletion(filterText = "con"))
                val field =
                    withTimeout(5000) {
                        editor.state.first {
                            it.completionState.items.any { item ->
                                item.label ==
                                    "containers"
                            }
                        }
                    }
                editor.perform(
                    EditorIntent.ApplyCompletion(field.completionState.items.first { it.label == "containers" }),
                )
                assertTrue(
                    editor.state.value.content
                        .endsWith("containers: []"),
                )
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
                editor.perform(EditorIntent.OpenFile(file.path))
                assertEquals(LanguageId.TERRAFORM, editor.state.value.languageId)
                val trust = withTimeout(5_000) { app.gradleApprovals.requests.first { it != null } }
                assertEquals("Trust this project?", assertNotNull(trust).title)
                trust.allow()
                val name = "terraform-ls · ${root.path}"
                val report =
                    withTimeout(15000) {
                        session.pluginReports.first {
                            it.servers.any { server ->
                                server.name ==
                                    name
                            }
                        }
                    }
                val process = ProcessHandle.of(report.servers.single { it.name == name }.pid).orElseThrow()
                withTimeout(15000) {
                    while (session.languageRegistry.synchronizedServer(name, fileUri(file.path), source) ==
                        null
                    ) {
                        delay(50)
                    }
                }
                withTimeout(10000) { session.commandService.executeCommand("terraform.validate") }
                withTimeout(5000) {
                    editor.state.first {
                        it.diagnostics.any { d ->
                            d.source == "terraform validate"
                        }
                    }
                }
                editor.perform(EditorIntent.MoveCursor(TextPosition(1, 4)))
                editor.perform(EditorIntent.RequestCompletion(filterText = "in"))
                val ready =
                    withTimeout(10000) {
                        editor.state.first {
                            it.completionState.items.any { item ->
                                item.label ==
                                    "input"
                            }
                        }
                    }
                val item = ready.completionState.items.first { it.label == "input" }
                assertEquals(name, item.providerId)
                editor.perform(EditorIntent.ApplyCompletion(item))
                assertEquals(source.replace("inpt", "input"), editor.state.value.content)
                withTimeout(5000) {
                    editor.state.first {
                        it.diagnostics.none { d ->
                            d.source == "terraform validate"
                        }
                    }
                }
                editor.perform(EditorIntent.Save)
                val firstIndex = editor.state.value.activeTabIndex
                val other = root.resolve("child").apply { mkdir() }.resolve("dev.tfvars")
                val assignment = "region = \"west\""
                other.writeText(assignment)
                editor.perform(EditorIntent.OpenFile(other.path))
                val childName = "terraform-ls · ${other.parent}"
                val both =
                    withTimeout(15_000) {
                        session.pluginReports.first { snapshot -> snapshot.servers.any { it.name == childName } }
                    }
                val child = ProcessHandle.of(both.servers.single { it.name == childName }.pid).orElseThrow()
                assertTrue(process.pid() != child.pid() && process.isAlive)
                val registry = session.languageRegistry
                withTimeout(15_000) {
                    while (registry.synchronizedServer(childName, fileUri(other.path), assignment) == null) {
                        delay(50)
                    }
                }
                editor.perform(EditorIntent.CloseTab(firstIndex))
                withTimeout(15000) { while (process.isAlive) delay(100) }
                assertTrue(child.isAlive)
                assertEquals(source.replace("inpt", "input"), file.readText())
                app.closeProject()
                withTimeout(15_000) { while (child.isAlive) delay(100) }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
