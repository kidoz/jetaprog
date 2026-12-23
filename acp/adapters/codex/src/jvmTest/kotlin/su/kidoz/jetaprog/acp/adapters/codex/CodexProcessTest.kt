package su.kidoz.jetaprog.acp.adapters.codex

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CodexProcessTest {
    @Test
    fun providerExitEndsStandaloneAdapterEvenWhenEditorKeepsStdinOpen() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        // Invoking java with the single argument "app-server" makes a short-lived
        // provider fixture which exits without reading or responding to stdin.
        val process =
            ProcessBuilder(
                java,
                "-cp",
                checkNotNull(System.getProperty("jetaprog.acp.test.classpath")),
                "su.kidoz.jetaprog.acp.adapters.codex.CodexAdapterKt",
                java,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            assertTrue(process.waitFor(10, TimeUnit.SECONDS))
            assertEquals("", process.inputStream.bufferedReader().readText())
        } finally {
            process.destroyForcibly()
        }
    }
}
