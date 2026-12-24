package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.ui.agent.MentionMatch
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgentMentionSearchTest {
    private val root = Files.createTempDirectory("mention-workspace").toFile()
    private val checkout = root.resolve("checkout").apply { mkdir() }
    private val guard = WorkspacePathGuard { checkout.path }
    private val disk = JvmFileSystem()

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun rootListsAllReposAndPathQueriesStayInOneDirectory() =
        runTest {
            val names = (10..22).map { "repo-$it" }
            names.reversed().forEach { checkout.resolve("$it/src").mkdirs() }
            checkout.resolve("repo-10/src/Reader.kt").writeText("")
            checkout.resolve("repo-10/README").writeText("")
            checkout.resolve("repo-11/README").writeText("")
            checkout.resolve(".git").mkdir()
            checkout.resolve("about.txt").writeText("")
            assertEquals(names.map { "$it/" } + "about.txt", browse("").map { it.path })
            assertEquals(listOf("repo-20/", "repo-21/", "repo-22/"), browse("REPO-2").map { it.path })
            assertEquals(listOf("repo-10/", "repo-10/src/", "repo-10/README"), browse("repo-10/").map { it.path })
            assertEquals(listOf(MentionMatch("README", "repo-10/README")), browse("repo-10/read"))
            assertEquals(listOf("repo-10/src/Reader.kt"), browse("repo-10/src/Re").map { it.path })
            assertEquals(listOf("repo-11/src/"), browse("repo-11/src/").map { it.path })
        }

    @Test
    fun rejectsTraversalAndLinksLeavingTheCheckout() =
        runTest {
            val outside = root.resolve("other-checkout").apply { mkdir() }
            outside.resolve("private.kt").writeText("")
            assertTrue(browse("../other-checkout/").isEmpty())
            assertTrue(browse("${outside.path}/").isEmpty())
            if (System.getProperty("os.name").startsWith("Windows")) return@runTest
            val link = Files.createSymbolicLink(checkout.resolve("alias").toPath(), outside.toPath())
            try {
                assertTrue(browse("").isEmpty())
                assertTrue(browse("alias/").isEmpty())
            } finally {
                Files.delete(link)
            }
        }

    private suspend fun browse(query: String) = browseMentions(query, disk, guard)
}
