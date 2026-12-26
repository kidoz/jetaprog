package su.kidoz.jetaprog.plugins.infrastructure

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.LanguageDiagnostic
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Module-local suggestions, an optional project server and explicit validation of saved files. */
public class TerraformPlugin(
    private val buffers: () -> Map<String, String>,
    private val startServers: () -> Job?,
    private val runValidation: suspend (String) -> String?,
    private val publish: (String, List<LanguageDiagnostic>) -> Unit,
) : BasePlugin(descriptor()) {
    private var servers: Job? = null
    private var published = emptySet<String>()
    private val lock = Mutex()

    override suspend fun onActivate() {
        val selector =
            DocumentSelector(languages = listOf(LanguageId.TERRAFORM, LanguageId.TERRAFORM_VARS), scheme = "file")
        val provider =
            CompletionProvider { document, position, _ ->
                val file = File(document.uri.value.filePath())
                val root = context.workspace.rootPath ?: return@CompletionProvider null
                val text = document.getText()
                val cursor =
                    TerraformCursor(
                        text,
                        document.offsetAt(position),
                        position,
                        document.languageId == LanguageId.TERRAFORM_VARS,
                    )
                val reader = ModuleReader(File(root), buffers() + (file.path to text))
                cursor.complete(reader.load(file.parentFile ?: return@CompletionProvider null, cursor.traversal))
            }
        context.subscriptions.add(context.languages.registerCompletionProvider(selector, provider, listOf('.', '[')))
        context.subscriptions.add(context.commands.registerCommand(VALIDATE) { lock.withLock { validate() } })
        context.subscriptions.add(
            context.editor.onDidChangeTextDocument { event ->
                val name = event.document.fileName
                if (File(name).isConfig() || name.endsWith(".tfvars")) lock.withLock { clear() }
            },
        )
        servers = startServers()
    }

    override suspend fun onDeactivate() {
        servers?.cancelAndJoin()
        servers = null
        clear()
    }

    private fun clear() {
        published.forEach { publish(it, emptyList()) }
        published = emptySet()
    }

    private suspend fun validate() {
        val document = context.editor.activeEditor?.document
        val root = context.workspace.rootPath
        val file =
            document
                ?.uri
                ?.value
                ?.takeIf { it.startsWith("file:") }
                ?.let { File(it.filePath()) }
        val directory = file?.parentFile
        val notify = context.notifications
        if (directory == null || root == null || (!file.isConfig() && !file.name.endsWith(".tfvars")) ||
            !directory.canonicalFile.startsWith(File(root).canonicalFile)
        ) {
            notify.showWarningMessage("Open a Terraform configuration in this workspace.")
            return
        }
        clear()

        fun dirty() = buffers().keys.any { File(it).parentFile == directory }
        if (dirty()) {
            notify.showWarningMessage("Save the Terraform files in this module before validating.")
            return
        }
        val files = snapshot(directory)
        if (files.isNullOrEmpty()) {
            notify.showWarningMessage("No readable Terraform module in this directory.")
            return
        }
        val result = runValidation(directory.path)?.let { validation(it, directory, files) }
        if (result == null) {
            notify.showErrorMessage(
                "Terraform validation failed to run. Check workspace trust, the Terraform CLI and module initialization.",
            )
            return
        }
        if (dirty() || snapshot(directory) != files) {
            notify.showWarningMessage("Module changed during validation. Run validation again.")
            return
        }
        published = result.diagnostics.keys
        result.diagnostics.forEach(publish)
        val summary =
            result.messages
                .distinct()
                .take(3)
                .joinToString("\n")
        when {
            !result.valid -> notify.showErrorMessage(summary.ifEmpty { "Terraform validation failed." })
            summary.isNotEmpty() -> notify.showWarningMessage(summary)
            else -> notify.showInformationMessage("Terraform configuration is valid.")
        }
    }

    private suspend fun snapshot(directory: File): Map<String, String>? =
        withContext(Dispatchers.IO) {
            try {
                val files =
                    directory.listFiles()?.filter {
                        it.isConfig() || it.name == ".terraform.lock.hcl" ||
                            it.name.endsWith(".tfvars")
                    }
                        ?: return@withContext null
                if (files.none { it.isConfig() } || files.any { Files.isSymbolicLink(it.toPath()) || !it.isFile } ||
                    files.sumOf { it.length() } > 16_000_000L
                ) {
                    return@withContext null
                }
                files.associate { it.name to it.readText() }
            } catch (_: IOException) {
                null
            }
        }

    public companion object {
        private const val VALIDATE = "terraform.validate"

        /** Passive activation metadata for the desktop plugin catalog. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = "su.kidoz.jetaprog.terraform",
                name = "Terraform",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Module completion, terraform-ls and saved configuration validation",
                activationEvents = listOf("onLanguage:terraform", "onLanguage:terraform-vars", "onCommand:$VALIDATE"),
                contributes =
                    Contributions(
                        commands = listOf(CommandContribution(VALIDATE, "Validate Module", "Terraform")),
                    ),
            )
    }
}
