package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.services.TextDocument

/** A pytest fixture definition discovered in a Python file or conftest. */
internal data class PytestFixture(
    val name: String,
    val filePath: String,
    val offset: Int,
    val line: Int,
    val scope: String,
    val params: List<String>,
)

/** Pure pytest fixture, marker and parametrize editor assistance. */
internal object PytestSupport {
    private val markerRegex = Regex("""pytest\.mark\.([A-Za-z_]\w*)$""")
    private val identifierPart = Regex("""[A-Za-z_]\w*$""")
    private val builtins =
        setOf("self", "cls", "request", "tmp_path", "tmpdir", "monkeypatch", "capsys", "capfd", "caplog", "fixture")

    private data class KnownMarker(
        val name: String,
        val doc: String,
    )

    private val knownMarkers =
        listOf(
            KnownMarker("parametrize", "Run a test function over multiple argument sets."),
            KnownMarker("skip", "Skip this test unconditionally."),
            KnownMarker("skipif", "Skip a test when a condition evaluates to true."),
            KnownMarker("xfail", "Mark a test as expected to fail."),
            KnownMarker("filterwarnings", "Filter warnings emitted during a test."),
            KnownMarker("usefixtures", "Use named fixtures without listing them as parameters."),
        )

    fun fixtures(
        text: String,
        filePath: String,
    ): List<PytestFixture> {
        val index = PythonSourceIndex(text)
        val lineStarts = lineStarts(text)
        return index.functions.mapNotNull { fn ->
            val deco =
                fn.decorators.firstOrNull { it.callee == "fixture" || it.callee.endsWith(".fixture") }
                    ?: return@mapNotNull null
            val scopeArg =
                deco.arguments
                    .firstOrNull { it.name == "scope" }
                    ?.stringLiteral
                    ?.value
                    ?: deco.arguments
                        .firstOrNull { it.name == null }
                        ?.stringLiteral
                        ?.value
            val scope =
                scopeArg?.takeIf { it in setOf("function", "class", "module", "package", "session") } ?: "function"
            PytestFixture(
                name = fn.name,
                filePath = filePath,
                offset = fn.start,
                line = lineNumberAt(lineStarts, fn.start),
                scope = scope,
                params = fn.parameters.mapNotNull { it.parameterName }.filter { it !in setOf("self", "cls") },
            )
        }
    }

    fun completeFixtures(
        document: TextDocument,
        position: TextPosition,
        workspaceFixtures: List<PytestFixture>,
    ): CompletionList? {
        val text = document.getText()
        val offset = document.offsetAt(position)
        val index = PythonSourceIndex(text)
        val path = document.uri.value.filePath()

        val stringToken = index.strings.firstOrNull { offset in it.contentStart..it.contentEnd }
        if (stringToken != null) {
            val call =
                index.enclosingCall(offset) { it.shortName == "getfixturevalue" }
                    ?: index.enclosingCall(offset) { it.callee.endsWith(".usefixtures") || it.callee == "usefixtures" }
            if (call != null) {
                val prefix = text.substring(stringToken.contentStart, offset.coerceAtLeast(stringToken.contentStart))
                return fixtureItems(prefix, workspaceFixtures, currentPath = path, exclude = emptySet())
            }
            return null
        }

        val fn =
            index.functions.firstOrNull { fn ->
                offset in (fn.openParen + 1)..fn.closeParen && fn.name != "__init__"
            } ?: return null
        val existing = fn.parameters.mapNotNull { it.parameterName }.toSet()
        val argPrefix =
            run {
                val linePartStart = text.lastIndexOf(',', offset - 1).let { it + 1 }.coerceAtLeast(fn.openParen + 1)
                val segment = text.substring(linePartStart, offset)
                identifierPart.find(segment)?.value.orEmpty()
            }
        return fixtureItems(argPrefix, workspaceFixtures, currentPath = path, exclude = existing - argPrefix)
    }

    fun completeMarkers(
        document: TextDocument,
        position: TextPosition,
    ): CompletionList? {
        val text = document.getText()
        val offset = document.offsetAt(position)
        val before = text.substring(0, offset.coerceIn(0, text.length))
        val match = markerRegex.find(before) ?: return null
        val prefix = match.groupValues[1]
        val items =
            knownMarkers
                .filter { it.name.startsWith(prefix) }
                .map { CompletionItem(label = it.name, kind = CompletionItemKind.Keyword, detail = it.doc) }
        return if (items.isEmpty()) null else CompletionList(items)
    }

