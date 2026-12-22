package su.kidoz.jetaprog.editor.syntax.dockerfile

/** A word retains its original spelling and exclusive end for diagnostic positioning. */
internal class Word(
    val value: String,
    val start: Int,
    val quote: Char?,
) {
    val end: Int get() = start + value.length

    fun hereDoc(): HereDoc? {
        val operator = value.indexOf("<<")
        if (operator < 0 || !value.take(operator).all { it.isDigit() }) return null
        val stripTabs = value.getOrNull(operator + 2) == '-'
        val delimiter = value.substring(operator + if (stripTabs) 3 else 2).trimStart()
        if (delimiter.isEmpty() || '<' in delimiter || quote != null) return null
        val name =
            buildString {
                var quoted: Char? = null
                var escaped = false
                for (char in delimiter) {
                    when {
                        escaped -> {
                            append(char)
                            escaped = false
                        }

                        char == quoted -> {
                            quoted = null
                        }

                        quoted == null && (char == '\'' || char == '"') -> {
                            quoted = char
                        }

                        char == '\\' && quoted != '\'' -> {
                            escaped = true
                        }

                        else -> {
                            append(char)
                        }
                    }
                }
            }
        return if (name.isEmpty()) null else HereDoc(name, stripTabs)
    }
}

/** Split on unquoted whitespace, preserving quotes across physical line continuations. */
internal fun words(
    text: String,
    from: Int,
    end: Int,
    initial: Char?,
    escape: Char,
): Sequence<Word> =
    sequence {
        var position = from
        var quote = initial
        while (position < end) {
            if (quote == null && text[position].isWhitespace()) {
                position++
                continue
            }
            val start = position
            while (position < end) {
                val char = text[position]
                if (quote == null && char.isWhitespace()) break
                position++
                when {
                    char == '<' && quote == null && position < end && text[position] == '<' -> {
                        // BuildKit permits horizontal whitespace before a here-document delimiter.
                        position++
                        while (position < end && text[position].isWhitespace()) position++
                    }

                    char == escape && quote != '\'' && position < end -> {
                        position++
                    }

                    char == quote -> {
                        quote = null
                    }

                    quote == null && (char == '"' || char == '\'') -> {
                        quote = char
                    }
                }
            }
            yield(Word(text.substring(start, position), start, quote))
        }
    }
