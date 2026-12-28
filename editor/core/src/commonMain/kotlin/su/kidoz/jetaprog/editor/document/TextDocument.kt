package su.kidoz.jetaprog.editor.document

import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange

/**
 * Unique identifier for a document.
 */
@Serializable
@JvmInline
public value class DocumentUri(
    public val value: String,
) {
    override fun toString(): String = value

    public companion object {
        /**
         * Creates a DocumentUri from a file path.
         */
        public fun fromPath(path: String): DocumentUri = DocumentUri(fileUri(path))

        /**
         * Creates a DocumentUri from a file path.
         */
        public fun file(path: String): DocumentUri = DocumentUri(fileUri(path))

        /**
         * Creates a DocumentUri for an untitled document.
         */
        public fun untitled(id: Int): DocumentUri = DocumentUri("untitled:$id")
    }
}

/**
 * Language identifier for a document.
 */
@Serializable
@JvmInline
public value class LanguageId(
    public val value: String,
) {
    override fun toString(): String = value

    public companion object {
        public val PLAIN_TEXT: LanguageId = LanguageId("plaintext")

        /** Groovy sources and Gradle Groovy DSL scripts. */
        public val GROOVY: LanguageId = LanguageId("groovy")
        public val KOTLIN: LanguageId = LanguageId("kotlin")
        public val RUST: LanguageId = LanguageId("rust")
        public val C: LanguageId = LanguageId("c")
        public val CPP: LanguageId = LanguageId("cpp")
        public val JAVA: LanguageId = LanguageId("java")
        public val JAVASCRIPT: LanguageId = LanguageId("javascript")
        public val TYPESCRIPT: LanguageId = LanguageId("typescript")
        public val PYTHON: LanguageId = LanguageId("python")
        public val CSHARP: LanguageId = LanguageId("csharp")
        public val RAZOR: LanguageId = LanguageId("razor")
        public val VB: LanguageId = LanguageId("vb")
        public val FSHARP: LanguageId = LanguageId("fsharp")
        public val MSBUILD: LanguageId = LanguageId("msbuild")
        public val SLN: LanguageId = LanguageId("sln")
        public val SLNX: LanguageId = LanguageId("slnx")
        public val SLNF: LanguageId = LanguageId("slnf")

        /** Perl scripts and modules. */
        public val PERL: LanguageId = LanguageId("perl")
        public val DOTPROLOG: LanguageId = LanguageId("dotprolog")
        public val SQL: LanguageId = LanguageId("sql")
        public val POSTGRESQL: LanguageId = LanguageId("postgresql")
        public val STARROCKS: LanguageId = LanguageId("starrocks")
        public val MARKDOWN: LanguageId = LanguageId("markdown")
        public val JSON: LanguageId = LanguageId("json")
        public val YAML: LanguageId = LanguageId("yaml")

        /** Generic HashiCorp configuration. */
        public val HCL: LanguageId = LanguageId("hcl")

        /** Terraform module configuration. */
        public val TERRAFORM: LanguageId = LanguageId("terraform")

        /** Terraform input assignments. */
        public val TERRAFORM_VARS: LanguageId = LanguageId("terraform-vars")
        public val TOML: LanguageId = LanguageId("toml")
        public val XML: LanguageId = LanguageId("xml")
        public val HTML: LanguageId = LanguageId("html")
        public val CSS: LanguageId = LanguageId("css")
        public val VALA: LanguageId = LanguageId("vala")
        public val VAPI: LanguageId = LanguageId("vapi")
        public val MESON: LanguageId = LanguageId("meson")

        /** Docker image build instructions. */
        public val DOCKERFILE: LanguageId = LanguageId("dockerfile")

        /** GNU Make build files and included fragments. */
        public val MAKEFILE: LanguageId = LanguageId("makefile")
        public val CMAKE: LanguageId = LanguageId("cmake")
        public val GO: LanguageId = LanguageId("go")
        public val GO_MOD: LanguageId = LanguageId("go.mod")
        public val GO_WORK: LanguageId = LanguageId("go.work")
        public val GO_SUM: LanguageId = LanguageId("go.sum")
        public val GITIGNORE: LanguageId = LanguageId("gitignore")
        public val JUST: LanguageId = LanguageId("just")
        public val PKGBUILD: LanguageId = LanguageId("pkgbuild")
        public val DOTENV: LanguageId = LanguageId("dotenv")

        private val displayNames: Map<String, String> =
            mapOf(
                "plaintext" to "Plain Text",
                "kotlin" to "Kotlin",
                "rust" to "Rust",
                "c" to "C",
                "cpp" to "C++",
                "java" to "Java",
                "javascript" to "JavaScript",
                "typescript" to "TypeScript",
                "python" to "Python",
                "csharp" to "C#",
                "msbuild" to "MSBuild",
                "sln" to "Visual Studio Solution",
                "slnx" to "XML Solution",
                "slnf" to "Solution Filter",
                "perl" to "Perl",
                "dotprolog" to "DotProlog",
                "sql" to "SQL",
                "postgresql" to "PostgreSQL",
                "starrocks" to "StarRocks SQL",
                "markdown" to "Markdown",
                "json" to "JSON",
                "yaml" to "YAML",
                "hcl" to "HCL",
                "terraform" to "Terraform",
                "terraform-vars" to "Terraform Variables",
                "toml" to "TOML",
                "xml" to "XML",
                "html" to "HTML",
                "css" to "CSS",
                "vala" to "Vala",
                "vapi" to "Vala API",
                "meson" to "Meson",
                "dockerfile" to "Dockerfile",
                "makefile" to "Makefile",
                "cmake" to "CMake",
                "go" to "Go",
                "go.mod" to "Go Module",
                "go.work" to "Go Workspace",
                "go.sum" to "Go Checksum",
                "gitignore" to "Git Ignore",
                "just" to "Just",
                "pkgbuild" to "PKGBUILD",
                "dotenv" to "Dotenv",
            )
    }

    /**
     * Human-readable display name for this language.
     */
    public val displayName: String
        get() = Companion.displayNames[value] ?: value.replaceFirstChar { it.uppercase() }
}

