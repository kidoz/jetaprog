package su.kidoz.jetaprog.plugins.kotlin.mpp

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.toList
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.GradleTaskRunner
import su.kidoz.jetaprog.build.gradle.JvmGradleTaskRunner
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.PluginManifest
import java.io.File

private val logger = KotlinLogging.logger {}

/** Discover targets on command without requiring Kotlin editor services. */
public class KotlinMultiplatformPlugin :
    BasePlugin(
        manifest = descriptor(),
    ) {
    private var runner: GradleTaskRunner? = null

    override suspend fun onActivate() {
        registerCommands()
    }

    override suspend fun onDeactivate() {
        runner?.cancelTask()
        runner = null
        logger.info { "Deactivating Kotlin Multiplatform support" }
    }

    private suspend fun detectModules(workspacePath: String): List<KmpModule> {
        val buildScripts =
            context.workspace.findFiles("build.gradle.kts", exclude = "build", maxResults = MAX_BUILD_SCRIPTS) +
                context.workspace.findFiles("build.gradle", exclude = "build", maxResults = MAX_BUILD_SCRIPTS)
        return buildScripts
            .mapNotNull { scriptPath -> detectModule(workspacePath, scriptPath) }
            .sortedBy { it.path }
    }

    private suspend fun detectModule(
        workspacePath: String,
        scriptPath: String,
    ): KmpModule? {
        val script = context.workspace.readFile(scriptPath).getOrDefault("")
        val moduleDir = File(scriptPath).parentFile ?: return null
        val sourceSetDirectories =
            context.workspace
                .listDirectory(File(moduleDir, "src").path)
                .getOrNull()
                .orEmpty()
                .filter { it.isDirectory }
                .map { it.name }

        val appliesPlugin = KotlinMultiplatformBuildScript.appliesMultiplatformPlugin(script)
        val hasCommonMain = COMMON_MAIN_SOURCE_SET in sourceSetDirectories
        if (!appliesPlugin && !hasCommonMain) return null

        val targets =
            KotlinMultiplatformBuildScript.declaredTargets(script) +
                KotlinMultiplatformBuildScript.targetsFromSourceSetDirectories(sourceSetDirectories)
        return KmpModule(
            path = moduleDir.relativeToOrSelf(File(workspacePath)).path.ifEmpty { "." },
            targets = targets.toSortedSet().toList(),
        )
    }

    private fun registerCommands() {
        context.commands
            .registerCommand(LIST_TARGETS_COMMAND) {
                val root = context.workspace.rootPath ?: return@registerCommand NO_MODULES
                formatTargets(detectModules(root))
            }.also { context.subscriptions.add(it) }
        registerGradleCommand(COMPILE_COMMAND) { args ->
            targetArgument(args)?.let { KotlinMultiplatformBuildScript.compileTaskFor(it) } ?: ASSEMBLE_TASK
        }
        registerGradleCommand(TEST_COMMAND) { args ->
            targetArgument(args)?.let { KotlinMultiplatformBuildScript.testTaskFor(it) } ?: ALL_TESTS_TASK
        }
    }

    private fun targetArgument(args: List<Any?>): String? = args.filterIsInstance<String>().firstOrNull()

    private fun formatTargets(modules: List<KmpModule>): String =
        if (modules.isEmpty()) {
            NO_MODULES
        } else {
            modules.joinToString("\n") { module ->
                val targets =
                    if (module.targets.isEmpty()) "no targets declared" else module.targets.joinToString(", ")
                "${module.path}: $targets"
            }
        }

    private fun registerGradleCommand(
        commandId: String,
        taskFor: (List<Any?>) -> String,
    ) {
        context.commands
            .registerCommand(commandId) { args -> runGradleTask(taskFor(args)) }
            .also { context.subscriptions.add(it) }
    }

    private suspend fun runGradleTask(taskPath: String): String {
        val root = context.workspace.rootPath ?: return NO_MODULES
        if (detectModules(root).isEmpty() && !context.build.hasDependency(MULTIPLATFORM_PLUGIN_ID)) return NO_MODULES
        val gradleProject = GradleProject(rootPath = root)
        val taskRunner = runner ?: JvmGradleTaskRunner(JvmProcessExecutor()).also { runner = it }
        return taskRunner
            .runTask(gradleProject, taskPath)
            .fold(
                onSuccess = { output -> output.toList().joinToString("\n") { formatGradleOutput(it) } },
                onFailure = { error -> "Command failed: ${error.message}" },
            )
    }

    public companion object {
        /** Cheap build-file evidence used before constructing Kotlin tooling. */
        public fun appliesTo(script: String): Boolean =
            KotlinMultiplatformBuildScript.appliesMultiplatformPlugin(script)

        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "Kotlin Multiplatform Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Kotlin Multiplatform detection, target discovery, and Gradle task commands",
                activationEvents = commands.map { "onCommand:${it.command}" },
                contributes = Contributions(commands = commands),
            )

        /** Plugin identifier used by the bundled plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.kotlin.multiplatform"

        internal const val LIST_TARGETS_COMMAND = "kotlin.mpp.targets.list"
        internal const val COMPILE_COMMAND = "kotlin.mpp.compile"
        internal const val TEST_COMMAND = "kotlin.mpp.test"

        private const val NO_MODULES = "No Kotlin Multiplatform modules detected"
        private val commands =
            listOf(
                CommandContribution(LIST_TARGETS_COMMAND, "Kotlin Multiplatform: List Targets"),
                CommandContribution(COMPILE_COMMAND, "Kotlin Multiplatform: Compile"),
                CommandContribution(TEST_COMMAND, "Kotlin Multiplatform: Test"),
            )

        private const val MULTIPLATFORM_PLUGIN_ID = "org.jetbrains.kotlin.multiplatform"
        private const val COMMON_MAIN_SOURCE_SET = "commonMain"
        private const val ASSEMBLE_TASK = "assemble"
        private const val ALL_TESTS_TASK = "allTests"
        private const val MAX_BUILD_SCRIPTS = 64
    }
}

/**
 * A Gradle module that applies Kotlin Multiplatform.
 */
internal data class KmpModule(
    /** Module directory relative to the workspace root (`.` for the root module). */
    val path: String,
    /** Declared target names, e.g. `jvm`, `js`, `iosArm64`. */
    val targets: List<String>,
)
