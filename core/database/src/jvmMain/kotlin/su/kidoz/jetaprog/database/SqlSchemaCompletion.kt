package su.kidoz.jetaprog.database

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionSource

/** Local metadata warning with the exact source span in the supplied SQL. */
public data class SqlColumnIssue(
    /** Inclusive UTF-16 offsets in the statement. */
    val range: IntRange,
    /** Explanation for the user. */
    val message: String,
)

/**
 * Fast, schema-aware SQL completion engine for SQL connections.
 *
 * Uses cached introspected [DatabaseSchema] metadata plus dialect keywords, types, and functions
 * without performing any blocking JDBC round-trips during typing.
 */
public object SqlSchemaCompletion {
    /**
     * Computes ranked [CompletionItem] suggestions for [sql] at [caretOffset].
     */
    public fun complete(
        sql: String,
        caretOffset: Int,
        dialect: DatabaseDialect,
        schemas: List<DatabaseSchema>,
    ): List<CompletionItem> {
        if (!dialect.isSql) return emptyList()
        val clamped = caretOffset.coerceIn(0, sql.length)
        val beforeCaret = sql.substring(0, clamped)
        if (!codeAt(beforeCaret, dialect)) return emptyList()
        val qualifierChain = extractQualifierChain(beforeCaret)
        val statementText =
            SqlStatementExtractor.extractToExecute(sql, clamped, dialect = dialect)?.sql ?: sql
        val referencedTables = resolveReferencedTables(statementText, schemas, dialect)

        if (qualifierChain.isNotEmpty()) {
            return completeAfterDot(beforeCaret, qualifierChain, dialect, schemas, referencedTables)
        }

        val expectTableContext = isTableContext(beforeCaret)
        val items = LinkedHashMap<String, CompletionItem>()

        if (expectTableContext) {
            addCatalogsAndSchemas(schemas, dialect, items, priority = 90)
            addAllTables(schemas, dialect, items, priority = 100)
            addDialectItems(dialect, items, priority = 30)
        } else {
            // Columns from tables referenced in the current statement rank highest.
            val sources = referencedTables.values.distinct()
            val repeated =
                if (sources.size < 2) {
                    emptySet()
                } else {
                    sources
                        .flatMap { it.table.columns }
                        .groupingBy { it.name.lowercase() }
                        .eachCount()
                        .filterValues { it > 1 }
                        .keys
                }
            sources.forEach { resolved ->
                addColumns(resolved.table, resolved.schema, dialect, items, 120, resolved.qualifier, repeated)
            }
            addAllTables(schemas, dialect, items, priority = 70)
            addCatalogsAndSchemas(schemas, dialect, items, priority = 60)
            addDialectItems(dialect, items, priority = 50)
        }

        return ranked(items, beforeCaret)
    }

    private fun codeAt(
        prefix: String,
        dialect: DatabaseDialect,
    ): Boolean = SqlStatementExtractor.executableText(prefix + "x", dialect).last() == 'x'

    private fun completeAfterDot(
        beforeCaret: String,
        chain: List<String>,
        dialect: DatabaseDialect,
        schemas: List<DatabaseSchema>,
        referencedTables: Map<String, ResolvedTable>,
    ): List<CompletionItem> {
        val items = LinkedHashMap<String, CompletionItem>()

        if (chain.size == 1) {
            val qualifier = chain.first()
            // 1. Alias or table name in the current statement -> columns
            referencedTables[qualifier.lowercase()]?.let { resolved ->
                addColumns(resolved.table, resolved.schema, dialect, items, priority = 140)
                return ranked(items, beforeCaret)
            }

            // 2. Any table matching qualifier name -> columns
            schemas.forEach { schema ->
                schema.tables
                    .filter { it.name.equals(qualifier, ignoreCase = true) }
                    .forEach { table -> addColumns(table, schema, dialect, items, priority = 120) }
            }

            // 3. Schema / database name -> tables & views
            schemas
                .filter { it.name.equals(qualifier, ignoreCase = true) }
                .forEach { schema ->
                    schema.tables.forEach { table ->
                        addTableItem(table, schema, dialect, items, priority = 130, includeSchemaTail = false)
                    }
                }

            // 4. StarRocks catalog name -> databases in that catalog
            if (dialect == DatabaseDialect.STARROCKS) {
                schemas
                    .filter { it.catalog.equals(qualifier, ignoreCase = true) }
                    .forEach { schema ->
                        addSchemaItem(schema, dialect, items, priority = 125)
                    }
            }
        } else if (chain.size >= 2) {
            val first = chain[chain.size - 2]
            val second = chain[chain.size - 1]
            val catalog = chain.getOrNull(chain.size - 3)
            // `schema.table.` -> columns
            schemas
                .filter { catalog == null || it.catalog.equals(catalog, true) }
                .filter { it.name.equals(first, ignoreCase = true) }
                .forEach { schema ->
                    schema.tables
                        .filter { it.name.equals(second, ignoreCase = true) }
                        .forEach { table -> addColumns(table, schema, dialect, items, priority = 140) }
                }
            // StarRocks `catalog.database.` -> tables
            if (dialect == DatabaseDialect.STARROCKS) {
                schemas
                    .filter {
                        it.catalog.equals(first, ignoreCase = true) && it.name.equals(second, ignoreCase = true)
                    }.forEach { schema ->
                        schema.tables.forEach { table ->
                            addTableItem(table, schema, dialect, items, priority = 135, includeSchemaTail = false)
                        }
                    }
            }
        }

        return ranked(items, beforeCaret)
    }

