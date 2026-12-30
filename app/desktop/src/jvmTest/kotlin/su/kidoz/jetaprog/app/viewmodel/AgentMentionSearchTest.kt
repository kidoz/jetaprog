package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.runBlocking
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

    @Test
    fun paletteScopesBothSeparatorsAndKeepsLocalFilesWhenIndexFails() =
        runBlocking {
            checkout.resolve("src").mkdir()
            checkout.resolve("src/Order.kt").writeText("")
            checkout.resolve("Order.kt").writeText("")
            val calls = mutableListOf<String>()
            val early = mutableListOf<String>()
            val vm =
                AgentSessionViewModel(
                    checkout.path,
                    disk,
                    mentionSearch = { query ->
                        calls += query
                        assertEquals(listOf("Order.kt"), early)
                        error("Index unavailable")
                    },
                )
            try {
                for (query in listOf("src/Order", "src\\Order")) {
                    val result = vm.paletteFiles(query)
                    assertEquals("src/Order.kt", result.matches.single().path)
                    assertTrue(!result.incomplete)
                }
                assertTrue(vm.paletteFiles("../private").matches.isEmpty())
                assertTrue(calls.isEmpty())
                val partial = vm.paletteFiles("Order") { early += it.single().path }
                assertTrue(partial.incomplete)
                assertEquals("Order.kt", partial.matches.single().path)
                assertEquals(listOf("Order"), calls)
            } finally {
                vm.shutdown()
            }
        }

    private suspend fun browse(query: String) = browseMentions(query, disk, guard)
}
