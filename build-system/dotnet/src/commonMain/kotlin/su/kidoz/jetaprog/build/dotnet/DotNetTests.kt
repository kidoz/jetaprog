package su.kidoz.jetaprog.build.dotnet

/** Result of one adapter-reported example. */
public enum class TestOutcome {
    PASSED,
    FAILED,
    SKIPPED,
}

/** A single TRX result, including one row of a parameterized test. */
public data class DotNetTestCase(
    val displayName: String,
    val outcome: TestOutcome,
    val durationMs: Long,
    val details: String,
)

/** One independently selectable test. VSTest can group data rows under one method. */
public data class DotNetTest(
    val name: String,
    val selector: String? = name,
    val platform: Boolean = false,
    val cases: List<DotNetTestCase> = emptyList(),
) {
    /** Null until the test has run. A single failure makes the whole method fail. */
    public val outcome: TestOutcome? get() =
        when {
            cases.isEmpty() -> null
            cases.any { it.outcome == TestOutcome.FAILED } -> TestOutcome.FAILED
            cases.any { it.outcome == TestOutcome.PASSED } -> TestOutcome.PASSED
            else -> TestOutcome.SKIPPED
        }
}

/** Explicit operations on one evaluated test project and target framework. */
public sealed interface DotNetTestRequest {
    /** Build the test project and list its tests without executing them. */
    public data object Discover : DotNetTestRequest

    /** Run the entire target. */
    public data object All : DotNetTestRequest

    /** Run only these previously discovered tests. An empty selection never runs everything. */
    public data class Selected(
        val tests: List<DotNetTest>,
        /** Attach to a single selected test, including any data rows grouped by its adapter. */
        val debug: Boolean = false,
    ) : DotNetTestRequest {
        init {
            require(tests.isNotEmpty())
            require(!debug || tests.size == 1)
        }
    }
}
