package su.kidoz.jetaprog.build.dotnet

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException

/** Retain source spans for decoded, escaped JSON paths and for compatibility fixes. */
private data class FilterValue(
    val start: Int,
    val length: Int,
    val string: String? = null,
    val fields: Map<String, FilterValue>? = null,
    val elements: List<FilterValue>? = null,
)

private class FilterReader(
    private val doc: DotNetDocument,
) {
    private val source = doc.text
    private var pos = if (source.startsWith('\uFEFF')) 1 else 0
    private val portable = doc.workspace.targets.none { it.sdkVersion?.startsWith("11.") == true }

    fun read(): FilterValue? =
        try {
            val root = value(0)
            skip()
            require(pos == source.length)
            root
        } catch (_: IllegalArgumentException) {
            doc.report(pos.coerceAtMost(source.lastIndex), 1, "Invalid solution filter JSON")
            null
        }

    private fun skip() {
        while (pos < source.length) {
            val start = pos
            when {
                source[pos] in " \n\t\r" -> {
                    pos++
                    continue
                }

                source.startsWith("//", pos) -> {
                    pos =
                        source.indexOf('\n', pos).let { if (it < 0) source.length else it }
                }

                source.startsWith("/*", pos) -> {
                    val end = source.indexOf("*/", pos + 2)
                    require(end >= 0)
                    pos = end + 2
                }

                else -> {
                    return
                }
            }
            if (portable) doc.report(start, pos - start, "Comments are incompatible with dotnet sln in SDK 10", true)
        }
    }

    private fun take(c: Char): Boolean {
        skip()
        if (source.getOrNull(pos) != c) return false
        pos++
        return true
    }

    private fun string(): String {
        val start = pos
        require(source.getOrNull(pos) == '"')
        pos++
        while (pos < source.length) {
            val c = source[pos++]
            require(c >= ' ')
            if (c == '"') return Json.decodeFromString<String>(source.substring(start, pos))
            if (c == '\\') pos++
        }
        throw SerializationException("Unterminated string")
    }

    private fun value(depth: Int): FilterValue {
        require(depth < 64)
        skip()
        val at = pos
        if (source.getOrNull(pos) == '"') {
            val decoded = string()
            return FilterValue(at + 1, pos - at - 2, string = decoded)
        }
        val obj = take('{')
        if (!obj && !take('[')) {
            val primitive = literal.matchAt(source, pos) ?: throw SerializationException("Expected value")
            pos += primitive.value.length
            return FilterValue(at, pos - at)
        }
        val fields = mutableMapOf<String, FilterValue>()
        val items = mutableListOf<FilterValue>()
        val close = if (obj) '}' else ']'
        if (!take(close)) {
            while (true) {
                skip()
                if (obj) {
                    val start = pos
                    val key = string()
                    if (key in fields) doc.report(start, pos - start, "Duplicate filter key '$key'")
                    require(take(':'))
                    fields[key] = value(depth + 1)
                } else {
                    items.add(value(depth + 1))
                }
                if (take(close)) break
                require(take(','))
                val comma = pos - 1
                if (take(close)) {
                    if (portable) {
                        doc.report(
                            comma,
                            1,
                            "Trailing comma is incompatible with dotnet sln in SDK 10",
                            true,
                            "",
                        )
                    }
                    break
                }
            }
        }
        return if (obj) FilterValue(at, 1, fields = fields) else FilterValue(at, 1, elements = items)
    }

    private companion object {
        val literal = Regex("""true|false|null|-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?""")
    }
}

internal fun DotNetDocument.checkFilter() {
    val root = FilterReader(this).read() ?: return
    val solution = root.fields?.get("solution")
    if (solution?.fields == null) {
        report(solution?.start ?: root.start, 1, "Expected a solution object")
        return
    }
    val path = solution.fields["path"]
    val name = path?.string
    val file =
        if (path == null || name.isNullOrBlank() || !name.isSolution()) {
            report(path?.start ?: solution.start, path?.length ?: 1, "Expected solution.path ending in .sln or .slnx")
            null
        } else {
            reference(name, path.start, path.length)
        }
    val projects = solution.fields["projects"]
    if (projects?.elements == null) {
        report(projects?.start ?: solution.start, 1, "Expected solution.projects array")
        return
    }
    val members =
        if (file != null && file.length() <= 4_000_000) {
            try {
                solutionMembers(file.path, file.readText())?.keys?.map { it.solutionKey() }?.toSet()
            } catch (_: IOException) {
                null
            }
        } else {
            null
        }
    val seen = mutableSetOf<String>()
    for (item in projects.elements) {
        val project = item.string
        if (project.isNullOrBlank()) {
            report(item.start, item.length, "Expected a nonempty project path")
            continue
        }
        val key = project.solutionKey()
        if (!seen.add(key)) report(item.start, item.length, "Duplicate filter entry", true)
        if (members != null && key !in members) {
            report(item.start, item.length, "Project is absent from the referenced solution")
        } else if (file != null) {
            reference(project, item.start, item.length, file.parentFile)
        }
    }
}
