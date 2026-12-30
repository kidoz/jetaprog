package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.database.DatabaseDialect
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.MessageDigest

internal const val MIGRATION_HISTORY = "jetaprog_migration_history"
internal const val MIGRATION_FOLDER = "db/migration"

internal fun String.migrationDigest(): String =
    MessageDigest.getInstance("SHA-256").digest(encodeToByteArray()).toHexString()

internal fun migrationId(name: String): String = DatabaseDialect.POSTGRESQL.quoteIdentifier(name)

internal data class MigrationScript(
    val version: String,
    val name: String,
    val forward: String,
    val rollback: String?,
) {
    val file = "V${version}__$name.sql"
    val undoFile = "U${version}__$name.sql"
    val checksum = forward.migrationDigest()
}

private val scriptName = Regex("""([VU])([0-9]{1,20})__([A-Za-z0-9_]{1,64})\.sql""")
private const val MAX_BYTES = 256 * 1024

private fun readScript(path: Path): String {
    require(Files.isRegularFile(path, NOFOLLOW_LINKS)) { "Use regular migration files without links." }
    val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(MAX_BYTES + 1) }
    require(bytes.size <= MAX_BYTES) { "Migration files must be at most 256 KiB." }
    return bytes.decodeToString(throwOnInvalidSequence = true).replace("\r\n", "\n").trimEnd()
}

private fun projectFolder(root: File): Path {
    val dir = root.toPath().resolve(MIGRATION_FOLDER)
    require(!Files.isSymbolicLink(dir.parent) && !Files.isSymbolicLink(dir)) { "Use a project folder without links." }
    return dir
}

internal suspend fun saveProjectMigration(
    root: File,
    filename: String,
    sql: String,
) {
    require(scriptName.matches(filename)) { "Choose a versioned SQL filename." }
    require(sql.toByteArray().size <= MAX_BYTES) { "Project scripts cannot exceed 256 KiB." }
    withContext(Dispatchers.IO) {
        val dir = projectFolder(root)
        Files.createDirectories(dir)
        saveMigration(projectFolder(root).resolve(filename).toFile(), sql)
    }
}

/** Scan only direct children of the project's migration folder. Never run discovery as a background startup job. */
internal fun projectMigrations(root: File): List<MigrationScript> {
    val dir = projectFolder(root)
    if (Files.notExists(dir)) return emptyList()
    val files =
        Files.newDirectoryStream(dir).use { entries ->
            entries
                .asSequence()
                .filter { it.fileName.toString().endsWith(".sql", true) }
                .take(201)
                .toList()
        }
    require(files.size <= 200) { "Review at most 200 SQL files at a time." }
    var remaining = 4 * 1024 * 1024
    val groups =
        files.groupBy { path ->
            val match =
                requireNotNull(scriptName.matchEntire(path.fileName.toString())) {
                    "Use V<digits>__<name>.sql or U<digits>__<name>.sql in $MIGRATION_FOLDER."
                }
            match.groupValues[2].toBigInteger()
        }
    return groups.toSortedMap().map { (version, pair) ->
        val up =
            requireNotNull(pair.singleOrNull { it.fileName.toString().startsWith("V") }) {
                "Version $version needs exactly one forward file."
            }
        val parts = checkNotNull(scriptName.matchEntire(up.fileName.toString())).groupValues
        val undo = pair - listOf(up)
        val expected = "U" + up.fileName.toString().drop(1)
        require(undo.isEmpty() || undo.singleOrNull()?.fileName?.toString() == expected) {
            "Match the rollback filename to version $version."
        }
        val script = MigrationScript(parts[2], parts[3], readScript(up), undo.singleOrNull()?.let(::readScript))
        remaining -= script.forward.length + script.rollback.orEmpty().length
        require(remaining >= 0) { "Migration directory exceeds four million characters." }
        script
    }
}

internal data class MigrationStep(
    val table: String,
    val change: DesignChange,
    val sql: String,
    val reverse: String,
)

private const val IDENTIFIER = """"((?:[^"]|"")++)""""
private val target = "$IDENTIFIER\\.$IDENTIFIER"
private val createTable = Regex("""CREATE TABLE $target \("id" bigint PRIMARY KEY\);""")
private val addColumn = Regex("""ALTER TABLE $target ADD COLUMN $IDENTIFIER ([a-z0-9]+);""")
private val createIndex = Regex("""CREATE INDEX $IDENTIFIER ON $target \($IDENTIFIER\);""")
private val addKey =
    Regex(
        """ALTER TABLE $target ADD CONSTRAINT $IDENTIFIER FOREIGN KEY \($IDENTIFIER\) REFERENCES $target \($IDENTIFIER\);""",
    )
private val plainMigrationTypes = COLUMN_TYPES + listOf("smallint", "bytea")

private fun MatchResult.identifier(index: Int): String {
    val name = groupValues[index].replace("\"\"", "\"")
    require(name.isNotBlank() && name.toByteArray().size <= 63 && name.none(Char::isISOControl)) {
        "Invalid PostgreSQL identifier."
    }
    return name
}

private fun MatchResult.table(
    index: Int,
    schema: String,
): String {
    require(identifier(index) == schema) { "The script references another schema." }
    return identifier(index + 1).also { require(it != MIGRATION_HISTORY) { "The history table is reserved." } }
}

private fun parseStep(
    sql: String,
    schema: String,
): MigrationStep {
    val prefix = migrationId(schema)
    createTable.matchEntire(sql)?.let {
        val table = it.table(1, schema)
        val change = DesignChange(DesignAction.TABLE, table)
        return MigrationStep(table, change, sql, "DROP TABLE $prefix.${migrationId(table)};")
    }
    addColumn.matchEntire(sql)?.let {
        val table = it.table(1, schema)
        val name = it.identifier(3)
        val type = it.groupValues[4]
        require(type in plainMigrationTypes) { "Unsupported column type." }
        val change = DesignChange(DesignAction.COLUMN, name, type = type)
        val undo = "ALTER TABLE $prefix.${migrationId(table)} DROP COLUMN ${migrationId(name)};"
        return MigrationStep(table, change, sql, undo)
    }
    createIndex.matchEntire(sql)?.let {
        val name = it.identifier(1)
        require(name != MIGRATION_HISTORY) { "The history name is reserved." }
        val change = DesignChange(DesignAction.INDEX, name, it.identifier(4))
        return MigrationStep(it.table(2, schema), change, sql, "DROP INDEX $prefix.${migrationId(name)};")
    }
    addKey.matchEntire(sql)?.let {
        val table = it.table(1, schema)
        val name = it.identifier(3)
        val change =
            DesignChange(
                DesignAction.REFERENCE,
                name,
                it.identifier(4),
                parent = it.table(5, schema),
                key = it.identifier(7),
            )
        val undo = "ALTER TABLE $prefix.${migrationId(table)} DROP CONSTRAINT ${migrationId(name)};"
        return MigrationStep(table, change, sql, undo)
    }
    error("Only generated PostgreSQL additions are supported. Check the SQL and schema.")
}

internal fun MigrationScript.parse(schema: String): List<MigrationStep> {
    val lines = forward.lines().filter { it.isNotBlank() }
    require(lines.size in 1..100) { "Use 1–100 generated statements, one per line." }
    val steps = lines.map { parseStep(it.trim(), schema) }
    require(rollback == null || rollback == steps.asReversed().joinToString("\n") { it.reverse }) {
        "Rollback does not match the inverse of this migration."
    }
    return steps
}
