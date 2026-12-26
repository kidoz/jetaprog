package su.kidoz.jetaprog.plugins.meson

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.meson.JvmMesonRunner
import su.kidoz.jetaprog.build.meson.MesonOutput
import su.kidoz.jetaprog.build.meson.MesonProject
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.PluginManifest

/** Build commands available independently of the languages used in the Meson project. */
public class MesonPlugin(
    private val onConfigured: () -> Unit = {},
) : BasePlugin(manifest = descriptor()) {
    private val runner = JvmMesonRunner(JvmProcessExecutor())
    private val lock = Mutex()

    override suspend fun onActivate() {
        for ((id, _) in commands) {
            context.commands
                .registerCommand(id) { args ->
                    val project = selectedProject() ?: return@registerCommand "No Meson project found"
                    // The runner tracks one cancellable process at a time.
                    lock.withLock { execute(id, project, args.filterIsInstance<String>()) }
                }.also { context.subscriptions.add(it) }
        }
    }

    override suspend fun onDeactivate() {
        runner.cancel()
    }

    private suspend fun selectedProject(): MesonProject? {
        val workspace = context.workspace.rootPath ?: return null
        val path =
            context.editor.activeEditor
                ?.document
                ?.uri
                ?.value
                ?.filePath()
        return withContext(Dispatchers.IO) { MesonProjects.resolve(workspace, path) }
    }

    private suspend fun execute(
        id: String,
        project: MesonProject,
        args: List<String>,
    ): String {
        val names = args.filterNot { it.startsWith("-") }
        val result =
            when (id) {
                "meson.setup" -> {
                    runner.setup(project, reconfigure = "--reconfigure" in args)
                }

                "meson.compile", "vala.build" -> {
                    runner.compile(project, targets = names)
                }

                "meson.test", "vala.test" -> {
                    runner.test(project, suites = names)
                }

                "meson.clean" -> {
                    runner.clean(project)
                }

                "meson.install" -> {
                    runner.install(
                        project,
                        destDir = args.find { it.startsWith("--destdir=") }?.substringAfter("="),
                    )
                }

                else -> {
                    error("Unknown Meson command $id")
                }
            }
        val output = result.getOrElse { return "Command failed: ${it.message}" }.toList()
        if (id == "meson.setup" && output.any { it is MesonOutput.BuildFinished && it.success }) onConfigured()
        return output.joinToString("\n", transform = ::formatMesonOutput)
    }

    private fun formatMesonOutput(output: MesonOutput): String =
        when (output) {
            is MesonOutput.Stdout -> {
                output.line
            }

            is MesonOutput.Stderr -> {
                "[stderr] ${output.line}"
            }

            is MesonOutput.CompileStarted -> {
                "Compiling ${output.target}..."
            }

            is MesonOutput.CompileProgress -> {
                "[${output.current}/${output.total}] ${output.target}"
            }

            is MesonOutput.CompileCompleted -> {
                val status = if (output.success) "OK" else "FAILED"
                "Compiled ${output.target}: $status"
            }

            is MesonOutput.TestStarted -> {
                "Running test: ${output.testName}"
            }

            is MesonOutput.TestCompleted -> {
                val status = output.outcome.name.lowercase()
                val duration = output.duration?.let { " (${it}ms)" } ?: ""
                "Test ${output.testName}: $status$duration"
            }

            is MesonOutput.BuildFinished -> {
                val status = if (output.success) "SUCCESS" else "FAILED"
                "Build $status (exit code: ${output.exitCode})"
            }
        }

    public companion object {
        /** Stable ID for the Meson build switch. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.meson"

        private val commands =
            listOf(
                "meson.setup" to "Meson: Setup",
                "meson.compile" to "Meson: Compile",
                "meson.test" to "Meson: Test",
                "meson.clean" to "Meson: Clean",
                "meson.install" to "Meson: Install",
                "vala.build" to "Vala: Build with Meson",
                "vala.test" to "Vala: Test with Meson",
            )

        /** Advertise commands before creating the runner. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "Meson Build Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Configure, build, test and install Meson projects",
                activationEvents = commands.map { (id, _) -> "onCommand:$id" },
                contributes =
                    Contributions(
                        commands =
                            commands.map { (id, title) ->
                                CommandContribution(command = id, title = title, category = "Meson")
                            },
                    ),
            )
    }
}