    private fun addCatalogsAndSchemas(
        schemas: List<DatabaseSchema>,
        dialect: DatabaseDialect,
        out: MutableMap<String, CompletionItem>,
        priority: Int,
    ) {
        if (dialect == DatabaseDialect.STARROCKS) {
            schemas
                .mapNotNull { it.catalog?.takeIf(String::isNotBlank) }
                .distinct()
                .forEach { catalog ->
                    out.putIfAbsent(
                        "catalog:${catalog.lowercase()}",
                        CompletionItem(
                            label = catalog,
                            kind = CompletionItemKind.Module,
                            detail = "StarRocks catalog",
                            typeText = "catalog",
                            priority = priority,
                            source = CompletionSource.LocalIndex,
                        ),
                    )
                }
        }
        schemas.forEach { schema -> addSchemaItem(schema, dialect, out, priority) }
    }

    private fun addSchemaItem(
        schema: DatabaseSchema,
        dialect: DatabaseDialect,
        out: MutableMap<String, CompletionItem>,
        priority: Int,
    ) {
        val kindLabel = if (dialect == DatabaseDialect.STARROCKS) "database" else "schema"
        out.putIfAbsent(
            "schema:${schema.catalog}:${schema.name.lowercase()}",
            CompletionItem(
                label = schema.name,
                kind = CompletionItemKind.Module,
                detail = schema.catalog?.let { "$it · $kindLabel" } ?: kindLabel,
                typeText = kindLabel,
                priority = priority,
                source = CompletionSource.LocalIndex,
            ),
        )
    }

    private fun addAllTables(
        schemas: List<DatabaseSchema>,
        dialect: DatabaseDialect,
        out: MutableMap<String, CompletionItem>,
        priority: Int,
    ) {
        schemas.forEach { schema ->
            schema.tables.forEach { table ->
                addTableItem(table, schema, dialect, out, priority, includeSchemaTail = true)
            }
        }
    }

    private fun addTableItem(
        table: DatabaseTable,
        schema: DatabaseSchema,
        dialect: DatabaseDialect,
        out: MutableMap<String, CompletionItem>,
        priority: Int,
        includeSchemaTail: Boolean,
    ) {
        val kind =
            if (table.type.contains("VIEW", ignoreCase = true)) {
                CompletionItemKind.Interface
            } else {
                CompletionItemKind.Struct
            }
        val location =
            if (dialect == DatabaseDialect.STARROCKS && !schema.catalog.isNullOrBlank()) {
                "${schema.catalog}.${schema.name}"
            } else {
                schema.name
            }
        out.putIfAbsent(
            "table:$location:${table.name.lowercase()}",
            CompletionItem(
                label = table.name,
                insertText = insertion(table.name, dialect),
                kind = kind,
                detail = "${table.type.lowercase()} ($location)",
                documentation = "$location.${table.name} · ${table.type} · ${table.columns.size} loaded columns",
                tailText = if (includeSchemaTail) " $location" else null,
                typeText = table.type.lowercase(),
                priority = priority,
                source = CompletionSource.LocalIndex,
            ),
        )
    }

