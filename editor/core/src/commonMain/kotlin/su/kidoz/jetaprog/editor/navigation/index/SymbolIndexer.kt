package su.kidoz.jetaprog.editor.navigation.index

import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import kotlin.concurrent.Volatile

/**
 * Interface for extracting symbols from source files.
 *
 * Implementations are language-specific and parse source code to identify
 * declarations like classes, functions, variables, etc.
 *
 * Inspired by IntelliJ IDEA's StubElementTypeHolder and VS Code's DocumentSymbolProvider.
 */
public interface SymbolExtractor {
    /**
     * The language ID this extractor handles (e.g., "kotlin", "java", "typescript").
     */
    public val languageId: String

    /**
     * File extensions this extractor supports (e.g., ["kt", "kts"]).
     */
    public val supportedExtensions: Set<String>

    /**
     * Whole file names this extractor handles, in lower case, as `makefile`. A file named so is
     * indexed wherever it is, whether or not its name has a dot in it.
     */
    public val supportedFileNames: Set<String>
        get() = emptySet()

    /**
     * Extract symbols from source code.
     *
     * @param content The source code content
     * @param filePath The file path (for creating IndexedSymbol instances)
     * @return List of extracted symbols
     */
    public fun extractSymbols(
        content: String,
        filePath: String,
    ): List<IndexedSymbol>
}

/**
 * File matching information available before constructing a language's symbol extractor.
 * Use a factory lambda here. A constructor reference loads the implementation class on the JVM.
 *
 * @property languageId Language identifier shared by all aliases.
 * @property extensions Supported file extensions without a leading dot.
 * @property fileNames Additional whole file names, including extensionless files.
 * @param create Builds an extractor on first use and after the registry releases it.
 */
public class SymbolExtractorDescriptor(
    public val languageId: String,
    public val extensions: Set<String>,
    public val fileNames: Set<String> = emptySet(),
    internal val create: () -> SymbolExtractor,
)

/** Registry of symbol extractors for different languages. */
public class SymbolExtractorRegistry {
    // Every alias points to the same registration, including after an idle release.
    private class Registration(
        initial: Lazy<SymbolExtractor>,
        private val create: (() -> SymbolExtractor)? = null,
    ) {
        @Volatile
        private var current = initial

        val value: SymbolExtractor get() = current.value

        fun isInitialized(): Boolean = current.isInitialized()

        fun release() {
            if (create != null && current.isInitialized()) current = lazy(create)
        }
    }

    private val extractorsByLanguage = mutableMapOf<String, Registration>()
    private val extractorsByExtension = mutableMapOf<String, Registration>()
    private val extractorsByFileName = mutableMapOf<String, Registration>()

    /** Register an existing symbol extractor. */
    public fun register(extractor: SymbolExtractor) {
        register(
            extractor.languageId,
            extractor.supportedExtensions,
            extractor.supportedFileNames,
            Registration(lazyOf(extractor)),
        )
    }

    /** Register a factory without constructing its extractor during file matching. */
    public fun register(descriptor: SymbolExtractorDescriptor) {
        register(
            descriptor.languageId,
            descriptor.extensions,
            descriptor.fileNames,
            Registration(lazy(descriptor.create), descriptor.create),
        )
    }

    private fun register(
        languageId: String,
        extensions: Set<String>,
        fileNames: Set<String>,
        extractor: Registration,
    ) {
        extractorsByLanguage[languageId] = extractor
        for (ext in extensions) extractorsByExtension[ext.lowercase()] = extractor
        for (name in fileNames) extractorsByFileName[name.lowercase()] = extractor
    }

    /** Get the extractor for a language ID. */
    public fun getByLanguage(languageId: String): SymbolExtractor? = extractorsByLanguage[languageId]?.value

    /** Get the extractor for a file extension. */
    public fun getByExtension(extension: String): SymbolExtractor? = extractorsByExtension[extension.lowercase()]?.value

    /** Get the extractor for a file path, preferring its extension over the whole name. */
    public fun getForFile(filePath: String): SymbolExtractor? = match(filePath)?.value

    internal fun canIndex(filePath: String): Boolean = match(filePath) != null

