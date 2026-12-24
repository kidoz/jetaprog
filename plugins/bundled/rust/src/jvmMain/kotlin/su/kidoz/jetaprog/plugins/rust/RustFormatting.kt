package su.kidoz.jetaprog.plugins.rust

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.cargo.CargoMetadata
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import java.io.File

/** Format the editor snapshot over stdin. Never write the file or its child modules. */
internal suspend fun ProcessExecutor.rustFormatting(
    workspace: String,
    document: TextDocument,
    options: FormattingOptions,
): List<TextEdit> {
    val source = document.getText()
    val uri = document.uri.value
    val formatted =
        withContext(Dispatchers.IO) {
            val root = File(workspace).canonicalFile
            val path = File(uri.filePath()).canonicalFile
            if (!path.startsWith(root)) return@withContext null
            val crate = RustProjects.packageRoot(root.path, path.path)
            val edition = crate?.let { cargoEdition(it) } ?: "2021"
            val config =
                ProcessConfig(
                    command = listOf("rustfmt", "--emit", "stdout", "--edition", edition),
                    workingDirectory = path.parentFile.takeIf { it.isDirectory }?.path ?: root.path,
                    standardInput = source,
                    timeoutMillis = 15000,
                )
            executeRaw(config).getOrNull()?.takeIf { it.isSuccess }?.stdout
        } ?: return emptyList()
    if (source.isNotBlank() && formatted.isBlank()) return emptyList()
    val output = if (options.insertFinalNewline) formatted else formatted.trimEnd('\n', '\r')
    if (output == source || source != document.getText()) return emptyList()
    return listOf(TextEdit(TextRange(TextPosition.Zero, document.positionAt(source.length)), output))
}

private suspend fun ProcessExecutor.cargoEdition(crate: String): String? =
    try {
        CargoMetadata
            .load(this, crate)
            .crates
            .firstOrNull {
                File(it.manifest).canonicalFile.parentFile == File(crate)
            }?.edition
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // An incomplete manifest should not prevent standalone formatting.
        null
    }