    private fun insertion(
        name: String,
        dialect: DatabaseDialect,
    ): String =
        if (SIMPLE_NAME.matches(name) && name.uppercase() !in RESERVED &&
            (dialect != DatabaseDialect.POSTGRESQL || name == name.lowercase())
        ) {
            name
        } else {
            dialect.quoteIdentifier(name)
        }

    private fun addColumns(
        table: DatabaseTable,
        schema: DatabaseSchema,
        dialect: DatabaseDialect,
        out: MutableMap<String, CompletionItem>,
        priority: Int,
        qualifier: String? = null,
        repeated: Set<String> = emptySet(),
    ) {
        table.columns.forEach { col ->
            val prefix = if (qualifier != null && col.name.lowercase() in repeated) "$qualifier." else ""
            val required = if (col.nullable) "Nullable" else "Required"
            val nullableTag = if (col.nullable) "?" else ""
            out.putIfAbsent(
                "col:${schema.catalog}:${schema.name}:${table.name}:$qualifier:${col.name}",
                CompletionItem(
                    label = col.name,
                    insertText = prefix + insertion(col.name, dialect),
                    documentation = "${schema.name}.${table.name}.${col.name} · ${col.typeName} · $required",
                    kind = CompletionItemKind.Field,
                    detail = "${schema.name}.${table.name}.${col.name}",
                    tailText = if (prefix.isEmpty()) " ${table.name}" else " $prefix${col.name}",
                    typeText = "${col.typeName}$nullableTag",
                    priority = priority,
                    source = CompletionSource.LocalIndex,
                ),
            )
        }
    }

    private fun addDialectItems(
        dialect: DatabaseDialect,
        out: MutableMap<String, CompletionItem>,
        priority: Int,
    ) {
        val keywords =
            COMMON_KEYWORDS +
                when (dialect) {
                    DatabaseDialect.POSTGRESQL -> POSTGRES_KEYWORDS
                    DatabaseDialect.STARROCKS -> STARROCKS_KEYWORDS
                    DatabaseDialect.MYSQL -> MYSQL_KEYWORDS
                    DatabaseDialect.MARIADB -> MYSQL_KEYWORDS + "RETURNING"
                    DatabaseDialect.SQLSERVER -> listOf("TOP", "OFFSET", "FETCH NEXT", "APPLY")
                    DatabaseDialect.ORACLE -> listOf("FETCH FIRST", "CONNECT BY", "START WITH", "ROWNUM")
                    DatabaseDialect.CLICKHOUSE -> listOf("PREWHERE", "FINAL", "FORMAT", "LIMIT BY")
                    DatabaseDialect.SQLITE -> listOf("PRAGMA", "GLOB", "WITHOUT ROWID", "RETURNING", "ON CONFLICT")
                    else -> return
                }
        keywords.forEach { kw ->
            out.putIfAbsent(
                "kw:$kw",
                CompletionItem(
                    label = kw,
                    kind = CompletionItemKind.Keyword,
                    detail = "${dialect.displayName} keyword",
                    priority = priority,
                    source = CompletionSource.Keywords,
                ),
            )
        }
        val functions =
            COMMON_FUNCTIONS +
                when (dialect) {
                    DatabaseDialect.POSTGRESQL -> {
                        POSTGRES_FUNCTIONS
                    }

                    DatabaseDialect.STARROCKS -> {
                        STARROCKS_FUNCTIONS
                    }

                    DatabaseDialect.MYSQL, DatabaseDialect.MARIADB -> {
                        listOf("IFNULL", "DATE_FORMAT", "CONCAT", "JSON_EXTRACT", "GROUP_CONCAT", "INSTR")
                    }

                    DatabaseDialect.SQLSERVER -> {
                        listOf("ISNULL", "GETDATE", "LEN", "CHARINDEX")
                    }

                    DatabaseDialect.ORACLE -> {
                        listOf("NVL", "TO_DATE", "TO_CHAR", "INSTR")
                    }

                    DatabaseDialect.CLICKHOUSE -> {
                        listOf("toDate", "countIf", "uniqExact", "position")
                    }

                    DatabaseDialect.SQLITE -> {
                        listOf("IFNULL", "STRFTIME", "TYPEOF", "GROUP_CONCAT", "INSTR")
                    }
                }
        functions.forEach { fn ->
            out.putIfAbsent(
                "fn:$fn",
                CompletionItem(
                    label = fn,
                    insertText = "$fn()",
                    kind = CompletionItemKind.Function,
                    detail = "${dialect.displayName} function",
                    tailText = "()",
                    priority = priority - 5,
                    source = CompletionSource.Keywords,
                ),
            )
        }
        val types =
            when (dialect) {
                DatabaseDialect.POSTGRESQL -> {
                    POSTGRES_TYPES
                }

                DatabaseDialect.STARROCKS -> {
                    STARROCKS_TYPES
                }

                DatabaseDialect.MYSQL, DatabaseDialect.MARIADB -> {
                    listOf("BIGINT", "DATETIME", "UNSIGNED", "VARCHAR", "DECIMAL", "BLOB", "JSON", "TINYINT")
                }

                DatabaseDialect.SQLSERVER -> {
                    listOf("BIT", "DATETIME2", "NVARCHAR", "UNIQUEIDENTIFIER")
                }

                DatabaseDialect.ORACLE -> {
                    listOf("NUMBER", "VARCHAR2", "CLOB", "RAW")
                }

                DatabaseDialect.CLICKHOUSE -> {
                    listOf("UInt64", "String", "DateTime", "Float64")
                }

                DatabaseDialect.SQLITE -> {
                    listOf("INTEGER", "REAL", "TEXT", "BLOB", "NUMERIC")
                }
            }
        types.forEach { typeName ->
            out.putIfAbsent(
                "type:$typeName",
                CompletionItem(
                    label = typeName,
                    kind = CompletionItemKind.Class,
                    detail = "${dialect.displayName} type",
                    priority = priority - 10,
                    source = CompletionSource.Keywords,
                ),
            )
        }
    }