/**
 * Represents an immutable text document.
 */
@Serializable
public data class TextDocument(
    /**
     * The unique identifier for this document.
     */
    val uri: DocumentUri,
    /**
     * The language identifier for this document.
     */
    val languageId: LanguageId,
    /**
     * The version of this document (incremented on each change).
     */
    val version: Int,
    /**
     * The text content of this document.
     */
    val content: String,
    /**
     * The file name (without path).
     */
    val fileName: String,
    /**
     * Whether this document has been modified since last save.
     */
    val isDirty: Boolean = false,
    /**
     * The line ending used in this document.
     */
    val lineEnding: LineEnding = LineEnding.LF,
) {
    /**
     * The number of lines in this document.
     */
    val lineCount: Int get() = content.lines().size

    /**
     * The total number of characters.
     */
    val length: Int get() = content.length

    /**
     * Gets a specific line (0-based).
     */
    public fun getLine(lineNumber: Int): String {
        val lines = content.lines()
        return if (lineNumber in lines.indices) lines[lineNumber] else ""
    }

    /**
     * Gets text within a range.
     */
    public fun getText(range: TextRange): String {
        val startOffset = positionToOffset(range.start)
        val endOffset = positionToOffset(range.end)
        return content.substring(startOffset.coerceAtMost(length), endOffset.coerceAtMost(length))
    }

    /**
     * Converts a position to an offset.
     */
    public fun positionToOffset(position: TextPosition): Int {
        var index = 0
        var line = 0
        while (index < content.length && line < position.line) {
            if (content[index] == '\n' || content[index] == '\r') {
                if (content[index] == '\r' && content.getOrNull(index + 1) == '\n') {
                    index++
                }
                line++
            }
            index++
        }
        var lineEnd = index
        while (lineEnd < content.length && content[lineEnd] != '\r' && content[lineEnd] != '\n') {
            lineEnd++
        }
        return (index + position.column).coerceIn(index, lineEnd)
    }

    /**
     * Converts an offset to a position.
     */
    public fun offsetToPosition(offset: Int): TextPosition {
        val safeOffset = offset.coerceIn(0, length)
        var line = 0
        var column = 0
        var index = 0
        while (index < safeOffset) {
            when (content[index]) {
                '\r' -> {
                    if (content.getOrNull(index + 1) == '\n' && index + 1 < safeOffset) {
                        index++
                    }
                    line++
                    column = 0
                }

                '\n' -> {
                    line++
                    column = 0
                }

                else -> {
                    column++
                }
            }
            index++
        }
        return TextPosition(line, column)
    }

    /**
     * Creates a new document with updated content.
     */
    public fun withContent(newContent: String): TextDocument =
        copy(
            content = newContent,
            version = version + 1,
            isDirty = true,
        )

    /**
     * Creates a new document marked as saved.
     */
    public fun markSaved(): TextDocument = copy(isDirty = false)
}

/**
 * Line ending types.
 */
public enum class LineEnding(
    public val value: String,
) {
    LF("\n"),
    CRLF("\r\n"),
    CR("\r"),
}
