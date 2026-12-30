package su.kidoz.jetaprog.app.ui.database

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import java.util.UUID
import java.util.prefs.Preferences

internal enum class ExplorerView(
    val title: String,
) {
    ALL("All objects"),
    FAVORITES("Favorites"),
    TABLES("Tables only"),
    VIEWS("Views only"),
    GROUPED("Group by type"),
}

internal val DatabaseTable.isView: Boolean get() = type.contains("VIEW", ignoreCase = true)

internal fun objectKey(
    schema: DatabaseSchema,
    table: DatabaseTable,
): String {
    val identity =
        listOf(schema.catalog, schema.name, table.name).joinToString("") { part ->
            if (part == null) "-" else "${part.length}:$part"
        }
    return UUID.nameUUIDFromBytes(identity.toByteArray()).toString()
}

/** One preference per favorite avoids writing object names or overwriting other windows' changes. */
internal class ExplorerFavorites(
    profileId: String,
) {
    private val node =
        Preferences
            .userNodeForPackage(ExplorerView::class.java)
            .node("favorites")
            .node(UUID.nameUUIDFromBytes(profileId.toByteArray()).toString())

    fun read(): Set<String> = node.keys().toSet()

    fun write(
        key: String,
        enabled: Boolean,
    ) {
        if (enabled) node.putBoolean(key, true) else node.remove(key)
        node.flush()
    }
}

internal fun explorerObjects(
    schemas: List<DatabaseSchema>,
    view: ExplorerView,
    favorites: Set<String>,
): List<DatabaseSchema> {
    if (view == ExplorerView.ALL) return schemas
    return schemas.mapNotNull { schema ->
        val tables =
            when (view) {
                ExplorerView.FAVORITES -> schema.tables.filter { objectKey(schema, it) in favorites }
                ExplorerView.TABLES -> schema.tables.filterNot { it.isView }
                ExplorerView.VIEWS -> schema.tables.filter { it.isView }
                ExplorerView.GROUPED -> schema.tables.sortedBy { it.isView }
                ExplorerView.ALL -> schema.tables
            }
        if (tables.isEmpty() && view != ExplorerView.GROUPED) null else schema.copy(tables = tables)
    }
}

internal class FavoriteState(
    private val scope: CoroutineScope,
    private val id: String?,
) {
    var keys by mutableStateOf(emptySet<String>())
        private set
    var loaded by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private val lock = Mutex()

    suspend fun load() {
        if (id == null) return
        val snapshot = withContext(Dispatchers.IO) { runCatching { ExplorerFavorites(id).read() } }
        failed = snapshot.isFailure
        keys = snapshot.getOrDefault(emptySet())
        loaded = true
    }

    fun toggle(key: String) {
        if (!loaded || id == null) return
        val add = key !in keys
        keys = if (add) keys + key else keys - key
        scope.launch {
            lock.withLock {
                val ok = withContext(Dispatchers.IO) { runCatching { ExplorerFavorites(id).write(key, add) }.isSuccess }
                if (!ok) failed = true
            }
        }
    }
}

@Composable
internal fun rememberFavorites(id: String?): FavoriteState {
    val scope = rememberCoroutineScope()
    val state = remember(id) { FavoriteState(scope, id) }
    LaunchedEffect(state) { state.load() }
    return state
}
