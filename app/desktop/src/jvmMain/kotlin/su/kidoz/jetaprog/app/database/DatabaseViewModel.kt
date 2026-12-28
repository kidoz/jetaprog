package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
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
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseSessionService
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.database.SqlCommand
import su.kidoz.jetaprog.database.SqlStatementExtractor
import java.sql.SQLException
import java.util.UUID

/** Database operation currently occupying the shared execution service. */
public enum class DatabaseOperation {
    /** No operation is active. */
    IDLE,

    /** A connection test is active. */
    TESTING,

    /** Schema metadata is being imported. */
    INTROSPECTING,

    /** An explicit transaction is opening or finishing. */
    TRANSACTION,

    /** A SQL statement is executing. */
    EXECUTING,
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
)

/** Permissions for all embedded MCP clients of this open project. */
public enum class DatabaseAccess(
    /** Whether clients can read data. */
    public val rows: Boolean,
    /** Whether clients can request individually reviewed PostgreSQL changes. */
    public val writes: Boolean,
) {
    /** Connection testing and metadata only. */
    METADATA(false, false),

    /** Metadata and bounded reads. */
    READ(true, false),

    /** Read access and reviewed changes. */
    REVIEW(true, true),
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
    /** Profile identifiers that currently have a password cached in memory for this session. */
    val profilesWithCredential: Set<String> = emptySet(),
    /** Whether system schemas (`pg_catalog`, `information_schema`, etc.) are included on schema load. */
    val includeSystemSchemas: Boolean = false,
    /** Client-side substring filter for the schema explorer tree. */
    val schemaFilter: String = "",
    /** SQL text in the query editor. */
    val query: String = "SELECT 1;",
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
    /** A separate retained result, never serialized. */
    val pinned: PinnedResult? = null,
    /** Whether the retained result is selected. */
    val showPinned: Boolean = false,
    /** Pending statement choice or parameter review. */
    val review: SqlReview? = null,
    /** Explicit manual PostgreSQL session. */
    val transaction: SqlTransaction? = null,
    /** Last metadata refresh per profile. */
    val loads: Map<String, SchemaLoad> = emptyMap(),
    /** Current shared database operation. */
    val operation: DatabaseOperation = DatabaseOperation.IDLE,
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
) : State {
    /** Connection for SQL in the results pane. An unresolved binding must stay unresolved. */
    public val panelProfile: DatabaseConnectionProfile?
        get() = if (panelProfileId == null) selectedProfile else profiles.firstOrNull { it.id == panelProfileId }

    /** Preserve any edited or executed query when the explorer selection changes. */
    internal fun withStarter(): DatabaseState =
        if (panelProfileId == null) copy(query = selectedProfile?.dialect.starter()) else this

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
    /** Change access to the exact profile reviewed by the user. */
    public data class ShareWithMcp(
        /** Saved target shown in the sharing dialog. */
        val profile: DatabaseConnectionProfile,
        /** Null revokes access. */
        val access: DatabaseAccess?,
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
    private val confirmUnverified: suspend (DatabaseConnectionProfile) -> Boolean = { false },
) : MviViewModel<DatabaseIntent, DatabaseState, DatabaseEffect>(DatabaseState()) {
    internal val mcpDatabase = McpDatabase(profileStore, credentialStore)

    private fun revoke(profileId: String) {
        mcpDatabase.revoke(profileId)
        updateState { copy(mcpAccess = mcpAccess - profileId) }
    }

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

    private fun share(intent: DatabaseIntent.ShareWithMcp) {
        val profile = intent.profile
        val access = intent.access
        if (access == null) {
            revoke(profile.id)
        } else if (profile in currentState.profiles && profile.canShare() &&
            (!access.writes || (!profile.readOnly && profile.dialect == DatabaseDialect.POSTGRESQL))
        ) {
            mcpDatabase.share(profile, access)
            updateState { copy(mcpAccess = mcpAccess + (profile.id to access)) }
        }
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
        when (intent) {
            is DatabaseIntent.ShareWithMcp -> {
                share(intent)
            }

            is SqlIntent -> {
                handleSql(intent)
            }

            DatabaseIntent.LoadProfiles -> {
                loadProfiles()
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
                updateState { copy(schemaFilter = intent.filter) }
            }

            is DatabaseIntent.UpdateQuery -> {
                updateState { copy(query = intent.query, panelProfileId = panelProfileId ?: selectedProfileId) }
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
                previewTable(intent.schema, intent.table)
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
                cancelOperation()
            }

            DatabaseIntent.ClearResult -> {
                if (!currentState.isBusy) {
                    updateState {
                        copy(
                            result = null,
                            run = null,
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
                currentState.mcpAccess.keys.forEach(::revoke)
                val profiles = loaded.sortedBy { it.name.lowercase() }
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
                        profilesWithCredential = cachedCredentials,
                        profilesLoaded = true,
                        isLoadingProfiles = false,
                        error = null,
                        isAuthError = false,
                    ).withStarter()
                }
            }.onFailure(::fail)
    }

    private fun selectProfile(profileId: String) {
        if (currentState.profiles.none { it.id == profileId }) return
        updateState {
            copy(
                selectedProfileId = profileId,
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
                revoke(profile.id)
                when {
                    credential != null -> credentialStore.put(profile.id, credential)
                    clearCredential -> credentialStore.remove(profile.id)
                }
                val updatedCredentials =
                    when {
                        credential != null -> currentState.profilesWithCredential + profile.id
                        clearCredential -> currentState.profilesWithCredential - profile.id
                        else -> currentState.profilesWithCredential
                    }
                updateState {
                    copy(
                        profiles = profiles,
                        selectedProfileId = profile.id,
                        profilesWithCredential = updatedCredentials,
                        schemasByProfileId = schemasByProfileId - profile.id,
                        loads = loads - profile.id,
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
                revoke(profileId)
                credentialStore.remove(profileId)
                updateState {
                    val nextSelected =
                        if (selectedProfileId == profileId) profiles.firstOrNull()?.id else selectedProfileId
                    copy(
                        profiles = profiles,
                        selectedProfileId = nextSelected,
                        profilesWithCredential = profilesWithCredential - profileId,
                        schemasByProfileId = schemasByProfileId - profileId,
                        loads = loads - profileId,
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
        startOperation(
            operation = DatabaseOperation.TESTING,
            profile = profile,
            retryAction = PendingDatabaseAction.TEST,
        ) {
            val info = executionService.testConnection(profile, approvedCredential(profile))
            currentCoroutineContext().ensureActive()
            updateState {
                copy(connectionInfoByProfileId = connectionInfoByProfileId + (profile.id to info))
            }
            emitEffect(DatabaseEffect.ShowMessage("Connected to ${info.productName} ${info.productVersion}"))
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
                credential != null -> credential
                useEmptyCredential -> DatabaseCredential.Empty
                else -> credentialFor(profile.id)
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
                    val info =
                        executionService.testConnection(
                            profile,
                            approvedCredential(profile, effectiveCredential),
                        )
                    currentCoroutineContext().ensureActive()
                    updateState { copy(dialogTestState = ConnectionTestState.Success(info)) }
                } catch (_: CancellationException) {
                    if (generation == operationGeneration) {
                        updateState { copy(dialogTestState = ConnectionTestState.Idle) }
                    }
                } catch (error: Exception) {
                    if (generation != operationGeneration) return@launch
                    val message = error.message?.takeIf { it.isNotBlank() } ?: "Connection test failed"
                    updateState { copy(dialogTestState = ConnectionTestState.Failure(message)) }
                } finally {
                    if (operationGeneration == generation) {
                        updateState { copy(operation = DatabaseOperation.IDLE) }
                    }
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
            val schemas = executionService.introspect(profile, approvedCredential(profile), includeSystem)
            currentCoroutineContext().ensureActive()
            updateState {
                copy(
                    schemasByProfileId = schemasByProfileId + (profile.id to schemas),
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

    private suspend fun handleSql(intent: SqlIntent) {
        when (intent) {
            is SqlIntent.BindPanel -> {
                val target = currentState.profiles.firstOrNull { it.id == intent.id } ?: return
                updateState {
                    copy(
                        query = if (panelProfileId == null) target.dialect.starter() else query,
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

            SqlIntent.CancelReview -> {
                updateState { copy(review = null) }
            }

            SqlIntent.Pin -> {
                val result = currentState.result ?: return
                val run = currentState.run ?: return
                if (currentState.pinned != null) return
                if (result.canPin()) {
                    updateState { copy(pinned = PinnedResult(run, result), showPinned = true) }
                } else {
                    emitEffect(DatabaseEffect.ShowMessage("Result exceeds the 16 MiB pin budget. Lower the row limit."))
                }
            }

            SqlIntent.Unpin -> {
                updateState { copy(pinned = null, showPinned = false) }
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

            is SqlIntent.CloseOwner -> {
                if (currentState.transaction?.token == intent.token) {
                    cancelOperation()
                    sessions?.abort()
                    updateState { copy(transaction = null, review = null) }
                    emitEffect(DatabaseEffect.ShowMessage("Console closed. Transaction rolled back."))
                }
            }

            is SqlIntent.EditCell -> {
                editCell(intent)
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
        if (review.explain && !review.profile.dialect.isSql) {
            emitEffect(DatabaseEffect.ShowMessage("Explain requires a SQL connection."))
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
            copy(query = choice.sql, selectedProfileId = profile.id, panelProfileId = profile.id, panelSchema = schema)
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
        val tx = SqlTransaction(UUID.randomUUID().toString(), intent.uri, profile.id)
        updateState { copy(selectedProfileId = profile.id) }
        startOperation(DatabaseOperation.TRANSACTION, profile, PendingDatabaseAction.TEST) {
            service.begin(profile, approvedCredential(profile), tx.token)
            currentCoroutineContext().ensureActive()
            updateState { copy(transaction = tx, selectedProfileId = profile.id) }
        }
    }

    private fun finishTransaction(intent: SqlIntent.Finish) {
        val tx = currentState.transaction ?: return
        if (currentState.isBusy || tx.token != intent.token) return
        val service = sessions ?: return
        val profile = resolveProfileOrFail(tx.profileId) ?: return
        startOperation(DatabaseOperation.TRANSACTION, profile, PendingDatabaseAction.TEST) {
            service.finish(tx.token, intent.commit)
            updateState { copy(transaction = null) }
            emitEffect(
                DatabaseEffect.ShowMessage(if (intent.commit) "Transaction committed" else "Transaction rolled back"),
            )
        }
    }

    private suspend fun editCell(intent: SqlIntent.EditCell) {
        val tx = currentState.transaction ?: return
        val run = currentState.run ?: return
        val result = currentState.result ?: return
        if (currentState.isBusy || currentState.showPinned || run.transaction != tx.token ||
            run.id != intent.runId || run.table == null || intent.column !in 0 until result.columns.size - 2
        ) {
            return
        }
        val row = result.rows.getOrNull(intent.row) ?: return
        val profile = resolveProfileOrFail(tx.profileId) ?: return
        val values =
            mapOf(
                "value" to intent.value,
                "row_id" to (row[row.size - 2] ?: return),
                "version" to (row.last() ?: return),
            )
        runSqlStatement(profile, run.updateSql(result, intent.column), true, values = values, edit = true)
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

    private suspend fun previewTable(
        schema: DatabaseSchema,
        table: DatabaseTable,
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
        updateState { copy(query = sql, panelProfileId = profile.id, panelSchema = null) }
        runSqlStatement(profile, sql, recordInHistory = true, table = target.takeIf { editable })
    }

    private suspend fun inspectTableDdl(
        schema: DatabaseSchema,
        table: DatabaseTable,
    ) {
        if (currentState.isBusy) return
        val profile = selectedProfileOrFail() ?: return
        if (!profile.dialect.isSql) return
        val sql = profile.dialect.showDdlQuery(schema, table)
        updateState { copy(query = sql, panelProfileId = profile.id, panelSchema = null) }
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
        edit: Boolean = false,
        schema: String? = null,
    ) {
        val tx = currentState.transaction
        if (tx != null && tx.profileId != profile.id) {
            emitEffect(DatabaseEffect.ShowMessage("Finish the transaction before switching connections."))
            return
        }
        lastRetrySql = sql.takeIf { values.isEmpty() && tx == null }
        val context = QueryContext(profile.id, profile.name, rowLimit, explain = !recordInHistory)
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
                history = recent,
                queryHistory = recent.map { it.choice.sql.trim() },
                showPinned = false,
            )
        }
        emitEffect(DatabaseEffect.OpenQueryResults)
        startOperation(DatabaseOperation.EXECUTING, profile, PendingDatabaseAction.EXECUTE_QUERY) {
            val result =
                if (tx == null && values.isEmpty()) {
                    executionService.execute(profile, approvedCredential(profile), sql, rowLimit)
                } else {
                    checkNotNull(
                        sessions,
                    ).executeCommand(
                        effective,
                        if (tx == null) approvedCredential(effective) else DatabaseCredential.Empty,
                        SqlCommand(sql, values, tx?.token, edit),
                        rowLimit,
                    )
                }
            currentCoroutineContext().ensureActive()
            updateState { finishRun("Done").copy(result = result) }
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
        revoke(profileId)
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
        updateState { copy(operation = operation, error = null, isAuthError = false) }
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
                        updateState { copy(operation = DatabaseOperation.IDLE) }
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
        val aborted = (operation == DatabaseOperation.TRANSACTION || query) && currentState.transaction != null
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
                error =
                    when {
                        aborted -> "Manual session closed. Check transaction outcome. $message"
                        selected -> message
                        else -> "${profile.name} · $message"
                    },
                transaction = if (aborted) null else transaction,
                loads =
                    if (operation == DatabaseOperation.INTROSPECTING && profile.id in loads) {
                        loads + (profile.id to loads.getValue(profile.id).copy(stale = true))
                    } else {
                        loads
                    },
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
            (query && currentState.transaction != null) || currentState.operation == DatabaseOperation.TRANSACTION
        if (abort) sessions?.abort()
        if (query) updateState { finishRun("Stopped") }
        updateState {
            copy(
                operation = DatabaseOperation.IDLE,
                transaction = if (abort) null else transaction,
                error = if (abort) "Manual session closed. Check transaction outcome." else error,
                queryStopped = queryStopped || operation == DatabaseOperation.EXECUTING,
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
        if (credential.hasPassword && profile.sslMode != DatabaseSslMode.VERIFY_FULL &&
            profile.host.lowercase() !in setOf("localhost", "127.0.0.1", "::1", "[::1]")
        ) {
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

                DatabaseDialect.STARROCKS -> {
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
