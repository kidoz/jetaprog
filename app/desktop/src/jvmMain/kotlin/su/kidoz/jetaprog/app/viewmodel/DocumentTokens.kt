package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.editor.syntax.IncrementalTokenizer
import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.TokenList

/** Editor-confined line caches and a bounded set of recently materialized base tokens. */
internal class DocumentTokens {
    private class Document(
        val lexer: Lexer,
    ) {
        val tokenizer = IncrementalTokenizer(lexer)
    }

    private class Snapshot(
        val text: String,
        val tokens: TokenList,
    )

    private val documents = mutableMapOf<String, Document>()
    private val recent = linkedMapOf<String, Snapshot>()

    fun tokenize(
        key: String,
        lexer: Lexer,
        text: String,
    ): TokenList {
        val previous = documents[key]
        val document = if (previous?.lexer === lexer) previous else Document(lexer).also { documents[key] = it }
        val cached = recent.remove(key)
        if (previous === document && cached != null && cached.text === text) {
            recent[key] = cached
            return cached.tokens
        }

        val tokens = document.tokenizer.tokenize(text)
        if (tokens.size <= MAX_TOKENS_PER_DOCUMENT) {
            if (recent.size == MAX_RECENT_DOCUMENTS) recent.remove(recent.keys.first())
            recent[key] = Snapshot(text, tokens)
        }
        return tokens
    }

    fun remove(key: String) {
        documents.remove(key)
        recent.remove(key)
    }

    fun clear() {
        documents.clear()
        recent.clear()
    }

    private companion object {
        const val MAX_RECENT_DOCUMENTS = 3
        const val MAX_TOKENS_PER_DOCUMENT = 20_000
    }
}
