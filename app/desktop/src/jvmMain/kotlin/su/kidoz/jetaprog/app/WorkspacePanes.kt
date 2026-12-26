package su.kidoz.jetaprog.app

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Each project tool owns one viewport. Branches divide only their own space. */
@Serializable
internal sealed interface ToolPane {
    val tools: List<SplitTool>
}

@Serializable
@SerialName("tool")
internal data class ToolLeaf(
    val tool: SplitTool,
) : ToolPane {
    override val tools get() = listOf(tool)
}

@Serializable
@SerialName("split")
internal data class ToolPair(
    val first: ToolPane,
    val second: ToolPane,
    val below: Boolean,
    val percent: Int = 50,
) : ToolPane {
    override val tools get() = first.tools + second.tools
}

internal fun ToolPane.replace(
    tool: SplitTool,
    replacement: ToolPane?,
): ToolPane? =
    when {
        tool !in tools -> {
            this
        }

        this is ToolLeaf -> {
            replacement
        }

        this is ToolPair -> {
            val left = first.replace(tool, replacement)
            val right = second.replace(tool, replacement)
            when {
                left == null -> right
                right == null -> left
                else -> copy(first = left, second = right)
            }
        }

        else -> {
            this
        }
    }

/** Selecting a tool already in a different pane swaps the two, including across nested groups. */
internal fun ToolPane.exchange(
    from: SplitTool,
    to: SplitTool,
): ToolPane =
    when (this) {
        is ToolLeaf -> {
            when (tool) {
                from -> ToolLeaf(to)
                to -> ToolLeaf(from)
                else -> this
            }
        }

        is ToolPair -> {
            copy(first = first.exchange(from, to), second = second.exchange(from, to))
        }
    }
