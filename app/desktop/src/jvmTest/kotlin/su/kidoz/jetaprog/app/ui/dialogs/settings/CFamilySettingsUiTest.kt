package su.kidoz.jetaprog.app.ui.dialogs.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.plugin.toCFamilyOptions
import su.kidoz.jetaprog.app.ui.dialogs.settings.panels.NativeBuildSettingsSections
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.settings.model.CFamilyHeaderInsertion
import su.kidoz.jetaprog.settings.model.NativeDebuggerType
import su.kidoz.jetaprog.settings.model.ToolsSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

@OptIn(ExperimentalTestApi::class)
class CFamilySettingsUiTest {
    @Test
    fun settingsPanelRendersNativeSectionsAndEmitsUpdates() {
        val intents = mutableStateListOf<SettingsIntent>()
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        NativeBuildSettingsSections(settings = ToolsSettings(), onIntent = { intents.add(it) })
                    }
                }
            }

            onNodeWithText("CMake executable").performScrollTo().assertIsDisplayed()
            onNodeWithText("clangd executable").performScrollTo().assertIsDisplayed()
            onNodeWithContentDescription("clang-tidy diagnostics").performScrollTo().performClick()

            val cFamilyUpdate =
                assertNotNull(intents.filterIsInstance<SettingsIntent.UpdateCFamilySettings>().lastOrNull())
            assertFalse(cFamilyUpdate.settings.clangTidy)
            assertEquals(true, cFamilyUpdate.settings.fileStatus)
        }
    }

    @Test
    fun settingsMapperKeepsBuildStandardsUnforcedByDefault() {
        val settings =
            ToolsSettings(
                cFamily =
                    su.kidoz.jetaprog.settings.model.CFamilyConfig(
                        headerInsertion = CFamilyHeaderInsertion.NEVER,
                        modulesSupport = true,
                        clangdExecutable = "/opt/clangd",
                    ),
                nativeDebug =
                    su.kidoz.jetaprog.settings.model.NativeDebugConfig(
                        debugger = NativeDebuggerType.GDB,
                    ),
            )
        val mapped = settings.toCFamilyOptions()
        assertEquals("/opt/clangd", mapped.clangdExecutable)
        assertEquals("never", mapped.headerInsertion)
        assertEquals(true, mapped.modulesSupport)
        assertFalse(mapped.overrideProjectStandards)
        assertEquals(NativeDebuggerType.GDB, settings.nativeDebug.debugger)
    }
}
