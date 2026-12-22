package su.kidoz.jetaprog.plugins.python.frameworks

/**
 * Lightweight lexical index of a Python file. Masking preserves offsets while
 * blanking comment and string interiors so bracket matching never trips on
 * delimiters inside strings or comments.
 */
internal class PythonSourceIndex(
    val text: String,
) {
    val mask: String
    val strings: List<PythonStringToken>
    val calls: List<PythonCall>
    val functions: List<PythonFunction>
    val classes: List<PythonClass>
    private val stringsByStart: Map<Int, PythonStringToken>
    private val openToClose: IntArray

    init {
        val maskChars = text.toCharArray()
        val foundStrings = mutableListOf<PythonStringToken>()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '#') {
                while (i < text.length && text[i] != '\n') {
                    maskChars[i] = ' '
                    i++
                }
                continue
            }
            val prefixLength = stringPrefixLengthAt(text, i)
            if (prefixLength >= 0) {
                val quoteStart = i + prefixLength
                val delimLength = if (text.startsWith(text[quoteStart].toString().repeat(3), quoteStart)) 3 else 1
                val delim = text.substring(quoteStart, quoteStart + delimLength)
                val contentStart = quoteStart + delimLength
                var j = contentStart
                var closed = false
                while (j < text.length) {
                    if (text[j] == '\\' && j + 1 < text.length) {
                        if (maskChars[j] != '\n') maskChars[j] = ' '
                        if (maskChars[j + 1] != '\n') maskChars[j + 1] = ' '
                        j += 2
                        continue
                    }
                    if (text.startsWith(delim, j)) {
                        closed = true
                        break
                    }
                    if (delimLength == 1 && text[j] == '\n') break
                    j++
                }
                val contentEnd = j.coerceAtMost(text.length)
                val end = if (closed) minOf(contentEnd + delimLength, text.length) else contentEnd
                val prefix = text.substring(i, quoteStart)
                val rawInner = if (contentEnd >= contentStart) text.substring(contentStart, contentEnd) else ""
                for (k in contentStart until contentEnd) {
                    if (maskChars[k] != '\n') maskChars[k] = ' '
                }
                for (k in contentEnd until end) maskChars[k] = text[k]
                val isRaw = 'r' in prefix.lowercase()
                val isF = 'f' in prefix.lowercase()
                val isB = 'b' in prefix.lowercase()
                val token =
                    PythonStringToken(
                        start = i,
                        end = end,
                        contentStart = contentStart,
                        contentEnd = contentEnd,
                        prefix = prefix,
                        value =
                            if (isF || isB || !closed) {
                                null
                            } else if (isRaw) {
                                rawInner
                            } else {
                                decodeEscapes(rawInner)
                            },
                        isFString = isF,
                    )
                foundStrings.add(token)
                i = end
                continue
            }
            i++
        }
        strings = foundStrings
        stringsByStart = foundStrings.associateBy { it.start }
        mask = String(maskChars)

        openToClose = IntArray(text.length) { -1 }
        val stack = ArrayList<Int>()
        for (pos in mask.indices) {
            when (mask[pos]) {
                '(', '[', '{' -> {
                    stack.add(pos)
                }

                ')', ']', '}' -> {
                    if (stack.isNotEmpty()) {
                        val open = stack.removeAt(stack.lastIndex)
                        openToClose[open] = pos
                    }
                }
            }
        }

        calls = findCalls()
        functions = findFunctions()
        classes = findClasses()
    }

    fun stringTokenAt(
        valueStart: Int,
        valueEnd: Int,
    ): PythonStringToken? =
        stringsByStart[valueStart]?.takeIf {
            it.end ==
                valueEnd
        }

    fun callAt(offset: Int): PythonCall? =
        calls
            .filter { offset >= it.openParen && offset <= it.closeParen }
            .minByOrNull { it.closeParen - it.openParen }

    fun enclosingCall(
        offset: Int,
        predicate: (PythonCall) -> Boolean,
    ): PythonCall? =
        calls
            .filter { offset >= it.openParen && offset <= it.closeParen && predicate(it) }
            .minByOrNull { it.closeParen - it.openParen }

    private fun findCalls(): List<PythonCall> {
        val result = mutableListOf<PythonCall>()
        for (match in CALL_REGEX.findAll(mask)) {
            val callee = match.groupValues[1]
            if (callee in NON_CALL_KEYWORDS) continue
            val openParen = match.range.last
            if (openParen !in mask.indices || mask[openParen] != '(') continue
            val calleeGroupStart = match.groups[1]?.range?.first ?: match.range.first
            if (!isCalleeBoundary(calleeGroupStart)) continue
            val rawClose = openToClose[openParen]
            val closeParen = if (rawClose >= 0) rawClose else unclosedCallEnd(openParen)
            val unclosed = rawClose < 0
            val args = splitArguments(openParen + 1, closeParen, forParameters = false)
            result.add(
                PythonCall(
                    callee = callee,
                    start = calleeGroupStart,
                    openParen = openParen,
                    closeParen = closeParen,
                    unclosed = unclosed,
                    arguments = args,
                ),
            )
        }
        return result.sortedBy { it.start }
    }

    private fun unclosedCallEnd(openParen: Int): Int {
        var depth = 0
        var p = openParen
        while (p < text.length) {
            when (mask[p]) {
                '(' -> {
                    depth++
                }

                ')' -> {
                    if (--depth <= 0) return p
                }

                '\n' -> {
                    val next = (p + 1 until text.length).firstOrNull { !mask[it].isWhitespace() }
                    if (next == null) return p
                    if (depth <= 1 && !text.substring(next, text.length).startsWith(")")) {
                        val lineStart = (mask.lastIndexOf('\n', p - 1) + 1).coerceAtLeast(0)
                        val lineIndent = text.substring(lineStart, p).takeWhile { it == ' ' || it == '\t' }.length
                        val nextIndent =
                            run {
                                val ls = p + 1
                                val le = text.indexOf('\n', ls).let { if (it < 0) text.length else it }
                                text.substring(ls, le).takeWhile { it == ' ' || it == '\t' }.length
                            }
                        if (nextIndent <= lineIndent && !isContinuationChar(text[next])) return p
                    }
                }
            }
            p++
        }
        return text.length
    }

    private fun isContinuationChar(ch: Char): Boolean = ch in "),]}:+-*/=@"

    private fun isCalleeBoundary(start: Int): Boolean {
        if (start == 0) return true
        val prev = mask[start - 1]
        if (prev == '.' || prev.isLetterOrDigit() || prev == '_') return false
        var p = start - 1
        while (p >= 0 && mask[p].isWhitespace()) p--
        val wordEnd = p + 1
        while (p >= 0 && (mask[p].isLetterOrDigit() || mask[p] == '_')) p--
        val prevWord = mask.substring(p + 1, wordEnd)
        return prevWord !in setOf("def", "class")
    }

    private fun splitArguments(
        from: Int,
        to: Int,
        forParameters: Boolean,
    ): List<PythonCallArg> {
        if (from >= to) return emptyList()
        val segments = mutableListOf<Pair<Int, Int>>()
        var depth = 0
        var segStart = from
        var p = from
        while (p < to) {
            when (mask[p]) {
                in "([{" -> {
                    depth++
                }

                in ")]}" -> {
                    depth--
                }

                ',' -> {
                    if (depth <= 0) {
                        segments.add(segStart to p)
                        segStart = p + 1
                    }
                }
            }
            p++
        }
        if (segStart < to) segments.add(segStart to to)
        return segments.mapNotNull { (s, e) -> buildArg(s, e, forParameters) }
    }

    private fun buildArg(
        segStartRaw: Int,
        segEndRaw: Int,
        forParameters: Boolean,
    ): PythonCallArg? {
        val s = (segStartRaw until segEndRaw).firstOrNull { !mask[it].isWhitespace() } ?: return null
        val e = (segEndRaw - 1 downTo s).firstOrNull { !mask[it].isWhitespace() }?.plus(1) ?: return null
        var depth = 0
        var eq = -1
        var colon = -1
        for (p in s until e) {
            when (mask[p]) {
                in "([{" -> {
                    depth++
                }

                in ")]}" -> {
                    depth--
                }

                '=' -> {
                    val prev = mask.getOrNull(p - 1)
                    if (depth == 0 && eq < 0 && mask.getOrNull(p + 1) != '=' && prev != '=' && prev != '<' &&
                        prev != '>' &&
                        prev != '!'
                    ) {
                        eq = p
                    }
                }

                ':' -> {
                    if (depth == 0 && colon < 0) colon = p
                }
            }
        }
        val rawText = text.substring(s, e).trim()
        val kwName =
            if (eq > s) {
                text.substring(s, eq).trim().takeIf { IDENTIFIER_REGEX.matches(it) }
            } else {
                null
            }
        val valueStart: Int
        val valueEnd: Int
        if (eq >= s) {
            valueStart = (eq + 1 until e).firstOrNull { !mask[it].isWhitespace() } ?: (eq + 1).coerceAtMost(e)
            valueEnd = e
        } else {
            valueStart = s
            valueEnd = e
        }
        val valueText = text.substring(valueStart, valueEnd)
        val literal = stringTokenAt(valueStart, valueEnd)
        val paramMatch = PARAM_NAME_REGEX.find(rawText)
        val paramName = paramMatch?.groupValues?.get(1)
        val typeEnd = if (eq >= 0) eq else e
        return PythonCallArg(
            start = s,
            end = e,
            name = if (forParameters) null else kwName,
            valueStart = valueStart,
            valueEnd = valueEnd,
            valueText = valueText,
            stringLiteral = literal,
            parameterName = paramName,
            typeColon = colon.takeIf { it in s until typeEnd },
            hasDefault = eq >= 0,
        )
    }

    private fun findFunctions(): List<PythonFunction> {
        val result = mutableListOf<PythonFunction>()
        for (match in FUNC_REGEX.findAll(mask)) {
            val name = match.groupValues[2]
            val openParen = match.range.last
            if (openParen !in mask.indices || mask[openParen] != '(') continue
            val closeParen = openToClose[openParen]
            if (closeParen < 0) continue
            val lineStart = (mask.lastIndexOf('\n', match.range.first) + 1).coerceAtLeast(0)
            val indentText = text.substring(lineStart, openParen).takeWhile { it == ' ' || it == '\t' }
            val isAsync = match.value.contains("async")
            var afterParen = closeParen + 1
            while (afterParen < text.length && (mask[afterParen] == ' ' || mask[afterParen] == '\t')) afterParen++
            val hasArrow = afterParen + 1 < text.length && mask.startsWith("->", afterParen)
            var p = if (hasArrow) afterParen + 2 else afterParen
            var depth = 0
            var returnType: String? = null
            while (p < text.length) {
                val ch = mask[p]
                if (ch in "([{") depth++
                if (ch in ")]}") depth--
                if (ch == ':' && depth <= 0) {
                    if (hasArrow) returnType = text.substring(afterParen + 2, p).trim().ifBlank { null }
                    break
                }
                if (ch == '\n' && depth <= 0) break
                p++
            }
            if (p >= text.length || mask[p] != ':') continue
            val params = splitArguments(openParen + 1, closeParen, forParameters = true)
            val (bodyStart, bodyEnd) = blockBounds(p, indentText)
            val decorators = decoratorsBefore(lineStart)
            result.add(
                PythonFunction(
                    name = name,
                    start = lineStart,
                    indent = indentText,
                    openParen = openParen,
                    closeParen = closeParen,
                    colonOffset = p,
                    returnType = returnType,
                    parameters = params,
                    decorators = decorators,
                    isAsync = isAsync,
                    bodyStart = bodyStart,
                    bodyEnd = bodyEnd,
                ),
            )
        }
        return result.sortedBy { it.lineStart }
    }

    private fun decoratorsBefore(defLineStart: Int): List<PythonDecorator> {
        val found = mutableListOf<PythonDecorator>()
        var cursor = defLineStart
        while (cursor > 0) {
            val prevLineEnd = (cursor - 1).coerceAtLeast(0)
            val prevLineStart = (mask.lastIndexOf('\n', (prevLineEnd - 1).coerceAtLeast(0)) + 1).coerceAtLeast(0)
            val lineMask = mask.substring(prevLineStart, prevLineEnd)
            val trimmed = lineMask.trimStart()
            val firstNonSpace = prevLineStart + (lineMask.length - trimmed.length)
            if (trimmed.startsWith('@') && firstNonSpace < prevLineEnd && mask[firstNonSpace] == '@') {
                val dec = parseDecoratorAt(firstNonSpace, prevLineEnd)
                if (dec != null && mask.substring(dec.end, prevLineEnd).isBlank()) {
                    found.add(0, dec)
                    cursor = prevLineStart
                    continue
                }
            }
            break
        }
        return found
    }

    private fun parseDecoratorAt(
        at: Int,
        lineEnd: Int,
    ): PythonDecorator? {
        var p = at + 1
        val nameStart = p
        while (p < lineEnd && (mask[p].isLetterOrDigit() || mask[p] in "_.")) p++
        val name = text.substring(nameStart, p)
        if (!name.matches(Regex("[A-Za-z_]\\w*(\\.[A-Za-z_]\\w*)*"))) return null
        while (p < lineEnd && mask[p] in " \t") p++
        if (p < lineEnd && mask[p] == '(') {
            val close = openToClose[p]
            if (close >= 0) {
                return PythonDecorator(
                    name,
                    at,
                    close + 1,
                    p,
                    close,
                    splitArguments(p + 1, close, forParameters = false),
                )
            }
        }
        return PythonDecorator(name, at, p, -1, -1, emptyList())
    }

    private fun findClasses(): List<PythonClass> {
        val result = mutableListOf<PythonClass>()
        for (match in CLASS_REGEX.findAll(mask)) {
            val name = match.groupValues[1]
            val tailIdx = match.range.last
            if (tailIdx !in mask.indices || mask[tailIdx] !in listOf('(', ':')) continue
            val closeParen =
                if (mask[tailIdx] ==
                    '('
                ) {
                    openToClose[tailIdx].takeIf { it >= 0 } ?: continue
                } else {
                    tailIdx - 1
                }
            var p = closeParen + 1
            while (p < text.length && mask[p] != ':') p++
            if (p >= text.length || mask[p] != ':') continue
            val lineStart = (mask.lastIndexOf('\n', match.range.first) + 1).coerceAtLeast(0)
            val indentText = text.substring(lineStart, tailIdx).takeWhile { it == ' ' || it == '\t' }
            val bases =
                if (mask[tailIdx] == '(') {
                    text
                        .substring(tailIdx + 1, closeParen)
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                } else {
                    emptyList()
                }
            val (bodyStart, bodyEnd) = blockBounds(p, indentText)
            result.add(PythonClass(name, bases, lineStart, indentText, bodyStart, bodyEnd, p))
        }
        return result.sortedBy { it.startLineOffset }
    }

    /** Returns body start and the end offset just past the last line belonging to the block. */
    private fun blockBounds(
        headerColon: Int,
        headerIndent: String,
    ): Pair<Int, Int> {
        val newline = text.indexOf('\n', headerColon).let { if (it < 0) text.length else it }
        val inline = text.substring(headerColon + 1, newline)
        if (inline.isNotBlank()) return (headerColon + 1 to newline)
        var cursor = newline + 1
        var firstBodyLine = -1
        var lastBodyEnd = newline
        while (cursor <= text.length && cursor < text.length) {
            val lineEnd = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }
            val lineText = text.substring(cursor, lineEnd)
            val trimmed = lineText.trimStart()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) {
                cursor = lineEnd + 1
                continue
            }
            val lineIndent = lineText.takeWhile { it == ' ' || it == '\t' }
            if (lineIndent.length <= headerIndent.length) break
            if (firstBodyLine < 0) firstBodyLine = cursor
            lastBodyEnd = lineEnd
            cursor = lineEnd + 1
        }
        val bodyStart = if (firstBodyLine >= 0) firstBodyLine else newline + 1
        val bodyEnd = if (lastBodyEnd > newline) lastBodyEnd else bodyStart
        return bodyStart to bodyEnd
    }

    companion object {
        private val CALL_REGEX = Regex("(?:^|[^A-Za-z0-9_.])([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)\\s*\\(")
        private val FUNC_REGEX = Regex("(?:^|\\n)([ \\t]*)(?:async[ \\t]+)?def[ \\t]+([A-Za-z_]\\w*)[ \\t]*\\(")
        private val CLASS_REGEX = Regex("(?:^|\\n)[ \\t]*class[ \\t]+([A-Za-z_]\\w*)[ \\t]*[(:]")
        private val IDENTIFIER_REGEX = Regex("[A-Za-z_]\\w*")
        private val PARAM_NAME_REGEX = Regex("^\\s*\\*{0,2}\\s*([A-Za-z_]\\w*)")
        private val NON_CALL_KEYWORDS =
            setOf(
                "if",
                "while",
                "for",
                "with",
                "return",
                "assert",
                "elif",
                "not",
                "and",
                "or",
                "in",
                "is",
                "lambda",
                "yield",
                "await",
            )

        private fun stringPrefixLengthAt(
            text: String,
            index: Int,
        ): Int {
            val ch = text[index]
            if (ch == '"' || ch == '\'') return 0
            if (!ch.isLetter() || ch !in "rRbBuUfF") return -1
            if (index > 0) {
                val prev = text[index - 1]
                if (prev.isLetterOrDigit() || prev == '_') return -1
            }
            var p = index
            while (p < text.length && p - index < 2 && text[p].isLetter() && text[p] in "rRbBuUfF") p++
            if (p == index || p >= text.length || (text[p] != '"' && text[p] != '\'')) return -1
            val prefix = text.substring(index, p).lowercase()
            if (prefix !in setOf("r", "u", "b", "f", "rb", "br", "rf", "fr")) return -1
            return p - index
        }

        private fun decodeEscapes(raw: String): String {
            if ('\\' !in raw) return raw
            val out = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c != '\\' || i + 1 >= raw.length) {
                    out.append(c)
                    i++
                    continue
                }
                val next = raw[i + 1]
                i += 2
                when (next) {
                    'n' -> {
                        out.append('\n')
                    }

                    't' -> {
                        out.append('\t')
                    }

                    'r' -> {
                        out.append('\r')
                    }

                    '\\' -> {
                        out.append('\\')
                    }

                    '"' -> {
                        out.append('"')
                    }

                    '\'' -> {
                        out.append('\'')
                    }

                    '0' -> {
                        out.append('\u0000')
                    }

                    'x' -> {
                        val hex = raw.substring(i, minOf(i + 2, raw.length)).toIntOrNull(16)
                        if (hex != null) {
                            out.append(hex.toChar())
                            i += 2
                        } else {
                            out.append("\\x")
                        }
                    }

                    else -> {
                        out.append('\\').append(next)
                    }
                }
            }
            return out.toString()
        }
    }
}

