package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.mcp.McpDatabase
import su.kidoz.jetaprog.app.mcp.canShare
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import su.kidoz.jetaprog.database.DatabaseConnectionInfo
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseExecutionService
import su.kidoz.jetaprog.database.DatabaseExplorerSession
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseSessionService
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.DatabaseTransferService
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.database.SqlCommand
import su.kidoz.jetaprog.database.SqlStatementExtractor
import java.sql.SQLException
import java.util.UUID

/** Driver action currently being awaited for a manual session. */
public enum class TransactionAction(
    /** User-facing progress text. */
    public val label: String,
) {
    /** Acquiring a session. */
    OPEN("Opening transaction…"),

    /** Awaiting commit confirmation. */
    COMMIT("Committing…"),

    /** Awaiting rollback confirmation. */
    ROLLBACK("Rolling back…"),
}

/** Database operation currently occupying the shared execution service. */
public enum class DatabaseOperation {
    /** No operation is active. */
    IDLE,

    /** A connection test is active. */
    TESTING,

    /** Schema metadata is being imported. */
    INTROSPECTING,

    /** Object details are being fetched on request. */
    DESCRIBING,

    /** A bounded read-only sample in the visible database monitor. */
    MONITORING,

    /** An explicit transaction is opening or finishing. */
    TRANSACTION,

    /** A read-only server page is loading alongside the previous preview. */
    PAGING,

    /** A SQL statement is executing. */
    EXECUTING,

    /** Writing a new file from a result or a read-only table stream. */
    EXPORTING,

    /** Applying a reviewed batch to the manual transaction. */
    IMPORTING,
}

/** Status of an in-dialog connection test for an unsaved profile draft. */
@Immutable
public sealed interface ConnectionTestState {
    /** No test has been run for the current dialog session. */
    public data object Idle : ConnectionTestState

    /** A draft connection test is currently running. */
    public data object Testing : ConnectionTestState

    /** Draft connection test succeeded. */
    @Immutable
    public data class Success(
        /** Server and driver metadata reported by JDBC. */
        val info: DatabaseConnectionInfo,
        /** Destination of the completed test. */
        val target: String = "",
        /** Time spent testing after credential approval, including the driver handshake. */
        val elapsedMillis: Long? = null,
    ) : ConnectionTestState

    /** Draft connection test failed. */
    @Immutable
    public data class Failure(
        /** User-facing failure message. */
        val message: String,
    ) : ConnectionTestState
}

/** Operation to retry automatically after the user enters a session password. */
public enum class PendingDatabaseAction {
    /** Retry opening a dedicated metadata session. */
    CONNECT,

    /** Retry testing the connection. */
    TEST,

    /** Retry loading schema metadata. */
    REFRESH_SCHEMA,

    /** Retry executing the current SQL query. */
    EXECUTE_QUERY,
}

/** State describing an on-demand session password prompt. */
@Immutable
public data class PendingPasswordPrompt(
    /** Connection profile identifier. */
    val profileId: String,
    /** Display name of the connection profile. */
    val profileName: String,
    /** Engine dialect of the connection profile. */
    val dialect: DatabaseDialect,
    /** Action to retry once a password is supplied. */
    val action: PendingDatabaseAction,
    /** Optional diagnostic message explaining why credentials were requested. */
    val reason: String? = null,
)

/** Execution settings that stay with the result when the editor controls change. */
@Immutable
public data class QueryContext(
    /** Connection used for the statement. */
    val profileId: String,
    /** Profile name at execution time. */
    val profileName: String,
    /** Maximum returned rows at execution time. */
    val rowLimit: Int,
    /** Whether this result is a query plan. */
    val explain: Boolean,
    /** Whether the target was marked as production when the request was issued. */
    val production: Boolean = false,
    /** Environment label captured at execution, independent of subsequent profile edits. */
    val environment: su.kidoz.jetaprog.database.DatabaseEnvironment =
        su.kidoz.jetaprog.database.DatabaseEnvironment.UNSPECIFIED,
)

/** Permissions for all embedded MCP clients of this open project. */
public enum class DatabaseAccess(
    /** Whether clients can read data. */
    public val rows: Boolean,
    /** Whether clients can request individually reviewed changes. */
    public val writes: Boolean,
    /** Whether clients can request reviewed SQL beyond generated queries. */
    public val sql: Boolean = false,
) {
    /** Connection testing and metadata only. */
    METADATA(false, false),

    /** Metadata and bounded reads. */
    READ(true, false),

    /** Read access and reviewed changes. */
    REVIEW(true, true),

    /** Read data and request a reviewed SELECT. */
    SQL_READ(true, false, true),

    /** Request reviewed changes and reviewed SELECT queries. */
    SQL_REVIEW(true, true, true),
}

/** Immutable state for the Database navigator and Query Results tool window. */
@Immutable
public data class DatabaseState(
    /** Persisted password-free connection profiles. */
    val profiles: List<DatabaseConnectionProfile> = emptyList(),
    /** Selected connection profile identifier. */
    val selectedProfileId: String? = null,
    /** Cached schema metadata keyed by connection profile identifier. */
    val schemasByProfileId: Map<String, List<DatabaseSchema>> = emptyMap(),
    /** Last successful connection-test information keyed by connection profile identifier. */
    val connectionInfoByProfileId: Map<String, DatabaseConnectionInfo> = emptyMap(),
    /** Most recently selected and used saved connections in this project session. */
    val recentConnections: List<String> = emptyList(),
    /** Explicitly opened metadata clients, independent of the SQL execution and manual transaction lanes. */
    val explorerSessions: Map<String, DatabaseConnectionInfo> = emptyMap(),
    /** Connection currently opening an explorer session. */
    val connectingExplorer: String? = null,
    /** Profiles whose most recent attempt to open an explorer session failed. */
    val explorerFailures: Set<String> = emptySet(),
    /** Elapsed time of the last successful explicit test for each saved connection. */
    val testDurations: Map<String, Long> = emptyMap(),
    /** Profiles for which the last saved-connection test failed. */
    val failedTests: Set<String> = emptySet(),
    /** Profile with a running saved-connection test, independent of explorer selection. */
    val testingProfile: String? = null,
    /** Profile identifiers that currently have a password cached in memory for this session. */
    val profilesWithCredential: Set<String> = emptySet(),
    /** Whether system schemas (`pg_catalog`, `information_schema`, etc.) are included on schema load. */
    val includeSystemSchemas: Boolean = false,
    /** Client-side substring filter for the schema explorer tree. */
    val schemaFilter: String = "",
    /** In-memory searches for each connection during this project session. */
    val explorerFilters: Map<String, String> = emptyMap(),
    /** SQL text in the query editor. */
    val query: String = "SELECT 1;",
    /** Preserve a user-owned draft across previews, editor executions and retries. */
    val panelEdited: Boolean = false,
    /** Selection in the panel draft, including a collapsed caret. */
    val panelSelection: TextRange = TextRange.Zero,
    /** Bottom editor target, independent of subsequent explorer selection. */
    val panelProfileId: String? = null,
    /** Maximum number of rows materialized for query execution. */
    val rowLimit: Int = DatabaseExecutionService.DEFAULT_ROW_LIMIT,
    /** Most recent executed SQL statements (newest first). */
    val queryHistory: List<String> = emptyList(),
    /** Editor document URI to connection profile ID bindings for SQL files and console tabs. */
    val documentProfileBindings: Map<String, String> = emptyMap(),
    /** Schema overrides for consoles opened from a schema in the explorer. */
    val documentSchemas: Map<String, String> = emptyMap(),
    /** Schema inherited from the query currently in the bottom editor. */
    val panelSchema: String? = null,
    /** Bound values for revising the current generated query only. */
    val activeFilter: SourceFilter? = null,
    /** Most recent query result. */
    val result: DatabaseQueryResult? = null,
    /** Connection and row limit captured when the displayed statement started. */
    val queryContext: QueryContext? = null,
    /** Whether the last execution was stopped by the user. */
    val queryStopped: Boolean = false,
    /** Last attempted run, including its original editor location. */
    val run: SqlRun? = null,
    /** Session history, newest first. */
    val history: List<SqlRun> = emptyList(),
    /** Recent completed SQL timings, newest first. */
    val measurements: List<QueryMeasurement> = emptyList(),
    /** Local row density and explorer preferences keyed by profile. */
    val layouts: Map<String, DatabaseLayout> = emptyMap(),
    /** Transient metadata for the active database tools dialog. */
    val admin: AdminSnapshot? = null,
    /** Session activity for the open monitor. Cleared when the page closes. */
    val monitor: DatabaseMonitor? = null,
    /** Explicitly loaded project migrations and live catalog for the selected schema. */
    val migrationBoard: MigrationBoard? = null,
    /** Local project root for explicit migration exports. */
    val migrationProject: String? = null,
    /** Progress or completion of the last migration operation. */
    val migrationStatus: String? = null,
    /** A separate retained result, never serialized. */
    val pinned: PinnedResult? = null,
    /** Other retained snapshots under the same project memory budget. */
    val otherPins: List<PinnedResult> = emptyList(),
    /** Last requested explorer folder. */
    val listing: ObjectListing? = null,
    /** Duration of the last successful explorer connection, excluding the credential prompt. */
    val connectMillis: Map<String, Long> = emptyMap(),
    /** Loaded candidates for definition navigation or the selected object. */
    val browser: List<TableStructure> = emptyList(),
    /** Whether the retained result is selected. */
    val showPinned: Boolean = false,
    /** Pending statement choice or parameter review. */
    val review: SqlReview? = null,
    /** Explicit manual PostgreSQL session. */
    val transaction: SqlTransaction? = null,
    /** Latest failed submission for manual reconciliation. Never automatically replayed. */
    val failedBatch: FailedGridBatch? = null,
    /** Last metadata refresh per profile. */
    val loads: Map<String, SchemaLoad> = emptyMap(),
    /** Execution awaiting the user's decision to abandon the entire manual session. */
    val stopRequestedFor: Long? = null,
    /** Current transaction lifecycle action. */
    val transactionStatus: TransactionAction? = null,
    /** Current shared database operation. */
    val operation: DatabaseOperation = DatabaseOperation.IDLE,
    /** Recent file operations in this project, newest first. */
    val transfers: List<TransferRecord> = emptyList(),
    /** User-facing failure message. */
    val error: String? = null,
    /** Whether the last error appears to be an authentication failure. */
    val isAuthError: Boolean = false,
    /** Operation to retry for a password error on the selected profile. */
    val authRetryAction: PendingDatabaseAction? = null,
    /** Whether profiles are being loaded from disk. */
    val isLoadingProfiles: Boolean = false,
    /** True after a successful read, including a file with no saved connections. */
    val profilesLoaded: Boolean = false,
    /** Status of the in-dialog draft connection test. */
    val dialogTestState: ConnectionTestState = ConnectionTestState.Idle,
    /** Active on-demand password prompt, or null when closed. */
    val pendingPasswordPrompt: PendingPasswordPrompt? = null,
    /** Temporary grants by saved profile ID. */
    val mcpAccess: Map<String, DatabaseAccess> = emptyMap(),
    /** Project-specific object restrictions. */
    val mcpScopes: Map<String, DatabaseScope> = emptyMap(),
    /** Project-local sharing preferences, including connections waiting for a session password. */
    val mcpStartup: Map<String, DatabaseStartup> = emptyMap(),
    /** Latest redacted activity snapshot for the inspected profile. */
    val mcpActivity: Pair<DatabaseConnectionProfile, List<String>>? = null,
) : State {
    /** Connection for SQL in the results pane. An unresolved binding must stay unresolved. */
    public val panelProfile: DatabaseConnectionProfile?
        get() = if (panelProfileId == null) selectedProfile else profiles.firstOrNull { it.id == panelProfileId }

    /** Preserve any edited or executed query when the explorer selection changes. */
    internal fun withStarter(): DatabaseState {
        val filter = explorerFilters[selectedProfileId] ?: layouts[selectedProfileId]?.startFilter.orEmpty()
        val starter = if (panelProfileId == null && !panelEdited) selectedProfile?.dialect.starter() else query
        return copy(schemaFilter = filter, query = starter)
    }

    /** Generated commands may fill an unused panel, never replace typed text or a deliberate binding. */
    internal fun withSuggestion(
        text: String,
        id: String,
        schema: String? = null,
    ): DatabaseState =
        if (panelEdited) {
            this
        } else {
            copy(
                query = text,
                panelProfileId = id,
                panelSchema = schema,
                panelSelection = TextRange.Zero,
            )
        }

    /** Currently selected connection profile. */
    public val selectedProfile: DatabaseConnectionProfile?
        get() = profiles.firstOrNull { it.id == selectedProfileId }

    /** Cached schemas for the currently selected connection profile. */
    public val schemas: List<DatabaseSchema>
        get() = selectedProfileId?.let(schemasByProfileId::get).orEmpty()

    /** Last successful connection metadata for the currently selected connection profile. */
    public val connectionInfo: DatabaseConnectionInfo?
        get() = selectedProfileId?.let(connectionInfoByProfileId::get)

    /** Whether the shared service currently accepts cancellation. */
    public val isBusy: Boolean
        get() = operation != DatabaseOperation.IDLE

    /** Returns true when [profileId] has a session password cached in memory. */
    public fun hasSessionCredential(profileId: String): Boolean = profileId in profilesWithCredential

    /** Resolves the connection profile attached to [documentUri], returning null for missing or unbound targets. */
    public fun profileForDocument(documentUri: String): DatabaseConnectionProfile? {
        val boundId = documentProfileBindings[documentUri]
        return boundId?.let { id -> profiles.firstOrNull { it.id == id }?.inSchema(documentSchemas[documentUri]) }
    }
}

