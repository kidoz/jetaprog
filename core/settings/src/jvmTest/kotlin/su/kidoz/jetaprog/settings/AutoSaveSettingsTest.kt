package su.kidoz.jetaprog.settings

import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.settings.diff.SettingsDiff
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoSaveSettingsTest {
    @Test
    fun oldPreferencesKeepManualModeAndIndependentDelays() {
        val manual = Json.decodeFromString<EditorSettings>("""{"autoSave":false}""")
        assertFalse(manual.delayedSaveEnabled)
        val defaults = Json.decodeFromString<EditorSettings>("{}")
        assertTrue(defaults.delayedSaveEnabled)
        assertTrue(defaults.saveOnFocusLoss)
        assertFalse(defaults.autoSaveOnIdle)
        assertEquals(15, defaults.autoSaveIdleSeconds)
    }

    @Test
    fun triggerOverridesRoundTripAndReportChanges() {
        val editor =
            EditorSettings(
                autoSaveAfterEdit = false,
                saveOnFocusLoss = false,
                autoSaveOnIdle = true,
                autoSaveIdleSeconds = 30,
            )
        assertEquals(editor, Json.decodeFromString<EditorSettings>(Json.encodeToString(editor)))
        val diff = SettingsDiff.compute(AllSettings(), AllSettings(editor = editor))
        assertTrue(diff.hasChangesIn("editor"))
        assertEquals(
            setOf(
                "editor.autoSaveAfterEdit",
                "editor.saveOnFocusLoss",
                "editor.autoSaveOnIdle",
                "editor.autoSaveIdleSeconds",
            ),
            diff.changedFields,
        )
    }
}
