package su.kidoz.jetaprog.settings

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.NativeDebuggerType
import su.kidoz.jetaprog.settings.model.ToolsSettings
import su.kidoz.jetaprog.settings.storage.SettingsStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CFamilySettingsServiceTest {
    @Test
    fun cFamilyAndNativeDebugSettingsPersistAndMergeAcrossScopes() =
        runTest {
            val service = DefaultSettingsService(MapSettingsStorage())
            service.initialize(PROJECT)
            service
                .updateTools(SettingsScope.USER) {
                    copy(
                        cFamily = cFamily.copy(queryDriver = "/opt/**", modulesSupport = true),
                        nativeDebug = nativeDebug.copy(debugger = NativeDebuggerType.GDB, executable = "gdb-custom"),
                    )
                }.getOrThrow()
            service.reload().getOrThrow()
            val userTools = service.getCurrentSettings().tools
            assertEquals("/opt/**", userTools.cFamily.queryDriver)
            assertTrue(userTools.cFamily.modulesSupport)
            assertEquals(NativeDebuggerType.GDB, userTools.nativeDebug.debugger)

            service
                .updateTools(SettingsScope.WORKSPACE) {
                    copy(nativeDebug = nativeDebug.copy(executable = "workspace-gdb"))
                }.getOrThrow()
            service.reload().getOrThrow()
            val merged = service.getCurrentSettings().tools
            assertEquals("workspace-gdb", merged.nativeDebug.executable)
            assertEquals(NativeDebuggerType.AUTO, merged.nativeDebug.debugger)
            assertEquals("/opt/**", merged.cFamily.queryDriver)
        }

    @Test
    fun toolsSettingsJsonRoundTripsNewFieldsAndDefaults() {
        val json = Json { ignoreUnknownKeys = true }
        val original = ToolsSettings()
        val encoded = json.encodeToString(ToolsSettings.serializer(), original)
        val decoded = json.decodeFromString(ToolsSettings.serializer(), encoded)
        assertEquals(original.cFamily, decoded.cFamily)
        assertEquals(original.nativeDebug, decoded.nativeDebug)
        assertEquals("builddir", decoded.buildSystems.meson.buildDir)
        assertEquals("", decoded.cFamily.cmakeLanguageServer)
    }

    private companion object {
        const val PROJECT = "/tmp/settings-cfamily"
    }

    private class MapSettingsStorage : SettingsStorage {
        private val values = mutableMapOf<String, AllSettings>()

        private fun key(
            scope: SettingsScope,
            projectPath: String?,
        ): String =
            when (scope) {
                SettingsScope.IDE -> "ide"
                SettingsScope.USER -> "user"
                SettingsScope.WORKSPACE -> "workspace:$projectPath"
            }

        override suspend fun load(
            scope: SettingsScope,
            projectPath: String?,
        ): Result<AllSettings?> = Result.success(values[key(scope, projectPath)])

        override suspend fun save(
            scope: SettingsScope,
            settings: AllSettings,
            projectPath: String?,
        ): Result<Unit> {
            values[key(scope, projectPath)] = settings
            return Result.success(Unit)
        }

        override suspend fun exists(
            scope: SettingsScope,
            projectPath: String?,
        ): Boolean = key(scope, projectPath) in values

        override fun getPath(
            scope: SettingsScope,
            projectPath: String?,
        ): String = key(scope, projectPath)

        override suspend fun delete(
            scope: SettingsScope,
            projectPath: String?,
        ): Result<Unit> {
            values.remove(key(scope, projectPath))
            return Result.success(Unit)
        }
    }
}