/** User and lifecycle actions handled by [DatabaseViewModel]. */
public sealed interface DatabaseIntent : Intent {
    /** Refresh local activity without opening a connection or changing its grant. */
    public data class InspectMcpActivity(
        /** Saved target shown in the sharing dialog. */
        val profile: DatabaseConnectionProfile,
    ) : DatabaseIntent

    /** Change access to the exact profile reviewed by the user. */
    public data class ShareWithMcp(
        /** Saved target shown in the sharing dialog. */
        val profile: DatabaseConnectionProfile,
        /** Null revokes access. */
        val access: DatabaseAccess?,
        /** Object restrictions and migration policy. */
        val scope: DatabaseScope = DatabaseScope(),
        /** Restore a scoped grant on subsequent opens of this project. */
        val onOpen: Boolean = false,
        /** Password when resuming a paused preference. */
        val password: DatabaseCredential? = null,
        /** Opt in to storing this grant's password in the local macOS Keychain. */
        val rememberPassword: Boolean = false,
    ) : DatabaseIntent

    /** Loads saved connection profiles. */
    public data object LoadProfiles : DatabaseIntent

    /** Selects a profile without wiping cached schemas or starting network activity. */
    public data class SelectProfile(
        /** Profile identifier. */
        val profileId: String,
    ) : DatabaseIntent

    /** Saves a connection profile and optionally updates or clears its session password. */
    public data class SaveProfile(
        /** Password-free profile settings. */
        val profile: DatabaseConnectionProfile,
        /** Transient password, or null to preserve the existing session password unless [clearCredential] is true. */
        val credential: DatabaseCredential?,
        /** When true and [credential] is null, removes any cached session password for this profile. */
        val clearCredential: Boolean = false,
    ) : DatabaseIntent

    /** Deletes a connection profile. */
    public data class DeleteProfile(
        /** Profile identifier. */
        val profileId: String,
    ) : DatabaseIntent

    /** Open or replace a metadata session for the exact saved profile. */
    public data class ConnectExplorer(
        /** Saved target at the time of the action. */
        val profile: DatabaseConnectionProfile,
    ) : DatabaseIntent

    /** Release a metadata session without closing an editor or transaction. */
    public data class DisconnectExplorer(
        /** Saved target at the time of the action. */
        val profile: DatabaseConnectionProfile,
    ) : DatabaseIntent

    /** Tests the selected connection. */
    public data object TestConnection : DatabaseIntent

    /** Tests an unsaved connection profile draft inside the connection dialog. */
    public data class TestProfileDraft(
        /** Draft connection settings to test. */
        val profile: DatabaseConnectionProfile,
        /** Draft password, or null to reuse the stored session password for [profile]. */
        val credential: DatabaseCredential?,
        /** When true and [credential] is null, test with an empty password instead of the stored credential. */
        val useEmptyCredential: Boolean = false,
    ) : DatabaseIntent

    /** Resets the in-dialog connection test indicator. */
    public data object ClearDialogTestState : DatabaseIntent

    /** Reloads schema metadata for the selected connection. */
    public data object RefreshSchema : DatabaseIntent

    /** Updates whether built-in system schemas are included when introspecting. */
    public data class ToggleSystemSchemas(
        /** Whether to include system schemas. */
        val include: Boolean,
    ) : DatabaseIntent

    /** Updates the client-side filter applied to the schema tree. */
    public data class UpdateSchemaFilter(
        /** Substring filter text. */
        val filter: String,
    ) : DatabaseIntent

    /** Replaces the SQL editor text. */
    public data class UpdateQuery(
        /** New SQL text. */
        val query: String,
        /** Selection after this edit. */
        val selection: TextRange = TextRange(query.length),
    ) : DatabaseIntent

    /** Updates the row limit used for subsequent SQL executions. */
    public data class UpdateRowLimit(
        /** Positive maximum row count. */
        val limit: Int,
    ) : DatabaseIntent

    /** Executes the current SQL text. */
    public data object ExecuteQuery : DatabaseIntent

    /** Executes explicit SQL (for example from a main-editor SQL console or `.sql` file). */
    public data class ExecuteSql(
        /** Executable SQL text. */
        val sql: String,
        /** Target connection profile identifier, or null to use the currently selected profile. */
        val profileId: String? = null,
    ) : DatabaseIntent

    /** Runs a dialect-appropriate EXPLAIN on the current SQL statement. */
    public data object ExplainQuery : DatabaseIntent

    /** Runs a dialect-appropriate EXPLAIN on explicit SQL from a main-editor tab. */
    public data class ExplainSql(
        /** SQL statement to explain. */
        val sql: String,
        /** Target connection profile identifier, or null to use the currently selected profile. */
        val profileId: String? = null,
    ) : DatabaseIntent

    /** Attaches an editor document URI (SQL console or `.sql` file) to [profileId]. */
    public data class BindDocumentProfile(
        /** Document URI string. */
        val documentUri: String,
        /** Connection profile identifier. */
        val profileId: String,
    ) : DatabaseIntent

    /** Opens a new dialect-highlighted SQL console tab in the main editor. */
    public data class OpenSqlConsole(
        /** Target connection profile identifier, or null to use the currently selected profile. */
        val profileId: String? = null,
        /** Optional starter SQL text for the new console tab. */
        val initialSql: String? = null,
        /** Optional schema or database attached to just this console. */
        val schema: String? = null,
    ) : DatabaseIntent

    /** Generates and executes a bounded preview query for [table] in [schema]. */
    public data class PreviewTable(
        /** Containing schema or StarRocks database. */
        val schema: DatabaseSchema,
        /** Target table or view. */
        val table: DatabaseTable,
        /** Retain the completed preview as its own result tab. */
        val keep: Boolean = false,
    ) : DatabaseIntent

    /** Generates and executes a dialect-appropriate DDL/column inspection query for [table]. */
    public data class InspectTableDdl(
        /** Containing schema or StarRocks database. */
        val schema: DatabaseSchema,
        /** Target table or view. */
        val table: DatabaseTable,
    ) : DatabaseIntent

    /** Opens the Query Results bottom tool window. */
    public data object OpenConsole : DatabaseIntent

    /** Opens the on-demand password prompt for the selected connection. */
    public data class RequestPasswordPrompt(
        /** Action to run after the password is provided. */
        val action: PendingDatabaseAction = PendingDatabaseAction.TEST,
    ) : DatabaseIntent

    /** Stores a session password from the prompt and retries its pending action. */
    public data class SubmitSessionPassword(
        /** Target profile identifier. */
        val profileId: String,
        /** Newly supplied session credential. */
        val credential: DatabaseCredential,
    ) : DatabaseIntent

    /** Dismisses the on-demand password prompt without retrying. */
    public data object DismissPasswordPrompt : DatabaseIntent

    /** Cancels the current database operation. */
    public data object CancelOperation : DatabaseIntent

    /** Clears the latest result and error. */
    public data object ClearResult : DatabaseIntent
}

/** One-time events emitted by [DatabaseViewModel]. */
public sealed interface DatabaseEffect : Effect {
    /** Requests that the Query Results bottom tool window be shown. */
    public data object OpenQueryResults : DatabaseEffect

    /** Requests that a dialect-aware SQL console tab be opened in the main editor. */
    public data class OpenSqlConsole(
        /** Stable virtual URI for the console tab (`sql-console://...`). */
        val uri: String,
        /** Display title shown on the editor tab. */
        val title: String,
        /** Initial SQL buffer content. */
        val content: String,
        /** Database dialect controlling syntax highlighting and completion. */
        val dialect: DatabaseDialect,
        /** Bound connection profile identifier. */
        val profileId: String,
    ) : DatabaseEffect

    /** Displays an informational notification. */
    public data class ShowMessage(
        /** Notification message. */
        val message: String,
    ) : DatabaseEffect
}

