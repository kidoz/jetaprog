package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.database.MIGRATION_FOLDER
import su.kidoz.jetaprog.app.database.migrationFilename
import su.kidoz.jetaprog.app.database.saveMigration
import su.kidoz.jetaprog.app.database.saveProjectMigration
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private fun chooseMigration(name: String): File? {
    val dialog = FileDialog(null as Frame?, "Save migration SQL", FileDialog.SAVE)
    return try {
        dialog.file = name
        dialog.isVisible = true
        dialog.file?.let {
            val file = File(dialog.directory, it)
            if (file.extension.isEmpty()) File(dialog.directory, "$it.sql") else file
        }
    } finally {
        dialog.dispose()
    }
}

internal class MigrationNaming {
    var version by mutableStateOf(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")))
    var description by mutableStateOf("schema_change")
}

@Composable
internal fun MigrationExport(
    sql: String,
    enabled: Boolean,
    naming: MigrationNaming,
    reverse: Boolean = false,
    project: String? = null,
    choose: (String) -> File? = ::chooseMigration,
) {
    val colors = LocalIntelliJColors.current
    val scope = rememberCoroutineScope()
    val filename = migrationFilename(naming.version, naming.description, reverse)
    var busy by remember { mutableStateOf(false) }
    var result by remember(sql, filename) { mutableStateOf<String?>(null) }
    val canSave = enabled && !busy && filename != null && sql.isNotBlank()

    fun save(
        label: String,
        write: suspend () -> Unit,
    ) {
        busy = true
        scope.launch {
            try {
                write()
                result = "Saved $label"
            } catch (_: FileAlreadyExistsException) {
                result = "File exists. Choose another version or filename."
            } catch (_: IOException) {
                result = "Could not save SQL. Check the folder and available space."
            } catch (issue: IllegalArgumentException) {
                result = issue.message ?: "Choose a .sql file."
            } finally {
                busy = false
            }
        }
    }

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        IntelliJTextField(
            naming.version,
            { naming.version = it },
            Modifier.weight(1f),
            label = "Version",
            enabled = !busy,
        )
        IntelliJTextField(
            naming.description,
            { naming.description = it },
            Modifier.weight(1f),
            label = "Migration name",
            enabled = !busy,
        )
        IntelliJButton("Save SQL…", {
            val file = filename?.let(choose) ?: return@IntelliJButton
            save(file.name) { saveMigration(file, sql) }
        }, enabled = canSave)
        if (project != null) {
            IntelliJButton("Save to project", {
                val name = filename ?: return@IntelliJButton
                save("$MIGRATION_FOLDER/$name") { saveProjectMigration(File(project), name, sql) }
            }, enabled = canSave)
        }
    }
    Text(
        result ?: filename ?: "Use 1–20 version digits and 1–64 letters, digits or underscores for the name.",
        color = if (filename == null || result?.startsWith("Saved ") == false) colors.warning else colors.textSecondary,
    )
}
