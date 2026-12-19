package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.plugins.meson.MesonProjects
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import su.kidoz.jetaprog.plugins.vala.ValaPlugin
import java.io.File

/** Vala source and API bindings in a Meson project share a language server. */
internal fun valaServers(
    workspace: String,
    registry: LanguageRegistry,
    idleMillis: StateFlow<Long>,
): ProjectLanguageServers<String> {
    val base = File(workspace).absoluteFile.normalize()
    val candidates =
        listOf(ValaPlugin.DEFAULT_COMMAND, ValaPlugin.ALTERNATIVE_COMMAND).map { command ->
            LspServerConfig(
                name = command,
                languageId = "vala",
                command = listOf(command),
                languageIdOverrides = mapOf("vapi" to "vala"),
                requiresShutdownParams = true,
            )
        }
    return ProjectLanguageServers(
        registry = registry,
        idleMillis = idleMillis,
        languages = listOf("vala", "vapi"),
        rootOf = { it },
        resolveDocument = { path, _ ->
            withContext(Dispatchers.IO) {
                val file = File(path).absoluteFile.normalize()
                if (file.toPath().startsWith(base.toPath())) {
                    MesonProjects.resolve(workspace, path)?.rootPath ?: base.path
                } else {
                    file.parent
                }
            }
        },
        configurations = { candidates },
    )
}
