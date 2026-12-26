package su.kidoz.jetaprog.app.gradle

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.build.gradle.importer.GradleScriptModel
import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GradleScriptAssistanceTest {
    private val context = CompletionContext(CompletionTriggerKind.Invoked)
    private var catalog =
        """
        [libraries]
        my-tool = "org.example:tool:1"
        [plugins]
        kotlin-jvm = { id = "kotlin", version = "1" }
        [versions]
        kotlin = "2"
        [bundles]
        web_utils = ["my-tool"]
        """.trimIndent()
    private val provider = GradleScriptAssistance("/project") { catalog }

    private fun document(
        name: String,
        text: String,
    ) = SnapshotTextDocument
        .of("/project/$name", if (name.endsWith(".kts")) LanguageId.KOTLIN else LanguageId.GROOVY, text)

    private suspend fun labels(
        name: String,
        text: String,
    ): List<String> {
        val doc = document(name, text)
        return provider
            .provideCompletionItems(doc, doc.positionAt(text.length), context)
            ?.items
            .orEmpty()
            .map { it.label }
    }

    @Test
    fun receiversAndNestedBlocks() =
        runBlocking {
            for (suffix in listOf("gradle", "gradle.kts")) {
                assertTrue("dependencies" in labels("build.$suffix", "dep"))
                assertTrue("includeBuild" in labels("settings.$suffix", "incl"))
                assertTrue("include" in labels("company.settings.$suffix", "inc"))
                assertTrue("beforeSettings" in labels("company.init.$suffix", "bef"))
                assertTrue("implementation" in labels("build.$suffix", "dependencies { /* } */ imp"))
                assertEquals(listOf("classpath"), labels("init.$suffix", "initscript { dependencies { cl"))
                assertEquals(listOf("register"), labels("build.$suffix", "tasks.reg"))
                assertTrue(labels("build.$suffix", "// dep").isEmpty())
                assertTrue(labels("build.$suffix", "println(\"dep").isEmpty())
                assertTrue(labels("settings.$suffix", "tasks.reg").isEmpty())
            }
            assertTrue(labels("main.kts", "dep").isEmpty())
            assertTrue(labels("main.groovy", "dep").isEmpty())
        }

    @Test
    fun aliasesAndScriptModels() =
        runBlocking {
            for (file in listOf("build.gradle", "build.gradle.kts")) {
                assertEquals(listOf("tool"), labels(file, "libs.my.t"))
                assertEquals(listOf("jvm"), labels(file, "libs.plugins.kotlin."))
                assertEquals(listOf("utils"), labels(file, "libs.bundles.web.u"))
                assertEquals(listOf("kotlin"), labels(file, "libs.versions."))
                val doc = document(file, "implementation(libs.my.tool)")
                val location = provider.provideDefinition(doc, TextPosition(0, 25)).single()
                assertEquals(TextPosition(1, 0), location.range.start)
                assertEquals(fileUri("/project/gradle/libs.versions.toml"), location.uri)
            }
            catalog = "[libraries]\nmy-next = 'com.example:next:2'"
            assertEquals(listOf("next"), labels("build.gradle", "libs.my."))
            provider.models =
                mapOf(
                    fileUri("/project/build.gradle.kts").filePath() to
                        GradleScriptModel(emptyList(), listOf("org.gradle.BuildAdapter")),
                )
            assertEquals(listOf("BuildAdapter"), labels("build.gradle.kts", "BuildA"))
            assertTrue(labels("settings.gradle.kts", "BuildA").isEmpty())
            provider.models = emptyMap()
            assertTrue(labels("build.gradle.kts", "BuildA").isEmpty())
        }

    @Test
    fun sessionNavigatesBothDialectsWithoutStartingGradle() =
        runBlocking {
            val root = Files.createTempDirectory("script project").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val toml = root.resolve("gradle/libs.versions.toml")
                toml.parentFile.mkdirs()
                toml.writeText(catalog)
                root.resolve("settings.gradle").writeText("rootProject.name = 'demo'")
                val scripts = listOf(root.resolve("build.gradle"), root.resolve("lib/build.gradle.kts"))
                for (file in scripts) {
                    file.parentFile.mkdirs()
                    file.writeText("dependencies { implementation(libs.my.tool) }")
                }
                app.openProject(root.path)
                val session = requireNotNull(app.session.value)
                for (file in scripts) {
                    session.editorViewModel.perform(EditorIntent.OpenFile(file.path))
                    val uri = fileUri(file.path)
                    val documents = withTimeout(10_000) { session.languageRegistry.openDocuments.first { uri in it } }
                    val id = if (file.name.endsWith(".kts")) LanguageId.KOTLIN else LanguageId.GROOVY
                    assertEquals(id.value, documents[uri])
                    val position = TextPosition(0, file.readText().indexOf("tool") + 1)
                    val target = session.navigationService.getDefinition(file.path, position)
                    assertEquals(toml.path, target?.filePath)
                    assertEquals(TextPosition(1, 0), target?.position)
                    val snapshot = SnapshotTextDocument.of(file.path, id, file.readText())
                    val result = session.languageRegistry.provideCompletions(snapshot, position, context)
                    assertTrue(result.items.any { it.label == "tool" })
                }
                assertNull(session.gradle.tools.current.value)
            } finally {
                app.closeProject()
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
