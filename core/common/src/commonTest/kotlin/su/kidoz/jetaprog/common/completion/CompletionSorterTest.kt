package su.kidoz.jetaprog.common.completion

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CompletionSorterTest {
    private val sorter = CompletionSorter.defaultSorter()

    private fun item(
        label: String,
        sortText: String? = null,
        priority: Int = 0,
        preselect: Boolean = false,
        tags: List<String> = emptyList(),
    ) = CompletionItem(
        label = label,
        kind = CompletionItemKind.Variable,
        sortText = sortText,
        priority = priority,
        preselect = preselect,
        tags = tags,
    )

    private fun labels(
        sorter: CompletionSorter = this.sorter,
        items: List<CompletionItem>,
        prefix: String,
    ): List<String> = sorter.sort(items, WeighingContext(prefix = prefix)).map { it.label }

    @Test
    fun defaultPipelineRunsItsWeighersInDocumentedOrder() {
        val statistics = CompletionStatistics(now = { 0L })

        val ids = CompletionSorter.defaultSorter(statistics).getWeighers().map { it.id }

        assertEquals(
            listOf(
                "preselect",
                "priority",
                "serverRank",
                "startMatch",
                "prefix",
                "statistics",
                "expectedType",
                "proximity",
                "deprecation",
                "length",
                "label",
            ),
            ids,
        )
        // Without a history to consult there is no statistics weigher at all.
        assertEquals(null, CompletionSorter.defaultSorter().getWeighers().firstOrNull { it.id == "statistics" })
    }

    @Test
    fun serverRankLeadsAndUnrankedItemsFollowByMatchQuality() {
        // A language server and an in-process provider answered together.
        val items =
            listOf(
                item("valueLocal"),
                item("val"),
                item("validate", sortText = "0002"),
                item("valueOf", sortText = "0001"),
            )

        assertEquals(listOf("valueOf", "validate", "val", "valueLocal"), labels(items = items, prefix = "val"))
    }

    @Test
    fun preselectThenPriorityOutrankTheServer() {
        val items =
            listOf(
                item("ranked", sortText = "000"),
                item("preselected", sortText = "999", preselect = true),
                item("urgent", priority = 5),
            )

        assertEquals(listOf("preselected", "urgent", "ranked"), labels(items = items, prefix = ""))
    }

    @Test
    fun aNameMatchingThePrefixOutranksOneOnlyContainingIt() {
        val items =
            listOf(
                item("myValue"),
                item("verticalAxis"),
                item("valid"),
                item("val"),
                item("validate"),
            )

        // exact, then names starting with the prefix (shortest first), then one containing
        // it, then one spelling it out across the word
        assertEquals(
            listOf("val", "valid", "validate", "myValue", "verticalAxis"),
            labels(items = items, prefix = "val"),
        )
    }

    @Test
    fun acceptedItemsRiseButNotAboveTheServersOrder() {
        val statistics = CompletionStatistics(now = { 1_000L })
        statistics.recordSelection("zebra:Variable")
        val withHistory = CompletionSorter.defaultSorter(statistics)

        val locals = listOf(item("apple"), item("zebra"))
        assertEquals(listOf("zebra", "apple"), labels(withHistory, locals, ""))

        val ranked = listOf(item("apple", sortText = "000"), item("zebra", sortText = "111"))
        assertEquals(listOf("apple", "zebra"), labels(withHistory, ranked, ""))
    }

    @Test
    fun deprecatedItemsSinkWithinTheirTier() {
        val items = listOf(item("old", tags = listOf("deprecated")), item("new"))

        assertEquals(listOf("new", "old"), labels(items = items, prefix = ""))
    }

    @Test
    fun anEmptyPrefixKeepsTheProvidersOrder() {
        val items = listOf(item("zebra"), item("apple"))

        assertEquals(listOf("zebra", "apple"), labels(items = items, prefix = ""))
        // Once something was typed, equal items fall back on their names.
        assertEquals(listOf("apple", "zebra"), labels(items = items, prefix = "e"))
    }

    @Test
    fun aSingleItemOrNoWeighersLeavesTheListAlone() {
        val items = listOf(item("b"), item("a"))

        assertEquals(items, CompletionSorter.empty().sort(items, WeighingContext(prefix = "a")))
        assertEquals(listOf("a"), sorter.sort(listOf(item("a")), WeighingContext(prefix = "a")).map { it.label })
    }

    @Test
    fun boundedRankingMatchesTheFullStableSortIncludingLateWinnersAndTies() {
        val history = CompletionStatistics { 1000L }
        val random = Random(42)
        val items =
            List(1500) { i ->
                item(
                    label = "render" + random.nextInt(20),
                    priority = random.nextInt(3),
                    sortText = if (i % 5 == 0) random.nextInt(5).toString() else null,
                    preselect = i == 1499,
                    tags = if (i % 17 == 0) listOf("deprecated") else emptyList(),
                )
            }
        history.recordSelection(items[1444].usageKey())
        val pipeline = CompletionSorter.defaultSorter(history)
        for (prefix in listOf("", "r", "ndr", "render1")) {
            val context = WeighingContext(prefix)
            val all = pipeline.sort(items, context)
            for (limit in listOf(0, 1, 2, 3, 32, 49, 50, 51, 799, 1499, 1500, 1501)) {
                val winners = pipeline.top(items, context, limit)
                assertEquals(all.take(limit), winners)
                assertTrue(winners.indices.all { winners[it] === all[it] })
            }
        }
        assertEquals(items.take(5), CompletionSorter.empty().top(items, WeighingContext(""), 5))
    }
}
