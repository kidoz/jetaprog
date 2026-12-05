package su.kidoz.jetaprog.project.state

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class WorkspaceStateTest {
    // The settings ProjectDirectoryService reads and writes workspace.json with.
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    @Test
    fun completionUsageSurvivesTheRoundTripThroughWorkspaceJson() {
        val state =
            WorkspaceState(
                completionUsage =
                    mapOf(
                        "count:Variable" to CompletionUsageEntry(count = 3, lastUsed = 42L),
                        "pad:Function" to CompletionUsageEntry(count = 1, lastUsed = 99L),
                    ),
            )

        val restored = json.decodeFromString<WorkspaceState>(json.encodeToString(state))

        assertEquals(state.completionUsage, restored.completionUsage)
    }

    @Test
    fun aWorkspaceSavedBeforeUsageWasTrackedStillLoads() {
        val olderFile = """{"openTabs":[{"filePath":"src/Main.kt"}],"activeTabIndex":0}"""

        val restored = json.decodeFromString<WorkspaceState>(olderFile)

        assertEquals(emptyMap(), restored.completionUsage)
        assertEquals(1, restored.openTabs.size)
    }
}