    /**
     * Extracts dot-separated qualifier segments immediately preceding the current word prefix, e.g.:
     * - `"SELECT u.na"` -> `["u"]`
     * - `"SELECT public.users."` -> `["public", "users"]`
     * - `"SELECT "` -> `[]`
     */
    internal fun extractQualifierChain(beforeCaret: String): List<String> {
        var pos = beforeCaret.length
        // Skip the partially typed identifier at the caret.
        while (pos > 0 && beforeCaret[pos - 1].isSqlIdentPart()) pos--
        if (pos == 0 || beforeCaret[pos - 1] != '.') return emptyList()

        val parts = mutableListOf<String>()
        while (pos > 0 && beforeCaret[pos - 1] == '.') {
            pos-- // consume '.'
            val end = pos
            if (pos > 0 && (beforeCaret[pos - 1] == '"' || beforeCaret[pos - 1] == '`')) {
                val quote = beforeCaret[pos - 1]
                pos--
                val close = pos
                while (pos > 0 && beforeCaret[pos - 1] != quote) pos--
                if (pos > 0 && beforeCaret[pos - 1] == quote) {
                    val token = beforeCaret.substring(pos, close)
                    pos-- // consume opening quote
                    if (token.isNotEmpty()) parts += token
                } else {
                    break
                }
            } else {
                while (pos > 0 && beforeCaret[pos - 1].isSqlIdentPart()) pos--
                val token = beforeCaret.substring(pos, end)
                if (token.isNotEmpty()) parts += token else break
            }
        }
        return parts.asReversed()
    }

    private fun isTableContext(beforeCaret: String): Boolean {
        // Strip the current incomplete word and inspect the previous keyword.
        var pos = beforeCaret.length
        while (pos > 0 && beforeCaret[pos - 1].isSqlIdentPart()) pos--
        while (pos > 0 && beforeCaret[pos - 1].isWhitespace()) pos--
        val end = pos
        while (pos > 0 && beforeCaret[pos - 1].isLetter()) pos--
        val prevWord = beforeCaret.substring(pos, end).uppercase()
        return prevWord in TABLE_CLAUSE_KEYWORDS
    }

