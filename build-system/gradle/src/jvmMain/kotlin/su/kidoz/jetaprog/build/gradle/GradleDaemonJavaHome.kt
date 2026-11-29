package su.kidoz.jetaprog.build.gradle

import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.File
import java.io.FileReader
import java.util.Properties

private val logger = KotlinLogging.logger {}

/**
 * Picks the Java home the Gradle Tooling API should start its daemon on.
 *
 * Left unset, the Tooling API starts the daemon on the Java home of the JVM running the IDE. In the
 * packaged app that home is a trimmed runtime without `bin/java`, so Gradle brings the daemon up on an
 * unrelated JVM and then rejects it with "The newly created daemon process has a different context
 * than expected". When the current home cannot host a daemon, an installed JDK is used instead: the
 * build's `org.gradle.java.home`, then `JAVA_HOME`, then the newest JDK found in the well-known
 * install locations.
 */
internal object GradleDaemonJavaHome {
    private const val GRADLE_JAVA_HOME = "org.gradle.java.home"
    private const val JAVA_VERSION = "JAVA_VERSION"
    private const val GRADLE_PROPERTIES = "gradle.properties"
    private const val RELEASE = "release"

    /** The Java home to pass to the Tooling API, or `null` to keep its default. */
    fun resolve(projectRoot: File): File? {
        val current = File(System.getProperty("java.home"))
        val env = System.getenv()
        val userHome = File(System.getProperty("user.home"))
        val installed = installRoots(env, System.getProperty("os.name").orEmpty(), userHome).flatMap(::jdkHomes)
        val replacement = select(current, configured(projectRoot, env, userHome), installed)
        if (replacement != null) {
            logger.info { "Java home $current cannot host a Gradle daemon; using $replacement instead" }
        }
        return replacement
    }

    /**
     * Keeps the default (`null`) when [currentJavaHome] can host a daemon. Otherwise returns the first
     * usable explicit [configured] choice, or else the highest-version usable [installed] JDK.
     */
    fun select(
        currentJavaHome: File,
        configured: List<File>,
        installed: List<File>,
    ): File? {
        if (canHostDaemon(currentJavaHome)) return null
        configured.firstOrNull(::canHostDaemon)?.let { return it }
        return installed.filter(::canHostDaemon).maxWithOrNull(newestVersionFirst)
    }

    /** Orders homes by Java version, newest first, then by path so the choice is stable. */
    private val newestVersionFirst: Comparator<File> =
        Comparator<File> { left, right -> compareVersions(javaVersion(left), javaVersion(right)) }
            .thenBy { it.invariantSeparatorsPath }

    /** Numeric component-wise comparison; a home with no readable version sorts lowest. */
    private fun compareVersions(
        left: List<Int>,
        right: List<Int>,
    ): Int {
        for (index in 0 until maxOf(left.size, right.size)) {
            val difference = (left.getOrNull(index) ?: 0) - (right.getOrNull(index) ?: 0)
            if (difference != 0) return difference
        }
        return 0
    }

    /**
     * A home hosts a daemon only when it ships both a `java` launcher and a `release` file, as every
     * JDK does. Packaged runtimes have no launcher, and OS stubs such as macOS `/usr/bin/java` have no
     * `release` file next to them.
     */
    fun canHostDaemon(home: File): Boolean = javaLauncher(File(home, "bin")) != null && File(home, RELEASE).isFile

    /** The `JAVA_VERSION` from the home's `release` file as numeric components, or empty when unreadable. */
    fun javaVersion(home: File): List<Int> {
        val release = File(home, "release")
        if (!release.isFile) return emptyList()
        val version =
            runCatching { Properties().apply { FileReader(release).use(::load) }.getProperty(JAVA_VERSION) }
                .getOrNull()
                ?.trim()
                ?.trim('"')
                ?: return emptyList()
        return version.substringBefore('-').split('.').mapNotNull(String::toIntOrNull)
    }

