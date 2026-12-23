package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.agent.projectUserData
import su.kidoz.jetaprog.plugins.java.JavaPlugin
import su.kidoz.jetaprog.plugins.kotlin.KotlinPlugin
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import java.io.File

private val gradleSettings = setOf("settings.gradle", "settings.gradle.kts")
private val gradleScripts = setOf("build.gradle", "build.gradle.kts")
internal val jvmProjectMarkers = gradleSettings + gradleScripts + "pom.xml"

/** Gradle subprojects share settings. A nested Maven project or Gradle build owns its sources. */
internal fun jvmProjectRoot(
    workspace: String,
    path: String,
): String {
    val base = File(workspace).absoluteFile.normalize()
    val file = File(path).absoluteFile.normalize()
    if (!file.toPath().startsWith(base.toPath())) return file.parent
    var build: File? = null
    for (root in generateSequence(file.parentFile) { if (it == base) null else it.parentFile }) {
        if (gradleSettings.any { root.resolve(it).isFile }) return root.path
        if (build == null && gradleScripts.any { root.resolve(it).isFile }) build = root
        if (root.resolve("pom.xml").isFile) return (build ?: root).path
    }
    return (build ?: base).path
}

// On Apple Silicon, java_home can list Intel-only JDKs that cannot run. A single
// failed JDK probe can prevent JDT from importing the entire Maven or Gradle project.
internal fun javaServerEnvironment(
    os: String = System.getProperty("os.name"),
    arch: String = System.getProperty("os.arch"),
    javaArch: String? = System.getenv("JAVA_ARCH"),
): Map<String, String> =
    if (javaArch == null && os.startsWith("Mac") && arch in setOf("aarch64", "arm64")) {
        mapOf("JAVA_ARCH" to "arm64")
    } else {
        emptyMap()
    }

internal fun javaServers(
    workspace: String,
    registry: LanguageRegistry,
    idleMillis: StateFlow<Long>,
): ProjectLanguageServers<String> =
    jvmServers(workspace, registry, idleMillis, "java") { root ->
        // Eclipse refuses to import a project that contains the language server's data directory.
        val data = projectUserData(root).resolve("jdtls-workspace")
        LspServerConfig(
            name = JavaPlugin.LANGUAGE_SERVER_NAME,
            languageId = "java",
            environment = javaServerEnvironment(),
            initializationOptions =
                mapOf("extendedClientCapabilities" to mapOf("classFileContentsSupport" to true)),
            command = listOf(JavaPlugin.DEFAULT_LANGUAGE_SERVER_COMMAND, "-data", data.path),
        )
    }

internal fun kotlinServers(
    workspace: String,
    registry: LanguageRegistry,
    idleMillis: StateFlow<Long>,
): ProjectLanguageServers<String> {
    val command = KotlinPlugin.languageServerCommand()
    return jvmServers(workspace, registry, idleMillis, "kotlin") {
        command?.let {
            LspServerConfig(
                name = KotlinPlugin.DEFAULT_KOTLIN_LSP_COMMAND,
                languageId = "kotlin",
                command = listOf(it),
            )
        }
    }
}

private fun jvmServers(
    workspace: String,
    registry: LanguageRegistry,
    idleMillis: StateFlow<Long>,
    language: String,
    config: (String) -> LspServerConfig?,
): ProjectLanguageServers<String> =
    ProjectLanguageServers(
        registry = registry,
        idleMillis = idleMillis,
        languages = listOf(language),
        rootOf = { it },
        resolveDocument = { path, _ -> withContext(Dispatchers.IO) { jvmProjectRoot(workspace, path) } },
        configurations = { listOfNotNull(config(it)) },
    )
