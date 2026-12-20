package su.kidoz.jetaprog.app.debug

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import su.kidoz.jetaprog.app.ui.debug.BreakpointFilter
import su.kidoz.jetaprog.app.ui.debug.BreakpointView
import su.kidoz.jetaprog.dap.service.DotNetExceptionFilter
import su.kidoz.jetaprog.platform.filesystem.FileSystem

/**
 * The persisted debugger preferences for a project.
 *
 * @property breakpoints User breakpoints.
 * @property watches Watch expressions in display order.
 * @property disabledWatches Expressions excluded from automatic evaluation.
 * @property showInlineValues Whether inline value hints are enabled.
 * @property dotNetExceptions Additional .NET exception stops.
 * @property breakpointFilters Named breakpoint searches for this project.
 * @property favoriteBreakpointFilters Starred searches in shortcut order.
 */
public data class DebugPrefs(
    val breakpoints: List<BreakpointView>,
    val watches: List<String>,
    val showInlineValues: Boolean,
    val dotNetExceptions: Set<DotNetExceptionFilter> = emptySet(),
    val disabledWatches: Set<String> = emptySet(),
    val breakpointFilters: Map<String, BreakpointFilter> = emptyMap(),
    val favoriteBreakpointFilters: List<String> = emptyList(),
)

@Serializable
private data class BreakpointDto(
    val file: String,
    val line: Int,
    val enabled: Boolean = true,
    val condition: String? = null,
    val logMessage: String? = null,
    val hitCount: Int? = null,
    val group: String? = null,
    val triggerKey: String? = null,
    val dependsOn: String? = null,
)

@Serializable
private data class DebugPrefsDto(
    val breakpoints: List<BreakpointDto> = emptyList(),
    val watches: List<String> = emptyList(),
    val showInlineValues: Boolean = true,
    val dotNetExceptions: Set<String> = emptySet(),
    val disabledWatches: Set<String> = emptySet(),
    val breakpointFilters: JsonElement? = null,
    val favoriteBreakpointFilters: JsonElement? = null,
)

/**
 * Best-effort persistence of debugger preferences in `.jetaprog/debug-prefs.json`
 * under the project root. Failures are swallowed.
 *
 * @param fileSystem The file system used to read and write the prefs file.
 * @param projectPath The project root.
 */
public class DebugPrefsStore(
    private val fileSystem: FileSystem,
    private val projectPath: String,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }
    private val dir = "$projectPath/.jetaprog"
    private val file = "$dir/debug-prefs.json"

    /** Loads preferences, falling back to defaults when absent or unreadable. */
    public suspend fun load(): DebugPrefs {
        val dto =
            runCatching {
                if (!fileSystem.exists(file)) return@runCatching DebugPrefsDto()
                json.decodeFromString(DebugPrefsDto.serializer(), fileSystem.readText(file).getOrThrow())
            }.getOrDefault(DebugPrefsDto())
        val presets = loadFilters(dto.breakpointFilters)
        val favorites =
            (dto.favoriteBreakpointFilters as? JsonArray).orEmpty().mapNotNull {
                (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content
            }
        return DebugPrefs(
            breakpoints =
                dto.breakpoints.map {
                    BreakpointView(
                        it.file,
                        it.line,
                        it.enabled,
                        verified = false,
                        condition = it.condition,
                        logMessage = it.logMessage,
                        hitCount = it.hitCount?.takeIf { count -> count > 0 },
                        group = it.group?.trim()?.ifEmpty { null },
                        triggerKey = it.triggerKey,
                        dependsOn = it.dependsOn,
                    )
                },
            breakpointFilters = presets,
            favoriteBreakpointFilters = favorites.distinct().filter { it in presets },
            watches = dto.watches,
            disabledWatches = dto.disabledWatches,
            showInlineValues = dto.showInlineValues,
            dotNetExceptions = DotNetExceptionFilter.entries.filterTo(mutableSetOf()) { it.id in dto.dotNetExceptions },
        )
    }

    // A malformed preset or a status from a newer release must not discard breakpoints and watches.
    private fun loadFilters(element: JsonElement?): Map<String, BreakpointFilter> =
        buildMap {
            val names = mutableSetOf<String>()
            for ((rawName, value) in (element as? JsonObject).orEmpty()) {
                val name = rawName.trim()
                val filter =
                    try {
                        json.decodeFromJsonElement<BreakpointFilter>(value)
                    } catch (_: SerializationException) {
                        continue
                    }
                if (name.isNotEmpty() && filter.active && names.add(name.lowercase())) put(name, filter)
            }
        }

    /** Persists [prefs], ignoring any I/O failure. */
    public suspend fun save(prefs: DebugPrefs) {
        runCatching {
            if (!fileSystem.exists(dir)) fileSystem.createDirectory(dir)
            val dto =
                DebugPrefsDto(
                    breakpoints =
                        prefs.breakpoints.filterNot { it.temporary }.map {
                            BreakpointDto(
                                it.file,
                                it.line,
                                it.enabled,
                                it.condition,
                                it.logMessage,
                                it.hitCount,
                                it.group,
                                it.triggerKey,
                                it.dependsOn,
                            )
                        },
                    breakpointFilters =
                        if (prefs.breakpointFilters.isNotEmpty()) {
                            json.encodeToJsonElement(prefs.breakpointFilters)
                        } else {
                            null
                        },
                    favoriteBreakpointFilters =
                        if (prefs.favoriteBreakpointFilters.isNotEmpty()) {
                            json.encodeToJsonElement(prefs.favoriteBreakpointFilters)
                        } else {
                            null
                        },
                    watches = prefs.watches,
                    disabledWatches = prefs.disabledWatches,
                    showInlineValues = prefs.showInlineValues,
                    dotNetExceptions = prefs.dotNetExceptions.map { it.id }.toSet(),
                )
            fileSystem.writeText(file, json.encodeToString(DebugPrefsDto.serializer(), dto))
        }.onFailure { /* Persistence is best effort. */ }
    }
}
