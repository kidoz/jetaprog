package su.kidoz.jetaprog.platform.filesystem

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Saving replaces a file by a temporary one, which must not lose the file's permissions. */
class JvmFileSystemPermissionsTest {
    private val temp = Files.createTempDirectory("jvm-fs-permissions").toFile()
    private val fileSystem = JvmFileSystem()

    init {
        assumeTrue("posix" in FileSystems.getDefault().supportedFileAttributeViews(), "Needs POSIX permissions")
    }

    @AfterTest
    fun tearDown() {
        temp.deleteRecursively()
    }

    @Test
    fun savingKeepsAScriptExecutable() =
        runTest {
            val script = File(temp, "script.sh").apply { writeText("#!/bin/sh\n") }
            assertTrue(script.setExecutable(true, false))

            fileSystem.writeText(script.path, "#!/bin/sh\necho saved\n", "UTF-8").getOrThrow()

            val permissions = Files.getPosixFilePermissions(script.toPath())
            assertTrue(PosixFilePermission.OWNER_EXECUTE in permissions)
            assertTrue(PosixFilePermission.GROUP_EXECUTE in permissions)
            assertTrue(PosixFilePermission.OTHERS_EXECUTE in permissions)
            assertEquals("#!/bin/sh\necho saved\n", script.readText())
        }

    @Test
    fun savingKeepsTheExistingAccessMode() =
        runTest {
            val file = File(temp, "shared.txt").apply { writeText("before\n") }
            Files.setPosixFilePermissions(
                file.toPath(),
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )

            fileSystem.writeText(file.path, "after\n", "UTF-8").getOrThrow()

            assertEquals(
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                Files.getPosixFilePermissions(file.toPath()),
            )
        }

    @Test
    fun aNewFileIsReadableByGroupAndOthers() =
        runTest {
            val file = File(temp, "new/Notes.md")

            fileSystem.writeText(file.path, "notes\n", "UTF-8").getOrThrow()

            val permissions = Files.getPosixFilePermissions(file.toPath())
            assertEquals(
                setOf(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.GROUP_READ,
                    PosixFilePermission.GROUP_WRITE,
                    PosixFilePermission.OTHERS_READ,
                ),
                permissions,
            )
        }
}
