package su.kidoz.jetaprog.app.python

import java.io.File

private val testClass = Regex("""^class\s+(Test\w*)\s*[:(]""")
private val testFunction = Regex("""^(\s*)(?:async\s+)?def\s+(test\w*)\s*\(""")

/** Fast, side-effect-free gutter hints. Explicit pytest collection handles customized discovery. */
internal fun pytestTargets(
    path: String,
    text: String,
): Map<Int, String> {
    val name = File(path).name
    if (!name.endsWith(".py") || (!name.startsWith("test_") && !name.endsWith("_test.py"))) return emptyMap()
    return buildMap {
        var owner: String? = null
        var methodIndent: Int? = null
        text.lineSequence().forEachIndexed { index, line ->
            if (line.isBlank() || line.trimStart().startsWith('#')) return@forEachIndexed
            if (!line.first().isWhitespace()) {
                owner = testClass.find(line)?.groupValues?.get(1)
                methodIndent = null
                if (owner != null) put(index + 1, "$path::$owner")
            } else if (owner != null && methodIndent == null) {
                methodIndent = line.length - line.trimStart().length
            }
            val match = testFunction.find(line) ?: return@forEachIndexed
            val indent = match.groupValues[1].length
            if (indent == 0 || (owner != null && indent == methodIndent)) {
                put(index + 1, listOfNotNull(path, owner, match.groupValues[2]).joinToString("::"))
            }
        }
    }
}
