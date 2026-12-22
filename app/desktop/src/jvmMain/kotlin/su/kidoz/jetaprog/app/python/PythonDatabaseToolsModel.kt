package su.kidoz.jetaprog.app.python

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import su.kidoz.jetaprog.configuration.DotEnv
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import java.io.File

@Immutable
internal data class PythonDbToolsState(
    val databaseUrl: String = "",
    val alembicWorkingDir: String = "",
    val revisionMessage: String = "",
    val totalRevisions: Int = 0,
    val headIds: List<String> = emptyList(),
    val headFiles: Map<String, AlembicMigrationFile> = emptyMap(),
    val multipleHeads: Boolean = false,
    val output: String = "",
    val busy: Boolean = false,
    val message: String? = null,
) : State

internal sealed interface PythonDbToolsIntent : Intent {
    data class UrlChange(
        val value: String,
    ) : PythonDbToolsIntent

    data class AlembicDirChange(
        val value: String,
    ) : PythonDbToolsIntent

    data class RevisionMessageChange(
        val value: String,
    ) : PythonDbToolsIntent

    data object LoadFromDotEnv : PythonDbToolsIntent

    data object OpenDatabaseTool : PythonDbToolsIntent

    data object RefreshAlembic : PythonDbToolsIntent

    data class CaptureAlembic(
        val label: String,
        val args: List<String>,
    ) : PythonDbToolsIntent

    data object UpgradeHead : PythonDbToolsIntent

    data object DowngradeOne : PythonDbToolsIntent

    data object AutogenerateRevision : PythonDbToolsIntent

    data class OpenRevisionFile(
        val revisionId: String,
    ) : PythonDbToolsIntent
}

