package su.kidoz.jetaprog.app.build.java

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.file.Files

private val buildNames = listOf("build.gradle.kts", "build.gradle", "pom.xml")
private val excluded = setOf("build", "target", "node_modules", "out", "dist", "src", "bin", "obj")

private val watched =
    buildNames + listOf("settings.gradle", "settings.gradle.kts", "gradle.properties", "libs.versions.toml")

internal fun isJavaBuildFile(path: String): Boolean = File(path).name in watched

internal suspend fun readJavaBuildFiles(root: File): List<JavaScope> {
    val maven by lazy { MavenJavaLevels(root) }
    val scopes = mutableListOf<JavaScope>()
    val directories =
        root.walkTopDown().onEnter {
            it == root || (!it.name.startsWith('.') && it.name !in excluded && !Files.isSymbolicLink(it.toPath()))
        }
    for (directory in directories) {
        currentCoroutineContext().ensureActive()
        if (!directory.isDirectory) continue
        val build =
            buildNames.map(directory::resolve).firstOrNull {
                it.isFile && !Files.isSymbolicLink(it.toPath())
            } ?: continue
        val module = directory.relativeTo(root).invariantSeparatorsPath.ifEmpty { "." }
        try {
            scopes += if (build.name == "pom.xml") maven.read(build, module) else gradleHints(module, build.readText())
        } catch (_: IOException) {
            // A build file may disappear during a branch switch.
        }
    }
    return scopes
}

// Watching a pending Gradle import only needs the file names above.
private object GradlePatterns {
    val comments = Regex("""(?s)/\*.*?\*/|//[^\n]*""")
    private const val JAVA_TASK = "compile(?:Test)?Java"
    val taskBlock =
        Regex(
            """(?:\b$JAVA_TASK\b|named(?:<JavaCompile>)?\(["']$JAVA_TASK["']\))\s*\{([^{}]*)}""",
        )
    val releaseSetting = Regex("""\boptions\.release(?:\.set\(|\s*=\s*|\s+)["']?(\d+)\b""")
    val sourceSetting = Regex("""\bsourceCompatibility\s*(?:=\s*)?(?:JavaVersion\.VERSION_)?["']?([\d._]+)""")
    val toolchainSetting = Regex("""\bJavaLanguageVersion\.of\(\s*(\d+)\s*\)""")
}

/** Literal hints only. Real task options from a successful import always take precedence. */
internal fun gradleHints(
    module: String,
    text: String,
): List<JavaScope> {
    val script = text.replace(GradlePatterns.comments, "")
    val blocks = GradlePatterns.taskBlock.findAll(script).toList()
    val lines = script.replace(GradlePatterns.taskBlock, "").lines().flatMap { it.split(';') }
    val shared = lines.filterNot { it.contains("compileJava.") || it.contains("compileTestJava.") }
    val global = shared.joinToString("\n")
    return listOf("main", "test").map { name ->
        val task = if (name == "test") "compileTestJava" else "compileJava"
        val specific = blocks.filter { it.value.contains(task) }.map { it.groupValues[1] }
        val taskLines = lines.filter { it.contains("$task.") }
        val local = (specific + taskLines).joinToString("\n")

        fun literal(
            key: String,
            pattern: Regex,
        ): Int? {
            val text = if (key in local) local else global
            return pattern
                .findAll(text)
                .map { it.groupValues[1].javaRelease() }
                .distinct()
                .singleOrNull()
        }
        val release = literal("options.release", GradlePatterns.releaseSetting)
        val source = literal("sourceCompatibility", GradlePatterns.sourceSetting)
        val toolchain = literal("JavaLanguageVersion", GradlePatterns.toolchainSetting)
        val version =
            when {
                "options.release" in local || "options.release" in global -> release
                "sourceCompatibility" in local || "sourceCompatibility" in global -> source
                else -> toolchain
            }
        standardScope(module, name).copy(
            version = version,
            origin =
                when {
                    version == null -> "No literal compiler setting"
                    release != null -> "Gradle options.release"
                    source != null -> "Gradle sourceCompatibility"
                    else -> "Gradle toolchain"
                },
            preview = "--enable-preview" in local || "--enable-preview" in global,
            toolchain = toolchain,
            api = release,
            target = release,
        )
    }
}
