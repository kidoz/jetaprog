package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.pageTarget
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult

@Composable
internal fun PreviewPager(
    state: DatabaseState,
    run: SqlRun,
    data: DatabaseQueryResult,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val size = run.previewLimit ?: return
    val page = run.serverPage
    val loading = state.operation == DatabaseOperation.PAGING && !state.showPinned
    val available = state.pageTarget(SqlIntent.FetchPage(run.id, 0)) != null
    if (page == null && (!available || data.rows.size < size)) return
    val colors = LocalIntelliJColors.current
    val enabled = available && !state.isBusy

    fun fetch(index: Int) = dispatch(SqlIntent.FetchPage(run.id, index))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tight = maxWidth / LocalDensity.current.fontScale < Dimensions.databaseConsoleBarCompactWidth.dp
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val label =
                when {
                    loading -> {
                        "Loading server page…"
                    }

                    page == null && tight -> {
                        "Restart with stable ordering"
                    }

                    page == null -> {
                        "Reload from the first row using the primary key to break ties."
                    }

                    else -> {
                        val start = page.index * size
                        val end = start + data.rows.size
                        val range = if (data.rows.isEmpty()) "Empty" else "Rows ${start + 1}–$end"
                        val position = "Server page ${page.index + 1} · $range"
                        when {
                            state.showPinned -> {
                                "Pinned · $position"
                            }

                            !available -> {
                                "$position · Reopen the preview to continue"
                            }

                            tight -> {
                                position
                            }

                            else -> {
                                val endLabel = if (data.truncated) "More available" else "End of results"
                                "$position · $endLabel · ${run.objectName.orEmpty()}"
                            }
                        }
                    }
                }
            Text(
                label,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
                maxLines = if (tight) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (page == null) {
                IntelliJButton("Browse server pages", { fetch(0) }, enabled = enabled)
            } else if (available) {
                if (!tight) IntelliJButton("First", { fetch(0) }, enabled = enabled && page.index > 0)
                IntelliJButton("Previous", { fetch(page.index - 1) }, enabled = enabled && page.index > 0)
                IntelliJButton("Next", { fetch(page.index + 1) }, enabled = enabled && data.truncated)
            }
        }
    }
}
