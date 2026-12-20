package su.kidoz.jetaprog.app.build

import su.kidoz.jetaprog.build.dotnet.DotNetTest
import su.kidoz.jetaprog.build.dotnet.TestOutcome

/** A null method selects only direct tests of the named class, including its partial declarations. */
internal data class CSharpTest(
    val owner: String,
    val method: String?,
) {
    val label: String get() = if (method == null) owner else "$owner.$method"

    fun select(tests: List<DotNetTest>): List<DotNetTest> =
        tests
            .filter { test ->
                val key = test.declaration()
                key != null && owner == key.owner && (method == null || method == key.method)
            }.selectable()
}

// Strip adapter argument lists before splitting names. An argument may contain dots or another class's name.
private fun DotNetTest.declaration(): CSharpTest? {
    val qualified = qualifiedName?.substringBefore('(')?.trimEnd()?.replace('+', '.') ?: return null
    if ('.' !in qualified) return null
    return CSharpTest(qualified.substringBeforeLast('.'), qualified.substringAfterLast('.'))
}

private fun List<DotNetTest>.selectable(): List<DotNetTest> =
    if (any { it.selector.isNullOrBlank() }) emptyList() else distinctBy { it.selector }

/** Index the target once per result change instead of scanning the entire project for each visible marker. */
internal fun List<DotNetTest>.byDeclaration(): Map<CSharpTest, List<DotNetTest>> {
    val rows = mutableMapOf<CSharpTest, MutableList<DotNetTest>>()
    for (test in this) {
        val key = test.declaration() ?: continue
        rows.getOrPut(key) { mutableListOf() }.add(test)
        rows.getOrPut(key.copy(method = null)) { mutableListOf() }.add(test)
    }
    return rows
}

internal fun List<DotNetTest>.combinedOutcome(): TestOutcome? {
    val states = selectable().map { it.outcome }
    return when {
        TestOutcome.FAILED in states -> TestOutcome.FAILED
        states.isEmpty() || null in states -> null
        TestOutcome.PASSED in states -> TestOutcome.PASSED
        else -> TestOutcome.SKIPPED
    }
}

internal fun CSharpRunPoints.testLines(): List<Pair<Int, CSharpTest>> =
    tests
        .flatMap {
            listOf(it.classLine to CSharpTest(it.owner, null), it.line to CSharpTest(it.owner, it.name))
        }.distinct()
