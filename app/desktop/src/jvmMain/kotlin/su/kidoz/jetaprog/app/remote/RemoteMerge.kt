package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.app.SourceLineAlignment
import su.kidoz.jetaprog.app.mcp.terminatedLines

@Serializable
internal data class MergeBackup(
    val path: String,
    val local: String,
    val remote: String?,
    val created: Long,
)

internal data class Recovery(
    val backup: MergeBackup,
    val currentHash: String?,
)

internal enum class MergeSide(
    val label: String,
) {
    LOCAL("Local"),
    BASE("Base"),
    REMOTE("Remote"),
}

internal data class MergeBlock(
    val line: Int,
    val from: Int,
    val until: Int,
    val base: String?,
    val local: String,
    val remote: String,
) {
    val automatic: MergeSide? =
        when {
            local == remote || remote == base -> MergeSide.LOCAL
            local == base -> MergeSide.REMOTE
            else -> null
        }

    fun text(side: MergeSide): String? =
        when (side) {
            MergeSide.LOCAL -> local
            MergeSide.REMOTE -> remote
            MergeSide.BASE -> base
        }
}

internal class MergePlan(
    private val ancestor: String,
    val blocks: List<MergeBlock>,
) {
    fun result(choices: List<MergeSide?>): String =
        buildString {
            var offset = 0
            blocks.forEachIndexed { index, block ->
                append(ancestor, offset, block.from)
                append(checkNotNull(block.text(checkNotNull(choices[index]))))
                offset = block.until
            }
            append(ancestor, offset, ancestor.length)
        }
}

private data class Edit(
    val start: Int,
    val end: Int,
    val replacement: String,
    val side: MergeSide,
)

private fun edits(
    base: List<String>,
    version: List<String>,
    side: MergeSide,
    checkActive: () -> Unit,
): List<Edit> {
    val result = mutableListOf<Edit>()
    val alignment =
        object : SourceLineAlignment(base, version, checkActive) {
            override fun context(
                i: Int,
                j: Int,
            ) = Unit

            override fun changes(
                i: Int,
                a: Int,
                j: Int,
                b: Int,
            ) {
                if (a - i == b - j) {
                    for (offset in 0 until a - i) {
                        if (left[i + offset] != right[j + offset]) {
                            result += Edit(i + offset, i + offset + 1, right[j + offset], side)
                        }
                    }
                } else {
                    result += Edit(i, a, right.subList(j, b).joinToString(""), side)
                }
            }
        }
    alignment.align()
    return result
}

/** Half-open base ranges let adjacent edits coexist. Two insertions at the same gap compete. */
internal fun mergePlan(
    review: FileReview,
    checkActive: () -> Unit = {},
): MergePlan =
    mergePlan(requireNotNull(review.localText), requireNotNull(review.remoteText), review.baseText, checkActive)

internal fun mergePlan(
    local: String,
    remote: String,
    base: String?,
    checkActive: () -> Unit,
): MergePlan {
    fun wholeFile() =
        MergePlan(
            base.orEmpty(),
            listOf(MergeBlock(1, 0, base.orEmpty().length, base, local, remote)),
        )
    val original = base?.terminatedLines() ?: return wholeFile()
    val left = local.terminatedLines() ?: return wholeFile()
    val right = remote.terminatedLines() ?: return wholeFile()
    val changes =
        (
            edits(original, left, MergeSide.LOCAL, checkActive) +
                edits(original, right, MergeSide.REMOTE, checkActive)
        ).sortedWith(compareBy({ it.start }, { it.end }))
    val offsets = original.runningFold(0) { offset, line -> offset + line.length }
    val blocks = mutableListOf<MergeBlock>()
    var index = 0
    while (index < changes.size) {
        checkActive()
        val first = index
        val start = changes[index].start
        var end = changes[index++].end
        while (index < changes.size) {
            val next = changes[index]
            if (next.start >= end && !(start == end && next.start == start && next.end == start)) break
            end = maxOf(end, next.end)
            index++
        }
        val from = offsets[start]
        val until = offsets[end]

        fun render(side: MergeSide): String =
            buildString {
                var cursor = from
                for (edit in changes.subList(first, index)) {
                    if (edit.side != side) continue
                    append(base, cursor, offsets[edit.start])
                    append(edit.replacement)
                    cursor = offsets[edit.end]
                }
                append(base, cursor, until)
            }
        blocks +=
            MergeBlock(
                start + 1,
                from,
                until,
                base.substring(from, until),
                render(MergeSide.LOCAL),
                render(MergeSide.REMOTE),
            )
    }
    return MergePlan(base, blocks)
}

internal fun String.mergeProblem(): String? = remoteTextProblem("The merge result exceeds 1 MiB.")

internal fun String.remoteTextProblem(tooLarge: String = "The file exceeds 1 MiB."): String? =
    when {
        '\u0000' in this || !Charsets.UTF_8.newEncoder().canEncode(this) -> "Use valid UTF-8 text without NUL."
        encodeToByteArray().size > MAX_FILE_BYTES -> tooLarge
        else -> null
    }

@Immutable
internal data class MergeState(
    val choices: List<MergeSide?>,
    val index: Int,
    val result: String? = null,
    val confirming: Boolean = false,
)

internal sealed interface MergeIntent {
    data class Pick(
        val side: MergeSide,
    ) : MergeIntent

    data class Go(
        val index: Int,
    ) : MergeIntent

    data object EditResult : MergeIntent

    data class Type(
        val text: String,
    ) : MergeIntent

    data object ReviewChanges : MergeIntent

    data class Confirm(
        val show: Boolean,
    ) : MergeIntent
}

/** Editing is a separate step so changing a choice cannot silently discard typed text. */
internal class MergeModel(
    val plan: MergePlan,
    draft: MergeDraft? = null,
) {
    private val initial = plan.blocks.map { it.automatic }
    private val restored =
        draft?.takeIf {
            it.choices.size == plan.blocks.size && it.index in plan.blocks.indices &&
                (it.result == null || null !in it.choices) &&
                it.choices.withIndex().all { (i, side) -> side == null || plan.blocks[i].text(side) != null }
        }
    private val mutable =
        MutableStateFlow(
            if (restored != null) {
                MergeState(restored.choices, restored.index, restored.result)
            } else {
                MergeState(initial, initial.indexOf(null).coerceAtLeast(0))
            },
        )
    val state = mutable.asStateFlow()

    fun dispatch(intent: MergeIntent) {
        mutable.update { before ->
            when (intent) {
                is MergeIntent.Go -> {
                    if (intent.index in plan.blocks.indices) before.copy(index = intent.index) else before
                }

                is MergeIntent.Pick -> {
                    if (plan.blocks.getOrNull(before.index)?.text(intent.side) == null) return@update before
                    before.copy(choices = before.choices.toMutableList().apply { set(before.index, intent.side) })
                }

                MergeIntent.EditResult -> {
                    if (null in before.choices ||
                        before.result != null
                    ) {
                        before
                    } else {
                        before.copy(result = plan.result(before.choices))
                    }
                }

                is MergeIntent.Type -> {
                    before.copy(result = intent.text)
                }

                MergeIntent.ReviewChanges -> {
                    before.copy(result = null, confirming = false)
                }

                is MergeIntent.Confirm -> {
                    before.copy(confirming = intent.show)
                }
            }
        }
    }
}
