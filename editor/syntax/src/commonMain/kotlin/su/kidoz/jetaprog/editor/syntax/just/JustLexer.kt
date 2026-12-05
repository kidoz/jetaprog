package su.kidoz.jetaprog.editor.syntax.just

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType

/** Operators spelled with two characters. `:=` and `::` are scanned with the colon. */
private val TWO_CHAR_OPERATORS = listOf("==", "!=", "=~", "!~", "&&", "||", "++")

/** Operators spelled with a single character. `:` and `=` need context, so they are scanned apart. */
private const val SINGLE_CHAR_OPERATORS = "!+*/&|~\\^<>%"

/** Where an identifier sits on a line, which decides how it is highlighted. */
private enum class Context {
    /** Before the first word of a statement. */
    FIRST_WORD,

    /** Inside a `[ … ]` attribute. */
    ATTRIBUTE,

    /** The name following `set`, `export`, `eager`, or `unexport`. */
    VARIABLE_NAME,

    /** The name following `mod`. */
    MODULE_NAME,

    /** The name following `alias`. */
    ALIAS_NAME,

    /** The recipe an `alias` points at. */
    ALIAS_TARGET,

    /** A recipe parameter or its default, before the header's `:`. */
    PARAMETER,

    /** A recipe dependency, after the header's `:`. */
    DEPENDENCY,

    /** The parameters of a function definition, `name(a, b) := …`. */
    FUNCTION_PARAMETERS,

    /** Anywhere inside an expression. */
    EXPRESSION,
}

/**
 * Lexer for `just` command-runner files: `justfile`, `.justfile`, and the `*.just` modules they
 * import.
 *
 * A justfile alternates between two layouts. Unindented lines are `just` syntax — recipes,
 * assignments, settings, attributes — and are tokenized as such. The indented lines that follow
 * a recipe header form its body: shell text that `just` only interpolates, so they stay text
 * apart from `{{ … }}` expressions, leading sigils, and comments.
 *
 * Which layout a line belongs to depends on the lines above it, so the lexer carries that in
 * [LexerState.inIndentedBody], in [LexerState.openBrackets] for expressions wrapped inside
 * brackets, and in [LexerState.inMultilineString] for strings (`'''`, `"""`, and backticks
 * among them), which run over several lines.
 */
public class JustLexer : Lexer {
    override val languageId: String = LANGUAGE_ID

    override fun tokenize(text: String): TokenList {
        val tokens = mutableListOf<Token>()
        var offset = 0
        var state = LexerState.Initial
        text.split('\n').forEachIndexed { lineNumber, line ->
            val (lineTokens, nextState) = tokenizeLine(line, lineNumber, offset, state)
            tokens += lineTokens
            offset += line.length + 1
            state = nextState
        }
        return TokenList(tokens)
    }

    override fun tokenizeLine(
        text: String,
        lineNumber: Int,
        startOffset: Int,
        state: LexerState,
    ): Pair<List<Token>, LexerState> = JustLineLexer(text, lineNumber, startOffset, state).lex()

    public companion object {
        /** Lexer id shared by `justfile`, `.justfile`, and `*.just` files. */
        public const val LANGUAGE_ID: String = "just"
    }
}

/**
 * Tokenizes one line of a justfile.
 *
 * @property entry State carried over from the previous line.
 */
