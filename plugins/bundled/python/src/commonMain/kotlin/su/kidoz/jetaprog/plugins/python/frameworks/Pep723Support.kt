package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.plugins.api.services.TextDocument

/** Completion for PEP 723 `# /// script` inline script metadata blocks. */
internal object Pep723Support {
    private val keyLine = Regex("""^\s*#\s*([A-Za-z_-]*)$""")
    private val versionLine = Regex("""^\s*#\s*requires-python\s*=\s*["']?([><=!~]*\s*[0-9.]*)["']?\s*$""")
    private val depTail = Regex("""[A-Za-z0-9._-]+$""")

    private val commonPackages =
        listOf(
            "pydantic",
            "fastapi",
            "uvicorn",
            "structguru",
            "httpx",
            "requests",
            "rich",
            "typer",
            "click",
            "numpy",
            "pandas",
            "pillow",
            "pyyaml",
            "pytest",
            "pytest-asyncio",
            "ruff",
            "mypy",
            "loguru",
            "orjson",
            "sqlmodel",
        )

    fun complete(
        document: TextDocument,
        position: TextPosition,
    ): CompletionList? {
        val lines = document.getText().split('\n')
        if (position.line !in 0..lines.lastIndex) return null
        val lineIndex = position.line

        var headerLine = -1
        var footerLine = -1
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed.startsWith("# /// script") && i < lineIndex) headerLine = i
            if (headerLine >= 0 && trimmed.startsWith("# ///") && trimmed != "# /// script" && i > headerLine) {
                footerLine = i
                break
            }
        }
        if (headerLine < 0 || lineIndex <= headerLine || (footerLine >= 0 && lineIndex >= footerLine)) return null

        val currentLine = lines[lineIndex]
        val beforeCursor = currentLine.take(position.column.coerceIn(0, currentLine.length))
        val blockLines = lines.subList(headerLine + 1, if (footerLine >= 0) footerLine else lines.size)
        val relLineIndex = lineIndex - headerLine - 1
        val blockText = blockLines.joinToString("\n")
        val hasRequires = Regex("""requires-python\s*=""").containsMatchIn(blockText)
        val hasDependencies = Regex("""dependencies\s*=""").containsMatchIn(blockText)

        keyLine.matchEntire(beforeCursor)?.let { match ->
            val prefix = match.groupValues[1]
            val candidates =
                listOf(
                    "requires-python" to "PEP 723 Python version requirement, e.g. \">=3.11\"",
                    "dependencies" to "PEP 723 runtime dependency list for `uv run --script`",
                ).filter { (name, _) ->
                    name.startsWith(prefix) && (name != "requires-python" || !hasRequires) &&
                        (name != "dependencies" || !hasDependencies)
                }
            return if (candidates.isEmpty()) {
                null
            } else {
                CompletionList(
                    candidates.map { (name, doc) ->
                        CompletionItem(label = name, kind = CompletionItemKind.Property, detail = doc)
                    },
                )
            }
        }

        val depStart = blockLines.indexOfFirst { "dependencies" in it && "[" in it }
        if (depStart >= 0 && relLineIndex >= depStart) {
            val relLinesAfterStart = blockLines.subList(depStart, blockLines.size)
            val closeRel = relLinesAfterStart.indexOfFirst { "]" in it }
            val effectiveClose = if (closeRel < 0) relLinesAfterStart.lastIndex else closeRel
            if (relLineIndex - depStart <= effectiveClose) {
                val depPrefix = depTail.find(beforeCursor)?.value.orEmpty()
                val listed =
                    Regex("""["']([A-Za-z0-9._-]+)["']""")
                        .findAll(blockText)
                        .map { it.groupValues[1] }
                        .toSet()
                val items =
                    commonPackages
                        .filter { it.startsWith(depPrefix, ignoreCase = true) && it !in listed }
                        .map {
                            CompletionItem(
                                label = it,
                                kind = CompletionItemKind.Reference,
                                detail = "PyPI package",
                            )
                        }
                return if (items.isEmpty()) null else CompletionList(items)
            }
        }

        versionLine.matchEntire(beforeCursor)?.let { match ->
            val typed =
                match.groupValues[1]
                    .substringAfterLast('>')
                    .substringAfterLast('=')
                    .trim()
            val versions = listOf("3.10", "3.11", "3.12", "3.13").filter { it.startsWith(typed) }
            if (versions.isEmpty()) return null
            return CompletionList(
                versions.map { CompletionItem(label = it, kind = CompletionItemKind.Value, detail = "Python version") },
            )
        }
        return null
    }
}
