package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.plugins.javascript.JavaScriptProjects
import su.kidoz.jetaprog.plugins.javascript.JavaScriptTypeScriptPlugin
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig

/** JS and TS documents belonging to the same project share a TypeScript process. */
internal fun javaScriptServers(
    workspace: String,
    registry: LanguageRegistry,
    idleMillis: StateFlow<Long>,
): ProjectLanguageServers<String> {
    val server = JavaScriptTypeScriptPlugin.LANGUAGE_SERVER_NAME
    val config =
        LspServerConfig(
            name = server,
            languageId = "typescript",
            command = listOf(server, "--stdio"),
            languageIdOverrides = mapOf("tsx" to "typescriptreact", "jsx" to "javascriptreact"),
        )
    return ProjectLanguageServers(
        registry = registry,
        idleMillis = idleMillis,
        languages = listOf("typescript", "javascript"),
        rootOf = { it },
        resolveDocument = { path, _ -> withContext(Dispatchers.IO) { JavaScriptProjects.root(workspace, path) } },
        configurations = { listOf(config) },
    )
}