/** Coordinates profile persistence and all cancellable database operations. */
public class DatabaseViewModel(
    private val profileStore: DatabaseProfileStore,
    private val credentialStore: SessionDatabaseCredentialStore,
    private val executionService: DatabaseExecutionService,
    private val auditDirectory: java.io.File? = null,
    sharingDirectory: java.io.File? = null,
    private val migrationRoot: java.io.File? = null,
    private val migrationTrusted: () -> Boolean = { false },
    private val confirmUnverified: suspend (DatabaseConnectionProfile) -> Boolean = { false },
) : MviViewModel<DatabaseIntent, DatabaseState, DatabaseEffect>(
        DatabaseState(migrationProject = migrationRoot?.absolutePath),
    ) {
    internal val mcpDatabase = McpDatabase(profileStore, credentialStore, auditDirectory)

    private fun revoke(profileId: String) {
        mcpDatabase.revoke(profileId)
        updateState { copy(mcpAccess = mcpAccess - profileId, mcpScopes = mcpScopes - profileId) }
    }

    private val explorers = java.util.concurrent.ConcurrentHashMap<String, DatabaseExplorerSession>()
    private var operationJob: Job? = null
    private var operationGeneration: Long = 0L
    private var consoleSequence: Int = 0
    private var lastRetrySql: String? = null
    private var runSequence = 0L
    private val sessions: DatabaseSessionService? get() = executionService as? DatabaseSessionService

    /** Shares the first profile read between visible database tools, SQL completion and user actions. */
    internal suspend fun ensureProfiles(): DatabaseState =
        withIntentLock {
            if (!currentState.profilesLoaded) loadProfiles()
            currentState
        }

    private val sharing = sharingDirectory?.let(::DatabaseSharingStore)

    /** Run before publishing the project. No database or driver is opened during restoration. */
    internal suspend fun restoreSharing() {
        if (sharing?.hasSettings() != true) return
        withIntentLock {
            if (!currentState.profilesLoaded) loadProfiles()
            for (profile in currentState.profiles) {
                val startup = currentState.mcpStartup[profile.id] ?: continue
                val key = startup.keychainId
                if (key != null) {
                    val restored = sharing.password(profile, key) ?: continue
                    activate(profile, startup.access, startup.scope, restored)
                } else if (startup.needsPassword == (credentialStore.get(profile.id)?.hasPassword == true)) {
                    activate(profile, startup.access, startup.scope)
                }
            }
        }
    }

    private fun activate(
        profile: DatabaseConnectionProfile,
        access: DatabaseAccess,
        scope: DatabaseScope,
        restored: DatabaseCredential? = null,
    ) {
        mcpDatabase.share(profile, access, scope, restored)
        updateState {
            copy(
                mcpAccess = mcpAccess + (profile.id to access),
                mcpScopes = mcpScopes + (profile.id to scope),
            )
        }
    }

    private suspend fun removePassword(id: String) {
        val key = currentState.mcpStartup[id]?.keychainId ?: return
        val profile = currentState.profiles.singleOrNull { it.id == id } ?: return
        if (sharing?.removePassword(profile, key) == false) {
            emitEffect(DatabaseEffect.ShowMessage("Could not remove the old password. Check Keychain Access."))
        }
    }

    private suspend fun forgetSharing(id: String): Boolean {
        revoke(id)
        if (sharing?.forget(id) == false) {
            emitEffect(DatabaseEffect.ShowMessage("Access stopped for this session. Could not clear sharing on open."))
            return false
        }
        removePassword(id)
        updateState { copy(mcpStartup = mcpStartup - id) }
        return true
    }

    private suspend fun share(intent: DatabaseIntent.ShareWithMcp) {
        val profile = intent.profile
        val access = intent.access
        if (access == null) {
            forgetSharing(profile.id)
            return
        }
        if (currentState.profiles.singleOrNull { it.id == profile.id } != profile ||
            !profile.canShare() || !intent.scope.valid(profile, access)
        ) {
            return
        }
        val restored = mcpDatabase.restoredPassword(profile)
        val enrolled = currentState.mcpStartup[profile.id]?.keychainId != null
        val password = intent.password ?: restored ?: credentialStore.get(profile.id)?.takeUnless { enrolled }
        if (currentState.mcpStartup[profile.id]?.needsPassword == true && password?.hasPassword != true) return
        if (intent.onOpen) {
            val startup = DatabaseStartup(access, intent.scope, password?.hasPassword == true)
            if (!startup.allowed(profile)) return
            val saved =
                if (intent.rememberPassword) {
                    sharing?.remember(profile, startup, password ?: return)
                } else {
                    startup.takeIf { sharing?.save(profile, startup) == true }
                }
            if (saved == null) {
                val reason = if (intent.rememberPassword) "Check macOS Keychain." else "Permissions unchanged."
                emitEffect(DatabaseEffect.ShowMessage("Could not save project sharing. $reason"))
                return
            }
            removePassword(profile.id)
            updateState { copy(mcpStartup = mcpStartup + (profile.id to saved)) }
        } else if (!forgetSharing(profile.id)) {
            return
        }
        val projectPassword =
            if (intent.onOpen &&
                intent.rememberPassword
            ) {
                password
            } else {
                restored?.takeIf { intent.password == null }
            }
        intent.password?.takeIf { projectPassword == null }?.let {
            closeExplorer(profile.id)
            revoke(profile.id)
            credentialStore.put(profile.id, it)
            updateState {
                copy(
                    profilesWithCredential = profilesWithCredential + profile.id,
                    connectionInfoByProfileId = connectionInfoByProfileId - profile.id,
                )
            }
        }
        activate(profile, access, intent.scope, projectPassword)
    }

    override suspend fun handleIntent(intent: DatabaseIntent) {
        // A direct command may arrive before the first panel opens. Never save over an unread store.
        if (intent != DatabaseIntent.LoadProfiles && !currentState.profilesLoaded) {
            loadProfiles()
            if (!currentState.profilesLoaded) return
        }
        val transaction = currentState.transaction
        // Never interrupt a commit or change the profile while acquiring its connection.
        if (currentState.operation == DatabaseOperation.TRANSACTION && intent !is DatabaseIntent.ShareWithMcp) return
        if (transaction != null && (
                intent is DatabaseIntent.DeleteProfile || intent is DatabaseIntent.SaveProfile ||
                    (intent is DatabaseIntent.BindDocumentProfile && intent.documentUri == transaction.uri) ||
                    intent == DatabaseIntent.LoadProfiles
            )
        ) {
            emitEffect(DatabaseEffect.ShowMessage("Finish the transaction before changing its connection."))
            return
        }
        if (transaction?.changes != null && (
                intent is DatabaseIntent.PreviewTable || intent is DatabaseIntent.InspectTableDdl ||
                    intent is SqlIntent.LoadObject ||
                    intent == DatabaseIntent.ClearResult || intent is SqlIntent.Request ||
                    intent == SqlIntent.ReopenPreview ||
                    (intent is SqlIntent.Finish && intent.commit)
            )
        ) {
            emitEffect(DatabaseEffect.ShowMessage("Review and apply or discard local edits in Results first."))
            emitEffect(DatabaseEffect.OpenQueryResults)
            updateState { copy(showPinned = false) }
            return
        }
        when (intent) {
            is DatabaseIntent.InspectMcpActivity -> {
                if (intent.profile in currentState.profiles) {
                    val entries =
                        try {
                            mcpDatabase.activity(intent.profile)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            listOf("Activity log unavailable.")
                        }
                    updateState { copy(mcpActivity = intent.profile to entries) }
                }
            }

            is DatabaseIntent.ShareWithMcp -> {
                share(intent)
            }

            is MonitorIntent -> {
                handleMonitor(intent)
            }

            is MigrationIntent -> {
                handleMigration(intent)
            }

            is SqlIntent -> {
                handleSql(intent)
            }

            DatabaseIntent.LoadProfiles -> {
                loadProfiles()
            }

            is BrowseConnection -> {
                if (intent.profile !in currentState.profiles || (intent.load && currentState.isBusy)) return
                selectProfile(intent.profile.id)
                intent.filter?.let { text ->
                    updateState {
                        copy(schemaFilter = text, explorerFilters = explorerFilters + (intent.profile.id to text))
                    }
                }
                if (intent.load) refreshSchema()
            }

            is DatabaseIntent.SelectProfile -> {
                selectProfile(intent.profileId)
            }

            is DatabaseIntent.SaveProfile -> {
                saveProfile(intent.profile, intent.credential, intent.clearCredential)
            }

            is DatabaseIntent.DeleteProfile -> {
                deleteProfile(intent.profileId)
            }

            is DatabaseIntent.ConnectExplorer -> {
                connectExplorer(intent.profile)
            }

            is DatabaseIntent.DisconnectExplorer -> {
                if (!currentState.isBusy && intent.profile in currentState.profiles) {
                    closeExplorer(intent.profile.id)
                }
            }

            DatabaseIntent.TestConnection -> {
                testConnection()
            }

            is DatabaseIntent.TestProfileDraft -> {
                testProfileDraft(intent.profile, intent.credential, intent.useEmptyCredential)
            }

            DatabaseIntent.ClearDialogTestState -> {
                updateState { copy(dialogTestState = ConnectionTestState.Idle) }
            }

            DatabaseIntent.RefreshSchema -> {
                refreshSchema()
            }

            is DatabaseIntent.ToggleSystemSchemas -> {
                toggleSystemSchemas(intent.include)
            }

            is DatabaseIntent.UpdateSchemaFilter -> {
                updateState {
                    val id = selectedProfileId
                    copy(
                        schemaFilter = intent.filter,
                        explorerFilters = if (id == null) explorerFilters else explorerFilters + (id to intent.filter),
                    )
                }
            }

            is DatabaseIntent.UpdateQuery -> {
                updateState {
                    copy(
                        query = intent.query,
                        panelSelection = intent.selection,
                        panelEdited = true,
                        panelProfileId = panelProfileId ?: selectedProfileId,
                    )
                }
            }

            is DatabaseIntent.UpdateRowLimit -> {
                updateRowLimit(intent.limit)
            }

            DatabaseIntent.ExecuteQuery -> {
                executeQuery()
            }

            is DatabaseIntent.ExecuteSql -> {
                executeSql(intent.sql, intent.profileId)
            }

            DatabaseIntent.ExplainQuery -> {
                explainQuery()
            }

            is DatabaseIntent.ExplainSql -> {
                explainSql(intent.sql, intent.profileId)
            }

            is DatabaseIntent.BindDocumentProfile -> {
                bindDocumentProfile(intent.documentUri, intent.profileId)
            }

            is DatabaseIntent.OpenSqlConsole -> {
                openSqlConsole(intent.profileId, intent.initialSql, intent.schema)
            }

            is DatabaseIntent.PreviewTable -> {
                previewTable(intent.schema, intent.table, intent.keep)
            }

            is DatabaseIntent.InspectTableDdl -> {
                inspectTableDdl(intent.schema, intent.table)
            }

            DatabaseIntent.OpenConsole -> {
                emitEffect(DatabaseEffect.OpenQueryResults)
            }

            is DatabaseIntent.RequestPasswordPrompt -> {
                openPasswordPrompt(intent.action)
            }

            is DatabaseIntent.SubmitSessionPassword -> {
                submitSessionPassword(intent.profileId, intent.credential)
            }

            DatabaseIntent.DismissPasswordPrompt -> {
                updateState { copy(pendingPasswordPrompt = null) }
            }

            DatabaseIntent.CancelOperation -> {
                if (transaction != null && (
                        currentState.operation == DatabaseOperation.EXECUTING ||
                            currentState.operation == DatabaseOperation.IMPORTING
                    )
                ) {
                    updateState { copy(stopRequestedFor = run?.id) }
                } else {
                    cancelOperation()
                }
            }

            DatabaseIntent.ClearResult -> {
                if (!currentState.isBusy) {
                    updateState {
                        copy(
                            result = null,
                            run = null,
                            activeFilter = null,
                            showPinned = false,
                            error = null,
                            isAuthError = false,
                            queryContext = null,
                            queryStopped = false,
                        )
                    }
                }
            }
        }
    }

    override fun dispose() {
        mcpDatabase.close()
        operationJob?.cancel()
        executionService.dispose()
        explorers.values.forEach { runCatching { it.close() }.onFailure { /* Best effort during disposal. */ } }
        explorers.clear()
        super.dispose()
    }

    private suspend fun loadProfiles() {
        updateState { copy(isLoadingProfiles = true) }
        val result =
            try {
                profileStore.load()
            } catch (cancelled: CancellationException) {
                updateState { copy(isLoadingProfiles = false) }
                throw cancelled
            }
        result
            .onSuccess { loaded ->
                explorers.keys.toList().forEach { closeExplorer(it) }
                currentState.mcpAccess.keys.forEach(::revoke)
                val profiles = loaded.sortedBy { it.name.lowercase() }
                val startup = sharing?.load(profiles).orEmpty()
                val preferences =
                    withContext(Dispatchers.IO) {
                        profiles.associate { profile ->
                            profile.id to
                                runCatching { DatabaseLayouts.read(profile.id) }.getOrDefault(DatabaseLayout())
                        }
                    }
                val cachedCredentials =
                    profiles
                        .mapNotNull { profile ->
                            profile.id.takeIf { credentialStore.get(it) != null }
                        }.toSet()
                updateState {
                    copy(
                        profiles = profiles,
                        selectedProfileId =
                            selectedProfileId?.takeIf { id -> profiles.any { it.id == id } }
                                ?: profiles.firstOrNull()?.id,
                        layouts = preferences,
                        mcpStartup = startup,
                        profilesWithCredential = cachedCredentials,
                        profilesLoaded = true,
                        isLoadingProfiles = false,
                        error = null,
                        isAuthError = false,
                    ).withStarter()
                }
            }.onFailure(::fail)
    }

    private fun DatabaseState.recent(id: String): List<String> = (listOf(id) + (recentConnections - id)).take(12)

    private fun selectProfile(profileId: String) {
        if (currentState.profiles.none { it.id == profileId }) return
        updateState {
            copy(
                selectedProfileId = profileId,
                listing = null,
                recentConnections = recent(profileId),
                migrationBoard = null,
                migrationStatus = null,
                admin = null,
                monitor = null,
                error = null,
                isAuthError = false,
                pendingPasswordPrompt = null,
            ).withStarter()
        }
    }

    private suspend fun saveProfile(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential?,
        clearCredential: Boolean,
    ) {
        if (currentState.isBusy) return
        val previous = currentState.profiles.singleOrNull { it.id == profile.id }
        val organize = previous?.grantTarget() == profile.grantTarget() && credential == null && !clearCredential
        val changedLogin = previous != null && !previous.sameLogin(profile)
        val validationErrors = profile.validationErrors()
        if (validationErrors.isNotEmpty()) {
            updateState { copy(error = validationErrors.joinToString(". "), isAuthError = false) }
            return
        }
        val profiles =
            (currentState.profiles.filterNot { it.id == profile.id } + profile).sortedBy {
                it.name
                    .lowercase()
            }
        profileStore
            .save(profiles)
            .onSuccess {
                if (organize) {
                    updateState {
                        copy(
                            profiles = profiles,
                            selectedProfileId = profile.id,
                            recentConnections = recent(profile.id),
                            dialogTestState = ConnectionTestState.Idle,
                        ).withStarter()
                    }
                    return@onSuccess
                }
                closeExplorer(profile.id)
                forgetSharing(profile.id)
                when {
                    credential != null -> credentialStore.put(profile.id, credential)
                    clearCredential || changedLogin -> credentialStore.remove(profile.id)
                }
                val updatedCredentials =
                    when {
                        credential != null -> currentState.profilesWithCredential + profile.id
                        clearCredential || changedLogin -> currentState.profilesWithCredential - profile.id
                        else -> currentState.profilesWithCredential
                    }
                updateState {
                    copy(
                        profiles = profiles,
                        selectedProfileId = profile.id,
                        recentConnections = recent(profile.id),
                        failedTests = failedTests - profile.id,
                        explorerFailures = explorerFailures - profile.id,
                        testDurations = testDurations - profile.id,
                        profilesWithCredential = updatedCredentials,
                        schemasByProfileId = schemasByProfileId - profile.id,
                        listing = null,
                        loads = loads - profile.id,
                        admin = null,
                        monitor = null,
                        measurements = measurements.filterNot { it.profileId == profile.id },
                        connectionInfoByProfileId = connectionInfoByProfileId - profile.id,
                        dialogTestState = ConnectionTestState.Idle,
                        error = null,
                        isAuthError = false,
                    ).withStarter()
                }
            }.onFailure(::fail)
    }

    private suspend fun deleteProfile(profileId: String) {
        if (currentState.selectedProfileId == profileId && currentState.isBusy) {
            cancelOperation()
        }
        val profiles = currentState.profiles.filterNot { it.id == profileId }
        profileStore
            .save(profiles)
            .onSuccess {
                closeExplorer(profileId)
                forgetSharing(profileId)
                credentialStore.remove(profileId)
                withContext(Dispatchers.IO) { runCatching { DatabaseLayouts.write(profileId, DatabaseLayout()) } }
                updateState {
                    val nextSelected =
                        if (selectedProfileId == profileId) profiles.firstOrNull()?.id else selectedProfileId
                    copy(
                        profiles = profiles,
                        layouts = layouts - profileId,
                        explorerFilters = explorerFilters - profileId,
                        selectedProfileId = nextSelected,
                        recentConnections = recentConnections - profileId,
                        failedTests = failedTests - profileId,
                        explorerFailures = explorerFailures - profileId,
                        testDurations = testDurations - profileId,
                        profilesWithCredential = profilesWithCredential - profileId,
                        schemasByProfileId = schemasByProfileId - profileId,
                        listing = null,
                        loads = loads - profileId,
                        admin = null,
                        monitor = null,
                        measurements = measurements.filterNot { it.profileId == profileId },
                        connectionInfoByProfileId = connectionInfoByProfileId - profileId,
                        pendingPasswordPrompt = pendingPasswordPrompt?.takeUnless { it.profileId == profileId },
                        error = null,
                        isAuthError = false,
                    ).withStarter()
                }
            }.onFailure(::fail)
    }

    private fun testConnection() {
        val profile = selectedProfileOrFail() ?: return
        if (currentState.isBusy) return
        updateState {
            copy(
                connectionInfoByProfileId = connectionInfoByProfileId - profile.id,
                testDurations = testDurations - profile.id,
                failedTests = failedTests - profile.id,
                testingProfile = profile.id,
            )
        }
        startOperation(
            operation = DatabaseOperation.TESTING,
            profile = profile,
            retryAction = PendingDatabaseAction.TEST,
        ) {
            val credential = approvedCredential(profile)
            val started = System.nanoTime()
            val info = executionService.testConnection(profile, credential)
            val elapsed = (System.nanoTime() - started) / 1_000_000
            currentCoroutineContext().ensureActive()
            updateState {
                copy(
                    connectionInfoByProfileId = connectionInfoByProfileId + (profile.id to info),
                    testDurations = testDurations + (profile.id to elapsed),
                )
            }
            emitEffect(
                DatabaseEffect
                    .ShowMessage(
                        "Test passed · ${profile.targetSummary()} · ${info.productName} ${info.productVersion}",
                    ),
            )
        }
    }

    private fun testProfileDraft(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential?,
        useEmptyCredential: Boolean,
    ) {
        val errors = profile.validationErrors()
        if (errors.isNotEmpty()) {
            updateState { copy(dialogTestState = ConnectionTestState.Failure(errors.first())) }
            return
        }
        val effectiveCredential =
            when {
                credential != null -> {
                    credential
                }

                useEmptyCredential || currentState.profiles.any { it.id == profile.id && !it.sameLogin(profile) } -> {
                    DatabaseCredential.Empty
                }

                else -> {
                    credentialFor(profile.id)
                }
            }
        if (currentState.isBusy) return
        val generation = operationGeneration
        updateState {
            copy(
                operation = DatabaseOperation.TESTING,
                dialogTestState = ConnectionTestState.Testing,
            )
        }
        operationJob =
            viewModelScope.launch {
                try {
                    val approved = approvedCredential(profile, effectiveCredential)
                    val started = System.nanoTime()
                    val info = executionService.testConnection(profile, approved)
                    val elapsed = (System.nanoTime() - started) / 1_000_000
                    currentCoroutineContext().ensureActive()
                    if (generation == operationGeneration) {
                        updateState {
                            if (dialogTestState == ConnectionTestState.Testing) {
                                copy(
                                    dialogTestState =
                                        ConnectionTestState.Success(
                                            info,
                                            profile.targetSummary(),
                                            elapsed,
                                        ),
                                )
                            } else {
                                this
                            }
                        }
                    }
                } catch (_: CancellationException) {
                    if (generation == operationGeneration) {
                        updateState { copy(dialogTestState = ConnectionTestState.Idle) }
                    }
                } catch (error: Exception) {
                    if (generation != operationGeneration) return@launch
                    val message = error.message?.takeIf { it.isNotBlank() } ?: "Connection test failed"
                    updateState {
                        if (dialogTestState == ConnectionTestState.Testing) {
                            copy(dialogTestState = ConnectionTestState.Failure(message))
                        } else {
                            this
                        }
                    }
                } finally {
                    if (operationGeneration == generation) {
                        updateState { copy(operation = DatabaseOperation.IDLE) }
                    }
                }
            }
    }

    private suspend fun closeExplorer(id: String) {
        val session = explorers.remove(id) ?: return
        updateState { copy(explorerSessions = explorerSessions - id, connectMillis = connectMillis - id) }
        withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
            runCatching {
                session.close()
            }.onFailure { emitEffect(DatabaseEffect.ShowMessage("Could not close the explorer session.")) }
        }
    }

    private fun connectExplorer(profile: DatabaseConnectionProfile) {
        val service = executionService as? JvmDatabaseExecutionService ?: return
        if (currentState.isBusy || profile !in currentState.profiles) return
        if (profile != currentState.selectedProfile) selectProfile(profile.id)
        updateState { copy(connectingExplorer = profile.id) }
        startOperation(DatabaseOperation.TESTING, profile, PendingDatabaseAction.CONNECT) {
            val credential = approvedCredential(profile)
            closeExplorer(profile.id)
            currentCoroutineContext().ensureActive()
            val started = System.nanoTime()
            val opened = service.openExplorer(profile, credential)
            val elapsed = (System.nanoTime() - started) / 1_000_000L
            explorers[profile.id] = opened
            try {
                currentCoroutineContext().ensureActive()
                updateState {
                    copy(
                        explorerSessions = explorerSessions + (profile.id to opened.info),
                        connectMillis = connectMillis + (profile.id to elapsed),
                        explorerFailures = explorerFailures - profile.id,
                    )
                }
            } catch (failure: Throwable) {
                if (explorers.remove(profile.id, opened)) opened.close()
                throw failure
            }
        }
    }

    private fun refreshSchema() {
        val profile = selectedProfileOrFail() ?: return
        val includeSystem = currentState.includeSystemSchemas
        startOperation(
            operation = DatabaseOperation.INTROSPECTING,
            profile = profile,
            retryAction = PendingDatabaseAction.REFRESH_SCHEMA,
        ) {
            val session = explorers[profile.id]
            val schemas =
                if (session == null) {
                    executionService.introspect(profile, approvedCredential(profile), includeSystem)
                } else {
                    try {
                        session.introspect(includeSystem)
                    } catch (failure: Throwable) {
                        if (explorers[profile.id] === session) closeExplorer(profile.id)
                        throw failure
                    }
                }
            currentCoroutineContext().ensureActive()
            updateState {
                copy(
                    schemasByProfileId = schemasByProfileId + (profile.id to schemas),
                    listing = null,
                    loads =
                        loads + (profile.id to schemas.loadStatus()),
                )
            }
            emitEffect(DatabaseEffect.ShowMessage("Loaded ${schemas.sumOf { it.tables.size }} database objects"))
        }
    }

    private fun toggleSystemSchemas(include: Boolean) {
        if (currentState.includeSystemSchemas == include) return
        updateState { copy(includeSystemSchemas = include) }
        if (currentState.selectedProfile != null && currentState.schemas.isNotEmpty() && !currentState.isBusy) {
            refreshSchema()
        }
    }

    private fun updateRowLimit(limit: Int) {
        if (limit <= 0) return
        updateState { copy(rowLimit = limit) }
    }

    private suspend fun executeQuery() {
        requestPanel(explain = false)
    }

    private suspend fun executeSql(
        sql: String,
        profileId: String?,
    ) {
        if (currentState.isBusy) return
        val profile = resolveProfileOrFail(profileId) ?: return
        requestText(profile, sql, explain = false)
    }

    private suspend fun explainQuery() {
        requestPanel(explain = true)
    }

    private suspend fun requestPanel(explain: Boolean) {
        val profile = resolveProfileOrFail(currentState.panelProfileId) ?: return
        requestText(profile.inSchema(currentState.panelSchema), currentState.query, explain, currentState.panelSchema)
    }

    private suspend fun explainSql(
        sql: String,
        profileId: String?,
    ) {
        if (currentState.isBusy) return
        val profile = resolveProfileOrFail(profileId) ?: return
        requestText(profile, sql, explain = true)
    }

    private suspend fun requestText(
        profile: DatabaseConnectionProfile,
        sql: String,
        explain: Boolean,
        panelScope: String? = null,
    ) {
        val parts = SqlStatementExtractor.splitStatements(sql, profile.dialect)
        val choices = if (parts.size == 1) listOf(SqlChoice(sql)) else parts.map { SqlChoice(it.sql) }
        request(SqlReview(profile, choices, explain, currentState.transaction?.token, panelScope), false)
    }

    private fun handleMigration(intent: MigrationIntent) {
        val state = currentState
        if (state.isBusy) return
        if (intent == MigrationIntent.Clear) {
            updateState { copy(migrationBoard = null, migrationStatus = null) }
            return
        }
        val root = migrationRoot ?: return
        val driver = executionService as? JvmDatabaseExecutionService ?: return
        val profile = state.selectedProfile ?: return
        if (state.transaction != null || state.review != null || profile.dialect != DatabaseDialect.POSTGRESQL) return
        val execute = intent as? MigrationIntent.Execute
        val schema =
            when (intent) {
                is MigrationIntent.Inspect -> {
                    if (intent.profile != profile) return
                    intent.schema
                }

                is MigrationIntent.Execute -> {
                    if (intent.board !== state.migrationBoard || intent.board.profile != profile ||
                        profile.readOnly || !intent.confirmed()
                    ) {
                        return
                    }
                    intent.board.schema
                }

                MigrationIntent.Clear -> {
                    return
                }
            }
        if (state.schemas.none { it.name == schema && !it.isSystem }) return
        updateState { copy(migrationBoard = null, migrationStatus = "Checking project and server…") }
        val operation = if (execute == null) DatabaseOperation.DESCRIBING else DatabaseOperation.TRANSACTION
        startOperation(operation, profile, PendingDatabaseAction.TEST) {
            if (execute != null) check(migrationTrusted()) { "Trust the project before running migration files." }
            val service = PostgresMigrations(driver, approvedCredential(profile), root, profile, schema)
            withContext(Dispatchers.IO) {
                val outcome =
                    execute?.let { request ->
                        service.execute(request) { progress -> updateState { copy(migrationStatus = progress) } }
                    }
                if (outcome != null) {
                    updateState {
                        val stale = loads[profile.id]?.copy(stale = true)
                        copy(
                            migrationStatus = outcome,
                            loads = if (stale == null) loads else loads + (profile.id to stale),
                        )
                    }
                }
                val board = if (outcome == null) service.inspect() else service.afterCommit(outcome)
                currentCoroutineContext().ensureActive()
                updateState {
                    if (selectedProfile != profile) this else copy(migrationBoard = board, migrationStatus = outcome)
                }
            }
        }
    }

    private fun handleMonitor(intent: MonitorIntent) {
        val state = currentState
        if (intent is MonitorIntent.Clear) {
            if (state.monitor?.profile != intent.profile) return
            if (state.operation == DatabaseOperation.MONITORING) cancelOperation()
            updateState { copy(monitor = null) }
            return
        }
        if (intent !is MonitorIntent.Sample) return
        val profile = intent.profile
        val service = executionService as? JvmDatabaseExecutionService ?: return
        if (state.isBusy || state.transaction != null || state.review != null || profile != state.selectedProfile ||
            state.monitor !== intent.previous || AdminPage.MONITOR !in profile.dialect.adminPages
        ) {
            return
        }
        val pending = state.monitor?.takeIf { it.profile == profile } ?: DatabaseMonitor(profile)
        val credential = credentialFor(profile.id)
        if (intent.automatic && (
                pending.timeline.isEmpty() || pending.issue != null ||
                    profile.needsCredentialReview(credential.hasPassword)
            )
        ) {
            return
        }
        updateState { copy(monitor = pending) }
        startOperation(DatabaseOperation.MONITORING, profile, PendingDatabaseAction.TEST) {
            val result =
                try {
                    pending.append(service.readActivity(profile, approvedCredential(profile, credential)))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    pending.failed(failure.message ?: "Activity unavailable. Check access and refresh.")
                }
            currentCoroutineContext().ensureActive()
            updateState {
                if (monitor === pending && selectedProfile == profile) copy(monitor = result) else this
            }
        }
    }

    private fun readAdmin(request: AdminRequest) {
        val state = currentState
        val profile = request.profile
        val service = sessions ?: return
        if (state.isBusy || state.transaction != null || state.review != null || profile != state.selectedProfile ||
            request.page !in profile.dialect.adminPages || request.page == AdminPage.PROFILE ||
            request.page == AdminPage.MONITOR
        ) {
            return
        }
        if (request.page != AdminPage.SESSIONS && state.schemas.none { it.name == request.schema }) return
        val pending = AdminSnapshot(request)
        updateState { copy(admin = pending) }
        startOperation(DatabaseOperation.DESCRIBING, profile, PendingDatabaseAction.TEST) {
            val result = service.executeCommand(profile, approvedCredential(profile), request.command(), ADMIN_LIMIT)
            currentCoroutineContext().ensureActive()
            updateState {
                if (admin !== pending || selectedProfile != profile) {
                    this
                } else {
                    copy(
                        admin = AdminSnapshot(request, result),
                    )
                }
            }
        }
    }

    private fun readFolder(request: ObjectListing?) {
        val state = currentState
        if (request == null) {
            updateState { copy(listing = null) }
            return
        }
        val service = sessions ?: return
        val profile = request.profile
        if (state.isBusy || state.transaction != null || state.review != null || profile != state.selectedProfile ||
            state.schemas.none { it === request.schema } || request.folder !in profile.dialect.extraFolders() ||
            state.loads[profile.id]?.stale == true
        ) {
            return
        }
        updateState { copy(listing = request) }
        startOperation(DatabaseOperation.DESCRIBING, profile, PendingDatabaseAction.TEST) {
            val result = service.executeCommand(profile, approvedCredential(profile), request.command(), ADMIN_LIMIT)
            currentCoroutineContext().ensureActive()
            updateState {
                if (listing !== request || selectedProfile != profile || schemas.none { it === request.schema }) {
                    this
                } else {
                    copy(listing = ObjectListing(profile, request.schema, request.folder, result))
                }
            }
        }
    }

    private fun describe(
        target: TableStructure,
        page: StructurePage,
    ) {
        val state = currentState
        val profile = target.profile
        val service = sessions ?: return
        val supported =
            if (page == StructurePage.DETAILS) {
                profile.dialect == DatabaseDialect.POSTGRESQL
            } else {
                profile.dialect.supportsDiagram
            }
        if (state.isBusy || state.browser.singleOrNull() != target || profile !in state.profiles ||
            !supported || state.transaction != null
        ) {
            return
        }
        startOperation(DatabaseOperation.DESCRIBING, profile, PendingDatabaseAction.TEST) {
            val command =
                when (page) {
                    StructurePage.DEFINITION -> target.definitionCommand()
                    StructurePage.DETAILS -> target.detailsCommand()
                    StructurePage.DIAGRAM -> target.diagramCommand()
                    StructurePage.DEPENDENCIES -> target.dependencyCommand()
                }
            val result = service.executeCommand(profile, approvedCredential(profile), command, 500)
            currentCoroutineContext().ensureActive()
            updateState {
                if (browser.singleOrNull() !== target) return@updateState this
                val loaded =
                    when (page) {
                        StructurePage.DEFINITION -> target.copy(definition = result)
                        StructurePage.DETAILS -> target.copy(details = result)
                        StructurePage.DIAGRAM -> target.copy(diagram = result)
                        StructurePage.DEPENDENCIES -> target.copy(dependencies = result)
                    }
                copy(browser = listOf(loaded))
            }
        }
    }

    private suspend fun reportPinLimit() {
        emitEffect(
            DatabaseEffect.ShowMessage(
                "Up to four tabs and 16 MiB can be pinned. Unpin a result or lower the row limit.",
            ),
        )
    }

    private suspend fun handleSql(intent: SqlIntent) {
        when (intent) {
            is ExportRequest -> {
                exportRows(intent)
            }

            is ImportRequest -> {
                importRows(intent)
            }

            ClearTransfers -> {
                if (!currentState.isBusy) updateState { copy(transfers = emptyList()) }
            }

            is SqlIntent.BindPanel -> {
                val target = currentState.profiles.firstOrNull { it.id == intent.id } ?: return
                updateState {
                    copy(
                        query = if (panelProfileId == null && !panelEdited) target.dialect.starter() else query,
                        panelEdited = true,
                        panelProfileId = intent.id,
                        panelSchema = null,
                    )
                }
            }

            is SqlIntent.Request -> {
                request(intent.review, intent.ambiguous)
            }

            is SqlIntent.Confirm -> {
                if (intent.review === currentState.review && intent.choice in intent.review.choices) {
                    updateState { copy(review = null) }
                    submit(intent.review, intent.choice, intent.values)
                }
            }

            is SqlIntent.FetchPage -> {
                fetchPage(intent)
            }

            is SqlIntent.FilterTable -> {
                filterTable(intent)
            }

            is SqlIntent.ReadFolder -> {
                readFolder(intent.listing)
            }

            is SqlIntent.Definition -> {
                if (intent.target.isCurrent(currentState)) describe(intent.target, StructurePage.DEFINITION)
            }

            is SqlIntent.LoadObject -> {
                val target = intent.target
                if (target.isCurrent(currentState) && target.profile == currentState.selectedProfile &&
                    currentState.browser.singleOrNull() === target && currentState.review == null
                ) {
                    previewTable(target.schema, target.table)
                }
            }

            is SqlIntent.Browse -> {
                updateState { copy(browser = intent.choices) }
            }

            is SqlIntent.SetLayout -> {
                if (currentState.profiles.none { it.id == intent.profileId }) return
                updateState { copy(layouts = layouts + (intent.profileId to intent.layout)) }
                val saved =
                    withContext(Dispatchers.IO) {
                        runCatching { DatabaseLayouts.write(intent.profileId, intent.layout) }.isSuccess
                    }
                if (!saved) emitEffect(DatabaseEffect.ShowMessage("Layout applied for this session only."))
            }

            is SqlIntent.ReadAdmin -> {
                readAdmin(intent.request)
            }

            SqlIntent.ClearAdmin -> {
                updateState { copy(admin = null) }
            }

            is SqlIntent.ClearMeasurements -> {
                updateState {
                    copy(measurements = measurements.filterNot { it.profileId == intent.profileId })
                }
            }

            is SqlIntent.Describe -> {
                describe(intent.target, if (intent.diagram) StructurePage.DIAGRAM else StructurePage.DETAILS)
            }

            is SqlIntent.Dependencies -> {
                describe(intent.target, StructurePage.DEPENDENCIES)
            }

            SqlIntent.CancelReview -> {
                updateState { copy(review = null) }
            }

            SqlIntent.Pin -> {
                if (currentState.operation == DatabaseOperation.PAGING) return
                if (currentState.transaction?.changes != null || currentState.result == null) return
                val id = currentState.run?.id ?: return
                updateState { retainSnapshot() }
                if (currentState.pinned?.run?.id != id) reportPinLimit()
            }

            SqlIntent.Unpin -> {
                updateState {
                    copy(
                        pinned = otherPins.lastOrNull(),
                        otherPins = otherPins.dropLast(1),
                        showPinned = false,
                    )
                }
            }

            is SqlIntent.SelectPin -> {
                val pins = currentState.snapshots()
                val choice = pins.firstOrNull { it.run.id == intent.id } ?: return
                updateState { copy(pinned = choice, otherPins = pins - choice, showPinned = true) }
            }

            is SqlIntent.ShowPinned -> {
                updateState { copy(showPinned = intent.show && pinned != null) }
            }

            is SqlIntent.Begin -> {
                beginTransaction(intent)
            }

            is SqlIntent.Finish -> {
                finishTransaction(intent)
            }

            is SqlIntent.ResolveStop -> {
                if (intent.runId == currentState.stopRequestedFor) {
                    updateState { copy(stopRequestedFor = null) }
                    if (intent.stop && currentState.run?.id == intent.runId && currentState.transaction != null &&
                        (
                            currentState.operation == DatabaseOperation.EXECUTING ||
                                currentState.operation == DatabaseOperation.IMPORTING
                        )
                    ) {
                        cancelOperation()
                    }
                }
            }

            SqlIntent.ReopenPreview -> {
                val tx = currentState.transaction ?: return
                val preview = tx.preview ?: return
                if (currentState.isBusy) return
                updateState { copy(selectedProfileId = tx.profileId).withStarter() }
                previewTable(preview.schema, preview.table)
            }

            is SqlIntent.CloseOwner -> {
                if (currentState.transaction?.token == intent.token) {
                    if (currentState.operation == DatabaseOperation.EXECUTING ||
                        currentState.operation == DatabaseOperation.IMPORTING
                    ) {
                        cancelOperation()
                    } else {
                        sessions?.abort()
                    }
                    updateState {
                        copy(transaction = null, review = null, transactionStatus = null)
                    }
                    emitEffect(DatabaseEffect.ShowMessage("Console closed. Manual session ended."))
                }
            }

            is SqlIntent.SyncRows -> {
                val draft = currentState.syncDraft(intent)
                if (draft == null) {
                    emitEffect(DatabaseEffect.ShowMessage("Results changed. Reopen synchronization to compare again."))
                } else {
                    updateState { copy(transaction = transaction?.stage(draft)) }
                }
            }

            is SqlIntent.Stage -> {
                val tx = currentState.transaction ?: return
                val run = currentState.run ?: return
                val draft = intent.draft
                if (currentState.isBusy || currentState.showPinned || run.transaction != tx.token ||
                    run.table == null || run.id != draft.runId || currentState.result == null
                ) {
                    return
                }
                if (draft.size > GRID_CHANGE_LIMIT) {
                    emitEffect(DatabaseEffect.ShowMessage("Apply at most $GRID_CHANGE_LIMIT rows at a time."))
                    return
                }
                updateState { copy(transaction = tx.stage(draft)) }
            }

            is SqlIntent.MoveEdit -> {
                val tx = currentState.transaction ?: return
                val run = currentState.run ?: return
                if (currentState.isBusy || currentState.showPinned || run.transaction != tx.token ||
                    run.table == null || run.id != intent.runId || currentState.result == null
                ) {
                    return
                }
                updateState { copy(transaction = tx.moveEdit(run.id, intent.forward)) }
            }

            is SqlIntent.DiscardEdits -> {
                val tx = currentState.transaction ?: return
                if (!currentState.isBusy && tx.changes === intent.reviewed) {
                    updateState { copy(transaction = tx.withoutEdits()) }
                }
            }

            is SqlIntent.ForgetFailedBatch -> {
                if (currentState.failedBatch === intent.batch) updateState { copy(failedBatch = null) }
            }

            is SqlIntent.Apply -> {
                applyChanges(intent.reviewed)
            }

            is SqlIntent.ShowSource -> {
                emitEffect(GoToSql(intent.choice))
            }
        }
    }

    private suspend fun request(
        review: SqlReview,
        ambiguous: Boolean,
    ) {
        if (currentState.isBusy) return
        if (review.explain && !review.profile.dialect.supportsExplain) {
            emitEffect(DatabaseEffect.ShowMessage("Single-statement explain is unavailable for this connection."))
            return
        }
        val choice = review.choices.singleOrNull()
        when {
            review.choices.isEmpty() -> {
                emitEffect(DatabaseEffect.ShowMessage("Choose a statement first."))
            }

            ambiguous || choice == null || choice.needsReview(review.profile, review.explain) -> {
                updateState { copy(review = review) }
            }

            else -> {
                submit(review, choice, emptyMap())
            }
        }
    }

    private suspend fun submit(
        review: SqlReview,
        choice: SqlChoice,
        values: Map<String, String>,
    ) {
        val profile = review.profile
        val source = choice.source
        val transaction = currentState.transaction
        val schema = if (source != null) currentState.documentSchemas[source.uri] else review.panelScope
        if (currentState.isBusy || currentState.profiles.none { it.inSchema(schema) == profile } ||
            review.transaction != transaction?.token ||
            (source != null && currentState.profileForDocument(source.uri) != profile) ||
            (transaction != null && source?.uri != transaction.uri)
        ) {
            emitEffect(
                DatabaseEffect.ShowMessage("Check the connection and use the owning console for manual transactions."),
            )
            return
        }
        if (SqlStatementExtractor.splitStatements(choice.sql, profile.dialect).size != 1) return
        val sql = if (review.explain) profile.dialect.explainQuery(choice.sql) else choice.sql
        updateState {
            withSuggestion(choice.sql, profile.id, schema)
        }
        runSqlStatement(profile, sql, !review.explain, choice = choice, values = values, schema = schema)
    }

    private fun beginTransaction(intent: SqlIntent.Begin) {
        val service = sessions ?: return
        val profile = currentState.profileForDocument(intent.uri) ?: return
        if (currentState.isBusy || currentState.transaction != null || profile.id != intent.profileId ||
            profile.readOnly || profile.dialect != DatabaseDialect.POSTGRESQL
        ) {
            return
        }
        val tx = SqlTransaction(UUID.randomUUID().toString(), intent.uri, profile.id, intent.owner)
        updateState { copy(transactionStatus = TransactionAction.OPEN) }
        startOperation(DatabaseOperation.TRANSACTION, profile, PendingDatabaseAction.TEST) {
            service.begin(profile, approvedCredential(profile), tx.token)
            currentCoroutineContext().ensureActive()
            updateState { copy(transaction = tx, transactionStatus = null) }
        }
    }

    private fun finishTransaction(intent: SqlIntent.Finish) {
        val tx = currentState.transaction ?: return
        if (currentState.isBusy || tx.token != intent.token) return
        val service = sessions ?: return
        val profile = resolveProfileOrFail(tx.profileId) ?: return
        val action = if (intent.commit) TransactionAction.COMMIT else TransactionAction.ROLLBACK
        updateState { copy(transactionStatus = action) }
        startOperation(DatabaseOperation.TRANSACTION, profile, PendingDatabaseAction.TEST) {
            service.finish(tx.token, intent.commit)
            val outcome = if (intent.commit) "Committed" else "Rolled back"

            fun SqlRun.finished(): SqlRun = if (transaction == tx.token) copy(sessionOutcome = outcome) else this
            updateState {
                copy(
                    transaction = null,
                    review = null,
                    transactionStatus = null,
                    run = run?.finished(),
                    transfers = transferOutcomes(tx.token, outcome),
                    pinned = pinned?.copy(run = pinned.run.finished()),
                    otherPins = otherPins.map { it.copy(run = it.run.finished()) },
                )
            }
            emitEffect(
                DatabaseEffect.ShowMessage(if (intent.commit) "Transaction committed" else "Transaction rolled back"),
            )
        }
    }

    /** Guard both tab batches and project transitions before their owners can disappear. */
    internal suspend fun beforeClose(
        targets: Set<String>?,
        confirm: suspend (String) -> Boolean,
    ): Boolean =
        withIntentLock {
            val state = currentState
            if (state.operation == DatabaseOperation.TRANSACTION) {
                emitEffect(DatabaseEffect.ShowMessage("Wait for the transaction to finish before closing."))
                return@withIntentLock false
            }
            val tx = state.transaction ?: return@withIntentLock true
            if (targets != null && tx.uri !in targets) return@withIntentLock true
            val profile = state.profileForDocument(tx.uri) ?: return@withIntentLock false
            val target = "${profile.name} · ${profile.scopeLabel()}"
            val message = "$target\n${tx.summary()}\nClosing will discard all pending changes."
            if (!confirm(message)) return@withIntentLock false
            if (currentState.transaction?.token != tx.token) return@withIntentLock false
            if (currentState.operation == DatabaseOperation.EXECUTING ||
                currentState.operation == DatabaseOperation.IMPORTING
            ) {
                cancelOperation()
                return@withIntentLock true
            }
            if (currentState.isBusy) cancelOperation()
            finishTransaction(SqlIntent.Finish(tx.token, false))
            operationJob?.join()
            currentState.transaction == null && currentState.error == null
        }

    private suspend fun applyChanges(changes: GridChanges) {
        val state = currentState
        val tx = state.transaction ?: return
        val run = state.run ?: return
        val result = state.result ?: return
        val profile = state.profileForDocument(tx.uri) ?: return
        if (state.isBusy || state.showPinned || tx.changes !== changes || changes.runId != run.id ||
            run.transaction != tx.token || run.table == null || profile.id != tx.profileId ||
            profile.readOnly || profile.dialect != DatabaseDialect.POSTGRESQL
        ) {
            return
        }
        val batch = changes.commands(run, result)
        val submission = GridSubmission(run, result, changes)
        runSqlStatement(
            profile,
            batch.joinToString(";\n") { it.sql },
            recordInHistory = true,
            batch = batch,
            submission = submission,
        )
    }

    private fun bindDocumentProfile(
        documentUri: String,
        profileId: String,
    ) {
        if (currentState.profiles.none { it.id == profileId }) return
        updateState {
            copy(
                documentProfileBindings = documentProfileBindings + (documentUri to profileId),
                documentSchemas = documentSchemas - documentUri,
                selectedProfileId = profileId,
                error = null,
                isAuthError = false,
            ).withStarter()
        }
    }

    private suspend fun openSqlConsole(
        profileId: String?,
        initialSql: String?,
        schema: String?,
    ) {
        val profile = resolveProfileOrFail(profileId)?.inSchema(schema) ?: return
        if (schema != null && (schema.contains(',') || profile.validationErrors().isNotEmpty())) {
            emitEffect(DatabaseEffect.ShowMessage("Use a qualified table name for this schema."))
            return
        }
        consoleSequence += 1
        val uri = "$SQL_CONSOLE_URI_PREFIX${profile.id}/$consoleSequence"
        val ext =
            when (profile.dialect) {
                DatabaseDialect.SQLSERVER, DatabaseDialect.ORACLE, DatabaseDialect.CLICKHOUSE,
                DatabaseDialect.MYSQL, DatabaseDialect.MARIADB, DatabaseDialect.SQLITE,
                -> "sql"

                DatabaseDialect.POSTGRESQL -> "pgsql"

                DatabaseDialect.STARROCKS -> "starrocks.sql"

                DatabaseDialect.MONGODB -> "mongo.json"

                DatabaseDialect.REDIS -> "redis"
            }
        val title = "${profile.name} #$consoleSequence.$ext"
        val starterContent = initialSql ?: defaultConsoleTemplate(profile)
        updateState {
            copy(
                selectedProfileId = profile.id,
                documentProfileBindings = documentProfileBindings + (uri to profile.id),
                documentSchemas = if (schema == null) documentSchemas else documentSchemas + (uri to schema),
                error = null,
                isAuthError = false,
            ).withStarter()
        }
        emitEffect(
            DatabaseEffect.OpenSqlConsole(
                uri = uri,
                title = title,
                content = starterContent,
                dialect = profile.dialect,
                profileId = profile.id,
            ),
        )
    }

    private fun startTransfer(record: TransferRecord) {
        updateState { copy(transfers = (listOf(record) + transfers).take(20)) }
    }

    private fun exportRows(request: ExportRequest) {
        val state = currentState
        val pinned = state.pinned?.takeIf { state.showPinned }
        val entry = pinned?.run ?: state.run ?: return
        val original = pinned?.result ?: state.result ?: return
        if (state.isBusy || state.review != null || entry.id != request.runId || !request.confirmed) return
        val profile = state.profiles.singleOrNull { it.id == entry.context.profileId } ?: return
        val source = if (request.matching) state.transferSource(entry) ?: return else null
        val service = executionService as? DatabaseTransferService
        if (source != null && service == null) return
        val kind = if (source != null) TransferKind.MATCHING else TransferKind.VISIBLE
        val receipt = TransferRecord(entry.transferScope(), kind, request.options, profile.name)
        val columns = (if (source == null) request.visible else original).columns.map { it.label }
        startTransfer(receipt)
        startOperation(DatabaseOperation.EXPORTING, profile, PendingDatabaseAction.TEST) {
            val command =
                source?.let {
                    (state.activeFilter ?: SourceFilter(emptyList())).select(it, entry.serverPage?.keys.orEmpty())
                }
            val credential = if (command == null) DatabaseCredential.Empty else approvedCredential(profile)
            val count =
                writeTransfer(request.file, request.options, columns, { rows ->
                    updateState { transferUpdate(receipt.id, rows) }
                }) { emit ->
                    if (command == null) {
                        request.visible.rows.forEach(emit)
                    } else {
                        checkNotNull(service).streamRows(profile, credential, command, columns, emit)
                    }
                }
            updateState { transferUpdate(receipt.id, count, "Saved") }
        }
    }

    private suspend fun importRows(request: ImportRequest) {
        val state = currentState
        val entry = state.run ?: return
        val tx = state.transaction ?: return
        val result = state.result ?: return
        val profile = state.profileForDocument(tx.uri) ?: return
        val source = entry.origin?.resolve(state) ?: return
        if (state.isBusy || state.showPinned || state.review != null || entry.id != request.runId ||
            entry.transaction != tx.token || entry.table != source.target || profile.id != tx.profileId ||
            profile.readOnly || profile.dialect != DatabaseDialect.POSTGRESQL || !request.confirmed
        ) {
            return
        }
        val columns = result.columns.dropLast(2)
        val issue =
            withContext(Dispatchers.Default) {
                importIssue(columns, source.table, request.fields, request.rows)
            }
        if (issue != null) {
            emitEffect(DatabaseEffect.ShowMessage(issue))
            return
        }
        val receipt =
            TransferRecord(
                entry.transferScope(),
                TransferKind.IMPORT,
                request.options,
                profile.name,
                transaction = tx.token,
            )
        val count = request.rows.size
        if (!request.bulk) {
            val draft = tx.changes ?: GridChanges(entry.id)
            if (draft.runId != entry.id || draft.size + count > GRID_CHANGE_LIMIT) return
            val inserts = request.rows.map { row -> request.fields.zip(row).toMap() }
            startTransfer(receipt)
            updateState {
                copy(transaction = tx.stage(draft.copy(inserts = draft.inserts + inserts)))
                    .transferUpdate(receipt.id, count.toLong(), "Staged")
            }
            return
        }
        if (tx.changes != null || count <= GRID_CHANGE_LIMIT) return
        val service = executionService as? DatabaseTransferService ?: return
        val fields = request.fields.map { columns[it].label }
        startTransfer(receipt)
        startOperation(DatabaseOperation.IMPORTING, profile, PendingDatabaseAction.TEST) {
            service.insertRows(profile, tx.token, source.schema.name, source.table.name, fields, request.rows) { rows ->
                updateState { transferUpdate(receipt.id, rows.toLong()) }
            }
            currentCoroutineContext().ensureActive()
            updateState {
                if (transaction?.token != tx.token || operation != DatabaseOperation.IMPORTING) return@updateState this
                val line = "Import · $count inserts · ${entry.table}"
                val next =
                    tx.copy(
                        gridUpdates = tx.gridUpdates + count,
                        activity = (tx.activity + line).takeLast(20),
                    )
                copy(
                    transaction = next,
                    stopRequestedFor = null,
                ).transferUpdate(receipt.id, count.toLong(), "Awaiting commit")
            }
        }
    }

    private fun fetchPage(request: SqlIntent.FetchPage) {
        val state = currentState
        if (state.isBusy) return
        val driver = sessions ?: return
        val target = state.pageTarget(request) ?: return
        val latest = state.run ?: return
        val size = latest.previewLimit ?: return
        val profile = target.profile
        val filter = state.activeFilter ?: SourceFilter(emptyList())
        val runId = ++runSequence
        startOperation(DatabaseOperation.PAGING, profile, PendingDatabaseAction.TEST) {
            val credential = approvedCredential(profile)
            val metadata = driver.executeCommand(profile, credential, target.primaryKeyQuery(), 64)
            currentCoroutineContext().ensureActive()
            val keys = target.pageKeys(metadata)
            check(latest.serverPage == null || latest.serverPage.keys == keys) {
                "The primary key changed. Refresh the table and start a new preview."
            }
            if (currentState.pageTarget(request) != target) return@startOperation
            val page = ServerPage(request.index, keys)
            val command = filter.command(target, size, page)
            val entry =
                SqlRun(
                    runId,
                    latest.context.copy(rowLimit = size),
                    SqlChoice(command.sql),
                    latest.target,
                    previewLimit = size,
                    objectName = target.table.name,
                    origin = latest.origin,
                    sourceFiltered = latest.sourceFiltered,
                    serverPage = page,
                )
            val data = driver.executeCommand(profile, credential, command, size)
            currentCoroutineContext().ensureActive()
            val sample = entry.measure(profile, data)
            updateState {
                if (operation != DatabaseOperation.PAGING || pageTarget(request) != target) return@updateState this
                copy(
                    queryContext = entry.context,
                    queryStopped = false,
                    result = data,
                    run = entry.copy(outcome = "Done", elapsedMillis = data.elapsedMillis),
                    measurements = measurements.including(sample),
                )
            }
        }
    }

    private suspend fun filterTable(intent: SqlIntent.FilterTable) {
        val state = currentState
        val target = intent.target
        val profile = target.profile
        val origin = PreviewOrigin(profile, target.schema.catalog, target.schema.name, target.table.name)
        val current = origin.resolve(state)
        if (state.isBusy || state.transaction != null || state.review != null || sessions == null ||
            current?.table != target.table || state.loads[profile.id]?.stale == true ||
            intent.limit != minOf(PREVIEW_LIMIT, state.rowLimit)
        ) {
            emitEffect(DatabaseEffect.ShowMessage("Check the connection, refresh objects and review the filter again."))
            return
        }
        val command =
            try {
                intent.filter.command(target, intent.limit)
            } catch (_: IllegalArgumentException) {
                emitEffect(DatabaseEffect.ShowMessage("Check filter fields and refresh the table."))
                return
            }
        runSqlStatement(
            profile,
            command.sql,
            recordInHistory = true,
            values = command.values,
            rowLimit = intent.limit,
            objectName = target.table.name,
            previewLimit = intent.limit,
            origin = origin,
            sourceFilter = intent.filter,
        )
    }

    private suspend fun previewTable(
        schema: DatabaseSchema,
        table: DatabaseTable,
        keep: Boolean = false,
    ) {
        if (currentState.isBusy) return
        val profile = selectedProfileOrFail() ?: return
        val tx = currentState.transaction
        if (tx != null && tx.profileId != profile.id) {
            emitEffect(DatabaseEffect.ShowMessage("Finish the transaction before previewing another connection."))
            return
        }
        val editable = tx != null && table.type == "TABLE"
        val target = profile.dialect.qualifyTableName(schema, table)
        val limit = minOf(PREVIEW_LIMIT, currentState.rowLimit)
        val sql =
            if (editable) {
                "SELECT *, ctid::text, xmin::text FROM ONLY $target LIMIT $limit;"
            } else {
                profile.dialect.previewQuery(schema, table, limit)
            }
        updateState { withSuggestion(sql, profile.id) }
        runSqlStatement(
            profile,
            sql,
            recordInHistory = true,
            table = target.takeIf { editable },
            previewLimit = limit,
            preview = if (editable) DatabaseIntent.PreviewTable(schema, table) else null,
            objectName = table.name,
            origin = PreviewOrigin(profile, schema.catalog, schema.name, table.name),
            keep = keep,
        )
    }

    private suspend fun inspectTableDdl(
        schema: DatabaseSchema,
        table: DatabaseTable,
    ) {
        if (currentState.isBusy) return
        val profile = selectedProfileOrFail() ?: return
        if (!profile.dialect.isSql) return
        val sql = profile.dialect.showDdlQuery(schema, table)
        updateState { withSuggestion(sql, profile.id) }
        runSqlStatement(profile, sql, recordInHistory = true)
    }

    private suspend fun runSqlStatement(
        profile: DatabaseConnectionProfile,
        sql: String,
        recordInHistory: Boolean,
        rowLimit: Int = currentState.rowLimit,
        choice: SqlChoice = SqlChoice(sql),
        values: Map<String, String> = emptyMap(),
        table: String? = null,
        batch: List<SqlCommand> = emptyList(),
        submission: GridSubmission? = null,
        objectName: String? = null,
        origin: PreviewOrigin? = null,
        sourceFilter: SourceFilter? = null,
        keep: Boolean = false,
        previewLimit: Int? = null,
        preview: DatabaseIntent.PreviewTable? = null,
        schema: String? = null,
    ) {
        val tx = currentState.transaction
        val edit = batch.isNotEmpty()
        if (tx?.changes != null && !edit) {
            emitEffect(DatabaseEffect.ShowMessage("Review local edits before running another statement."))
            return
        }
        if (tx != null && tx.profileId != profile.id) {
            emitEffect(DatabaseEffect.ShowMessage("Finish the transaction before switching connections."))
            return
        }
        lastRetrySql = sql.takeIf { values.isEmpty() && tx == null }
        val context =
            QueryContext(
                profile.id,
                profile.name,
                rowLimit,
                explain = !recordInHistory,
                production = profile.production,
                environment = profile.environment,
            )
        val effective = if (tx == null) profile else currentState.profileForDocument(tx.uri) ?: return
        val scope = if (tx == null) schema else currentState.documentSchemas[tx.uri]
        val entry =
            SqlRun(
                ++runSequence,
                context,
                choice,
                effective.scopeLabel(),
                schema = scope,
                table = table,
                previewLimit = previewLimit,
                gridUpdate = edit,
                objectName = objectName,
                origin = origin,
                sourceFiltered = sourceFilter != null,
                transaction = tx?.token,
            )
        updateState {
            val recent =
                if (recordInHistory && !edit) {
                    (
                        listOf(entry) +
                            history.filterNot {
                                it.context.profileId == profile.id && it.schema == scope &&
                                    it.choice.sql.trim() == choice.sql.trim()
                            }
                    ).take(MAX_HISTORY_ITEMS)
                } else {
                    history
                }
            copy(
                result = null,
                queryContext = context,
                queryStopped = false,
                run = entry,
                activeFilter = sourceFilter,
                transaction = if (edit) tx else tx?.withoutEdits(),
                history = recent,
                queryHistory = recent.map { it.choice.sql.trim() },
                showPinned = false,
            )
        }
        emitEffect(DatabaseEffect.OpenQueryResults)
        startOperation(DatabaseOperation.EXECUTING, profile, PendingDatabaseAction.EXECUTE_QUERY) {
            val result =
                if (batch.isNotEmpty()) {
                    val driver = requireNotNull(sessions)
                    var elapsed = 0L
                    val warnings = mutableSetOf<String>()
                    for ((index, command) in batch.withIndex()) {
                        currentCoroutineContext().ensureActive()
                        val changed =
                            try {
                                driver.executeCommand(effective, DatabaseCredential.Empty, command, rowLimit).also {
                                    check(it.affectedRows == 1L) { "Row changed or disappeared. Reload the preview." }
                                }
                            } catch (error: Exception) {
                                currentCoroutineContext().ensureActive()
                                if (error is CancellationException) throw error
                                throw GridBatchFailure(requireNotNull(submission).failed(index), error)
                            }
                        elapsed += changed.elapsedMillis
                        warnings += changed.warnings
                    }
                    DatabaseQueryResult(
                        emptyList(),
                        emptyList(),
                        batch.size.toLong(),
                        elapsed,
                        false,
                        warnings.toList(),
                    )
                } else if (tx == null && values.isEmpty()) {
                    executionService.execute(profile, approvedCredential(profile), sql, rowLimit)
                } else {
                    checkNotNull(
                        sessions,
                    ).executeCommand(
                        effective,
                        if (tx == null) approvedCredential(effective) else DatabaseCredential.Empty,
                        SqlCommand(sql, values, tx?.token),
                        rowLimit,
                    )
                }
            currentCoroutineContext().ensureActive()
            val sample = entry.measure(effective, result)
            updateState {
                if (run?.id != entry.id || operation != DatabaseOperation.EXECUTING) return@updateState this
                val recorded = transaction?.record(entry, preview)
                val session =
                    if (batch.isEmpty() || recorded == null) {
                        recorded
                    } else {
                        recorded.withoutEdits().copy(gridUpdates = recorded.gridUpdates + batch.size - 1)
                    }
                val finished =
                    finishRun(
                        "Done",
                        result.elapsedMillis,
                    ).copy(
                        result = result,
                        transaction = session,
                        stopRequestedFor = null,
                        measurements = measurements.including(sample),
                    )
                if (keep) finished.retainSnapshot() else finished
            }
            if (keep && currentState.pinned?.run?.id != entry.id) reportPinLimit()
        }
    }

    private fun openPasswordPrompt(
        action: PendingDatabaseAction,
        reason: String? = null,
    ) {
        if (!currentState.isAuthError || currentState.authRetryAction != action) return
        val profile =
            if (action == PendingDatabaseAction.EXECUTE_QUERY) {
                currentState.profiles.firstOrNull { it.id == currentState.queryContext?.profileId } ?: return
            } else {
                currentState.selectedProfile ?: return
            }
        updateState {
            copy(
                pendingPasswordPrompt =
                    PendingPasswordPrompt(
                        profileId = profile.id,
                        profileName = profile.name,
                        dialect = profile.dialect,
                        action = action,
                        reason = reason,
                    ),
            )
        }
    }

    private suspend fun submitSessionPassword(
        profileId: String,
        credential: DatabaseCredential,
    ) {
        val prompt = currentState.pendingPasswordPrompt
        closeExplorer(profileId)
        forgetSharing(profileId)
        credentialStore.put(profileId, credential)
        updateState {
            copy(
                profilesWithCredential = profilesWithCredential + profileId,
                pendingPasswordPrompt = null,
                error = null,
                isAuthError = false,
            )
        }
        if (prompt != null && prompt.profileId == profileId && !currentState.isBusy) {
            when (prompt.action) {
                PendingDatabaseAction.CONNECT -> {
                    currentState.selectedProfile?.takeIf { it.id == profileId }?.let(::connectExplorer)
                }

                PendingDatabaseAction.TEST -> {
                    testConnection()
                }

                PendingDatabaseAction.REFRESH_SCHEMA -> {
                    refreshSchema()
                }

                PendingDatabaseAction.EXECUTE_QUERY -> {
                    val context = currentState.queryContext ?: return
                    if (context.profileId != profileId) return
                    val original = currentState.run ?: return
                    val profile = resolveProfileOrFail(profileId)?.inSchema(original.schema) ?: return
                    if (currentState.transaction != null || original.target != profile.scopeLabel()) return
                    original.choice.source?.let { if (currentState.profileForDocument(it.uri) != profile) return }
                    if (lastRetrySql == null) {
                        request(
                            SqlReview(profile, listOf(original.choice), context.explain, null, original.schema),
                            true,
                        )
                        return
                    }
                    runSqlStatement(
                        profile,
                        lastRetrySql ?: return,
                        !context.explain,
                        context.rowLimit,
                        original.choice,
                        schema = original.schema,
                        previewLimit = original.previewLimit,
                    )
                }
            }
        }
    }

    private fun startOperation(
        operation: DatabaseOperation,
        profile: DatabaseConnectionProfile,
        retryAction: PendingDatabaseAction,
        block: suspend () -> Unit,
    ) {
        if (currentState.isBusy) return
        val generation = operationGeneration
        updateState {
            if (operation == DatabaseOperation.MONITORING) {
                copy(operation = operation)
            } else {
                copy(operation = operation, error = null, isAuthError = false, recentConnections = recent(profile.id))
            }
        }
        operationJob =
            viewModelScope.launch {
                try {
                    block()
                } catch (_: CancellationException) {
                    // Cancellation is reflected by the IDLE state below.
                } catch (error: Exception) {
                    if (operationGeneration == generation) handleOperationFailure(profile, retryAction, error)
                } finally {
                    if (operationGeneration == generation) {
                        updateState {
                            copy(
                                operation = DatabaseOperation.IDLE,
                                testingProfile = null,
                                connectingExplorer = null,
                            )
                        }
                    }
                }
            }
    }

    private fun handleOperationFailure(
        profile: DatabaseConnectionProfile,
        retryAction: PendingDatabaseAction,
        error: Throwable,
    ) {
        val operation = currentState.operation
        val query = operation == DatabaseOperation.EXECUTING
        if (query) updateState { finishRun("Failed") }
        updateState { stopTransfer("Failed") }
        val aborted =
            (
                operation == DatabaseOperation.TRANSACTION || operation == DatabaseOperation.IMPORTING ||
                    query
            ) && currentState.transaction != null
        if (aborted) sessions?.abort()
        if (operation == DatabaseOperation.TRANSACTION && !aborted) sessions?.abort()
        val authFailure = isAuthenticationError(error) && !aborted
        val message = error.message?.takeIf { it.isNotBlank() } ?: "Database operation failed"
        val selected = currentState.selectedProfileId == profile.id
        val prompt =
            if (selected && authFailure && !currentState.hasSessionCredential(profile.id)) {
                PendingPasswordPrompt(
                    profileId = profile.id,
                    profileName = profile.name,
                    dialect = profile.dialect,
                    action = retryAction,
                    reason = "Enter the session password for ${profile.name} at ${profile.host}.",
                )
            } else {
                null
            }
        updateState {
            copy(
                operation = DatabaseOperation.IDLE,
                failedTests = if (testingProfile == profile.id) failedTests + profile.id else failedTests,
                explorerFailures =
                    if (connectingExplorer == profile.id) explorerFailures + profile.id else explorerFailures,
                testingProfile = null,
                connectingExplorer = null,
                error =
                    when {
                        aborted && transactionStatus == TransactionAction.COMMIT -> {
                            "Commit outcome unknown. Verify on server before retrying. $message"
                        }

                        aborted -> {
                            "Manual session closed. Check transaction outcome. $message"
                        }

                        selected -> {
                            message
                        }

                        else -> {
                            "${profile.name} · $message"
                        }
                    },
                transfers = if (aborted) transferOutcomes(transaction?.token, "Session closed") else transfers,
                transaction = if (aborted) null else transaction,
                failedBatch = (error as? GridBatchFailure)?.batch ?: failedBatch,
                stopRequestedFor = null,
                transactionStatus =
                    if (aborted ||
                        operation == DatabaseOperation.TRANSACTION
                    ) {
                        null
                    } else {
                        transactionStatus
                    },
                loads =
                    if (operation == DatabaseOperation.INTROSPECTING && profile.id in loads) {
                        loads + (profile.id to loads.getValue(profile.id).copy(stale = true))
                    } else {
                        loads
                    },
                migrationStatus = if (migrationBoard == null) null else migrationStatus,
                isAuthError = authFailure,
                authRetryAction = retryAction.takeIf { selected && authFailure },
                pendingPasswordPrompt = prompt,
                isLoadingProfiles = false,
            )
        }
    }

    private fun cancelOperation() {
        operationGeneration += 1L
        operationJob?.cancel()
        operationJob = null
        executionService.cancel()
        val query = currentState.operation == DatabaseOperation.EXECUTING
        val abort =
            (query && currentState.transaction != null) || currentState.operation == DatabaseOperation.TRANSACTION ||
                currentState.operation == DatabaseOperation.IMPORTING
        if (abort) sessions?.abort()
        if (query) updateState { finishRun("Stopped") }
        updateState { stopTransfer("Cancelled") }
        updateState {
            copy(
                operation = DatabaseOperation.IDLE,
                transfers = if (abort) transferOutcomes(transaction?.token, "Session closed") else transfers,
                transaction = if (abort) null else transaction,
                stopRequestedFor = null,
                transactionStatus = if (abort) null else transactionStatus,
                error = if (abort) "Manual session closed. Check transaction outcome." else error,
                queryStopped = queryStopped || operation == DatabaseOperation.EXECUTING,
                migrationStatus = if (migrationBoard == null) null else migrationStatus,
                testingProfile = null,
                connectingExplorer = null,
                dialogTestState =
                    if (dialogTestState is ConnectionTestState.Testing) {
                        ConnectionTestState.Idle
                    } else {
                        dialogTestState
                    },
            )
        }
    }

    private fun selectedProfileOrFail(): DatabaseConnectionProfile? = resolveProfileOrFail(profileId = null)

    private fun resolveProfileOrFail(profileId: String?): DatabaseConnectionProfile? {
        val resolved =
            if (profileId == null) {
                currentState.selectedProfile
            } else {
                currentState.profiles.firstOrNull { it.id == profileId }
            }
        if (resolved == null) {
            updateState { copy(error = "Select a database connection first", isAuthError = false) }
        }
        return resolved
    }

    private suspend fun approvedCredential(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential = credentialFor(profile.id),
    ): DatabaseCredential {
        if (profile.needsCredentialReview(credential.hasPassword)) {
            check(confirmUnverified(profile)) { "Connection canceled before sending the password." }
        }
        return credential
    }

    private fun credentialFor(profileId: String): DatabaseCredential =
        credentialStore.get(profileId) ?: DatabaseCredential.Empty

    private fun fail(error: Throwable) {
        updateState {
            copy(
                operation = DatabaseOperation.IDLE,
                error = error.message?.takeIf { it.isNotBlank() } ?: "Database operation failed",
                isAuthError = isAuthenticationError(error),
                isLoadingProfiles = false,
            )
        }
    }

    public companion object {
        /** URI prefix used for in-memory SQL console editor tabs. */
        public const val SQL_CONSOLE_URI_PREFIX: String = "sql-console://"

        private const val MAX_HISTORY_ITEMS = 20
        private const val PREVIEW_LIMIT = 100

        private fun defaultConsoleTemplate(profile: DatabaseConnectionProfile): String =
            when (profile.dialect) {
                DatabaseDialect.MONGODB, DatabaseDialect.REDIS -> {
                    profile.dialect.starter()
                }

                DatabaseDialect.POSTGRESQL -> {
                    "-- ${profile.name} (${profile.targetSummary()})\n" +
                        "-- Run the statement at the caret or the selection.\n\n" +
                        "SELECT current_database(), current_schema(), version();\n"
                }

                DatabaseDialect.SQLSERVER -> {
                    "SELECT DB_NAME() AS current_database;"
                }

                DatabaseDialect.ORACLE -> {
                    "SELECT SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM dual;"
                }

                DatabaseDialect.CLICKHOUSE -> {
                    "SELECT currentDatabase();"
                }

                DatabaseDialect.SQLITE -> {
                    "SELECT sqlite_version();"
                }

                DatabaseDialect.MYSQL, DatabaseDialect.MARIADB, DatabaseDialect.STARROCKS -> {
                    "-- ${profile.name} (${profile.targetSummary()})\n" +
                        "-- Run the statement at the caret or the selection.\n\n" +
                        "SHOW DATABASES;\n"
                }
            }

        private fun isAuthenticationError(error: Throwable): Boolean {
            var current: Throwable? = error
            while (current != null) {
                if (current is SQLException) {
                    val sqlState = current.sqlState.orEmpty()
                    if (sqlState == "28P01" || sqlState == "28000") return true
                }
                val message = current.message.orEmpty().lowercase()
                if (
                    message.contains("password authentication failed") ||
                    message.contains("no password supplied") ||
                    message.contains("access denied for user") ||
                    message.contains("noauth ") ||
                    message.contains("wrongpass ") ||
                    message.contains("exception authenticating") ||
                    message.contains("authentication failed")
                ) {
                    return true
                }
                current = current.cause
            }
            return false
        }
    }
}

private fun DatabaseDialect?.starter(): String =
    when (this) {
        DatabaseDialect.MONGODB -> """{"listCollections": 1}"""
        DatabaseDialect.REDIS -> "SCAN 0"
        else -> "SELECT 1;"
    }