    /** Resolves a table, alias or column at the caret against the loaded snapshot without fetching metadata. */
    public fun definitions(
        sql: String,
        caret: Int,
        dialect: DatabaseDialect,
        schemas: List<DatabaseSchema>,
    ): List<Pair<DatabaseSchema, DatabaseTable>> {
        if (!dialect.isSql) return emptyList()
        val part = SqlStatementExtractor.extractToExecute(sql, caret, dialect = dialect) ?: return emptyList()
        val offset = (caret - part.startOffset).coerceIn(0, part.sql.length)
        val token =
            Regex("""$IDENT(?:\.$IDENT){0,2}""")
                .findAll(part.sql)
                .firstOrNull { offset in it.range.first..it.range.last + 1 } ?: return emptyList()
        if (!codeAt(part.sql.take(token.range.first), dialect)) return emptyList()
        val chain = Regex(IDENT).findAll(token.value).map { it.value.trim('"', '`') }.toList()
        val references = resolveReferencedTables(part.sql, schemas, dialect)
        val name = chain.last()
        val qualifier = chain.dropLast(1).lastOrNull()
        val catalog = chain.getOrNull(chain.size - 3)
        val alias = references[(qualifier ?: name).lowercase()]
        if (alias != null && (qualifier == null || alias.table.columns.any { it.name.equals(name, true) })) {
            return listOf(alias.schema to alias.table)
        }
        val candidates =
            schemas.flatMap { schema ->
                schema.tables
                    .filter { table ->
                        (catalog == null || schema.catalog.equals(catalog, true)) &&
                            table.name.equals(name, true) && (qualifier == null || schema.name.equals(qualifier, true))
                    }.map { schema to it }
            }
        if (candidates.isNotEmpty()) return candidates
        return references.values
            .filter { ref ->
                (qualifier == null || ref.table.name.equals(qualifier, true)) &&
                    ref.table.columns.any { it.name.equals(name, true) }
            }.map { it.schema to it.table }
            .distinct()
    }

    /** Checks flat SELECT references against loaded metadata without guessing about nested scopes. */
    public fun columnWarnings(
        sql: String,
        dialect: DatabaseDialect,
        schemas: List<DatabaseSchema>,
    ): List<String> = columnIssues(sql, dialect, schemas).map { it.message }.distinct()

    /** Locates suspect fields in a simple SELECT against cached metadata. */
    public fun columnIssues(
        sql: String,
        dialect: DatabaseDialect,
        schemas: List<DatabaseSchema>,
    ): List<SqlColumnIssue> {
        if (!dialect.isSql || schemas.isEmpty()) return emptyList()
        val mask = SqlStatementExtractor.executableText(sql, dialect)
        if (!mask.trimStart().startsWith("SELECT ", true) &&
            !mask.trimStart().startsWith("SELECT\n", true)
        ) {
            return emptyList()
        }
        if (SELECT_TOKEN.findAll(mask).count() != 1 || ';' in mask.trimEnd().removeSuffix(";")) return emptyList()
        val refs = resolveReferencedTables(sql, schemas, dialect)
        val warnings = mutableListOf<SqlColumnIssue>()
        val sources = TABLE_REF_REGEX.findAll(sql).filterNot { mask[it.range.first].isWhitespace() }.toList()
        val declarations = sources.mapNotNull { it.groups[1]?.range }
        for (match in FIELD_USE.findAll(mask)) {
            if (declarations.any { match.range.first in it }) continue
            val owner = refs[match.groupValues[1].lowercase()] ?: continue
            val name = match.groupValues[2]
            if (owner.table.columns.isNotEmpty() && owner.table.columns.none { it.name.equals(name, true) }) {
                val message = "${match.value} is absent from loaded ${owner.schema.name}.${owner.table.name} columns."
                val candidate =
                    owner.table.columns.singleOrNull { field ->
                        SIMPLE_NAME.matches(field.name) && oneEdit(name, field.name)
                    }
                val hint = candidate?.let { " Did you mean ${match.groupValues[1]}.${it.name}?" }.orEmpty()
                warnings.add(SqlColumnIssue(match.range, message + hint))
            }
            if (warnings.size >= 5) break
        }
        if (sources.size > 1 && !USING_JOIN.containsMatchIn(mask)) {
            val projection = mask.substring(0, sources.first().range.first)
            var cursor = projection.indexOf("SELECT", ignoreCase = true) + 6
            val tables = refs.values.distinct()
            for (item in projection.drop(cursor).split(',')) {
                val name = item.trim()
                val start = cursor + item.indexOf(name)
                cursor += item.length + 1
                if (!SIMPLE_NAME.matches(name)) continue
                val owners = tables.filter { ref -> ref.table.columns.any { it.name.equals(name, true) } }
                if (owners.size > 1) {
                    val message = "Qualify $name. It occurs in ${owners.size} loaded tables."
                    warnings.add(SqlColumnIssue(start until start + name.length, message))
                }
                if (warnings.size >= 5) break
            }
        }
        return warnings.take(5)
    }

