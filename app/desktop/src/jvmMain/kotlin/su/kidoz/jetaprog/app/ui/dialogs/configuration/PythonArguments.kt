package su.kidoz.jetaprog.app.ui.dialogs.configuration

internal fun renderPythonArguments(args: List<String>): String =
    args.joinToString(" ") { arg ->
        if (arg.isEmpty() || arg.any { it.isWhitespace() || it == '"' || it == '\'' }) {
            "\"" + arg.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        } else {
            arg
        }
    }

internal fun parsePythonArguments(value: String): List<String> =
    buildList {
        var quote: Char? = null
        var started = false
        val token = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i++]
            when {
                c == quote -> {
                    quote = null
                }

                quote == null && (c == '"' || c == '\'') -> {
                    quote = c
                }

                c == '\\' && quote == '"' && value.getOrNull(i) in listOf('\\', '"') -> {
                    token.append(value[i++])
                }

                quote == null && c.isWhitespace() -> {
                    if (started) add(token.toString())
                    token.clear()
                    started = false
                    continue
                }

                else -> {
                    token.append(c)
                }
            }
            started = true
        }
        if (started) add(token.toString())
    }