    private fun match(filePath: String): Registration? {
        val ext = filePath.substringAfterLast('.', "")
        if (ext.isNotEmpty()) extractorsByExtension[ext.lowercase()]?.let { return it }
        val name = filePath.substringAfterLast('/').substringAfterLast('\\')
        return extractorsByFileName[name.lowercase()]
    }

    /**
     * Drops cached factory results after the caller has finished indexing.
     * File associations and explicitly supplied extractor instances remain available.
     */
    public fun releaseExtractors() {
        // A later registration can replace a language ID while leaving earlier aliases reachable.
        extractorsByLanguage.values.forEach { it.release() }
        extractorsByExtension.values.forEach { it.release() }
        extractorsByFileName.values.forEach { it.release() }
    }

    /** Languages whose extractors have already been created. Observing this never creates one. */
    public fun getInitializedLanguages(): Set<String> = extractorsByLanguage.filterValues { it.isInitialized() }.keys

    /**
     * Get all registered language IDs.
     */
    public fun getRegisteredLanguages(): Set<String> = extractorsByLanguage.keys.toSet()
}

/**
 * Manages symbol indexing for a project.
 *
 * Coordinates symbol extraction and index updates when files change.
 */
public class SymbolIndexer(
    private val index: SymbolIndex,
    private val extractorRegistry: SymbolExtractorRegistry = SymbolExtractorRegistry(),
) {
    /**
     * Index a single file.
     *
     * @param filePath The file path
     * @param content The file content
     * @return Number of symbols indexed, or 0 if no extractor found
     */
    public fun indexFile(
        filePath: String,
        content: String,
    ): Int {
        val extractor = extractorRegistry.getForFile(filePath) ?: return 0
        val symbols = extractor.extractSymbols(content, filePath)
        index.indexFile(filePath, symbols)
        return symbols.size
    }

    /**
     * Index multiple files.
     *
     * @param files Map of file path to content
     * @return Total number of symbols indexed
     */
    public fun indexFiles(files: Map<String, String>): Int {
        var total = 0
        for ((path, content) in files) {
            total += indexFile(path, content)
        }
        return total
    }

    /**
     * Remove a file from the index.
     */
    public fun removeFile(filePath: String) {
        index.removeFile(filePath)
    }

    /**
     * Register a symbol extractor.
     */
    public fun registerExtractor(extractor: SymbolExtractor) {
        extractorRegistry.register(extractor)
    }

    /**
     * Check if a file can be indexed.
     */
    public fun canIndex(filePath: String): Boolean = extractorRegistry.canIndex(filePath)

    /**
     * Get the underlying index.
     */
    public fun getIndex(): SymbolIndex = index

    /** Extract without publishing so the host can discard obsolete scan results. */
    public fun extractorFor(filePath: String): SymbolExtractor? = extractorRegistry.getForFile(filePath)
}

/**
 * A simple regex-based symbol extractor for common patterns.
 *
 * This provides basic symbol extraction using regular expressions.
 * For more accurate parsing, use language-specific extractors or tree-sitter.
 */
