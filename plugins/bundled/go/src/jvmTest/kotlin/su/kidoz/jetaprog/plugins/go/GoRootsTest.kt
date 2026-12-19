package su.kidoz.jetaprog.plugins.go

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class GoRootsTest {
    @Test
    fun onlyListedModulesShareTheWorkspaceAndChangesArePickedUp() {
        val root = Files.createTempDirectory("go workspace").toFile()
        try {
            val first = root.resolve("first module").apply { mkdir() }
            val second = root.resolve("second").apply { mkdir() }
            val nested = first.resolve("nested").apply { mkdir() }
            for (folder in listOf(first, second, nested)) folder.resolve("go.mod").createNewFile()
            val work = root.resolve("go.work")
            work.writeText("use (\n \"./first module\" // comment\n ./second\n)\n")

            fun resolve(path: String) = GoRoots.resolve(root.path, root.resolve(path).path, goWork = null)
            assertEquals(GoRoots(first.path, work.path), resolve("first module/src/main.go"))
            assertEquals(GoRoots(second.path, work.path), resolve("second/go.mod"))
            assertEquals(root.path, resolve("second/go.sum").serverRoot)
            assertEquals(GoRoots(nested.path, null), resolve("first module/nested/file.go"))
            assertEquals("off", resolve("first module/nested/file.go").goWork)
            work.writeText("use ./second\n")
            assertEquals(GoRoots(first.path, null), resolve("first module/file.go"))
            val inner = second.resolve("go.work").apply { writeText("use .\n") }
            assertEquals(GoRoots(second.path, inner.path), resolve("second/file.go"))
            assertEquals(GoRoots(second.path, inner.path), resolve("second/go.work"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun discoveryStopsAtTheOpenFolderAndHonorsWorkspaceOverrides() {
        val parent = Files.createTempDirectory("go boundaries").toFile()
        try {
            val root = parent.resolve("project").apply { mkdir() }
            val source = root.resolve("pkg/file.go").path
            val outside = parent.resolve("go.work").apply { writeText("use ./project\n") }
            parent.resolve("go.mod").createNewFile()
            assertEquals(GoRoots(root.path, null), GoRoots.resolve(root.path, source, null))
            root.resolve("go.mod").createNewFile()
            assertEquals(GoRoots(root.path, null), GoRoots.resolve(root.path, source, outside.path))
            val local = root.resolve("go.work").apply { writeText("use .\n") }
            assertEquals(GoRoots(root.path, null), GoRoots.resolve(root.path, source, "off"))
            assertEquals(GoRoots(root.path, local.path), GoRoots.resolve(root.path, source, "auto"))
            val custom = root.resolve("custom.work").apply { writeText("use .\n") }
            assertEquals(GoRoots(root.path, custom.path), GoRoots.resolve(root.path, source, custom.path))
            assertEquals(
                GoRoots(parent.path, null),
                GoRoots.resolve(root.path, parent.resolve("outside.go").path, null),
            )
        } finally {
            parent.deleteRecursively()
        }
    }
}
