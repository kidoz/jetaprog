package su.kidoz.jetaprog.plugins.kotlin.analysis

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LazyKotlinSemanticAnalyzerTest {
    @Test
    fun cleanupAndLateRequestsCannotStartAnUnusedAnalyzer() {
        val provider = LazyKotlinSemanticAnalyzer { error("Unexpected classpath lookup") }
        provider.clearCaches()
        provider.dispose()
        assertNull(provider.forFile("Closed.kt"))
        assertFalse(provider.isInitialized)
    }

    @Test
    fun aRequestThatOutlivesTheProjectCannotRecreateCompilerState() {
        var closed = false
        val provider =
            LazyKotlinSemanticAnalyzer {
                check(!closed) { "A late request consulted the closed project" }
                listOf("app.jar")
            }
        val analyzer = assertNotNull(provider.forFile("App.kt"))
        provider.dispose()
        closed = true
        assertFalse(analyzer.isReady("App.kt"))
        assertTrue(analyzer.diagnostics("class App", "App.kt").isEmpty())
        assertTrue(analyzer.memberCompletions("app.", 4, "App.kt").isEmpty())
        assertNull(analyzer.definition("class App", 6, "App.kt"))
        assertTrue(analyzer.references("class App", 6, filePath = "App.kt").isEmpty())
    }

    @Test
    fun concurrentRequestsShareOneAnalyzerAndCheckEachModuleOnEveryRequest() =
        runBlocking {
            var imported = false
            val provider =
                LazyKotlinSemanticAnalyzer { path ->
                    if (imported && path == "app/Main.kt") listOf("app.jar") else emptyList()
                }
            try {
                assertNull(provider.forFile("app/Main.kt"))
                assertFalse(provider.isInitialized)
                imported = true
                val requests =
                    List(8) {
                        async(Dispatchers.Default) { assertNotNull(provider.forFile("app/Main.kt")) }
                    }
                val analyzers = requests.awaitAll()
                assertTrue(provider.isInitialized)
                for (analyzer in analyzers) assertSame(analyzers.first(), analyzer)
                assertNull(provider.forFile("other/Other.kt"))
                imported = false
                assertNull(provider.forFile("app/Main.kt"))
                provider.clearCaches()
                imported = true
                assertSame(analyzers.first(), provider.forFile("app/Main.kt"))
            } finally {
                provider.dispose()
            }
            assertNull(provider.forFile("app/Main.kt"))
            assertFalse(provider.isInitialized)
        }
}
