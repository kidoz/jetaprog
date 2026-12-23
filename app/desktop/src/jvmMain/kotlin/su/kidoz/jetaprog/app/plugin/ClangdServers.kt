package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.cfamily.CFamilyProject
import su.kidoz.jetaprog.plugins.cfamily.CFamilyToolOptions
import su.kidoz.jetaprog.plugins.cfamily.ClangdHost
import su.kidoz.jetaprog.plugins.support.LanguageRegistry

/** One observer per session, shared until the last C or C++ plugin unloads. */
internal class ClangdServers(
    private val scope: CoroutineScope,
    workspace: String,
    private val registry: LanguageRegistry,
    idleMillis: StateFlow<Long>,
    private val beforeResolve: suspend () -> Unit = {},
    private val toolOptions: () -> CFamilyToolOptions = { CFamilyToolOptions() },
) : ClangdHost {
    private val lock = Mutex()
    private val users = MutableStateFlow(emptySet<String>())
    private var observer: Job? = null
    private val servers =
        ProjectLanguageServers<CFamilyProject>(
            registry = registry,
            idleMillis = idleMillis,
            languages = listOf("c", "cpp"),
            enabledLanguages = users,
            rootOf = CFamilyProject::root,
            resolveDocument = { path, _ ->
                withContext(Dispatchers.IO) { CFamilyProject.resolve(workspace, path, toolOptions()) }
            },
            configurations = { listOf(it.serverConfig()) },
        )

    override suspend fun attach(language: LanguageId) {
        lock.withLock {
            users.value += language.value
            if (observer == null) observer = servers.start(scope, beforeResolve)
        }
    }

    override suspend fun detach(language: LanguageId) {
        lock.withLock {
            users.value -= language.value
            if (users.value.isEmpty()) {
                observer?.cancelAndJoin()
                observer = null
            }
        }
    }

    override fun refresh() = servers.refresh()

    override fun isRunning(language: LanguageId): Boolean =
        language.value in users.value && registry.hasLspServer(language.value)
}
