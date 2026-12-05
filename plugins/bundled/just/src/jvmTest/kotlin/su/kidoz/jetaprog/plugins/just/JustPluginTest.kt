package su.kidoz.jetaprog.plugins.just

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JustPluginTest {
    @Test
    fun `manifest contributes the justfile language and recipe commands`() {
        val manifest = JustPlugin(InMemoryFileSystem(emptyMap())).manifest
        val language = manifest.contributes.languages.single()

        assertEquals(JustPlugin.PLUGIN_ID, manifest.id)
        assertEquals(JustPlugin.PLUGIN_DESCRIPTION, manifest.description)
        assertEquals("just", language.id)
        assertEquals(listOf(".just"), language.extensions)
        assertEquals(listOf("justfile", ".justfile"), language.filenames)
        assertTrue("onLanguage:just" in manifest.activationEvents)
        assertTrue("workspaceContains:justfile" in manifest.activationEvents)
        assertTrue("workspaceContains:*.just" in manifest.activationEvents)
        assertEquals(JustPlugin.COMMANDS.map { it.first }, manifest.contributes.commands.map { it.command })
    }

    @Test
    fun `runs on the system it is started on`() {
        // Whatever the JVM reports, it is a system the conditional attributes name, or the unknown one.
        assertTrue(JustPlatform.entries.contains(currentPlatform()))
    }
}