    // Linear comparison. Avoid ambiguous suggestions and quadratic work while typing.
    private fun oneEdit(
        typed: String,
        candidate: String,
    ): Boolean {
        if (typed.length < 3 || kotlin.math.abs(typed.length - candidate.length) > 1) return false
        val short = if (typed.length <= candidate.length) typed else candidate
        val long = if (typed.length <= candidate.length) candidate else typed
        val first = short.indices.firstOrNull { !short[it].equals(long[it], true) } ?: return true
        val next = if (short.length == long.length) first + 1 else first
        return short.regionMatches(next, long, first + 1, short.length - next, ignoreCase = true)
    }

    /** Expands one simple SELECT wildcard in a copy. Declines joins, compound queries and ambiguous sources. */
    public fun expandWildcard(
        sql: String,
        dialect: DatabaseDialect,
        schemas: List<DatabaseSchema>,
    ): String? {
        if (!dialect.isSql) return null
        val projection = STAR_PROJECTION.find(sql) ?: return null
        val mask = SqlStatementExtractor.executableText(sql, dialect)
        if (SELECT_TOKEN.findAll(mask).count() != 1 || COMPLEX_SOURCE.containsMatchIn(mask)) return null
        val from = TABLE_REF_REGEX.find(sql) ?: return null
        val suffix = mask.drop(from.range.last + 1).substringBefore(';')
        if (!SIMPLE_TAIL.matches(suffix) || ';' in mask.trimEnd().removeSuffix(";")) return null
        val refs = resolveReferencedTables(sql, schemas, dialect)
        val owner = refs.values.distinct().singleOrNull() ?: return null
        val prefix = projection.groupValues[1]
        if (prefix.isNotEmpty() && prefix.dropLast(1).lowercase() !in refs) return null
        val columns = owner.table.columns.sortedBy { it.ordinal }
        if (columns.isEmpty() || columns.map { it.name }.distinct().size != columns.size) return null
        val fields = columns.joinToString(",\n       ") { prefix + dialect.quoteIdentifier(it.name) }
        val star = projection.groups[2] ?: return null
        return sql.replaceRange(star.range, fields.removePrefix(prefix))
    }

    private val SELECT_TOKEN = Regex("""\bSELECT\b""", RegexOption.IGNORE_CASE)
    private val USING_JOIN = Regex("""\b(?:USING|NATURAL)\b""", RegexOption.IGNORE_CASE)
    private val FIELD_USE = Regex("""(?<![:\w.])([a-zA-Z_]\w*)\.([a-zA-Z_]\w*)\b(?!\s*[.(])""")
    private val COMPLEX_SOURCE = Regex("""\b(?:JOIN|UNION|INTERSECT|EXCEPT|INTO)\b""", RegexOption.IGNORE_CASE)
    private val STAR_PROJECTION =
        Regex(
            """^\s*SELECT\s+(?:DISTINCT\s+)?([a-zA-Z_]\w*\.)?(\*)\s+FROM\s+""",
            RegexOption.IGNORE_CASE,
        )
    private val SIMPLE_TAIL =
        Regex(
            """\s*(?:(?:AS\s+)?[a-zA-Z_]\w*\s*)?(?:(?:WHERE|ORDER|GROUP|LIMIT|FETCH|OFFSET)\b[\s\S]*)?""",
            RegexOption.IGNORE_CASE,
        )

    private fun resolveReferencedTables(
        statement: String,
        schemas: List<DatabaseSchema>,
        dialect: DatabaseDialect,
    ): Map<String, ResolvedTable> {
        if (schemas.isEmpty()) return emptyMap()
        val resolved = LinkedHashMap<String, ResolvedTable>()
        val executable = SqlStatementExtractor.executableText(statement, dialect)
        TABLE_REF_REGEX.findAll(statement).forEach { match ->
            if (executable[match.range.first].isWhitespace()) return@forEach
            val rawTarget = match.groupValues[1]
            val rawAlias = match.groupValues[2].takeIf { it.isNotBlank() && it.uppercase() !in NON_ALIAS_KEYWORDS }
            val segments = Regex(IDENT).findAll(rawTarget).toList().map { it.value.trim('"', '`') }
            val tableName = segments.lastOrNull() ?: return@forEach
            val schemaName = if (segments.size >= 2) segments[segments.size - 2] else null
            val catalog = segments.getOrNull(segments.size - 3)
            val owners = if (catalog == null) schemas else schemas.filter { it.catalog.equals(catalog, true) }
            val found =
                findTable(owners, schemaName, tableName)?.copy(
                    qualifier = rawAlias ?: Regex(IDENT).findAll(rawTarget).last().value,
                ) ?: return@forEach
            resolved[found.table.name.lowercase()] = found
            rawAlias?.trim('"', '`')?.takeIf { it.isNotEmpty() }?.let { alias ->
                resolved[alias.lowercase()] = found
            }
        }
        return resolved
    }

