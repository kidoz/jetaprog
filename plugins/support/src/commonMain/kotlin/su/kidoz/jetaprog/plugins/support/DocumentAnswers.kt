package su.kidoz.jetaprog.plugins.support

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlight
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** One slot per operation for this workspace revision. Late replies only populate their old cache. */
internal class DocumentAnswers {
    val highlights = LastAnswer<LspDocumentHighlight>(4096)
    val tokens = LastAnswer<Int>(100000)
}

internal class LastAnswer<T>(
    private val limit: Int,
) {
    private class Answer<T>(
        val server: String,
        val uri: String,
        val position: TextPosition?,
        val data: List<T>,
    ) {
        val created = TimeSource.Monotonic.markNow()
    }

    @Volatile
    private var last: Answer<T>? = null

    suspend fun get(
        server: String,
        uri: String,
        position: TextPosition?,
        fetch: suspend () -> List<T>?,
    ): List<T>? {
        val hit = last
        if (hit != null && hit.server == server && hit.uri == uri && hit.position == position &&
            hit.created.elapsedNow() < 1.seconds
        ) {
            return hit.data
        }
        val data = fetch() ?: return null
        if (data.size in 1..limit) last = Answer(server, uri, position, data)
        return data
    }
}
