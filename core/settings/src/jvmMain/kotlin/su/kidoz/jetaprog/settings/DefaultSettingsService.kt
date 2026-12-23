package su.kidoz.jetaprog.settings

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.BuildSystemsConfig
import su.kidoz.jetaprog.settings.model.EditorSettings
import su.kidoz.jetaprog.settings.model.KeymapSettings
import su.kidoz.jetaprog.settings.model.LanguageDefaults
import su.kidoz.jetaprog.settings.model.LanguagesSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.model.PluginsSettings
import su.kidoz.jetaprog.settings.model.SettingField
import su.kidoz.jetaprog.settings.model.ToolsSettings
import su.kidoz.jetaprog.settings.storage.SettingsStorage

// Separate windows own separate services but write the same user and IDE files.
private val settingsLock = Mutex()
private val logger = KotlinLogging.logger {}

/**
 * Default implementation of [SettingsService].
 *
 * Implements layered settings resolution: workspace -> user -> IDE -> defaults.
 */
public class DefaultSettingsService(
    private val storage: SettingsStorage,
) : SettingsService {
    private var _projectPath: String? = null
    override val projectPath: String?
        get() = _projectPath

    private var ideSettings: AllSettings? = null
    private val userSettingsState = MutableStateFlow<AllSettings?>(null)
    private val workspaceSettingsState = MutableStateFlow<AllSettings?>(null)
    private val resolvedSettingsState = MutableStateFlow(AllSettings.DEFAULT)

    override val settings: Flow<AllSettings> = resolvedSettingsState.asStateFlow()

    override val appearance: Flow<AppearanceSettings> = resolvedSettingsState.map { it.appearance }

    override val editor: Flow<EditorSettings> = resolvedSettingsState.map { it.editor }

    override val languages: Flow<LanguagesSettings> = resolvedSettingsState.map { it.languages }

    override val tools: Flow<ToolsSettings> = resolvedSettingsState.map { it.tools }

    override val plugins: Flow<PluginsSettings> = resolvedSettingsState.map { it.plugins }

    override suspend fun initialize(projectPath: String?) {
        settingsLock.withLock {
            _projectPath = projectPath
            reloadLocked()
        }
    }

    override fun getCurrentSettings(): AllSettings = resolvedSettingsState.value

    override suspend fun updateSettings(
        scope: SettingsScope,
        update: AllSettings.() -> AllSettings,
    ): Result<Unit> {
        return settingsLock.withLock {
            val current =
                storage.load(scope, _projectPath).getOrElse { error ->
                    if (error is CancellationException) throw error
                    val path = storage.getPath(scope, _projectPath)
                    return@withLock Result.failure(
                        IllegalStateException(
                            "Cannot read $path. Repair the file or use Reset to Defaults to back it up and reset it.",
                            error,
                        ),
                    )
                }
            val newSettings =
                try {
                    (current ?: AllSettings.DEFAULT).update()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: IllegalStateException) {
                    return@withLock Result.failure(error)
                }

            storage.save(scope, newSettings, _projectPath).onSuccess {
                when (scope) {
                    SettingsScope.IDE -> ideSettings = newSettings
                    SettingsScope.USER -> userSettingsState.value = newSettings
                    SettingsScope.WORKSPACE -> workspaceSettingsState.value = newSettings
                }
                resolveSettings()
            }
        }
    }

    override suspend fun updateAppearance(
        scope: SettingsScope,
        update: AppearanceSettings.() -> AppearanceSettings,
    ): Result<Unit> =
        updateSettings(scope) {
            copy(appearance = appearance.update()).pinChanges(this)
        }

    override suspend fun updateEditor(
        scope: SettingsScope,
        update: EditorSettings.() -> EditorSettings,
    ): Result<Unit> =
        updateSettings(scope) {
            copy(editor = editor.update()).pinChanges(this)
        }

    override suspend fun updateLanguages(
        scope: SettingsScope,
        update: LanguagesSettings.() -> LanguagesSettings,
    ): Result<Unit> =
        updateSettings(scope) {
            copy(languages = languages.update())
        }

    override suspend fun updateTools(
        scope: SettingsScope,
        update: ToolsSettings.() -> ToolsSettings,
    ): Result<Unit> =
        updateSettings(scope) {
            copy(tools = tools.update())
        }

    override suspend fun updatePlugins(
        scope: SettingsScope,
        update: PluginsSettings.() -> PluginsSettings,
    ): Result<Unit> =
        updateSettings(scope) {
            copy(plugins = plugins.update())
        }

    override suspend fun resetToDefaults(
        scope: SettingsScope,
        category: SettingsCategory?,
    ): Result<Unit> =
        if (category == null) {
            // Reset all categories
            settingsLock.withLock {
                storage.delete(scope, _projectPath).onSuccess {
                    when (scope) {
                        SettingsScope.IDE -> ideSettings = null
                        SettingsScope.USER -> userSettingsState.value = null
                        SettingsScope.WORKSPACE -> workspaceSettingsState.value = null
                    }
                    resolveSettings()
                }
            }
        } else {
            // Reset specific category
            updateSettings(scope) {
                when (category) {
                    SettingsCategory.APPEARANCE -> {
                        copy(
                            appearance = AppearanceSettings.DEFAULT,
                            explicitDefaults =
                                explicitDefaults
                                    .filterNot {
                                        it.startsWith("appearance.")
                                    }.toSet(),
                        )
                    }

                    SettingsCategory.EDITOR -> {
                        copy(
                            editor = EditorSettings.DEFAULT,
                            explicitDefaults =
                                explicitDefaults
                                    .filterNot {
                                        it.startsWith("editor.")
                                    }.toSet(),
                        )
                    }

                    SettingsCategory.LANGUAGES -> {
                        copy(languages = LanguagesSettings.DEFAULT)
                    }

                    SettingsCategory.TOOLS -> {
                        copy(tools = ToolsSettings.DEFAULT)
                    }

                    SettingsCategory.PERFORMANCE -> {
                        copy(
                            performance = PerformanceSettings.DEFAULT,
                            explicitDefaults = explicitDefaults.filterNot { it.startsWith("performance.") }.toSet(),
                        )
                    }

                    SettingsCategory.PLUGINS -> {
                        copy(plugins = PluginsSettings.DEFAULT)
                    }

                    SettingsCategory.KEYMAP -> {
                        copy(keymap = KeymapSettings.DEFAULT)
                    }
                }
            }
        }

    override suspend fun reload(): Result<Unit> = settingsLock.withLock { reloadLocked() }

    private suspend fun reloadLocked(): Result<Unit> {
        var failure: Throwable? = null

        suspend fun read(
            scope: SettingsScope,
            project: String? = null,
        ): AllSettings? =
            storage.load(scope, project).getOrElse { error ->
                if (error is CancellationException) throw error
                logger.warn(error) { "Failed to load $scope settings, using defaults" }
                val path = storage.getPath(scope, project)
                if (failure == null) {
                    failure =
                        IllegalStateException(
                            "Cannot read $path. Repair it or reset the affected scope to defaults.",
                            error,
                        )
                }
                null
            }
        ideSettings = read(SettingsScope.IDE)
        userSettingsState.value = read(SettingsScope.USER)
        workspaceSettingsState.value = _projectPath?.let { read(SettingsScope.WORKSPACE, it) }
        resolveSettings()
        return failure?.let { Result.failure(it) } ?: Result.success(Unit)
    }

    override suspend fun getRawSettings(scope: SettingsScope): AllSettings? =
        settingsLock.withLock {
            if (scope == SettingsScope.WORKSPACE && _projectPath == null) return@withLock null
            storage.load(scope, _projectPath).getOrElse {
                if (it is CancellationException) throw it
                null
            }
        }

    private fun resolveSettings() {
        val user = merge(ideSettings ?: AllSettings.DEFAULT, userSettingsState.value)
        val merged = merge(user, workspaceSettingsState.value)
        // Checked-in workspace settings must never choose programs launched by the IDE.
        val tools = (userSettingsState.value ?: AllSettings.DEFAULT).languages.dotNet
        resolvedSettingsState.value =
            merged.copy(
                languages = merged.languages.copy(dotNet = tools),
                // Workspace settings cannot opt clients into grouped read-only permissions.
                tools =
                    merged.tools.copy(
                        compactMcp = userSettingsState.value?.tools?.compactMcp == true,
                        terminal = (userSettingsState.value ?: AllSettings.DEFAULT).tools.terminal,
                    ),
                performance = merged.performance.normalized(),
                explicitDefaults = emptySet(),
            )
    }

    private fun merge(
        parent: AllSettings,
        layer: AllSettings?,
    ): AllSettings {
        if (layer == null) return parent
        val defaults = AllSettings.DEFAULT
        return SettingField.resolve(layer, parent).copy(
            languages = mergeLanguages(defaults.languages, parent.languages, layer.languages),
            tools = mergeTools(defaults.tools, parent.tools, layer.tools),
            plugins = mergePlugins(defaults.plugins, parent.plugins, layer.plugins),
            keymap = layer.keymap.resolve(parent.keymap),
        )
    }

    private fun AllSettings.pinChanges(previous: AllSettings): AllSettings =
        SettingField.entries.fold(this) { result, field ->
            if (field.read(previous) == field.read(result)) result else field.pin(result)
        }

    /**
     * Merge languages settings.
     *
     * For defaults, uses field-level precedence (workspace overrides if different from defaults).
     * For collections (languages, languageServers), combines both with workspace taking precedence for same keys.
     */
    private fun mergeLanguages(
        defaults: LanguagesSettings,
        user: LanguagesSettings,
        workspace: LanguagesSettings,
    ): LanguagesSettings =
        LanguagesSettings(
            defaults =
                LanguageDefaults(
                    encoding =
                        if (workspace.defaults.encoding != defaults.defaults.encoding) {
                            workspace.defaults.encoding
                        } else {
                            user.defaults.encoding
                        },
                    lineEndings =
                        if (workspace.defaults.lineEndings != defaults.defaults.lineEndings) {
                            workspace.defaults.lineEndings
                        } else {
                            user.defaults.lineEndings
                        },
                    tabSize =
                        if (workspace.defaults.tabSize != defaults.defaults.tabSize) {
                            workspace.defaults.tabSize
                        } else {
                            user.defaults.tabSize
                        },
                    insertSpaces =
                        if (workspace.defaults.insertSpaces != defaults.defaults.insertSpaces) {
                            workspace.defaults.insertSpaces
                        } else {
                            user.defaults.insertSpaces
                        },
                ),
            // Merge maps: user as base, workspace overrides same keys
            languages = user.languages + workspace.languages,
            languageServers = user.languageServers + workspace.languageServers,
            javaLevels = workspace.javaLevels,
        )

    /**
     * Merge tools settings.
     *
     * For buildSystems, uses field-level precedence.
     * For collections (mcpServers, externalTools), combines both with workspace taking precedence.
     */
    private fun mergeTools(
        defaults: ToolsSettings,
        user: ToolsSettings,
        workspace: ToolsSettings,
    ): ToolsSettings =
        ToolsSettings(
            buildSystems =
                BuildSystemsConfig(
                    autoDetect =
                        if (workspace.buildSystems.autoDetect != defaults.buildSystems.autoDetect) {
                            workspace.buildSystems.autoDetect
                        } else {
                            user.buildSystems.autoDetect
                        },
                    defaultBuildSystem =
                        workspace.buildSystems.defaultBuildSystem ?: user.buildSystems.defaultBuildSystem,
                    gradle =
                        workspace.buildSystems.gradle.takeUnless { it == defaults.buildSystems.gradle }
                            ?: user.buildSystems.gradle,
                    meson =
                        workspace.buildSystems.meson.takeUnless { it == defaults.buildSystems.meson }
                            ?: user.buildSystems.meson,
                    cmake =
                        workspace.buildSystems.cmake.takeUnless { it == defaults.buildSystems.cmake }
                            ?: user.buildSystems.cmake,
                ),
            // Merge maps: user as base, workspace overrides same keys
            mcpServers = user.mcpServers + workspace.mcpServers,
            disabledMcpEntries = user.disabledMcpEntries + workspace.disabledMcpEntries,
            reviewMcpTools = user.reviewMcpTools + workspace.reviewMcpTools,
            externalTools = user.externalTools + workspace.externalTools,
            cFamily =
                workspace.cFamily.takeUnless { it == defaults.cFamily }
                    ?: user.cFamily,
            nativeDebug =
                workspace.nativeDebug.takeUnless { it == defaults.nativeDebug }
                    ?: user.nativeDebug,
        )

    /**
     * Merge plugins settings.
     *
     * Collections are combined (union), scalar values use field-level precedence.
     */
    private fun mergePlugins(
        defaults: PluginsSettings,
        user: PluginsSettings,
        workspace: PluginsSettings,
    ): PluginsSettings =
        PluginsSettings(
            // Union of disabled plugins from both scopes
            disabledPlugins = user.disabledPlugins + workspace.disabledPlugins,
            updatePolicy =
                if (workspace.updatePolicy != defaults.updatePolicy) workspace.updatePolicy else user.updatePolicy,
            allowPrerelease =
                if (workspace.allowPrerelease !=
                    defaults.allowPrerelease
                ) {
                    workspace.allowPrerelease
                } else {
                    user.allowPrerelease
                },
            trustedSources =
                userSettingsState.value
                    ?.plugins
                    ?.trustedSources
                    .orEmpty(),
            pluginSettings = user.pluginSettings + workspace.pluginSettings,
        )
}
