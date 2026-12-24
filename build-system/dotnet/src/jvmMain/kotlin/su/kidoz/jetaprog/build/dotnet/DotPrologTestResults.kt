package su.kidoz.jetaprog.build.dotnet

/** DotProlog.Testing uses the module-qualified display name and zero arity as its MTP UID. */
internal fun prologSelector(name: String): String = "prolog:$name/0"

private val outcomeLine = Regex("""^(passed|failed|skipped) (.+)$""")
private val totalLine = Regex("""^\s*total:\s*(\d+)\s*$""")

/** Read detailed MTP output and reject truncated reports rather than showing a partial pass. */
internal fun prologTestResults(output: String): List<DotNetTest> {
    val lines = output.lines()
    val summary = lines.indexOfLast { it.startsWith("Test run summary:") }
    val total =
        lines.drop(summary + 1).firstNotNullOfOrNull {
            totalLine
                .matchEntire(it)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
        }
    check(summary >= 0 && total != null) { "Missing DotProlog test summary.\n${output.takeLast(2000)}" }
    val tests = mutableListOf<DotNetTest>()
    for (index in 0 until summary) {
        val match = outcomeLine.matchEntire(lines[index]) ?: continue
        val (status, name) = match.destructured
        val outcome =
            when (status) {
                "passed" -> TestOutcome.PASSED
                "failed" -> TestOutcome.FAILED
                else -> TestOutcome.SKIPPED
            }
        val details =
            lines
                .subList(index + 1, summary)
                .takeWhile { it.startsWith("  ") }
                .filterNot { it.startsWith("  from ") }
                .map(String::trim)
                .distinct()
                .joinToString("\n")
        val case = DotNetTestCase(name, outcome, 0L, details)
        tests += DotNetTest(name, prologSelector(name), platform = true, cases = listOf(case))
    }
    check(tests.size == total) { "Expected $total DotProlog test results, received ${tests.size}." }
    return tests
}
