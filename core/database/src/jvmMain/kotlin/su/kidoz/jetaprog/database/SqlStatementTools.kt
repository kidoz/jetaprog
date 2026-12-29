package su.kidoz.jetaprog.database

/** Local, advisory checks for a single statement. These never authorize execution. */
public object SqlStatementTools {
    private val tokens =
        Regex(
            """[()]|\b(?:(?:(?:LEFT|RIGHT|FULL)(?:[ \t]+OUTER)?|INNER|CROSS)[ \t]+JOIN|(?:GROUP|ORDER)[ \t]+BY|[A-Z_]+)\b""",
            RegexOption.IGNORE_CASE,
        )
    private val clauses = setOf("FROM", "WHERE", "HAVING", "LIMIT", "OFFSET", "RETURNING", "UNION", "VALUES", "SET")

    private fun outer(
        sql: String,
        dialect: DatabaseDialect,
    ): List<MatchResult> {
        val mask = SqlStatementExtractor.executableText(sql, dialect)
        var depth = 0
        return tokens
            .findAll(sql)
            .filter { token ->
                val start = token.range.first
                when {
                    mask[start] == ' ' || sql.getOrNull(start - 1) == ':' -> {
                        false
                    }

                    token.value == "(" -> {
                        depth++
                        false
                    }

                    token.value == ")" -> {
                        depth--
                        false
                    }

                    else -> {
                        depth == 0
                    }
                }
            }.toList()
    }

    /** Inserts line breaks before outer clauses without rewriting quoted or commented text. */
    public fun format(
        sql: String,
        dialect: DatabaseDialect,
    ): String {
        if (!dialect.isSql) return sql
        val copy = StringBuilder(sql)
        val words = outer(sql, dialect)
        for (i in words.indices.reversed()) {
            val word = words[i]
            val keyword = word.value.uppercase()
            if (keyword !in clauses && !keyword.endsWith("JOIN") && !keyword.endsWith(" BY")) continue
            if (keyword == "FROM" && words.getOrNull(i - 1)?.value.equals("delete", true)) continue
            val end = word.range.first
            var start = end
            while (start > 0 && sql[start - 1] in " \t") start--
            if (start > 0 && start < end && sql[start - 1] !in "\r\n") copy.replace(start, end, "\n")
        }
        return copy.toString()
    }

    /** Flags common review points without counting predicates from nested statements. */
    public fun inspect(
        sql: String,
        dialect: DatabaseDialect,
    ): List<String> {
        if (!dialect.isSql) return emptyList()
        val words = outer(sql, dialect).map { it.value.uppercase() }
        val verb = words.firstOrNull { it in verbs } ?: return emptyList()
        return buildList {
            if (verb in writes && "WHERE" !in words) add("$verb has no outer WHERE. Review the affected rows.")
            val bounded =
                "LIMIT" in words || "FETCH" in words ||
                    (dialect == DatabaseDialect.SQLSERVER && "TOP" in words) ||
                    (dialect == DatabaseDialect.ORACLE && "ROWNUM" in words)
            if (verb == "SELECT" && "FROM" in words && !bounded) {
                add("No outer row limit. Consider limiting the preview.")
            }
            if (verb == "SELECT" && wildcard.containsMatchIn(SqlStatementExtractor.executableText(sql, dialect))) {
                add("SELECT * includes every column. Choose fields for a stable result.")
            }
        }
    }

    private val wildcard = Regex("""\bSELECT\s+(?:DISTINCT\s+)?\*""", RegexOption.IGNORE_CASE)
    private val writes = setOf("UPDATE", "DELETE")
    private val verbs = writes + listOf("SELECT", "INSERT", "CREATE", "ALTER", "DROP")
}