internal class PythonDatabaseToolsModel(
    private val root: String,
    private val runAlembicCapture: suspend (args: List<String>, workingDir: String) -> String,
    private val launchAlembic: (args: List<String>, workingDir: String, databaseUrl: String) -> Unit,
    private val openDatabaseProfile: (DatabaseConnectionProfile, DatabaseCredential) -> Unit,
    private val openFileAt: (String, Int) -> Unit,
) : MviViewModel<PythonDbToolsIntent, PythonDbToolsState, Effect>(PythonDbToolsState()) {
    init {
        dispatch(PythonDbToolsIntent.LoadFromDotEnv)
        dispatch(PythonDbToolsIntent.RefreshAlembic)
    }

    override suspend fun handleIntent(intent: PythonDbToolsIntent) {
        when (intent) {
            is PythonDbToolsIntent.UrlChange -> {
                updateState { copy(databaseUrl = intent.value) }
            }

            is PythonDbToolsIntent.AlembicDirChange -> {
                updateState { copy(alembicWorkingDir = intent.value) }
            }

            is PythonDbToolsIntent.RevisionMessageChange -> {
                updateState { copy(revisionMessage = intent.value) }
            }

            PythonDbToolsIntent.LoadFromDotEnv -> {
                val envUrl =
                    withContext(Dispatchers.IO) {
                        val candidates =
                            listOfNotNull(
                                File(currentState.alembicWorkingDir.takeIf { it.isNotBlank() } ?: root, ".env"),
                                File(root, ".env"),
                            ).firstOrNull { it.isFile }
                        candidates?.let { DotEnv.readFile(it)["DATABASE_URL"] }
                    }
                if (envUrl != null) {
                    updateState { copy(databaseUrl = envUrl, message = "Loaded DATABASE_URL from .env") }
                }
            }

            PythonDbToolsIntent.OpenDatabaseTool -> {
                val raw = currentState.databaseUrl.trim()
                if (raw.isBlank()) {
                    updateState { copy(message = "Enter or load a DATABASE_URL first") }
                    return
                }
                val parsed = parseDatabaseUrl(raw)
                if (parsed == null) {
                    updateState {
                        copy(
                            message =
                                "Unsupported DATABASE_URL scheme for DB tool " +
                                    "(PostgreSQL and MySQL/StarRocks URLs supported).",
                        )
                    }
                    return
                }
                val (profile, credential) = databaseProfileFor(parsed)
                openDatabaseProfile(profile, credential)
                updateState {
                    copy(
                        message = "Saved connection profile in Database tool: ${parsed.host}:${parsed.port}",
                    )
                }
            }

            PythonDbToolsIntent.RefreshAlembic -> {
                val (dir, summary) =
                    withContext(Dispatchers.IO) {
                        val workingDir = currentState.alembicWorkingDir.takeIf { it.isNotBlank() } ?: root
                        val iniDir = findAlembicIniDir(workingDir) ?: findAlembicIniDir(root)
                        val baseDir = iniDir ?: File(workingDir)
                        val versionFiles =
                            baseDir
                                .walkTopDown()
                                .maxDepth(4)
                                .filter { f ->
                                    if (f.isDirectory) {
                                        f.name !in setOf(".git", ".venv", "venv", "__pycache__")
                                    } else {
                                        f.extension == "py" && f.name != "__init__.py" &&
                                            (
                                                "versions" in f.parentFile?.name.orEmpty() ||
                                                    "migrations" in f.parentFile?.name.orEmpty()
                                            )
                                    }
                                }.toList()
                        val contents =
                            versionFiles.associate {
                                it.absolutePath to
                                    runCatching { it.readText() }.getOrDefault("")
                            }
                        baseDir.path to analyzeAlembicRevisions(contents)
                    }
                updateState {
                    copy(
                        alembicWorkingDir = dir,
                        totalRevisions = summary.totalRevisions,
                        headIds = summary.headIds,
                        headFiles = summary.filesByHead,
                        multipleHeads = summary.hasMultipleHeads,
                    )
                }
            }

            is PythonDbToolsIntent.CaptureAlembic -> {
                val workingDir = currentState.alembicWorkingDir.ifBlank { root }
                if (currentState.busy) return
                viewModelScope.launch {
                    updateState { copy(busy = true, message = "Running alembic ${intent.label}…") }
                    try {
                        val result = runAlembicCapture(intent.args, workingDir)
                        updateState {
                            copy(
                                busy = false,
                                output = result,
                                message = "alembic ${intent.label} finished",
                            )
                        }
                    } catch (error: Exception) {
                        updateState { copy(busy = false, message = "alembic failed: ${error.message}") }
                    }
                }
            }

            PythonDbToolsIntent.UpgradeHead -> {
                val workingDir = currentState.alembicWorkingDir.ifBlank { root }
                launchAlembic(listOf("upgrade", "head"), workingDir, currentState.databaseUrl)
                updateState { copy(message = "Launched alembic upgrade head") }
            }

            PythonDbToolsIntent.DowngradeOne -> {
                val workingDir = currentState.alembicWorkingDir.ifBlank { root }
                launchAlembic(listOf("downgrade", "-1"), workingDir, currentState.databaseUrl)
                updateState { copy(message = "Launched alembic downgrade -1") }
            }

            PythonDbToolsIntent.AutogenerateRevision -> {
                val msg = currentState.revisionMessage.trim()
                if (msg.isEmpty()) {
                    updateState { copy(message = "Enter a migration message for autogenerate") }
                    return
                }
                val workingDir = currentState.alembicWorkingDir.ifBlank { root }
                launchAlembic(listOf("revision", "--autogenerate", "-m", msg), workingDir, currentState.databaseUrl)
                updateState { copy(revisionMessage = "", message = "Launched autogenerate revision: $msg") }
            }

            is PythonDbToolsIntent.OpenRevisionFile -> {
                currentState.headFiles[intent.revisionId]?.let { file -> openFileAt(file.path, file.line + 1) }
            }
        }
    }

    private fun findAlembicIniDir(start: String): File? {
        var dir = File(start)
        if (dir.isFile) dir = dir.parentFile ?: return null
        repeat(5) {
            if (File(dir, "alembic.ini").isFile) return dir
            dir = dir.parentFile ?: return null
        }
        return null
    }
}
