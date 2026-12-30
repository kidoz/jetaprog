package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.prefs.Preferences

/** Local display preferences per connection. No connection names or addresses are stored. */
@Immutable
public data class DatabaseLayout(
    /** Increase row spacing in the tree and grid, including editable cells. */
    val roomy: Boolean = false,
    /** Include column types and optionality in tree labels. */
    val types: Boolean = true,
    /** Keep object actions visible without hover. */
    val actions: Boolean = false,
    /** Group tables and views when opening a SQL connection. */
    val grouped: Boolean = false,
    /** Explicitly saved explorer search for this SQL profile. Null disables restoration. */
    val startFilter: String? = null,
    /** Explorer mode saved alongside the search. */
    val startView: String? = null,
    /** Explicitly saved object expansion overrides for the unfiltered view. */
    val startExpanded: Set<String> = emptySet(),
    /** Whether to expand this profile when browsing all connections. */
    val openBranch: Boolean = false,
    /** Expansion overrides in the all-connections tree. */
    val branchObjects: Set<String> = emptySet(),
    /** Hide the inline preview shortcut while retaining the menu action. */
    val hidePreview: Boolean = false,
    /** Move explorer connect and disconnect into the connection menu. */
    val hideConnect: Boolean = false,
)

@Serializable
private data class SavedExplorer(
    val filter: String,
    val view: String?,
    val expanded: Set<String> = emptySet(),
    val open: Boolean = false,
    val objects: Set<String> = emptySet(),
)

internal object DatabaseLayouts {
    private fun preferences() = Preferences.userNodeForPackage(DatabaseLayout::class.java).node("workspace")

    private fun key(id: String) = UUID.nameUUIDFromBytes(id.toByteArray()).toString()

    fun read(id: String): DatabaseLayout {
        val bits = preferences().getInt(key(id), 0)
        val start = preferences().get("start-${key(id)}", null)
        val snapshot =
            when {
                start == null -> null
                start.startsWith("{") -> runCatching { Json.decodeFromString<SavedExplorer>(start) }.getOrNull()
                else -> SavedExplorer(start.substringAfter('\n'), start.substringBefore('\n').ifEmpty { null })
            }
        return DatabaseLayout(
            bits and 1 != 0,
            bits and 2 == 0,
            bits and 4 != 0,
            bits and 8 != 0,
            snapshot?.filter,
            snapshot?.view,
            snapshot?.expanded.orEmpty(),
            snapshot?.open == true,
            snapshot?.objects.orEmpty(),
            bits and 16 != 0,
            bits and 32 != 0,
        )
    }

    fun write(
        id: String,
        layout: DatabaseLayout,
    ) {
        val bits =
            (if (layout.roomy) 1 else 0) + (if (layout.types) 0 else 2) +
                (if (layout.actions) 4 else 0) + (if (layout.grouped) 8 else 0) + (if (layout.hidePreview) 16 else 0) +
                (if (layout.hideConnect) 32 else 0)
        val node = preferences()
        val startKey = "start-${key(id)}"
        if (layout.startFilter == null) {
            node.remove(startKey)
        } else {
            val snapshot =
                SavedExplorer(
                    layout.startFilter,
                    layout.startView,
                    layout.startExpanded,
                    layout.openBranch,
                    layout.branchObjects,
                )
            node.put(startKey, Json.encodeToString(snapshot))
        }
        if (bits == 0) node.remove(key(id)) else node.putInt(key(id), bits)
        node.flush()
    }
}
