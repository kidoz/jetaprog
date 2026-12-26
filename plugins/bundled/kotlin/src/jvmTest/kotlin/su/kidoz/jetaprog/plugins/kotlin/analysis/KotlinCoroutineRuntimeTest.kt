package su.kidoz.jetaprog.plugins.kotlin.analysis

import com.intellij.util.IntelliJCoroutinesFacade
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class KotlinCoroutineRuntimeTest {
    @Test
    fun standaloneAnalysisUsesTheStandardCoroutineRuntime() {
        val loader = KotlinSemanticAnalyzer::class.java.classLoader
        assertEquals(1, loader.getResources("kotlinx/coroutines/BuildersKt.class").toList().size)
        assertNull(loader.getResource("kotlinx/coroutines/internal/intellij/IntellijCoroutines.class"))
        assertFalse(IntelliJCoroutinesFacade.canUseIntelliJCoroutines)
        assertNull(IntelliJCoroutinesFacade.currentThreadCoroutineContext())
        val result = IntelliJCoroutinesFacade.runBlockingWithParallelismCompensation(EmptyCoroutineContext) { "ok" }
        assertEquals("ok", result)
    }
}
