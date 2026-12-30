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
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.adapter.TextDocumentAdapter
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.DatabaseViewModel
import su.kidoz.jetaprog.app.database.scopeLabel
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.CommandPopup
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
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
        DatabaseDialect.SQLSERVER, DatabaseDialect.ORACLE, DatabaseDialect.CLICKHOUSE,
        DatabaseDialect.MYSQL, DatabaseDialect.MARIADB, DatabaseDialect.SQLITE,
        -> LanguageId.SQL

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
    hasStatement: Boolean = true,
    needsReview: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    val profiles =
        if (documentUri?.startsWith(DatabaseViewModel.SQL_CONSOLE_URI_PREFIX) == false) {
            databaseState.profiles.filter { it.dialect.isSql }
        } else {
            databaseState.profiles
        }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val transaction = databaseState.transaction
        val owner = transaction?.uri
        val canRun =
            attachedProfile != null && hasStatement && !databaseState.isBusy && (owner == null || owner == documentUri)
        val running = databaseState.operation == DatabaseOperation.EXECUTING
        val label = attachedProfile?.let { "[${it.dialect.shortBadge}] ${it.workspaceName}" }.orEmpty()
        val measure = rememberTextMeasurer()
        val font = MaterialTheme.typography.bodyLarge
        val density = LocalDensity.current
        val labelWidth =
            with(density) {
                measure
                    .measure(label, font)
                    .size.width
                    .toDp() + (Spacing.md * 2 + Dimensions.iconLg + Spacing.sm).dp
            }
        val pickerWidth = labelWidth.coerceAtLeast(Dimensions.databaseProfilePickerWidth.dp)
        val available = maxWidth / density.fontScale.coerceAtLeast(1f)
        val tight = available < Dimensions.databaseConsoleBarTightWidth.dp
        val compact = available < Dimensions.databaseConsoleBarCompactWidth.dp
        // Reserve the measured profile first. A threshold must never squeeze it to make room for a new control.
        val wideName = labelWidth > Dimensions.databaseProfilePickerWidth.dp - (Spacing.lg * 2).dp
        val overflow =
            (tight && (wideName || attachedProfile?.readOnly == true)) ||
                available < (Dimensions.databaseProfilePickerWidth * 2).dp
        val hideLimit = tight || (available < Dimensions.databaseConsoleBarTightWidth.dp + pickerWidth && wideName)
        val showEndpoint = !compact && available >= Dimensions.databaseConsoleBarTightWidth.dp + pickerWidth
        var details by remember(attachedProfile) { mutableStateOf(false) }
        val explain = attachedProfile?.dialect?.supportsExplain != false
        if (details && attachedProfile != null) {
            IntelliJDialog(onDismissRequest = { details = false }) {
                Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    Text(label, color = colors.textPrimary)
                    Text(attachedProfile.scopeLabel(), color = colors.textPrimary)
                    Text(attachedProfile.accessLabel(), color = colors.textSecondary)
                    val mode =
                        when {
                            owner != null && owner == documentUri -> "Manual transaction · ${transaction.owner}"
                            owner != null -> "Transaction in ${transaction.owner}"
                            attachedProfile.dialect.isSql -> "Auto-commit · fresh connection per run"
                            else -> "Fresh client per command"
                        }
                    Text(mode, color = colors.textSecondary)
                    val session = databaseState.explorerSessions[attachedProfile.id]
                    if (session != null) {
                        Text(
                            "Explorer session · ${session.productName} ${session.productVersion}",
                            color = colors.success,
                        )
                    }
                    IntelliJButton("Close", { details = false })
                }
            }
        }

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
                        val target = attachedProfile.scopeLabel()
                        IntelliJDropdown(
                            selectedItem = attachedProfile,
                            selectionOverflow = TextOverflow.MiddleEllipsis,
                            items = profiles,
                            onItemSelected = onSelectProfile,
                            enabled = owner == null || owner != documentUri,
                            accessibleLabel = "Connection · $target · ${attachedProfile.accessLabel()}",
                            itemToString = { "[${it.dialect.shortBadge}] ${it.workspaceName}" },
                            modifier =
                                if (showEndpoint) {
                                    Modifier.width(pickerWidth)
                                } else {
                                    Modifier.weight(1f, fill = false).widthIn(max = pickerWidth)
                                },
                        )
                        if (showEndpoint) {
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
                                item?.let { "[${it.dialect.shortBadge}] ${it.workspaceName}" } ?: "Choose connection"
                            },
                            accessibleLabel = "Choose connection",
                        )
                    } else {
                        if (!tight) {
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

                if (!hideLimit) {
                    IntelliJDropdown(
                        selectedItem = databaseState.rowLimit,
                        items = CONSOLE_ROW_LIMIT_OPTIONS,
                        onItemSelected = onRowLimitChange,
                        itemToString = { "Limit $it" },
                        modifier = Modifier.width(Dimensions.databaseRowLimitDropdownWidth.dp),
                    )
                }

                val action = if (needsReview || attachedProfile?.production == true) "Review…" else "Run"
                val description =
                    when {
                        running -> "Stop · ${databaseState.run?.target.orEmpty()}"
                        owner != null && owner != documentUri -> "Transaction in ${transaction.owner}"
                        !hasStatement -> "No statement"
                        hasSelection -> "$action selection"
                        else -> action
                    }
                IntelliJButton(
                    text = if (running) "Stop" else action,
                    onClick = if (running) onStop else onRun,
                    style = if (running) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
                    enabled = running || canRun,
                    icon =
                        when {
                            running -> Icons.Default.Cancel
                            needsReview || attachedProfile?.production == true -> null
                            else -> Icons.Default.PlayArrow
                        },
                    modifier =
                        Modifier.width((Dimensions.buttonHeight * 3).dp).semantics {
                            contentDescription = description
                        },
                )
                if (!overflow) {
                    if (explain) IntelliJButton("Explain", onExplain, enabled = canRun)
                    IntelliJButton("Results", onOpenResults)
                }
                DatabaseActions("Console actions") {
                    if (attachedProfile != null) add(IdeContextMenuItem("Target details", { details = true }))
                    if (overflow && explain) add(IdeContextMenuItem("Explain", onExplain, enabled = canRun))
                    if (overflow) add(IdeContextMenuItem("Results", onOpenResults))
                    if (hideLimit) {
                        CONSOLE_ROW_LIMIT_OPTIONS.forEach { limit ->
                            add(
                                IdeContextMenuItem(
                                    "Limit $limit",
                                    { onRowLimitChange(limit) },
                                    enabled = databaseState.rowLimit != limit,
                                ),
                            )
                        }
                    }
                    add(IdeContextMenuItem("Manage connections", onOpenDatabasePanel))
                }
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

internal val DatabaseConnectionProfile.workspaceName: String
    get() =
        when {
            production -> "PROD · $name"
            environment.badge.isNotEmpty() -> "${environment.badge} · $name"
            else -> name
        }

internal fun DatabaseConnectionProfile.accessLabel(): String =
    when {
        readOnly && dialect.isSql -> "Read-only requested"
        readOnly -> "Read-only"
        dialect.isSql -> "Writes enabled"
        else -> "Writes take effect immediately"
    }

@Composable
internal fun DatabaseActions(
    label: String,
    onOpenChanged: (Boolean) -> Unit = {},
    build: MutableList<IdeContextMenuItem>.() -> Unit,
) {
    var open by remember(label) { mutableStateOf(false) }
    var height by remember { mutableStateOf(0) }
    Box(Modifier.onSizeChanged { height = it.height }) {
        ToolWindowButton(Icons.Default.MoreHoriz, {
            open = true
            onOpenChanged(true)
        }, contentDescription = label)
        if (open) {
            CommandPopup(IntOffset(0, height), buildList(build), {
                open = false
                onOpenChanged(false)
            }, initialIndex = 0)
        }
    }
}
