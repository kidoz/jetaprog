package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.settings.model.KeymapProfile
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

private const val FORMAT_VERSION = 1
private const val MAX_FILE_BYTES = 1024 * 1024
private val format = Json { prettyPrint = true }

/** A single preset. No workspace paths, other presets or unrelated application settings. */
@Serializable
internal data class KeymapFile(
    val name: String,
    val profile: KeymapProfile,
    val version: Int,
) {
    constructor(name: String, profile: KeymapProfile) : this(name, profile, FORMAT_VERSION)

    fun write(
        destination: Path,
        replace: Boolean = false,
        selectionOnly: Boolean = false,
        warn: (String) -> Unit = {},
    ) {
        val keys = validate()
        val data =
            if (destination.isXml()) {
                IdeaKeymapXml.encode(name, profile.base, keys, selectionOnly, warn)
            } else {
                format.encodeToString(this).encodeToByteArray()
            }
        require(data.size <= MAX_FILE_BYTES) { "The preset exceeds 1 MiB." }
        val temporary = Files.createTempFile(destination.toAbsolutePath().parent, ".keymap-", ".tmp")
        try {
            Files.write(temporary, data)
            if (replace) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
            } else {
                Files.move(temporary, destination)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun validate(): Map<String, List<KeyboardShortcut>> {
        require(version == FORMAT_VERSION) { "Unsupported keymap version $version." }
        require(name.isNotBlank() && name.none { it.isISOControl() }) { "Invalid preset name." }
        val keys =
            profile.shortcuts.mapValues { (action, specs) ->
                val label = requireNotNull(ACTION_DISPLAY_NAMES[action]) { "Unknown action: $action" }
                specs.map { spec ->
                    val shortcut = requireNotNull(spec.toKeyboardShortcut()) { "Invalid shortcut for $label." }
                    require(shortcut.validStart(action)) { "Invalid first key for $label." }
                    shortcut
                }
            }
        // Overrides can displace defaults, but never silently discard another imported shortcut.
        val resolved = ResolvedKeymap(profile.base, keys, DefaultKeymap.isMac)
        keys.forEach { (action, shortcuts) ->
            require(resolved.keys(action) == shortcuts) { "Conflicting shortcuts for ${ACTION_DISPLAY_NAMES[action]}." }
        }
        return keys
    }

    companion object {
        /** Store exactly the displayed bindings, including inherited keys and explicit removals. */
        fun fromSelection(
            name: String,
            source: ResolvedKeymap,
            actions: List<String>,
        ): KeymapFile {
            require(actions.isNotEmpty()) { "Select at least one action." }
            val overrides = actions.associateWith { action -> source.keys(action).map { it.toSpec() } }
            return KeymapFile("$name selection", KeymapProfile(source.preset, overrides))
        }

        fun read(
            path: Path,
            warn: (String) -> Unit = {},
        ): KeymapFile {
            require(Files.isRegularFile(path)) { "Choose a JSON or XML keymap file." }
            val bytes = Files.newInputStream(path).use { it.readNBytes(MAX_FILE_BYTES + 1) }
            require(bytes.size <= MAX_FILE_BYTES) { "The preset exceeds 1 MiB." }
            val file = if (path.isXml()) IdeaKeymapXml.decode(bytes, warn) else decodeJson(bytes)
            file.validate()
            return file
        }

        private fun decodeJson(bytes: ByteArray): KeymapFile =
            try {
                format.decodeFromString<KeymapFile>(bytes.decodeToString(throwOnInvalidSequence = true))
            } catch (error: SerializationException) {
                throw IllegalArgumentException("Invalid JetaProg keymap JSON.", error)
            }
    }
}

private fun Path.isXml(): Boolean = fileName.toString().endsWith(".xml", ignoreCase = true)

internal fun KeyboardShortcut.validStart(action: String): Boolean =
    if (this == doubleShift) {
        action == NavigationActions.SEARCH_EVERYWHERE
    } else {
        key != Key.Escape && (ctrl || meta || alt || key.keyCode in Key.F1.keyCode..Key.F12.keyCode)
    }