public abstract class RegexSymbolExtractor(
    override val languageId: String,
    override val supportedExtensions: Set<String>,
) : SymbolExtractor {
    /** Uses the same matching information as the registry. */
    protected constructor(descriptor: SymbolExtractorDescriptor) : this(descriptor.languageId, descriptor.extensions)

    /**
     * Pattern definitions for this language.
     */
    protected abstract val patterns: List<SymbolPattern>

    // Return false only if every pattern for this kind is guaranteed to miss.
    internal open fun mayMatch(
        line: String,
        kind: NavigationSymbolKind,
    ): Boolean = true

    override fun extractSymbols(
        content: String,
        filePath: String,
    ): List<IndexedSymbol> {
        val symbols = mutableListOf<IndexedSymbol>()
        val lines = content.lineSequence()
        var offset = 0
        val containerStack = ArrayDeque<String>()

        for ((lineIndex, line) in lines.withIndex()) {
            for (pattern in patterns) {
                if (!mayMatch(line, pattern.kind)) continue
                val matcher = pattern.regex.findAll(line)
                for (match in matcher) {
                    val group = match.groups[pattern.nameGroup] ?: continue
                    val name = group.value
                    val nameColumn = group.range.first
                    val symbolOffset = offset + nameColumn

                    // Track container scope
                    if (pattern.opensScope) {
                        containerStack.addLast(name)
                    }

                    val containerName =
                        if (containerStack.isNotEmpty() && !pattern.opensScope) {
                            containerStack.lastOrNull()
                        } else if (containerStack.size > 1) {
                            containerStack.dropLast(1).lastOrNull()
                        } else {
                            null
                        }

                    val signature =
                        if (pattern.signatureGroup > 0 && pattern.signatureGroup < match.groups.size) {
                            match.groups[pattern.signatureGroup]?.value
                        } else {
                            null
                        }

                    symbols.add(
                        IndexedSymbol(
                            name = name,
                            qualifiedName = buildQualifiedName(containerStack, name, pattern.opensScope),
                            kind = pattern.kind,
                            filePath = filePath,
                            offset = symbolOffset,
                            nameLength = name.length,
                            line = lineIndex,
                            column = nameColumn,
                            containerName = containerName,
                            signature = signature,
                            languageId = languageId,
                        ),
                    )
                }
            }

            // Track scope closing (simplified: count braces)
            val openBraces = line.count { it == '{' }
            val closeBraces = line.count { it == '}' }
            repeat((closeBraces - openBraces).coerceAtLeast(0)) {
                if (containerStack.isNotEmpty()) {
                    containerStack.removeLast()
                }
            }

            offset += line.length
            // lineSequence strips both code units of CRLF. Keep offsets in the original editor buffer.
            if (content.getOrNull(offset) == '\r') offset++
            if (content.getOrNull(offset) == '\n') offset++
        }

        return symbols
    }

    private fun buildQualifiedName(
        containerStack: ArrayDeque<String>,
        name: String,
        opensScope: Boolean,
    ): String {
        val parts =
            if (opensScope) {
                containerStack.dropLast(1) + name
            } else {
                containerStack.toList() + name
            }
        return parts.joinToString(".")
    }
}

/**
 * A pattern for extracting symbols.
 */
public data class SymbolPattern(
    /**
     * The regular expression to match.
     */
    val regex: Regex,
    /**
     * The capture group index for the symbol name (1-based).
     */
    val nameGroup: Int = 1,
    /**
     * The symbol kind.
     */
    val kind: NavigationSymbolKind,
    /**
     * Whether this symbol opens a new scope (e.g., class, namespace).
     */
    val opensScope: Boolean = false,
    /**
     * Optional capture group for signature/type info.
     */
    val signatureGroup: Int = 0,
)

/** Workspace symbol registration for TypeScript and JavaScript. */
public val typeScriptSymbols: SymbolExtractorDescriptor =
    SymbolExtractorDescriptor(
        "typescript",
        setOf("ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs"),
    ) { TypeScriptSymbolExtractor() }

/**
 * TypeScript/JavaScript symbol extractor using regex patterns.
 */
public class TypeScriptSymbolExtractor : RegexSymbolExtractor(typeScriptSymbols) {
    override val patterns: List<SymbolPattern> =
        listOf(
            // Class declaration
            SymbolPattern(
                regex = Regex("""^\s*(?:export\s+)?(?:abstract\s+)?class\s+(\w+)"""),
                kind = NavigationSymbolKind.CLASS,
                opensScope = true,
            ),
            // Interface declaration
            SymbolPattern(
                regex = Regex("""^\s*(?:export\s+)?interface\s+(\w+)"""),
                kind = NavigationSymbolKind.INTERFACE,
                opensScope = true,
            ),
            // Type alias
            SymbolPattern(
                regex = Regex("""^\s*(?:export\s+)?type\s+(\w+)\s*="""),
                kind = NavigationSymbolKind.TYPE_ALIAS,
            ),
            // Enum declaration
            SymbolPattern(
                regex = Regex("""^\s*(?:export\s+)?(?:const\s+)?enum\s+(\w+)"""),
                kind = NavigationSymbolKind.ENUM,
                opensScope = true,
            ),
            // Function declaration
            SymbolPattern(
                regex = Regex("""^\s*(?:export\s+)?(?:async\s+)?function\s+(\w+)\s*[<(]"""),
                kind = NavigationSymbolKind.FUNCTION,
            ),
            // Arrow function const
            SymbolPattern(
                regex = Regex("""^\s*(?:export\s+)?const\s+(\w+)\s*=\s*(?:async\s+)?(?:\([^)]*\)|[^=])\s*=>"""),
                kind = NavigationSymbolKind.FUNCTION,
            ),
            // Const/let/var declaration
            SymbolPattern(
                regex = Regex("""^\s*(?:export\s+)?(?:const|let|var)\s+(\w+)\s*[:\=]"""),
                kind = NavigationSymbolKind.VARIABLE,
            ),
            // Namespace
            SymbolPattern(
                regex = Regex("""^\s*(?:export\s+)?(?:declare\s+)?namespace\s+(\w+)"""),
                kind = NavigationSymbolKind.NAMESPACE,
                opensScope = true,
            ),
        )
}

