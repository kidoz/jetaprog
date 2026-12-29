package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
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
)

internal object DatabaseLayouts {
    private fun preferences() = Preferences.userNodeForPackage(DatabaseLayout::class.java).node("workspace")

    private fun key(id: String) = UUID.nameUUIDFromBytes(id.toByteArray()).toString()

    fun read(id: String): DatabaseLayout {
        val bits = preferences().getInt(key(id), 0)
        val start = preferences().get("start-${key(id)}", null)
        return DatabaseLayout(
            bits and 1 != 0,
            bits and 2 == 0,
            bits and 4 != 0,
            bits and 8 != 0,
            start?.substringAfter('\n'),
            start?.substringBefore('\n')?.ifEmpty { null },
        )
    }

    fun write(
        id: String,
        layout: DatabaseLayout,
    ) {
        val bits =
            (if (layout.roomy) 1 else 0) + (if (layout.types) 0 else 2) +
                (if (layout.actions) 4 else 0) + (if (layout.grouped) 8 else 0)
        val node = preferences()
        val startKey = "start-${key(id)}"
        if (layout.startFilter == null) {
            node.remove(startKey)
        } else {
            node.put(startKey, "${layout.startView.orEmpty()}\n${layout.startFilter}")
        }
        if (bits == 0) node.remove(key(id)) else node.putInt(key(id), bits)
        node.flush()
    }
}
