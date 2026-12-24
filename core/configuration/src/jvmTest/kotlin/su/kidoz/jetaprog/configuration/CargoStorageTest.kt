package su.kidoz.jetaprog.configuration

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CargoStorageTest {
    @Test
    fun refreshingOneWorkspacePreservesEditsAndOtherGeneratedTargets() =
        runBlocking {
            val root = Files.createTempDirectory("cargo targets").toFile()
            try {
                val storage = JvmConfigurationStorage(root.resolve("ide"))
                val manager = ConfigurationManager(storage)
                assertTrue(manager.initialize(root.path).isSuccess)

                fun target(
                    folder: String,
                    binary: String,
                ) = RunConfiguration(
                    ConfigurationId("cargo:$folder:$binary"),
                    "$folder Run $binary",
                    ConfigurationType.CARGO_RUN,
                    settings = ConfigurationSettings.CargoRun(bin = binary, workingDirectory = folder),
                )

                val app = target("first", "app")
                val removed = target("first", "old")
                val other = target("second", "app")
                val next = target("first", "new")
                assertEquals(app.id, manager.refreshCargo(listOf(app, removed)).activeConfigurationId)
                assertEquals(app.id, manager.refreshCargo(listOf(other)).activeConfigurationId)
                val edited = app.copy(name = "My application")
                assertTrue(manager.updateConfiguration(edited).isSuccess)
                val refreshed = manager.refreshCargo(listOf(app, next))
                assertEquals(setOf(edited, next, other), refreshed.configurations.toSet())
                assertEquals(edited, refreshed.activeConfiguration)
                assertEquals(listOf(edited), storage.load(root.path).getOrThrow().configurations)
            } finally {
                root.deleteRecursively()
            }
        }
}
