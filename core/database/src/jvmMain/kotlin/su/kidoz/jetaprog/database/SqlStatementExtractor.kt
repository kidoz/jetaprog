package su.kidoz.jetaprog.database

/** A SQL statement slice located within a source document. */
public data class ExtractedSqlStatement(
    /** Trimmed executable SQL text. */
    val sql: String,
    /** Inclusive start character offset of [sql] in the source document. */
    val startOffset: Int,
    /** Exclusive end character offset of [sql] in the source document. */
    val endOffset: Int,
)

/**
 * Dialect-aware SQL statement splitter and caret/selection resolver for PostgreSQL and StarRocks.
 *
 * Correctly skips single-line comments (`--` and StarRocks `#`), nested block comments (`/* ... */`),
 * quoted strings/identifiers, and PostgreSQL dollar-quoted literals (`$$...$$`, `$tag$...$tag$`) so
 * semicolons inside literals or PL/pgSQL blocks never split a statement prematurely.
 */
public object SqlStatementExtractor {
    /**
     * Resolves the SQL statement to execute given [documentText], [caretOffset], and optional
     * [selectionRange] (half-open character offsets `[start, end)`).
     *
     * If [selectionRange] selects non-blank SQL, that selection is returned verbatim. Otherwise the
     * statement containing [caretOffset] (or immediately preceding it when the caret sits after a
     * trailing semicolon) is returned.
     */
    public fun extractToExecute(
        documentText: String,
        caretOffset: Int,
        selectionRange: IntRange? = null,
        dialect: DatabaseDialect = DatabaseDialect.POSTGRESQL,
    ): ExtractedSqlStatement? {
        if (documentText.isBlank()) return null

        if (selectionRange != null && !selectionRange.isEmpty()) {
            val start = selectionRange.first.coerceIn(0, documentText.length)
            val end = (selectionRange.last + 1).coerceIn(start, documentText.length)
            val raw = documentText.substring(start, end)
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                val leadTrim = raw.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                val trimmedStart = start + leadTrim
                return ExtractedSqlStatement(
                    sql = trimmed,
                    startOffset = trimmedStart,
                    endOffset = trimmedStart + trimmed.length,
                )
            }
        }

        val statements = splitStatements(documentText, dialect)
        if (statements.isEmpty()) return null

        val clampedCaret = caretOffset.coerceIn(0, documentText.length)

        // 1. Caret directly inside or right at the boundary of a statement (including right after its `;`).
        statements
            .firstOrNull { stmt ->
                val boundaryEnd =
                    if (stmt.endOffset < documentText.length && documentText[stmt.endOffset] == ';') {
                        stmt.endOffset + 1
                    } else {
                        stmt.endOffset
                    }
                clampedCaret in stmt.startOffset..boundaryEnd
            }?.let { return it }

        // 2. Caret in trailing whitespace on the same line after a statement -> prefer the preceding statement.
        val preceding = statements.lastOrNull { it.endOffset <= clampedCaret }
        val following = statements.firstOrNull { it.startOffset >= clampedCaret }
        if (preceding != null && following != null) {
            val gapBefore = documentText.substring(preceding.endOffset, clampedCaret)
            if ('\n' !in gapBefore) return preceding
            val gapAfter = documentText.substring(clampedCaret, following.startOffset)
            return if ('\n' !in gapAfter) following else preceding
        }
        return preceding ?: following
    }

    /** Splits [sql] into individual non-empty statements for [dialect]. */
    public fun splitStatements(
        sql: String,
        dialect: DatabaseDialect = DatabaseDialect.POSTGRESQL,
    ): List<ExtractedSqlStatement> {
        val result = mutableListOf<ExtractedSqlStatement>()
        if (!dialect.isSql) {
            // A MongoDB command may span lines. Redis accepts one command per line.
            var start = 0
            while (start < sql.length) {
                val end =
                    if (dialect ==
                        DatabaseDialect.REDIS
                    ) {
                        sql.indexOf('\n', start).takeIf { it >= 0 } ?: sql.length
                    } else {
                        sql.length
                    }
                val command = sql.substring(start, end).trim()
                if (command.isNotEmpty()) {
                    val offset = sql.indexOf(command, start)
                    result += ExtractedSqlStatement(command, offset, offset + command.length)
                }
                start = end + 1
            }
            return result
        }
        var stmtStart = 0
        scan(sql, dialect) { i ->
            if (sql[i] == ';') {
                addTrimmedStatement(sql, stmtStart, i, result)
                stmtStart = i + 1
            }
        }
        if (stmtStart < sql.length) addTrimmedStatement(sql, stmtStart, sql.length, result)
        return result
    }

    /** Replaces quoted content and comments with spaces, preserving offsets. */
    public fun executableText(
        sql: String,
        dialect: DatabaseDialect,
    ): String {
        val text = CharArray(sql.length) { ' ' }
        scan(sql, dialect) { text[it] = sql[it] }
        return text.concatToString()
    }

    private inline fun scan(
        sql: String,
        dialect: DatabaseDialect,
        visit: (Int) -> Unit,
    ) {
        var i = 0
        val len = sql.length
        val backslashQuotes = dialect.mysqlSyntax || dialect == DatabaseDialect.CLICKHOUSE

        while (i < len) {
            val ch = sql[i]
            when {
                // Line comment: `--`
                ch == '-' && i + 1 < len && sql[i + 1] == '-' -> {
                    i = skipToLineEnd(sql, i + 2)
                }

                // MySQL-family and ClickHouse line comments
                backslashQuotes && ch == '#' -> {
                    i = skipToLineEnd(sql, i + 1)
                }

                // Nested block comment `/* ... */`
                ch == '/' && i + 1 < len && sql[i + 1] == '*' -> {
                    i = skipBlockComment(sql, i + 2)
                }

                // PostgreSQL dollar-quoted string `$tag$...$tag$`
                dialect == DatabaseDialect.POSTGRESQL && ch == '$' -> {
                    val tag = dollarTagAt(sql, i)
                    if (tag != null) {
                        val close = sql.indexOf(tag, i + tag.length)
                        i = if (close >= 0) close + tag.length else len
                    } else {
                        i++
                    }
                }

                // PostgreSQL escape string `E'...'`
                dialect == DatabaseDialect.POSTGRESQL &&
                    (ch == 'E' || ch == 'e') &&
                    i + 1 < len &&
                    sql[i + 1] == '\'' &&
                    (i == 0 || !sql[i - 1].isIdentifierChar()) -> {
                    i = skipQuoted(sql, i + 2, quote = '\'', backslashEscapes = true)
                }

                dialect == DatabaseDialect.SQLSERVER && ch == '[' -> {
                    i = skipQuoted(sql, i + 1, quote = ']', backslashEscapes = false)
                }

                // Single-quoted string
                ch == '\'' -> {
                    i =
                        skipQuoted(
                            sql,
                            i + 1,
                            quote = '\'',
                            backslashEscapes = backslashQuotes,
                        )
                }

                // Double-quoted identifier (PG) or string (StarRocks)
                ch == '"' -> {
                    i =
                        skipQuoted(
                            sql,
                            i + 1,
                            quote = '"',
                            backslashEscapes = backslashQuotes,
                        )
                }

                dialect == DatabaseDialect.SQLITE && ch == '[' -> {
                    val end = sql.indexOf(']', i + 1)
                    i = if (end < 0) len else end + 1
                }

                (backslashQuotes || dialect == DatabaseDialect.SQLITE) && ch == '`' -> {
                    i = skipQuoted(sql, i + 1, quote = '`', backslashEscapes = dialect == DatabaseDialect.CLICKHOUSE)
                }

                else -> {
                    visit(i)
                    i++
                }
            }
        }
    }

    private fun addTrimmedStatement(
        sql: String,
        rawStart: Int,
        rawEnd: Int,
        out: MutableList<ExtractedSqlStatement>,
    ) {
        var start = rawStart
        var end = rawEnd
        while (start < end && sql[start].isWhitespace()) start++
        while (end > start && sql[end - 1].isWhitespace()) end--
        if (start < end) {
            val slice = sql.substring(start, end)
            if (hasExecutableTokens(slice)) {
                out += ExtractedSqlStatement(sql = slice, startOffset = start, endOffset = end)
            }
        }
    }

    private fun hasExecutableTokens(slice: String): Boolean {
        var i = 0
        val len = slice.length
        while (i < len) {
            val ch = slice[i]
            when {
                ch.isWhitespace() -> i++
                ch == '-' && i + 1 < len && slice[i + 1] == '-' -> i = skipToLineEnd(slice, i + 2)
                ch == '#' -> i = skipToLineEnd(slice, i + 1)
                ch == '/' && i + 1 < len && slice[i + 1] == '*' -> i = skipBlockComment(slice, i + 2)
                else -> return true
            }
        }
        return false
    }

    private fun skipToLineEnd(
        sql: String,
        start: Int,
    ): Int {
        var i = start
        while (i < sql.length && sql[i] != '\n') i++
        return i
    }

    private fun skipBlockComment(
        sql: String,
        start: Int,
    ): Int {
        var i = start
        var depth = 1
        while (i < sql.length && depth > 0) {
            when {
                sql[i] == '/' && i + 1 < sql.length && sql[i + 1] == '*' -> {
                    depth++
                    i += 2
                }

                sql[i] == '*' && i + 1 < sql.length && sql[i + 1] == '/' -> {
                    depth--
                    i += 2
                }

                else -> {
                    i++
                }
            }
        }
        return i
    }

    private fun skipQuoted(
        sql: String,
        start: Int,
        quote: Char,
        backslashEscapes: Boolean,
    ): Int {
        var i = start
        while (i < sql.length) {
            val ch = sql[i]
            when {
                backslashEscapes && ch == '\\' -> {
                    i += if (i + 1 < sql.length) 2 else 1
                }

                ch == quote && i + 1 < sql.length && sql[i + 1] == quote -> {
                    i += 2
                }

                ch == quote -> {
                    return i + 1
                }

                else -> {
                    i++
                }
            }
        }
        return sql.length
    }

    private fun dollarTagAt(
        sql: String,
        position: Int,
    ): String? {
        if (sql[position] != '$') return null
        var end = position + 1
        if (end < sql.length && sql[end] == '$') return "$$"
        val first = sql.getOrNull(end) ?: return null
        if (!first.isLetter() && first != '_') return null
        end++
        while (end < sql.length && (sql[end].isLetterOrDigit() || sql[end] == '_')) end++
        return if (end < sql.length && sql[end] == '$') sql.substring(position, end + 1) else null
    }

    private fun Char.isIdentifierChar(): Boolean = isLetterOrDigit() || this == '_' || this == '$'
}
