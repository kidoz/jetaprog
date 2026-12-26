package su.kidoz.jetaprog.app

import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.app.command.CommandCatalog
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.EditorTab
import java.io.File

internal enum class JumpKind(
    val label: String,
) {
    PROJECT("Project"),
    FILE("File"),
    AGENT("Agent"),
    WORKTREE("Worktree"),
    TERMINAL("Terminal"),
    PANE("Pane"),
    SIDEBAR("Sidebar"),
    PANEL("Panel"),
    RUN("Run"),
}

/** Only store identities. Live labels can contain prompts or foreground commands. */
@Serializable
internal data class JumpTarget(
    val project: String,
    val kind: JumpKind,
    val key: String = "",
)

@Serializable
internal data class JumpHistory(
    val favorites: List<JumpTarget> = emptyList(),
    val recent: List<JumpTarget> = emptyList(),
) {
    fun toggle(target: JumpTarget): JumpHistory =
        copy(favorites = if (target in favorites) favorites - target else listOf(target) + favorites)

    fun visit(target: JumpTarget): JumpHistory = copy(recent = (listOf(target) + (recent - target)).take(40))
}

internal data class JumpItem(
    val target: JumpTarget,
    val title: String,
    val detail: String = "",
    val status: String = "",
    val active: Boolean = false,
    val attention: Boolean = false,
) {
    val context: String
        get() {
            if (target.kind == JumpKind.PROJECT) return detail
            val project = File(target.project).name
            val path = if (detail == target.project) "" else detail.removePrefix(target.project + File.separator)
            return listOf(project, path).filter { it.isNotBlank() }.joinToString(" · ")
        }
}

internal fun EditorTab.jumpKey(): String = if (uri.value.startsWith("file://")) uri.value.filePath() else uri.value

internal fun fileJump(
    project: String,
    path: String,
    title: String = File(path).name,
    status: String = "",
): JumpItem {
    val folder = path.substringBeforeLast(File.separatorChar, "").removePrefix(project).trimStart('/', '\\')
    return JumpItem(JumpTarget(project, JumpKind.FILE, path), title, folder, status)
}

private val whitespace = Regex("\\s+")

internal fun String.jumpTerms(): List<String> = lowercase().split(whitespace).filter(String::isNotEmpty)

private fun JumpItem.match(word: String): Int? {
    val name = title.lowercase()
    val extra = "${target.kind.label} $context $status".lowercase()
    return when {
        name == word -> 0
        name.startsWith(word) -> 1
        word in name -> 2
        word in extra -> 3
        CommandCatalog.isSubsequence(name, word) -> 4
        target.kind == JumpKind.WORKTREE && CommandCatalog.isSubsequence(detail.lowercase(), word) -> 5
        else -> null
    }
}

internal fun JumpItem.matchScore(words: List<String>): Int? {
    var score = 0
    for (word in words) {
        if (words.size > 1 && word.equals(File(target.project).name, ignoreCase = true)) continue
        score += match(word) ?: return null
    }
    return score
}

/** Text relevance comes first. With an empty query show pins, visits and live work in that order. */
internal fun rankJumps(
    items: List<JumpItem>,
    query: String,
    history: JumpHistory,
): List<JumpItem> {
    val words = query.jumpTerms()
    val favorite = history.favorites.withIndex().associate { it.value to it.index }
    val recent = history.recent.withIndex().associate { it.value to it.index }
    return items
        .distinctBy { it.target }
        .mapNotNull { item ->
            item.matchScore(words)?.let { item to it }
        }.sortedWith(
            compareBy<Pair<JumpItem, Int>>(
                { it.second },
                { favorite[it.first.target] ?: Int.MAX_VALUE },
                { recent[it.first.target] ?: Int.MAX_VALUE },
                { !it.first.attention },
                { !it.first.active },
            ),
        ).map { it.first }
}
