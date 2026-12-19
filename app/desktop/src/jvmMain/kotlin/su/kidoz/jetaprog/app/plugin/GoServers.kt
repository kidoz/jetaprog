package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.plugins.go.GoPlugin
import su.kidoz.jetaprog.plugins.go.GoRoots
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import java.io.File

/** Only open Go source buffers hold a gopls process. */
internal fun goServers(
    workspace: String,
    registry: LanguageRegistry,
    idleMillis: StateFlow<Long>,
): ProjectLanguageServers<GoRoots> {
    val server = GoPlugin.LANGUAGE_SERVER_NAME
    val launchers by lazy { goServerLaunchers(System.getenv(), System.getProperty("user.home")) }
    return ProjectLanguageServers(
        registry = registry,
        idleMillis = idleMillis,
        languages = listOf("go"),
        rootOf = GoRoots::serverRoot,
        resolveDocument = { path, _ -> withContext(Dispatchers.IO) { GoRoots.resolve(workspace, path) } },
        configurations = { roots ->
            launchers.map { executable ->
                LspServerConfig(
                    name = server,
                    languageId = "go",
                    command = listOf(executable, "serve"),
                    environment = mapOf("GOWORK" to roots.goWork),
                )
            }
        },
    )
}

/** Desktop launches may omit Go's install directory from PATH. Try PATH first. */
internal fun goServerLaunchers(
    environment: Map<String, String>,
    home: String,
): List<String> {
    val server = GoPlugin.LANGUAGE_SERVER_NAME
    val goPath = environment["GOPATH"]?.substringBefore(File.pathSeparator)?.takeIf { it.isNotBlank() }
    val bin =
        environment["GOBIN"]?.takeIf { it.isNotBlank() }?.let(::File)
            ?: (goPath?.let(::File) ?: File(home, "go")).resolve("bin")
    val binary = bin.resolve(if (File.separatorChar == '\\') "$server.exe" else server)
    return if (binary.isAbsolute && binary.isFile &&
        binary.canExecute()
    ) {
        listOf(server, binary.path)
    } else {
        listOf(server)
    }
}
