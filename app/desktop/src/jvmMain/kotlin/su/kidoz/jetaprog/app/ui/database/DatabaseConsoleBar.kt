package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.adapter.TextDocumentAdapter
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.DatabaseViewModel
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.ExtractedSqlStatement
import su.kidoz.jetaprog.database.SqlStatementExtractor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorState

private val CONSOLE_ROW_LIMIT_OPTIONS: List<Int> = listOf(100, 500, 1_000, 5_000)

private val SQL_LANGUAGE_IDS: Set<LanguageId> =
    setOf(
        LanguageId.SQL,
        LanguageId.POSTGRESQL,
        LanguageId.STARROCKS,
    )

/** Returns true when [uri] is a virtual SQL console or [languageId] is a SQL dialect. */
public fun isSqlDocument(
    uri: DocumentUri?,
    languageId: LanguageId,
): Boolean = uri?.value?.startsWith(DatabaseViewModel.SQL_CONSOLE_URI_PREFIX) == true || languageId in SQL_LANGUAGE_IDS

/** Maps a [DatabaseDialect] to the editor [LanguageId] used for syntax highlighting. */
public fun languageIdForDialect(dialect: DatabaseDialect): LanguageId =
    when (dialect) {
        DatabaseDialect.POSTGRESQL -> LanguageId.POSTGRESQL
        DatabaseDialect.STARROCKS -> LanguageId.STARROCKS
        DatabaseDialect.MONGODB -> LanguageId.JSON
        DatabaseDialect.REDIS -> LanguageId.PLAIN_TEXT
    }

/**
 * Extracts the SQL statement to execute from [editorState] using either the active selection or
 * the statement containing the caret. Offsets come from the editor's own document adapter, the
 * same mapping the completion provider sees.
 */
public fun extractEditorSqlStatement(
    editorState: EditorState,
    dialect: DatabaseDialect,
): ExtractedSqlStatement? {
    val document = TextDocumentAdapter(editorState)
    val cursor = editorState.cursor
    val caretOffset = document.offsetAt(cursor.position)
    val selectionRange =
        if (cursor.hasSelection) {
            val start = document.offsetAt(cursor.selectionStart)
            val end = document.offsetAt(cursor.selectionEnd)
            if (end > start) start until end else null
        } else {
            null
        }
    return SqlStatementExtractor.extractToExecute(
        documentText = editorState.content,
        caretOffset = caretOffset,
        selectionRange = selectionRange,
        dialect = dialect,
    )
}

/**
 * Compact per-tab SQL console toolbar rendered above [su.kidoz.jetaprog.app.ui.editor.CodeEditor]
 * for SQL consoles and `.sql` / `.pgsql` / `.starrocks.sql` files.
 */
@Composable
public fun DatabaseConsoleBar(
    databaseState: DatabaseState,
    attachedProfile: DatabaseConnectionProfile?,
    hasSelection: Boolean,
    onSelectProfile: (DatabaseConnectionProfile) -> Unit,
    onRowLimitChange: (Int) -> Unit,
    onRun: () -> Unit,
    onExplain: () -> Unit,
    onStop: () -> Unit,
    onOpenResults: () -> Unit,
    onOpenDatabasePanel: () -> Unit,
    modifier: Modifier = Modifier,
    documentUri: String? = null,
) {
    val colors = LocalIntelliJColors.current
    val profiles =
        if (documentUri?.startsWith(DatabaseViewModel.SQL_CONSOLE_URI_PREFIX) == false) {
            databaseState.profiles.filter { it.dialect.isSql }
        } else {
            databaseState.profiles
        }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // A narrow editor (the default window with a side panel open) cannot fit everything: the
        // target summary goes first and the row-limit picker next, so Run, Explain and Results
        // stay visible.
        val owner = databaseState.transaction?.uri
        val canRun = attachedProfile != null && !databaseState.isBusy && (owner == null || owner == documentUri)
        val isCompact = maxWidth < Dimensions.databaseConsoleBarCompactWidth.dp
        val isTight = maxWidth < Dimensions.databaseConsoleBarTightWidth.dp

        Column(modifier = Modifier.fillMaxWidth().background(colors.surface)) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The connection group absorbs the spare width, which keeps the actions right-aligned.
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (attachedProfile != null && profiles.isNotEmpty()) {
                        // Tight widths drop the badge: the picker label already names the dialect.
                        if (!isTight) {
                            DialectBadge(dialect = attachedProfile.dialect)
                        }
                        IntelliJDropdown(
                            selectedItem = attachedProfile,
                            items = profiles,
                            onItemSelected = onSelectProfile,
                            enabled = owner == null || owner != documentUri,
                            accessibleLabel = "Connection",
                            itemToString = { "[${it.dialect.shortBadge}] ${it.name}" },
                            modifier =
                                Modifier
                                    .weight(1f, fill = false)
                                    .widthIn(max = Dimensions.databaseProfilePickerWidth.dp),
                        )
                        if (!isCompact) {
                            Text(
                                text = attachedProfile.targetSummary(),
                                color = colors.textMuted,
                                fontSize = 11.sp,
                                fontFamily = JetaProgFonts.codeFont,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        if (attachedProfile.readOnly) {
                            CompactTag(
                                text = "RO",
                                background = colors.surfaceContainer,
                                foreground = colors.textSecondary,
                            )
                        }
                    } else if (profiles.isNotEmpty()) {
                        IntelliJDropdown<DatabaseConnectionProfile?>(
                            selectedItem = null,
                            items = profiles,
                            onItemSelected = { it?.let(onSelectProfile) },
                            itemToString = { item ->
                                item?.let { "[${it.dialect.shortBadge}] ${it.name}" } ?: "Choose connection"
                            },
                            accessibleLabel = "Choose connection",
                        )
                    } else {
                        if (!isTight) {
                            Text(
                                text = "No database connection",
                                color = colors.textMuted,
                                fontSize = 11.sp,
                            )
                        }
                        IntelliJButton(
                            text = "Connections",
                            onClick = onOpenDatabasePanel,
                            icon = Icons.Default.Storage,
                        )
                    }
                }

                if (!isTight) {
                    IntelliJDropdown(
                        selectedItem = databaseState.rowLimit,
                        items = CONSOLE_ROW_LIMIT_OPTIONS,
                        onItemSelected = onRowLimitChange,
                        itemToString = { "Limit $it" },
                        modifier = Modifier.width(Dimensions.databaseRowLimitDropdownWidth.dp),
                    )
                }

                IntelliJButton(
                    text =
                        when {
                            databaseState.operation == DatabaseOperation.EXECUTING -> "Running…"
                            hasSelection -> "Run selection"
                            else -> "Run"
                        },
                    onClick = onRun,
                    style = ButtonStyle.PRIMARY,
                    enabled = canRun,
                    icon = Icons.Default.PlayArrow,
                )

                if (attachedProfile?.dialect?.isSql != false) {
                    IntelliJButton(
                        text = "Explain",
                        onClick = onExplain,
                        enabled = canRun,
                    )
                }

                if (databaseState.isBusy && databaseState.operation != DatabaseOperation.TRANSACTION) {
                    IntelliJButton(
                        text = "Stop",
                        onClick = onStop,
                        style = ButtonStyle.DANGER,
                        icon = Icons.Default.Cancel,
                    )
                }

                IntelliJButton(
                    text = "Results",
                    onClick = onOpenResults,
                    icon = Icons.Default.Storage,
                )
            }
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(Dimensions.editorGuideWidth.dp)
                        .background(colors.divider),
            )
        }
    }
}
