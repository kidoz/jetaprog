package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.rust.RustPlugin
import su.kidoz.jetaprog.plugins.rust.RustProjects
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import java.io.File

internal data class RustRoot(
    val crate: String,
    val workspace: String = crate,
)

/** Share one analyzer across member crates while keeping unrelated Cargo projects separate. */
internal fun rustServers(
    workspace: String,
    registry: LanguageRegistry,
    idleMillis: StateFlow<Long>,
    executor: ProcessExecutor,
): ProjectLanguageServers<RustRoot> {
    val server = RustPlugin.DEFAULT_COMMAND
    val config = LspServerConfig(name = server, languageId = "rust", command = listOf(server))
    return ProjectLanguageServers(
        registry = registry,
        idleMillis = idleMillis,
        languages = listOf("rust"),
        rootOf = RustRoot::workspace,
        lookupKey = RustRoot::crate,
        resolveDocument = { path, known -> rustServerRoot(workspace, path, executor, known) },
        configurations = { listOf(config) },
    )
}

/** Cargo resolves workspace membership, including globs, exclusions and explicit workspace paths. */
internal suspend fun rustServerRoot(
    workspace: String,
    path: String,
    executor: ProcessExecutor,
    known: Map<String, RustRoot> = emptyMap(),
): RustRoot =
    withContext(Dispatchers.IO) {
        val base = File(workspace).absoluteFile.normalize()
        val file = File(path).absoluteFile.normalize()
        if (!file.toPath().startsWith(base.toPath())) return@withContext RustRoot(file.parent)
        val crate = RustProjects.packageRoot(base.path, file.path) ?: return@withContext RustRoot(base.path)
        if (crate == base.path) return@withContext RustRoot(crate)
        known[crate]?.let { return@withContext it }
        val lookup =
            ProcessConfig(
                command = listOf("cargo", "locate-project", "--workspace", "--offline", "--message-format", "plain"),
                workingDirectory = crate,
                timeoutMillis = 5000,
            )
        val manifest =
            executor
                .executeRaw(lookup)
                .getOrNull()
                ?.takeIf { it.isSuccess }
                ?.stdout
                ?.trim()
                ?.let { File(it).normalize() }
        if (manifest != null && manifest.name == "Cargo.toml" &&
            manifest.toPath().startsWith(base.toPath()) && manifest.isFile
        ) {
            RustRoot(crate, manifest.parent)
        } else {
            RustRoot(crate)
        }
    }