/** Workspace symbol registration for Java. */
public val javaSymbols: SymbolExtractorDescriptor =
    SymbolExtractorDescriptor("java", setOf("java")) { JavaSymbolExtractor() }

/**
 * Java symbol extractor using regex patterns.
 */
public class JavaSymbolExtractor : RegexSymbolExtractor(javaSymbols) {
    override val patterns: List<SymbolPattern> =
        listOf(
            // Package declaration
            SymbolPattern(
                regex = Regex("""^\s*package\s+([\w.]+)\s*;"""),
                kind = NavigationSymbolKind.PACKAGE,
            ),
            // Class declaration
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?:public\s+|private\s+|protected\s+)?(?:abstract\s+|final\s+|static\s+)*class\s+(\w+)""",
                    ),
                kind = NavigationSymbolKind.CLASS,
                opensScope = true,
            ),
            // Interface declaration
            SymbolPattern(
                regex = Regex("""^\s*(?:public\s+|private\s+|protected\s+)?interface\s+(\w+)"""),
                kind = NavigationSymbolKind.INTERFACE,
                opensScope = true,
            ),
            // Enum declaration
            SymbolPattern(
                regex = Regex("""^\s*(?:public\s+|private\s+|protected\s+)?enum\s+(\w+)"""),
                kind = NavigationSymbolKind.ENUM,
                opensScope = true,
            ),
            // Method declaration
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?:public\s+|private\s+|protected\s+)?(?:static\s+|final\s+|abstract\s+|synchronized\s+)*(?:\w+(?:<[^>]+>)?)\s+(\w+)\s*\(""",
                    ),
                kind = NavigationSymbolKind.METHOD,
            ),
            // Field declaration
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?:public\s+|private\s+|protected\s+)?(?:static\s+|final\s+)*(?:\w+(?:<[^>]+>)?)\s+(\w+)\s*[;=]""",
                    ),
                kind = NavigationSymbolKind.FIELD,
            ),
            // Annotation declaration
            SymbolPattern(
                regex = Regex("""^\s*(?:public\s+|private\s+|protected\s+)?@interface\s+(\w+)"""),
                kind = NavigationSymbolKind.ANNOTATION,
                opensScope = true,
            ),
        )
}

/** Workspace symbol registration for C#. */
public val csharpSymbols: SymbolExtractorDescriptor =
    SymbolExtractorDescriptor("csharp", setOf("cs", "csx")) { CSharpSymbolExtractor() }

/**
 * C# symbol extractor used when a Roslyn language server is unavailable.
 */
public class CSharpSymbolExtractor : RegexSymbolExtractor(csharpSymbols) {
    internal override fun mayMatch(
        line: String,
        kind: NavigationSymbolKind,
    ): Boolean =
        when (kind) {
            NavigationSymbolKind.NAMESPACE -> "namespace" in line
            NavigationSymbolKind.CLASS -> "class" in line || "record" in line || "union" in line
            NavigationSymbolKind.INTERFACE -> "interface" in line
            NavigationSymbolKind.ENUM -> "enum" in line
            NavigationSymbolKind.STRUCT -> "struct" in line
            NavigationSymbolKind.METHOD -> '(' in line
            NavigationSymbolKind.PROPERTY -> '{' in line
            NavigationSymbolKind.FIELD -> ';' in line || '=' in line
            else -> true
        }

    override val patterns: List<SymbolPattern> =
        listOf(
            SymbolPattern(
                regex = Regex("""^\s*namespace\s+([\w.]+)"""),
                kind = NavigationSymbolKind.NAMESPACE,
                opensScope = true,
            ),
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?:(?:public|private|protected|internal|file|abstract|sealed|static|partial|unsafe|closed)\s+)*class\s+(\w+)""",
                    ),
                kind = NavigationSymbolKind.CLASS,
                opensScope = true,
            ),
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?:(?:public|private|protected|internal|file|partial|unsafe)\s+)*interface\s+(\w+)""",
                    ),
                kind = NavigationSymbolKind.INTERFACE,
                opensScope = true,
            ),
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?:(?:public|private|protected|internal|file)\s+)*enum\s+(\w+)""",
                    ),
                kind = NavigationSymbolKind.ENUM,
                opensScope = true,
            ),
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?:(?:public|private|protected|internal|file|readonly|ref|partial)\s+)*struct\s+(\w+)""",
                    ),
                kind = NavigationSymbolKind.STRUCT,
                opensScope = true,
            ),
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?:(?:public|private|protected|internal|file|abstract|sealed|partial)\s+)*(?:record(?:\s+(?:class|struct))?|union)\s+(\w+)""",
                    ),
                kind = NavigationSymbolKind.CLASS,
                opensScope = true,
            ),
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?:(?:public|private|protected|internal|static|virtual|abstract|""" +
                            """override|sealed|async|unsafe|extern|new|partial)\s+)*""" +
                            """(?!(?:class|interface|enum|struct|record|union|delegate|""" +
                            """return|throw|await|new|else|using|yield)\b)""" +
                            """(?:[\w.<>?\[\],]+|[\w.]+<[\w.<>?\[\],() \t]+>[?\[\],]*|""" +
                            """\([\w.<>?\[\] \t]+,[\w.<>?\[\], \t]+\)\??)\s+(\w+)\s*(?:<[^>]+>)?\s*\(""",
                    ),
                kind = NavigationSymbolKind.METHOD,
            ),
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?:(?:public|private|protected|internal|static|virtual|abstract|override|sealed|readonly|required|new)\s+)*(?:[\w.<>?\[\],]+)\s+(\w+)\s*\{\s*(?:get|set|init)\b""",
                    ),
                kind = NavigationSymbolKind.PROPERTY,
            ),
            SymbolPattern(
                regex =
                    Regex(
                        """^\s*(?!(?:namespace|using|class|interface|enum|struct|record)\b)(?:(?:public|private|protected|internal|static|readonly|volatile|const|event|new)\s+)*(?:[\w.<>?\[\],]+)\s+(\w+)\s*(?:=|;)""",
                    ),
                kind = NavigationSymbolKind.FIELD,
            ),
        )
}

