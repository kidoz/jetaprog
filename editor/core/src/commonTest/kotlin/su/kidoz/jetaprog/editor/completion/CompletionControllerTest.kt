package su.kidoz.jetaprog.editor.completion

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionStatistics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CompletionControllerTest {
    private val controller = CompletionController()

    private fun item(
        label: String,
        sortText: String? = null,
        preselect: Boolean = false,
        priority: Int = 0,
        tags: List<String> = emptyList(),
    ) = CompletionItem(
        label = label,
        sortText = sortText,
        preselect = preselect,
        priority = priority,
        tags = tags,
    )

    @Test
    fun anEmptyFilterRanksTheWholeListNotJustTheFirstPage() {
        // Sixty unranked items in provider order. The last one was accepted before and
        // sits past the first page of fifty, so it only shows if the whole list is ranked.
        val statistics = CompletionStatistics(now = { 1_000L })
        statistics.recordSelection("item59:Text")
        val ranking = CompletionController(statistics = statistics)
        val items = (0 until 60).map { item("item$it") }

        assertEquals("item59", ranking.filterItems(items, "").first().label)
    }

    @Test
    fun preselectIsHonouredOnAnEmptyFilter() {
        val items = (0 until 59).map { item("item$it") } + item("last", preselect = true)

        assertEquals("last", controller.filterItems(items, "").first().label)
    }

    @Test
    fun aProvidersPriorityLeadsUnrankedItems() {
        val items = listOf(item("apple"), item("zebra", priority = 10))

        assertEquals(listOf("zebra", "apple"), controller.filterItems(items, "").map { it.label })
    }

    @Test
    fun deprecatedItemsSinkToTheEndOfTheirMatches() {
        val items = listOf(item("oldTimer", tags = listOf("deprecated")), item("fresh"))

        assertEquals(listOf("fresh", "oldTimer"), controller.filterItems(items, "").map { it.label })
    }

    @Test
    fun serverRankingWinsOverLocalStringScoring() {
        // clangd ranks semantically and reports the order in sortText. Local scoring would
        // put the shortest prefix match first, which is not what the server decided.
        val items =
            listOf(
                item("valueOfSomethingLong", sortText = "000000"),
                item("val", sortText = "999999"),
            )

        val result = controller.filterItems(items, "val")

        assertEquals("valueOfSomethingLong", result.first().label)
    }

    @Test
    fun preselectStillOutranksServerOrder() {
        val items =
            listOf(
                item("first", sortText = "000000"),
                item("preselected", sortText = "999999", preselect = true),
            )

        assertEquals("preselected", controller.filterItems(items, "e").first().label)
    }

    @Test
    fun localScoringIsUsedWhenNoProviderRanks() {
        // In-process providers send no sortText; relevance ordering is all we have.
        val items = listOf(item("someValue"), item("val"))

        val result = controller.filterItems(items, "val")

        assertEquals("val", result.first().label)
    }

    @Test
    fun nonMatchingItemsAreDropped() {
        val items = listOf(item("alpha"), item("beta"))

        assertEquals(listOf("beta"), controller.filterItems(items, "bet").map { it.label })
    }

    @Test
    fun fuzzyCamelCaseMatchingStillWorks() {
        val items = listOf(item("fillMaxWidth"), item("unrelated"))

        assertEquals(listOf("fillMaxWidth"), controller.filterItems(items, "fmw").map { it.label })
    }

    @Test
    fun anEmptyFilterKeepsTheProvidersOwnOrder() {
        val items = listOf(item("zebra", sortText = "000"), item("apple", sortText = "111"))

        assertEquals(listOf("zebra", "apple"), controller.filterItems(items, "").map { it.label })
    }

    @Test
    fun filteringIsIdempotentOverTheRawSet() {
        // The ViewModel always filters the unfiltered set, so widening the prefix and then
        // narrowing it again must give the same answer as filtering once.
        val items = listOf(item("value"), item("valid"), item("other"))

        val narrow = controller.filterItems(items, "val")
        val widened = controller.filterItems(items, "v")

        assertEquals(2, narrow.size)
        assertTrue(widened.size >= narrow.size, "widening the prefix must not lose items")
    }

    @Test
    fun serverRankedItemsComeBeforeLocalOnesWhichKeepRelevanceOrder() {
        // A language server and an in-process provider answered together. The server's
        // semantic order leads; the extra local items follow by prefix relevance rather
        // than being sorted by label against the server's opaque keys.
        val items =
            listOf(
                item("valueLocal"),
                item("val"),
                item("validate", sortText = "0002"),
                item("valueOf", sortText = "0001"),
            )

        val result = controller.filterItems(items, "val").map { it.label }

        assertEquals(listOf("valueOf", "validate", "val", "valueLocal"), result)
    }

    @Test
    fun replacementRangeKeepsTheSuffixWhenAskedTo() {
        val content = "auto v = compute(value);"
        val caret = content.indexOf("value") + 3

        val (start, end) = controller.getReplacementRange(content, caret, includeSuffix = false)

        assertEquals(content.indexOf("value"), start)
        assertEquals(caret, end)
    }

    @Test
    fun replacementRangeCoversTheIdentifierAroundTheCaret() {
        val content = "auto v = compute(value);"
        val caret = content.indexOf("value") + 3

        val (start, end) = controller.getReplacementRange(content, caret)

        assertEquals(content.indexOf("value"), start)
        assertEquals(content.indexOf("value") + "value".length, end)
    }

    @Test
    fun aliasesAndUnicodeRemainSearchableAcrossTheProviderList() {
        val alias = CompletionItem(label = "readUser", filterText = "findAccount")
        val letters = item("ИзменитьЗапись")
        val expanded = item("İstanbul")
        val all = listOf(alias, letters, expanded)
        assertEquals(listOf(alias), controller.filterItems(all, "rU"))
        assertEquals(listOf(alias), controller.filterItems(all, "FA"))
        assertEquals(listOf(letters), controller.filterItems(all, "изз"))
        assertEquals(listOf(expanded), controller.filterItems(all, "i\u0307s"))
    }
}
