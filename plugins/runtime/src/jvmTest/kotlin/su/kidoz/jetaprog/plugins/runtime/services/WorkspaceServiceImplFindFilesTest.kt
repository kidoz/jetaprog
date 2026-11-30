package su.kidoz.jetaprog.plugins.runtime.services

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.api.services.SettingsAccessService
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** The plugin-facing file search skips build output and tool state. */
class WorkspaceServiceImplFindFilesTest {
    private val settingsAccess =
        object : SettingsAccessService {
            override fun getString(
                category: String,
                key: String,
                defaultValue: String,
            ): String = defaultValue

            override fun getInt(
                category: String,
                key: String,
                defaultValue: Int,
            ): Int = defaultValue

            override fun getBoolean(
                category: String,
                key: String,
                defaultValue: Boolean,
            ): Boolean = defaultValue

            override fun observeChanges(category: String?) = MutableStateFlow(category ?: "all")

            override fun getAllSettings(): Map<String, String> = emptyMap()
        }

    @Test
    fun findFilesSkipsBuildOutputAndToolState() =
        runTest {
            val root = Files.createTempDirectory("workspace-find").toFile()
            try {
                listOf("src", "build/libs", ".git/refs", "buildSrc").forEach { root.resolve(it).mkdirs() }
                listOf("src/App.sln", "build/libs/Generated.sln", ".git/refs/App.sln", "buildSrc/Build.sln").forEach {
                    root.resolve(it).writeText("")
                }
                val service = WorkspaceServiceImpl(JvmFileSystem(), root.path, settingsAccess)

                val found = service.findFiles("*.sln", exclude = null, maxResults = 50)

                assertEquals(
                    setOf("src/App.sln", "buildSrc/Build.sln"),
                    found.map { it.removePrefix(root.path).trimStart('/', '\\') }.toSet(),
                )
            } finally {
                root.deleteRecursively()
            }
        }
}