    private fun findTable(
        schemas: List<DatabaseSchema>,
        schemaName: String?,
        tableName: String,
    ): ResolvedTable? {
        val candidateSchemas =
            if (schemaName != null) {
                schemas.filter { it.name.equals(schemaName, ignoreCase = true) }
            } else {
                schemas
            }
        return candidateSchemas
            .mapNotNull { schema ->
                schema.tables
                    .singleOrNull {
                        it.name.equals(
                            tableName,
                            ignoreCase = true,
                        )
                    }?.let { ResolvedTable(schema, it) }
            }.singleOrNull()
    }

    private fun Char.isSqlIdentPart(): Boolean = isLetterOrDigit() || this == '_' || this == '$'

    // The editor orders completion by sortText before its own match scoring and never applies the
    // priority sorter, so relevance travels in sortText: exact matches, then prefix matches, then
    // the rest, each group in descending [CompletionItem.priority].
    private fun ranked(
        items: Map<String, CompletionItem>,
        beforeCaret: String,
    ): List<CompletionItem> {
        val prefix = currentWordPrefix(beforeCaret)
        return items.values.map { item -> item.copy(sortText = rankKey(item, prefix)) }
    }

    private fun rankKey(
        item: CompletionItem,
        prefix: String,
    ): String {
        val label = item.label.lowercase()
        val tier =
            when {
                prefix.isNotEmpty() && label == prefix -> 0
                prefix.isNotEmpty() && label.startsWith(prefix) -> 1
                else -> 2
            }
        return "$tier${(RANK_BASE - item.priority).toString().padStart(4, '0')}"
    }

    private fun currentWordPrefix(beforeCaret: String): String {
        var start = beforeCaret.length
        while (start > 0 && beforeCaret[start - 1].isSqlIdentPart()) start--
        return beforeCaret.substring(start).lowercase()
    }

    private data class ResolvedTable(
        val schema: DatabaseSchema,
        val table: DatabaseTable,
        val qualifier: String? = null,
    )

    private const val RANK_BASE = 1000
    private const val IDENT = """(?:[A-Za-z_][A-Za-z0-9_$]*|"[^"]+"|`[^`]+`)"""
    private val TABLE_REF_REGEX =
        Regex(
            """\b(?:FROM|JOIN|UPDATE|INTO)\s+($IDENT(?:\.$IDENT){0,2})(?=(?:\s+(?:AS\s+)?($IDENT))?)""",
            RegexOption.IGNORE_CASE,
        )

    private val SIMPLE_NAME = Regex("[A-Za-z_][A-Za-z_0-9]*")
    private val RESERVED =
        setOf("GROUP", "ORDER", "SELECT", "WHERE", "FROM", "TABLE", "USER", "INDEX", "JOIN", "LIMIT", "KEY")
    private val MYSQL_KEYWORDS =
        listOf("SHOW CREATE TABLE", "AUTO_INCREMENT", "ON DUPLICATE KEY UPDATE", "SHOW DATABASES")
    private val TABLE_CLAUSE_KEYWORDS = setOf("FROM", "JOIN", "INTO", "UPDATE", "TABLE", "DESCRIBE", "DESC")

    private val NON_ALIAS_KEYWORDS =
        setOf(
            "WHERE",
            "ON",
            "JOIN",
            "LEFT",
            "RIGHT",
            "INNER",
            "OUTER",
            "FULL",
            "CROSS",
            "GROUP",
            "ORDER",
            "HAVING",
            "LIMIT",
            "OFFSET",
            "UNION",
            "SET",
            "VALUES",
            "SELECT",
            "USING",
        )