    /**
     * Explicit choices, most specific first: `org.gradle.java.home` from the user's and then the
     * project's `gradle.properties` (Gradle's own precedence), then `JAVA_HOME`, then the `java`
     * launcher found on `PATH`. The user's Gradle home is `GRADLE_USER_HOME`, or `.gradle` below
     * [userHome].
     */
    fun configured(
        projectRoot: File,
        env: Map<String, String>,
        userHome: File,
    ): List<File> =
        buildList {
            gradleJavaHome(File(gradleUserHome(env, userHome), GRADLE_PROPERTIES))?.let(::add)
            gradleJavaHome(File(projectRoot, GRADLE_PROPERTIES))?.let(::add)
            env["JAVA_HOME"]?.takeIf(String::isNotBlank)?.let { add(File(it)) }
            javaHomeOnPath(env["PATH"].orEmpty())?.let(::add)
        }

    /**
     * Directories that JDK installers and toolchain provisioners populate on an OS named [osName].
     * [select] picks the newest usable JDK found under them.
     */
    fun installRoots(
        env: Map<String, String>,
        osName: String,
        userHome: File,
    ): List<File> =
        buildList {
            add(File(gradleUserHome(env, userHome), "jdks"))
            add(File(userHome, ".sdkman/candidates/java"))
            when {
                osName.startsWith("Mac") -> {
                    add(File("/Library/Java/JavaVirtualMachines"))
                    add(File(userHome, "Library/Java/JavaVirtualMachines"))
                }

                osName.startsWith("Windows") -> {
                    listOf("ProgramFiles", "ProgramFiles(x86)", "ProgramW6432")
                        .mapNotNull(env::get)
                        .forEach { base ->
                            listOf("Java", "Eclipse Adoptium", "Zulu", "Amazon Corretto", "Microsoft", "BellSoft")
                                .forEach { add(File(base, it)) }
                        }
                }

                else -> {
                    add(File("/usr/lib/jvm"))
                    add(File("/usr/java"))
                }
            }
        }

    /**
     * JDK homes directly below [root] plus the nested layouts toolchain provisioners and macOS
     * bundles use: `<root>/<jdk>`, `<root>/<jdk>/Contents/Home`, `<root>/<vendor>/<jdk>` and
     * `<root>/<vendor>/<jdk>/Contents/Home`.
     */
    fun jdkHomes(root: File): List<File> {
        val children = root.listFiles { file -> file.isDirectory }.orEmpty()
        return children.flatMap { child ->
            val nested = child.listFiles { file -> file.isDirectory }.orEmpty()
            listOf(child, File(child, "Contents/Home")) + nested + nested.map { File(it, "Contents/Home") }
        }
    }

    private fun gradleUserHome(
        env: Map<String, String>,
        userHome: File,
    ): File = env["GRADLE_USER_HOME"]?.takeIf(String::isNotBlank)?.let(::File) ?: File(userHome, ".gradle")

    private fun gradleJavaHome(propertiesFile: File): File? {
        if (!propertiesFile.isFile) return null
        val home =
            runCatching { Properties().apply { FileReader(propertiesFile).use(::load) }.getProperty(GRADLE_JAVA_HOME) }
                .getOrNull()
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: return null
        return File(home)
    }

    /** The home behind the first `java` launcher on [path] that can host a daemon; OS stubs cannot. */
    private fun javaHomeOnPath(path: String): File? =
        path
            .split(File.pathSeparatorChar)
            .asSequence()
            .filter(String::isNotBlank)
            .map(::File)
            .mapNotNull { directory ->
                javaLauncher(directory)?.let { launcher ->
                    runCatching { launcher.canonicalFile }
                        .getOrDefault(launcher)
                        .parentFile
                        ?.parentFile
                }
            }.firstOrNull(::canHostDaemon)

    private fun javaLauncher(directory: File): File? =
        listOf("java", "java.exe")
            .map {
                File(directory, it)
            }.firstOrNull { it.isFile }
}