/** Workspace symbol registration for SQL. */
public val sqlSymbols: SymbolExtractorDescriptor =
    SymbolExtractorDescriptor("sql", setOf("sql", "pgsql", "psql", "starrocks")) { SqlSymbolExtractor() }

/**
 * SQL schema-object extractor used for offline structure and workspace navigation.
 *
 * It recognizes portable declarations plus PostgreSQL and StarRocks object forms without
 * attempting to parse query expressions.
 */
public class SqlSymbolExtractor : RegexSymbolExtractor(sqlSymbols) {
    override val patterns: List<SymbolPattern> =
        listOf(
            sqlPattern("""^\s*CREATE\s+DATABASE\s+(?:IF\s+NOT\s+EXISTS\s+)?($SQL_NAME)""", NavigationSymbolKind.MODULE),
            sqlPattern(
                """^\s*CREATE\s+SCHEMA\s+(?:IF\s+NOT\s+EXISTS\s+)?($SQL_NAME)""",
                NavigationSymbolKind.NAMESPACE,
            ),
            sqlPattern(
                """^\s*CREATE\s+(?:(?:EXTERNAL|TEMPORARY|TEMP|UNLOGGED)\s+)*TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?($SQL_NAME)""",
                NavigationSymbolKind.STRUCT,
            ),
            sqlPattern(
                """^\s*CREATE\s+(?:OR\s+REPLACE\s+)?(?:MATERIALIZED\s+)?VIEW\s+(?:IF\s+NOT\s+EXISTS\s+)?($SQL_NAME)""",
                NavigationSymbolKind.OBJECT,
            ),
            sqlPattern(
                """^\s*CREATE\s+(?:OR\s+REPLACE\s+)?(?:GLOBAL\s+)?(?:AGGREGATE\s+|TABLE\s+)?(?:FUNCTION|PROCEDURE)\s+($SQL_NAME)""",
                NavigationSymbolKind.FUNCTION,
            ),
            sqlPattern(
                """^\s*CREATE\s+(?:TYPE|DOMAIN)\s+($SQL_NAME)""",
                NavigationSymbolKind.TYPE_ALIAS,
            ),
            sqlPattern(
                """^\s*CREATE\s+(?:UNIQUE\s+)?INDEX\s+(?:CONCURRENTLY\s+)?(?:IF\s+NOT\s+EXISTS\s+)?($SQL_NAME)""",
                NavigationSymbolKind.OBJECT,
            ),
            sqlPattern(
                """^\s*CREATE\s+ROUTINE\s+LOAD\s+($SQL_NAME)""",
                NavigationSymbolKind.OBJECT,
            ),
        )