    fun completeParametrizeNames(
        document: TextDocument,
        position: TextPosition,
    ): CompletionList? {
        val text = document.getText()
        val offset = document.offsetAt(position)
        val index = PythonSourceIndex(text)
        val stringToken = index.strings.firstOrNull { offset in it.contentStart..it.contentEnd } ?: return null
        val call =
            index.enclosingCall(offset) { it.callee == "parametrize" || it.callee.endsWith(".parametrize") }
                ?: return null
        val firstArg = call.arguments.firstOrNull() ?: return null
        if (firstArg.start > stringToken.start || firstArg.end < stringToken.end) return null
        val testFn = index.functions.firstOrNull { it.start > call.start } ?: return null
        val entered = text.substring(stringToken.contentStart, offset).split(',')
        val already =
            entered
                .dropLast(1)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        val partial = entered.lastOrNull()?.trim().orEmpty()
        val candidates =
            testFn.parameters
                .mapNotNull { it.parameterName }
                .filter { it !in already && it.startsWith(partial) && it !in builtins }
        if (candidates.isEmpty()) return null
        return CompletionList(
            candidates.map { CompletionItem(label = it, kind = CompletionItemKind.Value, detail = "test parameter") },
        )
    }

    fun fixtureDefinition(
        document: TextDocument,
        position: TextPosition,
        workspaceFixtures: List<PytestFixture>,
    ): List<Location> {
        val text = document.getText()
        val offset = document.offsetAt(position)
        val (word, _, _) = wordAt(text, offset) ?: return emptyList()
        if (word in setOf("self", "cls")) return emptyList()
        val index = PythonSourceIndex(text)
        val inParams =
            index.functions.any { fn ->
                word in fn.parameters.mapNotNull { it.parameterName } &&
                    offset in (fn.openParen + 1) until fn.closeParen
            }
        val stringToken = index.strings.firstOrNull { offset in it.contentStart..it.contentEnd }
        val inFixtureCall =
            stringToken != null &&
                (
                    index.enclosingCall(offset) { it.shortName == "getfixturevalue" } != null ||
                        index.enclosingCall(offset) { it.shortName == "usefixtures" } != null
                )
        if (!inParams && !inFixtureCall) return emptyList()

        val currentPath = document.uri.value.filePath()
        val fixture =
            workspaceFixtures.firstOrNull { it.name == word && it.filePath == currentPath }
                ?: workspaceFixtures.firstOrNull { it.name == word }
                ?: return emptyList()
        val pos = TextPosition(fixture.line, 0)
        return listOf(Location(fileUri(fixture.filePath), TextRange(pos, pos)))
    }

    private fun fixtureItems(
        prefix: String,
        fixtures: List<PytestFixture>,
        currentPath: String,
        exclude: Set<String>,
    ): CompletionList? {
        val ordered =
            fixtures
                .distinctBy { it.name }
                .sortedWith(compareByDescending<PytestFixture> { it.filePath == currentPath }.thenBy { it.name })
        val filtered = ordered.filter { it.name !in exclude && it.name.startsWith(prefix) }
        if (filtered.isEmpty()) return null
        return CompletionList(
            filtered.map {
                CompletionItem(
                    label = it.name,
                    kind = CompletionItemKind.Variable,
                    detail =
                        "fixture · ${it.scope} scope" +
                            if (it.params.isNotEmpty()) " (${it.params.joinToString(", ")})" else "",
                )
            },
        )
    }

    private fun wordAt(
        text: String,
        offset: Int,
    ): Triple<String, Int, Int>? {
        val o = offset.coerceIn(0, text.length)

        fun isPart(c: Char) = c.isLetterOrDigit() || c == '_'
        var s = o
        while (s > 0 && isPart(text[s - 1])) s--
        var e = o
        while (e < text.length && isPart(text[e])) e++
        if (s == e) return null
        return Triple(text.substring(s, e), s, e)
    }

    private fun lineStarts(text: String): IntArray {
        val starts = mutableListOf(0)
        for (i in text.indices) if (text[i] == '\n') starts.add(i + 1)
        return starts.toIntArray()
    }

    private fun lineNumberAt(
        starts: IntArray,
        offset: Int,
    ): Int {
        val idx = starts.binarySearch(offset)
        return if (idx >= 0) idx else (-idx - 2).coerceAtLeast(0)
    }
}
