package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

internal fun migrationFilename(
    version: String,
    description: String,
    reverse: Boolean,
): String? {
    if (!version.matches(Regex("[0-9]{1,20}")) || !description.matches(Regex("[a-zA-Z0-9_]{1,64}"))) return null
    val prefix = if (reverse) "U" else "V"
    return "$prefix${version}__$description.sql"
}

internal suspend fun saveMigration(
    file: File,
    sql: String,
) {
    require(file.extension.equals("sql", ignoreCase = true) && sql.isNotBlank()) { "Choose a .sql file." }
    withContext(Dispatchers.IO) {
        val destination = file.toPath().toAbsolutePath()
        val temporary = Files.createTempFile(destination.parent, ".jetaprog-", ".part")
        try {
            Files.writeString(temporary, sql.trimEnd() + "\n")
            Files.move(temporary, destination)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}
