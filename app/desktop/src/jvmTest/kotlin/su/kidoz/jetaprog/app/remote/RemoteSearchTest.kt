package su.kidoz.jetaprog.app.remote

import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.flow.first
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteSearchTest {
    private val query = SearchQuery("", "cart", false, true, false, false, "")

    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun ExplorerFixture.find(request: SearchQuery) = copies.search(target, remote.path, request)

    @Test
    fun namesAreMetadataOnlyAndRespectScopeCaseAndMasks() =
        withExplorer {
            val src = remote.resolve("dev's tools").apply { mkdir() }
            val nested = src.resolve("lib").apply { mkdir() }
            src.resolve("Cart.kt").writeText("one")
            src.resolve("cart.bin").writeBytes(byteArrayOf(0, 1))
            nested.resolve("cart.md").writeText("two")
            remote.resolve("cart.txt").writeText("other")
            val scoped = query.copy(folder = src.name)
            assertEquals(
                listOf("dev's tools/Cart.kt", "dev's tools/cart.bin", "dev's tools/lib/cart.md"),
                find(scoped).hits.map { it.path },
            )
            assertEquals(2, find(scoped.copy(recursive = false)).hits.size)
            assertEquals(2, find(scoped.copy(caseSensitive = true)).hits.size)
            val hits = find(scoped.copy(mask = "*.KT, c?rt.md")).hits
            assertEquals(2, hits.size)
            assertTrue(hits.all { it.line == 0 && it.prefix + it.match + it.suffix == it.path.substringAfterLast('/') })
            assertEquals(1, find(query.copy(mask = "*.bin")).hits.size)
            assertTrue(find(query.copy(term = "dev's tools")).hits.isEmpty())
            assertTrue(host.reads().isEmpty())
            assertFalse(storage.exists())
        }

    @Test
    fun findsLiteralWholeWordsAndUtf16RangesWithoutReturningEntireFiles() =
        withExplorer {
            val text = "😀Hi\r\n☃😀 cart CART cartwheel\r\n" + "x".repeat(9000) + " [a.*] cart"
            remote.resolve("Cart.kt").writeText(text)
            val words = query.copy(contents = true, word = true)
            val result = find(words)
            assertEquals(3, result.hits.size)
            assertEquals(listOf(2, 2, 3), result.hits.map { it.line })
            assertEquals(listOf(5, 10), result.hits.take(2).map { it.column })
            assertEquals(listOf(10, 15), result.hits.take(2).map { it.offset })
            for (hit in result.hits) {
                val range = checkNotNull(hit.range)
                assertEquals(hit.match, text.substring(range.start, range.end))
                assertTrue(hit.prefix.length <= 96 && hit.suffix.length <= 144)
            }
            assertEquals(2, find(words.copy(caseSensitive = true)).hits.size)
            assertEquals(4, find(words.copy(word = false)).hits.size)
            assertEquals("[a.*]", find(words.copy(term = "[a.*]")).hits.single().match)
            assertTrue(host.reads().isEmpty())
            assertFalse(storage.exists())
        }

    @Test
    fun excludesLinksTrashKeysOversizedAndNonTextFilesAndRejectsBadRequests() =
        withExplorer {
            val outside = root.resolve("other").apply { mkdir() }
            outside.resolve("secret").writeText("cart")
            Files.createSymbolicLink(remote.resolve("linked").toPath(), outside.toPath())
            Files.createSymbolicLink(remote.resolve("link").toPath(), outside.resolve("secret").toPath())
            for (name in listOf(".jetaprog-trash", ".git", "build", "node_modules")) {
                remote
                    .resolve(name)
                    .apply { mkdir() }
                    .resolve("file")
                    .writeText("cart")
            }
            for (name in listOf(".secret", "id_rsa", "key.pem")) remote.resolve(name).writeText("cart")
            remote.resolve("binary").writeText("cart\u0000")
            remote.resolve("huge").writeText("cart" + "a".repeat(MAX_FILE_BYTES))
            remote.resolve("only").writeText("cart")
            val contents = query.copy(contents = true)
            val result = find(contents)
            assertEquals("only", result.hits.single().path)
            assertEquals(1, result.checked)
            assertEquals(11, result.skipped)
            assertFailsWith<IllegalStateException> { find(contents.copy(folder = "linked")) }
            assertFailsWith<IllegalStateException> { copies.search(target, outside.path, contents) }
            val count = host.requests.size
            for (bad in listOf("../other", "/outside", "build", "a//b", ".git")) {
                assertFailsWith<IllegalArgumentException> { find(contents.copy(folder = bad)) }
            }
            for (bad in listOf("", "a".repeat(129), "a\nb", "\u0000")) {
                assertFailsWith<IllegalArgumentException> { find(contents.copy(term = bad)) }
            }
            assertFailsWith<IllegalArgumentException> { find(contents.copy(mask = "../*")) }
            assertEquals(count, host.requests.size)
            assertFailsWith<IllegalStateException> { result.validate(contents.copy(folder = "src")) }
            assertFailsWith<IllegalStateException> {
                result.copy(hits = listOf(result.hits.single().copy(path = "../secret"))).validate(contents)
            }
        }

    @Test
    fun resultLimitIsExplicitAndCanBeNarrowed() =
        withExplorer {
            remote.resolve("file").writeText("cart ".repeat(201))
            remote.resolve("smaller.txt").writeText("cart ".repeat(200))
            val all = find(query.copy(contents = true))
            assertTrue(all.limited)
            assertEquals(200, all.hits.size)
            val filtered = find(query.copy(contents = true, mask = "*.txt"))
            assertFalse(filtered.limited)
            assertEquals(200, filtered.hits.size)
            assertTrue(find(query.copy(contents = true, mask = "*.java")).hits.isEmpty())
        }

    @Test
    fun nestedMatchPreviewsSelectsAndOpensEditorAtTheExactMatchWithoutWriting() =
        withExplorer { scope ->
            val sub = remote.resolve("src").apply { mkdir() }
            val text = "first line\n".repeat(6200) + "val cart = 3"
            val file = sub.resolve("file.kt").apply { writeText(text) }
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(SearchIntent.Open)
            model.step(SearchIntent.Configure(query.copy(contents = true)))
            val hit = checkNotNull(model.step(SearchIntent.Run).search?.results).hits.single()
            assertTrue(host.reads().isEmpty())
            assertEquals(6201, hit.line)
            val showing = model.step(SearchIntent.Show(hit, true))
            assertEquals(TextRange(text.indexOf("cart"), text.indexOf("cart") + 4), showing.edit?.selection)
            assertEquals(text, showing.edit?.text)
            assertEquals(listOf("src/file.kt"), host.reads())
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Pick(hit.path, true))
            val results = model.step(ExplorerIntent.Back)
            assertEquals(
                hit,
                results.search
                    ?.results
                    ?.hits
                    ?.single(),
            )
            assertEquals(setOf(hit.path), results.selected.keys)
            assertFalse(storage.exists())
            val folder = model.step(ExplorerIntent.Back)
            assertNull(folder.search)
            assertEquals("", folder.folder)
            assertEquals(setOf(hit.path), model.step(ExplorerIntent.Review).eligible)
            assertEquals(text, file.readText())
            assertFalse(local.exists())
        }

    @Test
    fun cancelledQueriesRetryAndChangedFilesRequireANewSearch() =
        withExplorer { scope ->
            val file = remote.resolve("cart.kt").apply { writeText("old") }
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(SearchIntent.Open)
            model.step(SearchIntent.Configure(query))
            host.pauseSearch = true
            model.dispatch(SearchIntent.Run)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertNotNull(cancelled.error)
            assertEquals(query, cancelled.search?.query)
            host.release.complete(Unit)
            val match = checkNotNull(model.step(SearchIntent.Run).search?.results).hits.single()
            file.writeText("a newer version")
            val stale = model.step(SearchIntent.Show(match, true))
            assertNull(stale.edit)
            assertNull(stale.preview)
            assertTrue(match.path in checkNotNull(stale.search).outdated)
            val fresh = checkNotNull(model.step(SearchIntent.Run).search?.results).hits.single()
            val count = host.requests.size
            model.step(SearchIntent.Show(match, true))
            assertEquals(count, host.requests.size)
            assertEquals("a newer version", model.step(SearchIntent.Show(fresh, true)).edit?.text)
            assertFalse(storage.exists())
        }
}
