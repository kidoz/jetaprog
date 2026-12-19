package su.kidoz.jetaprog.plugins.meson

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MesonProjectsTest {
    @Test
    fun subdirectoriesShareBuildsUntilTheyDeclareTheirOwnProject() {
        val root = Files.createTempDirectory("meson roots").toFile()
        try {
            val child = root.resolve("child").apply { mkdir() }
            val sources = child.resolve("src").apply { mkdir() }
            val path = sources.resolve("example.vala").path
            sources.resolve("meson.build").writeText("# project('ignored')\nsources = files('example.vala')")
            assertNull(MesonProjects.resolve(root.path, null))
            assertNull(MesonProjects.resolve(root.path, root.parentFile.resolve("outside.vala").path))
            root.resolve("meson.build").writeText("project('parent', 'vala')")
            assertEquals(root.path, MesonProjects.resolve(root.path, path)?.rootPath)
            assertEquals(root.path, MesonProjects.resolve(root.path, null)?.rootPath)
            child.resolve("meson.build").writeText("# nested\nproject ('nested', 'vala')")
            assertEquals(child.path, MesonProjects.resolve(root.path, path)?.rootPath)
            assertEquals("builddir", MesonProjects.resolve(root.path, path)?.buildDir)
            child
                .resolve("build/meson-private")
                .apply { mkdirs() }
                .resolve("coredata.dat")
                .createNewFile()
            assertEquals("build", MesonProjects.resolve(root.path, path)?.buildDir)
            assertNull(MesonProjects.resolve(child.path, root.resolve("example.c").path))
        } finally {
            root.deleteRecursively()
        }
    }
}
