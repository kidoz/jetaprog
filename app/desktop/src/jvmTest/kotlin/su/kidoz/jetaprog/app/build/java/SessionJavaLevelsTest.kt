package su.kidoz.jetaprog.app.build.java

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.build.gradle.importer.GradleImportModel
import su.kidoz.jetaprog.build.gradle.importer.GradleJavaCompilation
import su.kidoz.jetaprog.build.gradle.importer.GradleModuleModel
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SessionJavaLevelsTest {
    @Test
    fun passiveReadsAndBuildChangesWaitForAJavaConsumer() =
        fixture { root ->
            val script = root.resolve("build.gradle.kts")
            script.writeText("sourceCompatibility = 11")
            val levels = SessionJavaLevels(this, root.path, 10)
            assertTrue(
                levels.levels
                    .first()
                    .scopes
                    .isEmpty(),
            )
            levels.fileChanged(script.path)
            levels.forContext(emptyList(), javaProject = false)
            levels.forContext(listOf(root.resolve("Main.kt").path), javaProject = true)
            assertFalse(levels.started)

            script.writeText("sourceCompatibility = 17")
            val source = root.resolve("Main.java").path
            val snapshot = levels.forContext(listOf(source), javaProject = false)
            assertEquals(17, snapshot.forFile(source)?.version)
            script.writeText("sourceCompatibility = 21")
            levels.fileChanged(script.path)
            withTimeout(5000) { levels.levels.first { it.forFile(source)?.version == 21 } }
            assertEquals("21", levels.buildLevel(source)?.version)
        }

    @Test
    fun cancellingOneConsumerDoesNotRestartOrCancelTheSharedScan() =
        fixture { root ->
            val scanning = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            var scans = 0
            val levels =
                SessionJavaLevels(this, root.path, 10) {
                    scans++
                    scanning.complete(Unit)
                    resume.await()
                    emptyList()
                }
            val first = async { levels.awaitLevels() }
            scanning.await()
            first.cancelAndJoin()
            levels.request()
            val second = async { levels.forContext(emptyList(), javaProject = true) }
            resume.complete(Unit)
            assertSame(second.await(), levels.awaitLevels())
            assertEquals(1, scans)
        }

    @Test
    fun deferredImportsPreserveExactLevelsAndTheirFreshness() =
        fixture { root ->
            val script = root.resolve("build.gradle")
            script.writeText("sourceCompatibility = 11")
            val levels = SessionJavaLevels(this, root.path, 10)
            val source = root.resolve("spec/Test.java").path
            val test = GradleJavaCompilation(":", "test", listOf(root.resolve("spec").path), "17", preview = true)
            val model = GradleImportModel("app", listOf(GradleModuleModel(".", "app", javaCompilations = listOf(test))))
            levels.imported(Result.success(model))
            levels.fileChanged(script.path)
            assertFalse(levels.started)
            val scope = assertNotNull(levels.awaitLevels().forFile(source))
            assertEquals(17, scope.version)
            assertTrue(scope.preview)
            assertTrue(scope.stale)
            assertFalse(scope.estimated)
            levels.imported(Result.success(model))
            assertFalse(assertNotNull(levels.buildLevel(source)).stale)

            val failed = SessionJavaLevels(this, root.path, 10)
            failed.imported(Result.success(model))
            failed.imported(Result.failure(IllegalStateException("Sync failed")))
            assertFalse(failed.started)
            assertTrue(assertNotNull(failed.awaitLevels().forFile(source)).stale)
        }

    private fun fixture(block: suspend CoroutineScope.(File) -> Unit) {
        val root = createTempDirectory("java-demand").toFile().canonicalFile
        try {
            runBlocking { withTimeout(10_000) { block(root) } }
        } finally {
            root.deleteRecursively()
        }
    }
}
