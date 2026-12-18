package su.kidoz.jetaprog.app

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.settings.SettingsCategory
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.model.SettingField
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PerformanceSettingsTest {
    @Test
    fun appliedWorkspaceChangesReachIdleToolsWithoutStartingUnusedTools() =
        runBlocking {
            val root = Files.createTempDirectory("performance-settings").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val vm = app.settingsViewModel
                val scope = SettingsScope.WORKSPACE
                vm.perform(SettingsIntent.Show)
                vm.perform(SettingsIntent.SetScope(scope))
                val form = PerformanceSettings(testExplorerIdleMinutes = 10, nuGetIdleMinutes = 15)
                vm.perform(SettingsIntent.SetPerformance(SettingField.TEST_EXPLORER_IDLE, form))
                vm.perform(SettingsIntent.Apply)
                val stored = assertNotNull(JvmSettingsStorage().load(scope, root.path).getOrThrow())
                assertEquals(PerformanceSettings(testExplorerIdleMinutes = 10), stored.performance)

                suspend fun awaitIdlePolicy(detail: String) {
                    withTimeout(5000) {
                        while ("Test Explorer (idle, $detail)" !in session.loadedFeatures()) delay(10)
                    }
                }
                assertNotNull(session.tests.activate(showPanel = true))
                session.tests.hidePanel()
                awaitIdlePolicy("unloads after 10 min")
                val disable =
                    SettingsIntent.SetPerformance(
                        SettingField.AUTOMATIC_UNLOADING,
                        form.copy(automaticUnloading = false),
                    )
                vm.perform(disable)
                vm.perform(SettingsIntent.Cancel)
                assertEquals(stored.performance, vm.state.value.effectiveSettings.performance)
                vm.perform(SettingsIntent.Show)
                vm.perform(SettingsIntent.SetScope(scope))
                vm.perform(disable)
                vm.perform(SettingsIntent.Apply)
                awaitIdlePolicy("kept loaded")
                vm.perform(SettingsIntent.ResetCategoryToDefaults(SettingsCategory.PERFORMANCE))
                awaitIdlePolicy("unloads after 2 min")
                assertNull(session.packages.current.value)
                assertNull(session.gradle.tools.current.value)
                assertNull(session.debugger.current.value)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