    private fun sqlPattern(
        pattern: String,
        kind: NavigationSymbolKind,
    ): SymbolPattern =
        SymbolPattern(
            regex = Regex(pattern, RegexOption.IGNORE_CASE),
            kind = kind,
        )

    private companion object {
        const val SQL_IDENTIFIER = "(?:[A-Za-z_][A-Za-z0-9_\$]*|\"(?:\"\"|[^\"])+\"|`(?:``|[^`])+`)"
        const val SQL_NAME = "$SQL_IDENTIFIER(?:\\.$SQL_IDENTIFIER)*"
    }
}

/** Workspace symbol registration for Go. */
public val goSymbols: SymbolExtractorDescriptor =
    SymbolExtractorDescriptor("go", setOf("go")) { GoSymbolExtractor() }

/**
 * Go symbol extractor using regex patterns.
 */
public class GoSymbolExtractor : RegexSymbolExtractor(goSymbols) {
    internal override fun mayMatch(
        line: String,
        kind: NavigationSymbolKind,
    ): Boolean =
        when (kind) {
            NavigationSymbolKind.PACKAGE -> {
                "package" in line
            }

            NavigationSymbolKind.STRUCT, NavigationSymbolKind.INTERFACE, NavigationSymbolKind.TYPE_ALIAS -> {
                "type" in line
            }

            NavigationSymbolKind.FUNCTION, NavigationSymbolKind.METHOD -> {
                "func" in line
            }

            NavigationSymbolKind.CONSTANT -> {
                "const" in line
            }

            NavigationSymbolKind.VARIABLE -> {
                "var" in line
            }

            else -> {
                true
            }
        }

    override val patterns: List<SymbolPattern> =
        listOf(
            SymbolPattern(
                regex = Regex("""^\s*package\s+(\w+)"""),
                kind = NavigationSymbolKind.PACKAGE,
            ),
            SymbolPattern(
                regex = Regex("""^\s*type\s+(\w+)\s+struct\b"""),
                kind = NavigationSymbolKind.STRUCT,
                opensScope = true,
            ),
            SymbolPattern(
                regex = Regex("""^\s*type\s+(\w+)\s+interface\b"""),
                kind = NavigationSymbolKind.INTERFACE,
                opensScope = true,
            ),
            SymbolPattern(
                regex = Regex("""^\s*type\s+(\w+)\b\s*(?:=\s*)?(?!struct\b|interface\b)[^\s{]+"""),
                kind = NavigationSymbolKind.TYPE_ALIAS,
            ),
            SymbolPattern(
                regex = Regex("""^\s*func\s+(\w+)\s*(?:\[[^]]+])?\s*\("""),
                kind = NavigationSymbolKind.FUNCTION,
            ),
            SymbolPattern(
                regex = Regex("""^\s*func\s+\([^)]*\)\s*(\w+)\s*(?:\[[^]]+])?\s*\("""),
                kind = NavigationSymbolKind.METHOD,
            ),
            SymbolPattern(
                regex = Regex("""^\s*const\s+(\w+)\b"""),
                kind = NavigationSymbolKind.CONSTANT,
            ),
            SymbolPattern(
                regex = Regex("""^\s*var\s+(\w+)\b"""),
                kind = NavigationSymbolKind.VARIABLE,
            ),
        )
}
