package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import su.kidoz.jetaprog.app.ui.components.FileIcon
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

/** Compact file icon used alongside changed paths. */
@Composable
internal fun FileBadge(fileName: String) {
    FileIcon(fileName, Modifier.size(Dimensions.gitFileBadgeSize.dp))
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

internal fun fileStatusDescription(
    status: GitChangeType?,
    ignored: Boolean,
): String? =
    when {
        ignored -> "Ignored"
        status == null || status == GitChangeType.UNKNOWN -> null
        else -> status.name.lowercase().replaceFirstChar { it.uppercase() }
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
