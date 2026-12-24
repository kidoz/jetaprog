package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import java.io.File

/** The containing directory is the Terraform module boundary, including in a monorepo. */
internal fun terraformServers(
    workspace: String,
    executable: String,
    registry: LanguageRegistry,
    idleMillis: StateFlow<Long>,
): ProjectLanguageServers<String> =
    ProjectLanguageServers(
        registry = registry,
        idleMillis = idleMillis,
        languages = listOf("terraform", "terraform-vars"),
        rootOf = { it },
        resolveDocument = { path, _ ->
            withContext(Dispatchers.IO) {
                val module = requireNotNull(File(path).canonicalFile.parentFile)
                require(module.startsWith(File(workspace).canonicalFile))
                module.path
            }
        },
        configurations = {
            // The server traces full didOpen and didChange payloads to stderr by default.
            val discard = if (File.separatorChar == '\\') "NUL" else "/dev/null"
            listOf(
                LspServerConfig(
                    name = "terraform-ls",
                    languageId = "terraform",
                    command = listOf(executable, "serve", "-log-file=$discard"),
                    environment = mapOf("CHECKPOINT_DISABLE" to "1"),
                ),
            )
        },
    )
