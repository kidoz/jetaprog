package su.kidoz.jetaprog.lsp.client

import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.lsp.protocol.PublishDiagnosticsParams
import su.kidoz.jetaprog.lsp.protocol.SemanticTokens
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** One lifetime of a document. Separate locks keep unrelated requests off the transport reader's mutex. */
internal class IncrementalReports {
    val diagnostics = Mutex()
    val tokens = Mutex()
    var lastPull: Pull? = null
    var lastTokens: SemanticTokens? = null
}

internal class Pull(
    val report: PublishDiagnosticsParams,
    val id: String?,
    val revision: Any,
) {
    private val created = TimeSource.Monotonic.markNow()

    fun current(epoch: Any): Boolean = epoch === revision && created.elapsedNow() < 1.seconds
}

@Serializable
internal data class TokenEdit(
    val start: Int,
    val deleteCount: Int,
    val data: List<Int>? = null,
)

@Serializable
internal data class TokenReply(
    val resultId: String? = null,
    val data: List<Int>? = null,
    val edits: List<TokenEdit>? = null,
) {
    // All offsets refer to the old integer array. An edit may touch just one field of a token.
    fun applyTo(previous: SemanticTokens): SemanticTokens? {
        if ((data == null) == (edits == null)) return null
        val updated = data ?: merge(previous.data, requireNotNull(edits)) ?: return null
        if (updated.size % 5 != 0 || updated.any { it < 0 }) return null
        return SemanticTokens(resultId, updated)
    }

    private fun merge(
        old: List<Int>,
        changes: List<TokenEdit>,
    ): List<Int>? {
        val result = ArrayList<Int>(old.size)
        var at = 0
        for (change in changes.sortedBy { it.start }) {
            if (change.start !in at..old.size || change.deleteCount !in 0..(old.size - change.start)) return null
            result.addAll(old.subList(at, change.start))
            result.addAll(change.data.orEmpty())
            at = change.start + change.deleteCount
        }
        result.addAll(old.subList(at, old.size))
        return result
    }
}
