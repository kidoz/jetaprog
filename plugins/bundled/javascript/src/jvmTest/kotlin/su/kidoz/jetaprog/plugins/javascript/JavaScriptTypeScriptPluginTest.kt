package su.kidoz.jetaprog.plugins.javascript

import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class JavaScriptTypeScriptPluginTest {
    @Test
    fun nearestProjectBoundaryWinsAndUnrelatedPackagesStaySeparate() {
        val root = Files.createTempDirectory("js projects").toRealPath().toFile()
        try {
            val packageRoot = root.resolve("ui").apply { mkdir() }
            val nested = packageRoot.resolve("client").apply { mkdir() }
            val entry = nested.resolve("src/index.tsx")
            val sibling = root.resolve("ui-other/index.js")
            assertEquals(root.path, JavaScriptProjects.root(root.path, entry.path))
            packageRoot.resolve("package.json").createNewFile()
            assertEquals(packageRoot.path, JavaScriptProjects.root(root.path, entry.path))
            assertEquals(root.path, JavaScriptProjects.root(root.path, sibling.path))
            for (name in listOf("jsconfig.json", "tsconfig.json")) {
                val marker = nested.resolve(name).apply { createNewFile() }
                assertEquals(nested.path, JavaScriptProjects.root(root.path, entry.path))
                marker.delete()
                assertEquals(packageRoot.path, JavaScriptProjects.root(root.path, entry.path))
            }
            val prettier = PrettierFormatter(LanguageId.TYPESCRIPT, "prettier", root.path)
            assertEquals(entry, prettier.fileFor(FormattingOptions(documentUri = fileUri(entry.path))))
            assertEquals(root.resolve("untitled.ts"), prettier.fileFor(FormattingOptions(documentUri = "untitled:2")))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `manifest contributes modern JavaScript and TypeScript extensions`() {
        val manifest = JavaScriptTypeScriptPlugin().manifest
        val languages = manifest.contributes.languages.associateBy { it.id }

        assertEquals(JavaScriptTypeScriptPlugin.PLUGIN_ID, manifest.id)
        assertContains(languages.getValue("javascript").extensions, ".mjs")
        assertContains(languages.getValue("javascript").extensions, ".jsx")
        assertContains(languages.getValue("typescript").extensions, ".mts")
        assertContains(languages.getValue("typescript").extensions, ".tsx")
    }

    @Test
    fun `only open source documents activate the plugin`() {
        assertEquals(
            listOf("onLanguage:javascript", "onLanguage:typescript"),
            JavaScriptTypeScriptPlugin.descriptor().activationEvents,
        )
    }
}
