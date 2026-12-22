package su.kidoz.jetaprog.configuration

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TomcatStorageTest {
    @Test
    fun projectFileOmitsPrivateTargetsPathsAndManagerPasswords() {
        val root = Files.createTempDirectory("run-storage").toFile()
        try {
            val storage = JvmConfigurationStorage(root.resolve("ide"))
            val manager = ConfigurationManager(storage)
            val war = DeploymentSource.WarFile("sample.war")
            val local =
                RunConfiguration(
                    ConfigurationId("local"),
                    "Local",
                    ConfigurationType.TOMCAT_LOCAL,
                    settings = TomcatLocalSettings("private-home", war, serverName = "Tomcat 10"),
                    useAsTemplate = true,
                )
            val personal = local.copy(id = ConfigurationId("mine"), name = "Personal", storeAsProjectFile = false)
            val remote =
                RunConfiguration(
                    ConfigurationId("remote"),
                    "Remote",
                    ConfigurationType.TOMCAT_REMOTE,
                    settings =
                        TomcatRemoteSettings(
                            "localhost",
                            username = "deploy",
                            password = "hidden",
                            deploymentSource = war,
                        ),
                )
            runBlocking {
                assertTrue(
                    manager
                        .initialize(root.path)
                        .getOrThrow()
                        .configurations
                        .isEmpty(),
                )
                listOf(local, personal, remote).forEach { config ->
                    assertEquals(config.id, manager.addConfiguration(config).getOrThrow().activeConfigurationId)
                }
                val shared = root.resolve(CONFIGURATION_STORAGE_PATH).readText()
                assertFalse(shared.contains("private-home"))
                assertFalse(shared.contains("Personal"))
                assertFalse(root.walk().filter { it.isFile }.any { it.readText().contains("hidden") })
                val loaded = manager.initialize(root.path).getOrThrow()
                assertEquals(3, loaded.configurations.size)
                assertEquals(remote.id, loaded.activeConfigurationId)
                assertEquals(personal, loaded.configurations.single { it.useAsTemplate })
                val restored = loaded.configurations.single { it.id == local.id }
                assertEquals(local.settings, restored.settings)
                assertFalse(manager.duplicateConfiguration(personal.id).getOrThrow().useAsTemplate)
                storage.delete(root.path).getOrThrow()
                assertTrue(!storage.exists(root.path))
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
