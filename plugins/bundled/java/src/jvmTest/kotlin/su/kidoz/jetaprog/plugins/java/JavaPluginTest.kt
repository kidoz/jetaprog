package su.kidoz.jetaprog.plugins.java

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class JavaPluginTest {
    @Test
    fun `manifest contributes Java and activates only for Java documents`() {
        val manifest = JavaPlugin().manifest
        val language = manifest.contributes.languages.single()

        assertEquals(JavaPlugin.PLUGIN_ID, manifest.id)
        assertEquals("java", language.id)
        assertContains(language.extensions, ".java")
        assertEquals(listOf("onLanguage:java"), manifest.activationEvents)
    }
}
