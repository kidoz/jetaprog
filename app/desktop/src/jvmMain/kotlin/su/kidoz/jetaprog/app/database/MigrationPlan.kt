package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.database.DatabaseConnectionProfile

internal data class MigrationEvent(
    val version: String,
    val name: String,
    val checksum: String,
    val status: String,
    val time: String,
    val detail: String,
    val before: String,
)

internal data class MigrationCatalog(
    val rows: List<List<String>>,
) {
    val signatures =
        rows.groupBy { it.first() }.toSortedMap().mapValues {
            Json
                .encodeToString(
                    it.value,
                ).migrationDigest()
        }
    val digest = Json.encodeToString(signatures).migrationDigest()

    fun validate(steps: List<MigrationStep>) {
        val relations = signatures.keys.toMutableSet()
        val tables = rows.filter { it[1] == "r" }.map { it[0] }.toMutableSet()
        val types = rows.filter { it[2].isNotEmpty() }.associate { (it[0] to it[2]) to it[3] }.toMutableMap()
        val unique = rows.filter { it[4] == "yes" }.map { it[0] to it[2] }.toMutableSet()
        val constraints = rows.filter { it[1] == "constraint" }.map { it[0] to it[5] }.toMutableSet()
        for (step in steps) {
            val table = step.table
            val change = step.change
            val name = change.name
            if (change.action != DesignAction.TABLE) require(table in tables) { "Missing regular table · $table" }
            when (change.action) {
                DesignAction.TABLE -> {
                    require(relations.add(table)) { "Relation already exists · $table" }
                    tables.add(table)
                    types[table to "id"] = "int8"
                    unique.add(table to "id")
                }

                DesignAction.COLUMN -> {
                    require(table to name !in types) { "Column already exists · $table.$name" }
                    types[table to name] =
                        when (change.type) {
                            "smallint" -> "int2"
                            "integer" -> "int4"
                            "bigint" -> "int8"
                            "boolean" -> "bool"
                            else -> change.type
                        }
                }

                DesignAction.INDEX -> {
                    require(table to change.field in types) { "Missing column · $table.${change.field}" }
                    require(relations.add(name)) { "Index name already in use · $name" }
                }

                DesignAction.REFERENCE -> {
                    val parent = change.parent to change.key
                    require(parent in unique && change.parent in tables) {
                        "Referenced field needs a unique key · ${change.parent}.${change.key}"
                    }
                    require(
                        types[table to change.field] == types[parent],
                    ) { "Missing or incompatible foreign key field." }
                    require(constraints.add(table to name)) { "Constraint already exists · $name" }
                }
            }
        }
    }
}

internal data class MigrationDependency(
    val table: String,
    val column: String,
    val owner: String,
    val dependent: String,
    val kind: String,
    val constraint: String,
)

internal data class MigrationInventory(
    val scripts: List<MigrationScript>,
    val catalog: MigrationCatalog,
    val history: List<MigrationEvent>,
    val expected: Map<String, String>?,
    val initialized: Boolean,
    val dependencies: List<MigrationDependency> = emptyList(),
)

internal data class MigrationEntry(
    val script: MigrationScript,
    val status: String,
    val steps: List<MigrationStep>,
    val undo: Boolean,
    val problem: String?,
) {
    val statements get() = if (undo) steps.asReversed().map { it.reverse } else steps.map { it.sql }
    val action get() = if (undo) "Roll back" else "Apply"
}

/** Point-in-time project files and PostgreSQL metadata shown together for explicit migration review. */
@Immutable
public class MigrationBoard internal constructor(
    internal val profile: DatabaseConnectionProfile,
    internal val schema: String,
    internal val inventory: MigrationInventory,
) {
    internal val history = inventory.history
    private val applied =
        history
            .filter { it.status != "Failed" }
            .associateBy { it.version }
            .filterValues { it.status == "Applied" }
    private val latest = applied.keys.maxByOrNull { it.toBigInteger() }
    private val next = inventory.scripts.firstOrNull { it.version !in applied }
    internal val drift =
        buildList {
            val live = inventory.catalog.signatures
            inventory.expected?.let { expected ->
                for (name in (expected.keys + live.keys).sorted()) {
                    when {
                        name !in live -> add("Missing object · $name")
                        name !in expected -> add("Unexpected object · $name")
                        live[name] != expected[name] -> add("Changed object · $name")
                    }
                }
            }
            for ((version, record) in applied) {
                val script = inventory.scripts.find { it.version == version }
                if (script == null) {
                    add("Missing applied file · V$version")
                } else if (script.checksum != record.checksum || script.name != record.name) {
                    add("Changed file · V$version")
                }
            }
        }
    internal val entries = inventory.scripts.map { entry(it) }

    private fun rollbackBlock(steps: List<MigrationStep>): String? {
        val removedKeys =
            steps
                .filter { it.change.action == DesignAction.REFERENCE }
                .map { it.table to it.change.name }
                .toSet()
        for (reference in inventory.dependencies) {
            if (reference.owner == schema && reference.dependent to reference.constraint in removedKeys) continue
            val dropping =
                steps.any {
                    it.table == reference.table && (
                        it.change.action == DesignAction.TABLE ||
                            (it.change.action == DesignAction.COLUMN && it.change.name == reference.column)
                    )
                }
            if (dropping) {
                val objectName = "${reference.owner}.${reference.dependent}"
                return "Rollback blocked · ${reference.kind} $objectName depends on ${reference.table}."
            }
        }
        return null
    }

    private fun entry(script: MigrationScript): MigrationEntry {
        val version = script.version
        val undo = version in applied
        val last = history.lastOrNull { it.version == version }
        val status =
            when {
                undo -> "Applied"
                last?.status == "Failed" -> "Failed"
                last?.status == "Reverted" -> "Reverted"
                else -> "Pending"
            }
        val steps = runCatching { script.parse(schema) }
        val problem =
            when {
                profile.readOnly -> "This connection is read-only."
                drift.isNotEmpty() -> "Resolve drift and refresh before making changes."
                steps.isFailure -> steps.exceptionOrNull()?.message
                undo && latest != version -> "Roll back V$latest first."
                undo && script.rollback == null -> "Add ${script.undoFile} to enable rollback."
                undo -> rollbackBlock(steps.getOrThrow())
                latest != null && version.toBigInteger() < latest.toBigInteger() -> "V$latest is already applied."
                script != next -> "Apply V${next?.version} first."
                else -> runCatching { inventory.catalog.validate(steps.getOrThrow()) }.exceptionOrNull()?.message
            }
        return MigrationEntry(script, status, steps.getOrDefault(emptyList()), undo, problem)
    }
}

internal sealed interface MigrationIntent : DatabaseIntent {
    data class Inspect(
        val profile: DatabaseConnectionProfile,
        val schema: String,
    ) : MigrationIntent

    data class Execute(
        val board: MigrationBoard,
        val entry: MigrationEntry,
        val reviewed: Boolean,
        val productionName: String,
    ) : MigrationIntent {
        fun confirmed(): Boolean =
            reviewed && entry.problem == null && board.entries.any { it === entry } &&
                (
                    !board.profile.production ||
                        (productionName.isNotBlank() && productionName == board.profile.database)
                )
    }

    data object Clear : MigrationIntent
}