internal data class PythonStringToken(
    val start: Int,
    val end: Int,
    val contentStart: Int,
    val contentEnd: Int,
    val prefix: String,
    val value: String?,
    val isFString: Boolean,
)

internal data class PythonCallArg(
    val start: Int,
    val end: Int,
    val name: String?,
    val valueStart: Int,
    val valueEnd: Int,
    val valueText: String,
    val stringLiteral: PythonStringToken?,
    val parameterName: String?,
    val typeColon: Int?,
    val hasDefault: Boolean,
) {
    val isStarArgs: Boolean get() = valueText.trimStart().startsWith("*")
}

internal data class PythonCall(
    val callee: String,
    val start: Int,
    val openParen: Int,
    val closeParen: Int,
    val unclosed: Boolean,
    val arguments: List<PythonCallArg>,
) {
    val shortName: String get() = callee.substringAfterLast('.')
}

internal data class PythonDecorator(
    val callee: String,
    val start: Int,
    val end: Int,
    val openParen: Int,
    val closeParen: Int,
    val arguments: List<PythonCallArg>,
) {
    val shortName: String get() = callee.substringAfterLast('.')
    val receiverName: String get() = callee.substringBeforeLast('.', missingDelimiterValue = "")
}

internal data class PythonFunction(
    val name: String,
    val start: Int,
    val indent: String,
    val openParen: Int,
    val closeParen: Int,
    val colonOffset: Int,
    val returnType: String?,
    val parameters: List<PythonCallArg>,
    val decorators: List<PythonDecorator>,
    val isAsync: Boolean,
    val bodyStart: Int,
    val bodyEnd: Int,
) {
    val lineStart: Int get() = start
    val parameterNames: Set<String> get() = parameters.mapNotNull { it.parameterName }.toSet()
}

internal data class PythonClass(
    val name: String,
    val bases: List<String>,
    val startLineOffset: Int,
    val indent: String,
    val bodyStart: Int,
    val bodyEnd: Int,
    val headerEnd: Int,
) {
    fun hasBase(shortName: String): Boolean =
        bases.any {
            it.substringBefore('[').substringAfterLast('.').trim() ==
                shortName
        }
}