private class JustLineLexer(
    private val text: String,
    private val line: Int,
    private val base: Int,
    private val entry: LexerState,
) {
    private val tokens = mutableListOf<Token>()

    private var position = 0

    /** Brackets opened and not yet closed in the line's construct. */
    private var depth = 0

    /** Delimiter of a string left open at the end of the line. */
    private var openString = ""

    /** Whether a lone `:` closed a recipe header in the line's construct. */
    private var headerClosed = false

    private var context = Context.FIRST_WORD

    /** Whether the next word of a recipe header is a parameter's default value. */
    private var defaultValue = false

    fun lex(): Pair<List<Token>, LexerState> {
        val first = text.indexOfFirst { !it.isJustBlank() }
        val endState =
            when {
                // A blank line closes nothing: an open string, bracket, or recipe body stays open.
                first == -1 -> {
                    return emptyList<Token>() to entry
                }

                entry.inMultilineString -> {
                    lexStringContinuation()
                }

                entry.openBrackets > 0 -> {
                    lexContinuation()
                }

                first > 0 && entry.inIndentedBody -> {
                    lexBody()
                    entry
                }

                else -> {
                    lexStatement()
                }
            }
        return tokens to endState
    }

    /** A line starting in the first column: recipes, assignments, settings, and attributes. */
    private fun lexStatement(): LexerState {
        skipBlanks()
        // `@recipe:` runs without echoing its lines.
        if (position < text.length && text[position] == '@') add(TokenType.MODIFIER, 1)
        lexExpression()
        return endState(bodyPending = false)
    }

    /** A line continuing an expression whose brackets are still open. */
    private fun lexContinuation(): LexerState {
        depth = entry.openBrackets
        context = Context.EXPRESSION
        lexExpression()
        return endState(bodyPending = entry.inIndentedBody)
    }

    /** The line after a string was left open: close the string, then resume. */
    private fun lexStringContinuation(): LexerState {
        val delimiter = entry.stringDelimiter
        val close = stringClose(delimiter)
        if (close < 0) {
            add(TokenType.STRING, 0, text.length)
            return entry
        }
        position = close + delimiter.length
        if (delimiter == "\"") {
            cookedString(0, position)
        } else {
            add(TokenType.STRING, 0, position)
        }
        return when {
            entry.openBrackets > 0 -> {
                lexContinuation()
            }

            entry.inIndentedBody -> {
                lexTextWithInterpolations()
                entry.copy(inMultilineString = false, stringDelimiter = "")
            }

            else -> {
                context = Context.EXPRESSION
                lexExpression()
                endState(bodyPending = false)
            }
        }
    }

    /** Offset of [delimiter] in the line, or -1. An escaped quote does not close a cooked string. */
    private fun stringClose(delimiter: String): Int {
        var index = 0
        while (index < text.length) {
            if (delimiter == "\"" && text[index] == '\\') {
                index += 2
                continue
            }
            if (text.startsWith(delimiter, index)) return index
            index++
        }
        return -1
    }

    private fun endState(bodyPending: Boolean): LexerState =
        LexerState(
            inMultilineString = openString.isNotEmpty(),
            stringDelimiter = openString,
            inIndentedBody = bodyPending || headerClosed,
            openBrackets = depth,
        )

    // ========================================================================
    // Recipe bodies
    // ========================================================================

    /** A recipe body line: sigils, then shell text with `{{ … }}` interpolations. */
    private fun lexBody() {
        val contentStart = skipBlanks()
        var sigils = 0
        while (position < text.length) {
            val bit = sigilBit(text[position]) ?: break
            // Each of `-`, `@`, and `?` may be used once per line.
            if (sigils and bit != 0) break
            sigils = sigils or bit
            add(TokenType.MODIFIER, 1)
        }
        when {
            // A `#!` line names the interpreter of a script recipe.
            position == contentStart && text.startsWith("#!", position) -> comment(TokenType.COMMENT_DOC)

            position == contentStart && text[position] == '#' -> comment(TokenType.COMMENT_LINE)

            else -> lexTextWithInterpolations()
        }
    }

    private fun lexTextWithInterpolations() {
        var segmentStart = skipBlanks()
        while (position < text.length) {
            when {
                // `{{{{` is an escaped literal `{{`.
                text.startsWith("{{{{", position) -> {
                    textSegment(segmentStart)
                    add(TokenType.STRING_ESCAPE, position, position + 4)
                    position += 4
                    segmentStart = position
                }

                text.startsWith("{{", position) -> {
                    textSegment(segmentStart)
                    add(TokenType.STRING_TEMPLATE, position, position + 2)
                    position += 2
                    lexInterpolation()
                    segmentStart = position
                }

                else -> {
                    position++
                }
            }
        }
        textSegment(segmentStart)
    }

    /** The expression inside `{{ … }}`; the opening braces are already consumed. */
    private fun lexInterpolation() {
        val outerDepth = depth
        val outerContext = context
        context = Context.EXPRESSION
        while (position < text.length) {
            skipBlanks()
            // Brackets opened by the expression itself do not hide its closing braces.
            if (depth == outerDepth && text.startsWith("}}", position)) {
                add(TokenType.STRING_TEMPLATE, 2)
                break
            }
            nextToken()
        }
        depth = outerDepth
        context = outerContext
    }

    /** Bit of the recipe-line sigil [char], or null when [char] is not one. */
    private fun sigilBit(char: Char): Int? =
        when (char) {
            '-' -> SIGIL_IGNORE_FAILURE
            '@' -> SIGIL_QUIET
            '?' -> SIGIL_GUARD
            else -> null
        }

    // ========================================================================
    // Expressions
    // ========================================================================

    private fun lexExpression() {
        // An indented string left open takes the rest of the line, which ends the loop.
        while (position < text.length) {
            nextToken()
        }
    }

    /** Scans the token at [position] after skipping blanks; null at the end of the line. */
    private fun nextToken(): Token? {
        skipBlanks()
        if (position >= text.length) return null
        val char = text[position]
        when {
            char == '#' -> {
                return comment(TokenType.COMMENT_LINE)
            }

            char == '"' || char == '\'' || char == '`' -> {
                return lexString()
            }

            isIdentifierStart(char) -> {
                return lexIdentifier()
            }

            char.isDigit() -> {
                lexNumber()
            }

            char == '[' || char == '(' || char == '{' -> {
                add(TokenType.BRACKET, 1)
                depth++
                onOpenBracket(char)
            }

            char == ']' || char == ')' || char == '}' -> {
                add(TokenType.BRACKET, 1)
                depth = (depth - 1).coerceAtLeast(0)
                onCloseBracket()
            }

            char == ':' -> {
                lexColon()
            }

            TWO_CHAR_OPERATORS.any { text.startsWith(it, position) } -> {
                add(TokenType.OPERATOR, 2)
            }

            char == '=' -> {
                add(TokenType.OPERATOR, 1)
                onEquals()
            }

            // `$name` exports a recipe parameter to the shell.
            char == '$' -> {
                add(TokenType.MODIFIER, 1)
            }

            // `import? 'file'` and `mod? name` mark a file that may be missing.
            char == '?' -> {
                add(
                    if (previousText() in
                        OPTIONAL_IMPORT_KEYWORDS
                    ) {
                        TokenType.MODIFIER
                    } else {
                        TokenType.OPERATOR
                    },
                    1,
                )
            }

            char == '@' -> {
                add(if (context == Context.FIRST_WORD) TokenType.MODIFIER else TokenType.UNKNOWN, 1)
            }

            char == ',' || char == '.' -> {
                add(TokenType.PUNCTUATION, 1)
            }

            char in SINGLE_CHAR_OPERATORS -> {
                add(TokenType.OPERATOR, 1)
            }

            else -> {
                add(TokenType.UNKNOWN, 1)
            }
        }
        return tokens.last()
    }

    private fun lexColon() {
        when {
            // Inside brackets a `:=` is part of an expression and does not start one.
            text.startsWith(":=", position) -> {
                add(TokenType.OPERATOR, 2)
                if (depth == 0) {
                    context = if (context == Context.ALIAS_NAME) Context.ALIAS_TARGET else Context.EXPRESSION
                }
            }

            text.startsWith("::", position) -> {
                add(TokenType.OPERATOR, 2)
            }

            else -> {
                add(TokenType.PUNCTUATION, 1)
                // A lone `:` after a recipe's parameters introduces its dependencies and its body.
                if (depth == 0 && context == Context.PARAMETER) {
                    headerClosed = true
                    context = Context.DEPENDENCY
                }
            }
        }
    }

    /** A lone `=` names the target of an alias or the default of a parameter. */
    private fun onEquals() {
        // Inside brackets it is an attribute key or a named argument, not a statement of its own.
        if (depth > 0) return
        when (context) {
            Context.ALIAS_NAME -> context = Context.ALIAS_TARGET
            Context.PARAMETER -> defaultValue = true
            else -> context = Context.EXPRESSION
        }
    }

    private fun onOpenBracket(char: Char) {
        // An attribute group can only open at the start of a statement.
        if (depth == 1 && char == '[' && context == Context.FIRST_WORD) context = Context.ATTRIBUTE
    }

    private fun onCloseBracket() {
        if (depth > 0) return
        when (context) {
            // Another attribute group or the annotated item may follow.
            Context.ATTRIBUTE -> context = Context.FIRST_WORD

            // `name(a, b)` is over; `:= expr` follows.
            Context.FUNCTION_PARAMETERS -> context = Context.EXPRESSION

            // A default given as `(expr)` is over; the next word is a parameter again.
            Context.PARAMETER -> defaultValue = false

            else -> Unit
        }
    }

    private fun lexIdentifier(): Token {
        val start = position
        while (position < text.length && isIdentifierPart(text[position])) position++
        val type = classify(text.substring(start, position))
        add(type, start, position)
        return tokens.last()
    }

    private fun lexNumber(): Token {
        val start = position
        while (position < text.length && (text[position].isDigit() || text[position] == '.')) position++
        add(TokenType.NUMBER, start, position)
        return tokens.last()
    }

    /**
     * Chooses the highlight of the identifier [word], whose last character is just before
     * [position].
     */
    private fun classify(word: String): TokenType {
        val next = text.getOrNull(nextNonBlank(position))
        return when (context) {
            Context.FIRST_WORD -> {
                classifyStatementStart(word, next)
            }

            Context.ATTRIBUTE -> {
                classifyAttributeWord(word, next)
            }

            Context.PARAMETER -> {
                classifyParameter(word, next)
            }

            Context.DEPENDENCY -> {
                classifyDependency(word, next)
            }

            Context.FUNCTION_PARAMETERS -> {
                TokenType.PARAMETER
            }

            Context.MODULE_NAME -> {
                context = Context.EXPRESSION
                TokenType.TYPE
            }

            Context.VARIABLE_NAME -> {
                context = Context.EXPRESSION
                TokenType.PROPERTY
            }

            Context.ALIAS_NAME, Context.ALIAS_TARGET -> {
                TokenType.FUNCTION
            }

            Context.EXPRESSION -> {
                classifyExpressionWord(word, next)
            }
        }
    }

    /** The first word of a statement: a keyword, or else a recipe, assignment, or function. */
    private fun classifyStatementStart(
        word: String,
        next: Char?,
    ): TokenType {
        val after = nextNonBlank(position)
        val nextIsWord = next != null && isIdentifierStart(next)
        val afterNextWord = nextNonBlank(wordEnd(after))
        val assignmentAfterNextWord = text.startsWith(":=", afterNextWord) || text.getOrNull(afterNextWord) == '='
        return when {
            // `set` is a keyword when a setting follows; `set:` is a recipe named "set".
            word == "set" && nextIsWord -> {
                keyword(Context.VARIABLE_NAME)
            }

            word == "import" && next != null && next in "?'\"" -> {
                keyword(Context.EXPRESSION)
            }

            word == "mod" && (next == '?' || nextIsWord) -> {
                keyword(Context.MODULE_NAME)
            }

            word == "alias" && nextIsWord && assignmentAfterNextWord -> {
                keyword(Context.ALIAS_NAME)
            }

            (word == "export" || word == "eager") && nextIsWord && text.startsWith(":=", afterNextWord) -> {
                keyword(Context.VARIABLE_NAME)
            }

            word == "unexport" && nextIsWord -> {
                keyword(Context.VARIABLE_NAME)
            }

            // `name(params) := expr` defines a function.
            next == '(' -> {
                context = Context.FUNCTION_PARAMETERS
                TokenType.FUNCTION
            }

            text.startsWith(":=", after) -> {
                context = Context.EXPRESSION
                TokenType.PROPERTY
            }

            else -> {
                context = Context.PARAMETER
                TokenType.FUNCTION
            }
        }
    }

    private fun classifyAttributeWord(
        word: String,
        next: Char?,
    ): TokenType {
        val startsAttribute = depth == 1 && previousText().let { it == null || it == "[" || it == "," }
        return when {
            startsAttribute -> TokenType.ANNOTATION
            next == '=' || next == ':' -> TokenType.PROPERTY
            else -> classifyExpressionWord(word, next)
        }
    }

    private fun classifyParameter(
        word: String,
        next: Char?,
    ): TokenType =
        when {
            // A default wrapped in brackets is an expression: `triple=(arch + "-unknown-unknown")`.
            depth > 0 -> {
                classifyExpressionWord(word, next)
            }

            // A bare default is a word value: `tests=default`.
            defaultValue -> {
                defaultValue = false
                classifyExpressionWord(word, next)
            }

            else -> {
                TokenType.PARAMETER
            }
        }

    private fun classifyDependency(
        word: String,
        next: Char?,
    ): TokenType {
        // `(build target)` names a recipe and passes it expressions.
        return if (depth == 0 || previousText() == "(") {
            TokenType.FUNCTION
        } else {
            classifyExpressionWord(word, next)
        }
    }

    private fun classifyExpressionWord(
        word: String,
        next: Char?,
    ): TokenType =
        when {
            word == "if" || word == "else" -> TokenType.KEYWORD

            word == "true" || word == "false" -> TokenType.CONSTANT

            next == '(' -> TokenType.FUNCTION

            // The built-in constants are spelled in capitals, like `PATH_SEP` and `BG_RED`.
            isConstantName(word) -> TokenType.CONSTANT

            else -> TokenType.IDENTIFIER
        }

    private fun keyword(next: Context): TokenType {
        context = next
        return TokenType.KEYWORD
    }

    // ========================================================================
    // Strings and comments
    // ========================================================================

    /**
     * A string literal: cooked `"…"`, raw `'…'`, backtick `` `…` ``, or the indented `'''`,
     * `"""`, and `` ``` `` forms.
     *
     * Strings of every kind may run over several lines, as they may in `just`, so one left open
     * at the end of the line continues below.
     */
    private fun lexString(): Token {
        val start = position
        val quote = text[start]
        val indented = text.length >= start + 3 && text[start + 1] == quote && text[start + 2] == quote
        if (quote == '"' && !indented && isFormatStringStart(start)) return lexFormatString(start)
        // A default is a single value, so the next word of a header is a parameter again.
        if (context == Context.PARAMETER) defaultValue = false
        val delimiter = if (indented) "$quote$quote$quote" else quote.toString()
        var index = start + delimiter.length
        var closed = false
        while (index < text.length) {
            // Cooked strings process escape sequences, so `\"` does not end them.
            if (quote == '"' && text[index] == '\\') {
                index += 2
                continue
            }
            if (text.startsWith(delimiter, index)) {
                closed = true
                index += delimiter.length
                break
            }
            index++
        }
        position = index.coerceAtMost(text.length)
        if (!closed) openString = delimiter
        if (quote == '"' && !indented) return cookedString(start, position)
        add(TokenType.STRING, start, position)
        return tokens.last()
    }

    /** Splits a cooked string so its escape sequences get a highlight of their own. */
    private fun cookedString(
        start: Int,
        end: Int,
    ): Token {
        var segmentStart = start
        var index = start + 1
        while (index < end) {
            if (text[index] == '\\') {
                add(TokenType.STRING, segmentStart, index)
                val escapeEnd = (index + 2).coerceAtMost(end)
                add(TokenType.STRING_ESCAPE, index, escapeEnd)
                index = escapeEnd
                segmentStart = index
            } else {
                index++
            }
        }
        add(TokenType.STRING, segmentStart, end)
        return tokens.last()
    }

    /** Whether a cooked string starting at [start] is a format string, `f"…"`, with `{{ … }}`. */
    private fun isFormatStringStart(start: Int): Boolean =
        start > 0 && text[start - 1] == 'f' && (start == 1 || !isIdentifierPart(text[start - 2]))

    private fun lexFormatString(start: Int): Token {
        var segmentStart = start
        position = start + 1
        while (position < text.length) {
            when {
                text[position] == '\\' -> {
                    position += 2
                }

                text.startsWith("{{{{", position) -> {
                    add(TokenType.STRING, segmentStart, position)
                    add(TokenType.STRING_ESCAPE, position, position + 4)
                    position += 4
                    segmentStart = position
                }

                text.startsWith("{{", position) -> {
                    add(TokenType.STRING, segmentStart, position)
                    add(TokenType.STRING_TEMPLATE, position, position + 2)
                    position += 2
                    lexInterpolation()
                    segmentStart = position
                }

                text[position] == '"' -> {
                    position++
                    add(TokenType.STRING, segmentStart, position)
                    return tokens.last()
                }

                else -> {
                    position++
                }
            }
        }
        position = position.coerceAtMost(text.length)
        add(TokenType.STRING, segmentStart, position)
        return tokens.last()
    }

    private fun comment(type: TokenType): Token {
        add(type, position, text.length)
        position = text.length
        return tokens.last()
    }

    // ========================================================================
    // Helpers
    // ========================================================================

    /** Appends a token for `[start, end)` without moving [position]. */
    private fun add(
        type: TokenType,
        start: Int,
        end: Int,
    ) {
        tokens += Token(type, base + start, end - start, line)
    }

    /** Appends a token of [length] characters at [position] and advances past it. */
    private fun add(
        type: TokenType,
        length: Int,
    ) {
        tokens += Token(type, base + position, length, line)
        position += length
    }

    private fun textSegment(start: Int) {
        if (position > start) add(TokenType.TEXT, start, position)
    }

    private fun skipBlanks(): Int {
        while (position < text.length && text[position].isJustBlank()) position++
        return position
    }

    private fun nextNonBlank(from: Int): Int {
        var index = from
        while (index < text.length && text[index].isJustBlank()) index++
        return index
    }

    /** Text of the last token on the line, or null when there is none. */
    private fun previousText(): String? = tokens.lastOrNull()?.let { text.substring(it.start - base, it.end - base) }

    /** Index just past the identifier that starts at [index]. */
    private fun wordEnd(index: Int): Int {
        var end = index
        while (end < text.length && isIdentifierPart(text[end])) end++
        return end
    }
}

/** Keywords whose `?` marks a file that may be missing. */
private val OPTIONAL_IMPORT_KEYWORDS = setOf("import", "mod")

/** Names in justfiles are `[A-Za-z_][A-Za-z0-9_-]*`, so `build-linux` is one word. */
private fun isIdentifierStart(char: Char): Boolean = char in 'a'..'z' || char in 'A'..'Z' || char == '_'

private fun isIdentifierPart(char: Char): Boolean = isIdentifierStart(char) || char.isDigit() || char == '-'

private fun isConstantName(word: String): Boolean = word.first().isUpperCase() && word.none { it.isLowerCase() }

private fun Char.isJustBlank(): Boolean = this == ' ' || this == '\t' || this == '\r'

private const val SIGIL_IGNORE_FAILURE = 1
private const val SIGIL_QUIET = 2
private const val SIGIL_GUARD = 4
