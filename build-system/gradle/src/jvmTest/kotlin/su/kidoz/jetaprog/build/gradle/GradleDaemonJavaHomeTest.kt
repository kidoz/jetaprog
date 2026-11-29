package su.kidoz.jetaprog.build.gradle

import org.junit.jupiter.api.Assumptions
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GradleDaemonJavaHomeTest {
    private val temp = Files.createTempDirectory("gradle-daemon-java-home").toFile()
    private val packagedRuntime = File(temp, "packaged-runtime").apply { mkdirs() }

    @AfterTest
    fun tearDown() {
        temp.deleteRecursively()
    }

    @Test
    fun keepsTheCurrentJavaHomeWhenItShipsALauncher() {
        val result =
            GradleDaemonJavaHome.select(
                currentJavaHome = jdk("26.0.2"),
                configured = listOf(jdk("17.0.9")),
                installed = listOf(jdk("21.0.5")),
            )

        assertNull(result)
    }

    @Test
    fun prefersTheFirstUsableExplicitChoiceOverInstalledJdks() {
        val explicit = jdk("17.0.9")
        val result =
            GradleDaemonJavaHome.select(
                currentJavaHome = packagedRuntime,
                configured = listOf(File(temp, "missing"), explicit, jdk("21.0.5")),
                installed = listOf(jdk("25.0.5.1")),
            )

        assertEquals(explicit, result)
    }

    @Test
    fun fallsBackToTheHighestVersionInstalledJdk() {
        jdk("17.0.13.1")
        jdk("1.8.0_414")
        jdk("21.0.9")
        val expected = jdk("25.0.5.1")
        val result =
            GradleDaemonJavaHome.select(
                currentJavaHome = packagedRuntime,
                configured = emptyList(),
                installed = listOf(jdk("17.0.13.1"), File(temp, "jdk-without-launcher"), expected, jdk("1.8.0_414")),
            )

        assertEquals(expected, result)
    }

    @Test
    fun givesUpWhenNoHomeShipsALauncher() {
        val result =
            GradleDaemonJavaHome.select(
                currentJavaHome = packagedRuntime,
                configured = listOf(File(temp, "missing")),
                installed = listOf(packagedRuntime),
            )

        assertNull(result)
    }

    @Test
    fun anOsJavaStubWithoutAReleaseFileIsNotAJdk() {
        File(temp, "usr/bin").mkdirs()
        File(temp, "usr/bin/java").writeText("")

        assertFalse(GradleDaemonJavaHome.canHostDaemon(File(temp, "usr")))
    }

    @Test
    fun javaStubOnPathIsSkipped() {
        val stubBin = File(temp, "stub-bin").apply { mkdirs() }
        File(stubBin, "java").writeText("")

        val result =
            GradleDaemonJavaHome.configured(
                projectRoot = temp,
                env = mapOf("PATH" to stubBin.path),
                userHome = File(temp, "user-home"),
            )

        assertEquals(emptyList(), result)
    }

    @Test
    fun explicitChoicesFollowGradlePrecedenceThenEnvironment() {
        val gradleUserHome = File(temp, "gradle-user-home").apply { mkdirs() }
        val userJdk = jdk("17.0.9")
        val projectJdk = jdk("21.0.5")
        val envJdk = jdk("25.0.5.1")
        File(gradleUserHome, "gradle.properties").writeText("org.gradle.java.home=${userJdk.path}\n")
        File(temp, "gradle.properties").writeText("# ${projectJdk.path}\norg.gradle.java.home=${projectJdk.path}\n")

        val result =
            GradleDaemonJavaHome.configured(
                projectRoot = temp,
                env = mapOf("GRADLE_USER_HOME" to gradleUserHome.path, "JAVA_HOME" to envJdk.path, "PATH" to ""),
                userHome = File(temp, "unused-user-home"),
            )

        assertEquals(listOf(userJdk, projectJdk, envJdk), result)
    }

    @Test
    fun blankOrMissingConfigurationYieldsNoExplicitChoice() {
        val result =
            GradleDaemonJavaHome.configured(
                projectRoot = temp,
                env = mapOf("JAVA_HOME" to " ", "PATH" to ""),
                userHome = File(temp, "user-home"),
            )

        assertEquals(emptyList(), result)
    }

    @Test
    fun javaOnPathResolvesToItsHome() {
        Assumptions.assumeTrue(!System.getProperty("os.name").startsWith("Windows"), "symlinks need privileges")
        val jdk = jdk("21.0.5")
        File(temp, "bin").mkdirs()
        Files.createSymbolicLink(File(temp, "bin/java").toPath(), File(jdk, "bin/java").toPath())

        val result =
            GradleDaemonJavaHome.configured(
                projectRoot = temp,
                env = mapOf("PATH" to "${File(temp, "missing-dir")}${File.pathSeparator}${File(temp, "bin")}"),
                userHome = File(temp, "user-home"),
            )

        assertEquals(listOf(jdk.canonicalFile), result)
    }

    @Test
    fun installRootsFollowTheOperatingSystem() {
        val userHome = File(temp, "user-home")

        val mac = GradleDaemonJavaHome.installRoots(emptyMap(), "Mac OS X", userHome)
        val windows =
            GradleDaemonJavaHome.installRoots(
                mapOf("ProgramFiles" to "C:\\Program Files"),
                "Windows 11",
                userHome,
            )
        val linux = GradleDaemonJavaHome.installRoots(emptyMap(), "Linux", userHome)

        assertTrue(File("/Library/Java/JavaVirtualMachines") in mac)
        assertTrue(File("C:\\Program Files", "Java") in windows)
        assertTrue(File("C:\\Program Files", "Eclipse Adoptium") in windows)
        assertTrue(File("/usr/lib/jvm") in linux)
        assertEquals(File(userHome, ".gradle/jdks"), mac.first())
    }

    @Test
    fun installRootsHonourTheGradleUserHome() {
        val result =
            GradleDaemonJavaHome.installRoots(
                mapOf("GRADLE_USER_HOME" to "/custom/gradle"),
                "Linux",
                File(temp, "u"),
            )

        assertEquals(File("/custom/gradle/jdks"), result.first())
    }

    @Test
    fun jdkHomesCoverFlatBundledAndProvisionedLayouts() {
        val root = File(temp, "root")
        val flat = File(root, "jdk-17").let(::mkdirs)
        val bundle = File(root, "temurin-21.jdk/Contents/Home").let(::mkdirs)
        val provisioned = File(root, "adoptium-25/jdk-25.0.1").let(::mkdirs)
        val provisionedBundle = File(root, "adoptium-26/jdk-26/Contents/Home").let(::mkdirs)
        File(root, "not-a-jdk").mkdirs()

        val homes = GradleDaemonJavaHome.jdkHomes(root)

        assertTrue(flat in homes)
        assertTrue(bundle in homes)
        assertTrue(provisioned in homes)
        assertTrue(provisionedBundle in homes)
    }

    @Test
    fun javaVersionComesFromTheReleaseFile() {
        assertEquals(listOf(25, 0, 5, 1), GradleDaemonJavaHome.javaVersion(jdk("25.0.5.1")))
        assertEquals(listOf(21), GradleDaemonJavaHome.javaVersion(jdk("21-ea+9")))
        assertEquals(emptyList(), GradleDaemonJavaHome.javaVersion(packagedRuntime))
    }

    private fun jdk(version: String): File =
        File(temp, "jdk-$version").also { home ->
            File(home, "bin").mkdirs()
            File(home, "bin/java").writeText("")
            File(home, "release").writeText("JAVA_VERSION=\"$version\"\nIMPLEMENTOR=\"Eclipse Adoptium\"\n")
        }

    private fun mkdirs(file: File): File = file.apply { mkdirs() }
}