    private val COMMON_KEYWORDS =
        listOf(
            "SELECT",
            "FROM",
            "WHERE",
            "JOIN",
            "LEFT JOIN",
            "INNER JOIN",
            "RIGHT JOIN",
            "FULL OUTER JOIN",
            "CROSS JOIN",
            "ON",
            "GROUP BY",
            "ORDER BY",
            "HAVING",
            "LIMIT",
            "OFFSET",
            "DISTINCT",
            "AS",
            "AND",
            "OR",
            "NOT",
            "IN",
            "IS NULL",
            "IS NOT NULL",
            "BETWEEN",
            "LIKE",
            "CASE",
            "WHEN",
            "THEN",
            "ELSE",
            "END",
            "WITH",
            "UNION",
            "UNION ALL",
            "INSERT INTO",
            "VALUES",
            "UPDATE",
            "SET",
            "DELETE FROM",
            "CREATE TABLE",
            "CREATE VIEW",
            "ALTER TABLE",
            "DROP TABLE",
            "EXPLAIN",
        )

    private val POSTGRES_KEYWORDS =
        listOf(
            "ILIKE",
            "RETURNING",
            "ON CONFLICT",
            "DO NOTHING",
            "DO UPDATE",
            "LATERAL",
            "MATERIALIZED VIEW",
            "CONCURRENTLY",
            "EXPLAIN (ANALYZE, BUFFERS)",
            "DISTINCT ON",
            "FILTER",
            "NULLS FIRST",
            "NULLS LAST",
        )

    private val STARROCKS_KEYWORDS =
        listOf(
            "SHOW CATALOGS",
            "SHOW DATABASES",
            "SHOW TABLES",
            "SHOW CREATE TABLE",
            "SHOW MATERIALIZED VIEWS",
            "SET CATALOG",
            "USE",
            "DISTRIBUTED BY HASH",
            "BUCKETS",
            "DUPLICATE KEY",
            "PRIMARY KEY",
            "AGGREGATE KEY",
            "UNIQUE KEY",
            "PARTITION BY",
            "PROPERTIES",
            "REFRESH MATERIALIZED VIEW",
            "EXPLAIN COSTS",
            "EXPLAIN ANALYZE",
            "SUBMIT TASK",
        )

    private val COMMON_FUNCTIONS =
        listOf(
            "COUNT",
            "SUM",
            "AVG",
            "MIN",
            "MAX",
            "COALESCE",
            "NULLIF",
            "CAST",
            "LOWER",
            "UPPER",
            "TRIM",
            "SUBSTRING",
            "ROW_NUMBER",
            "RANK",
            "DENSE_RANK",
            "LAG",
            "LEAD",
        )

    private val POSTGRES_FUNCTIONS =
        listOf(
            "NOW",
            "DATE_TRUNC",
            "EXTRACT",
            "JSONB_BUILD_OBJECT",
            "JSONB_AGG",
            "JSONB_EXTRACT_PATH_TEXT",
            "ARRAY_AGG",
            "STRING_AGG",
            "UNNEST",
            "GENERATE_SERIES",
            "TO_CHAR",
            "PG_SIZE_PRETTY",
        )

    private val STARROCKS_FUNCTIONS =
        listOf(
            "NOW",
            "DATE_TRUNC",
            "DATE_FORMAT",
            "APPROX_COUNT_DISTINCT",
            "BITMAP_COUNT",
            "BITMAP_UNION",
            "HLL_UNION_AGG",
            "JSON_QUERY",
            "GET_JSON_STRING",
            "ARRAY_AGG",
            "GROUP_CONCAT",
            "UNNEST",
            "PARSE_JSON",
        )

    private val POSTGRES_TYPES =
        listOf(
            "BIGINT",
            "INTEGER",
            "SMALLINT",
            "NUMERIC",
            "TEXT",
            "VARCHAR",
            "BOOLEAN",
            "TIMESTAMP",
            "TIMESTAMPTZ",
            "DATE",
            "UUID",
            "JSONB",
            "JSON",
            "BYTEA",
            "INET",
        )

    private val STARROCKS_TYPES =
        listOf(
            "BIGINT",
            "INT",
            "TINYINT",
            "LARGEINT",
            "DOUBLE",
            "DECIMAL",
            "VARCHAR",
            "STRING",
            "BOOLEAN",
            "DATE",
            "DATETIME",
            "JSON",
            "ARRAY",
            "MAP",
            "STRUCT",
            "BITMAP",
            "HLL",
            "PERCENTILE",
        )
}
