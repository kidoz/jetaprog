package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.vcs.GitChange
import su.kidoz.jetaprog.vcs.GitChangeType
import kotlin.math.abs

/** Deterministic avatar/graph palette for commit authors, from the active theme. */
@Composable
internal fun gitAvatarPalette(): List<Color> =
    listOf(
        LocalIntelliJColors.current.accent,
        LocalIntelliJColors.current.brandGradientEnd,
        LocalIntelliJColors.current.success,
        LocalIntelliJColors.current.iconJava,
        LocalIntelliJColors.current.debugVarName,
    )

/** Picks a stable color for [seed] (e.g. an author name or branch ref) from [palette]. */
internal fun gitColorFor(
    seed: String,
    palette: List<Color>,
): Color = palette[abs(seed.hashCode()) % palette.size]

/** Up to two uppercase initials for an author display name. */
internal fun authorInitials(author: String): String =
    author
        .split(' ', '.', '-')
        .mapNotNull { it.firstOrNull() }
        .take(2)
        .joinToString("")
        .uppercase()
        .ifBlank { "?" }

/** A circular author avatar with initials. */
@Composable
internal fun Avatar(
    author: String,
    size: Dp = Dimensions.iconLg.dp,
) {
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(gitColorFor(author, gitAvatarPalette())),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = authorInitials(author), color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

/** A small colored file-type badge with a single letter. */
@Composable
internal fun FileBadge(fileName: String) {
    val (color, label) = badgeFor(fileName)
    Box(
        modifier =
            Modifier
                .size(Dimensions.gitFileBadgeSize.dp)
                .clip(RoundedCornerShape(Dimensions.gitFileBadgeCornerRadius.dp))
                .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun badgeFor(fileName: String): Pair<Color, String> {
    val palette = LocalIntelliJColors.current
    return when (fileName.lowercase()) {
        ".gitignore", ".gitattributes", ".gitmodules" -> palette.iconGit to "G"
        ".editorconfig" -> palette.fileIconData to "C"
        ".env", ".env.local" -> palette.fileIconData to "E"
        "dockerfile" -> palette.info to "D"
        "makefile", "justfile" -> palette.fileIconGradle to "M"
        else -> extensionBadgeFor(fileName, palette)
    }
}

private fun extensionBadgeFor(
    fileName: String,
    palette: su.kidoz.jetaprog.app.ui.theme.IntelliJPalette,
): Pair<Color, String> {
    val extension = fileName.substringAfterLast('.', "").lowercase()
    val fallbackLetter =
        fileName
            .trimStart('.')
            .firstOrNull()
            ?.uppercase()
            ?: "•"
    return when (extension) {
        "kt", "kts" -> palette.iconKotlin to "K"
        "java" -> palette.iconJava to "J"
        "rs" -> palette.iconRust to "R"
        "py" -> palette.iconPython to "P"
        "cpp", "cc", "cxx", "c", "h", "hpp" -> palette.iconCpp to "C"
        "vala", "vapi" -> palette.iconVala to "V"
        "xml", "html", "htm" -> palette.fileIconMarkup to "X"
        "json" -> palette.fileIconData to "{"
        "md", "markdown" -> palette.fileIconMarkdown to "M"
        "gradle" -> palette.fileIconGradle to "G"
        "yaml", "yml" -> palette.fileIconMarkup to "Y"
        "toml" -> palette.fileIconToml to "T"
        "properties" -> palette.fileIconData to "P"
        "js", "jsx" -> palette.fileIconJavascript to "J"
        "ts", "tsx" -> palette.fileIconTypescript to "T"
        "sh", "zsh", "bash" -> palette.success to "$"
        "txt" -> palette.textSecondary to "T"
        else -> palette.iconFile to fallbackLetter
    }
}

internal fun GitChangeType.statusLabel(): String =
    when (this) {
        GitChangeType.ADDED -> "A"
        GitChangeType.MODIFIED -> "M"
        GitChangeType.DELETED -> "D"
        GitChangeType.RENAMED -> "R"
        GitChangeType.COPIED -> "C"
        GitChangeType.UNTRACKED -> "?"
        GitChangeType.CONFLICTED -> "!"
        GitChangeType.UNKNOWN -> "?"
    }

@Composable
internal fun GitChangeType.statusColor(): Color =
    when (this) {
        GitChangeType.ADDED -> LocalIntelliJColors.current.success
        GitChangeType.MODIFIED -> LocalIntelliJColors.current.info
        GitChangeType.DELETED -> LocalIntelliJColors.current.error
        GitChangeType.RENAMED -> LocalIntelliJColors.current.warning
        GitChangeType.COPIED -> LocalIntelliJColors.current.warning
        GitChangeType.UNTRACKED -> LocalIntelliJColors.current.vcsUntracked
        GitChangeType.CONFLICTED -> LocalIntelliJColors.current.error
        GitChangeType.UNKNOWN -> LocalIntelliJColors.current.textMuted
    }

internal fun GitChange.fileName(): String = path.trimEnd('/').substringAfterLast('/')

internal fun GitChange.parentPath(): String = path.trimEnd('/').substringBeforeLast('/', missingDelimiterValue = "")
