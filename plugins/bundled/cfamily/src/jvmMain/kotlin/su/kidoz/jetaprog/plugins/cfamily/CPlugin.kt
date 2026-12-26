package su.kidoz.jetaprog.plugins.cfamily

import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest

/**
 * C language support plugin for JetaProg, targeting C23.
 *
 * Provides:
 * - clangd language server integration (completion, navigation, diagnostics, code actions)
 * - clang-tidy diagnostics and clang-format formatting
 * - CMake and Meson build integration, including the compilation database clangd needs
 * - C23 syntax highlighting via [su.kidoz.jetaprog.editor.syntax.c.CLexer]
 *
 * @param cStandard The C standard to configure builds and generated clangd config with.
 * @param processExecutor Launcher shared with workspace build tools.
 * @param clangdHost Optional session manager for project-specific clangd processes.
 */
public class CPlugin(
    cStandard: CStandard = CStandard.LATEST,
    clangdHost: ClangdHost? = null,
    processExecutor: ProcessExecutor = JvmProcessExecutor(),
    toolOptions: () -> CFamilyToolOptions = { CFamilyToolOptions() },
    onBuildDiagnostic: (String, CFamilyBuildDiagnostic) -> Unit = { _, _ -> },
    onBuildStarted: () -> Unit = {},
) : CFamilyPlugin(
        clangdHost = clangdHost,
        processExecutor = processExecutor,
        toolOptions = toolOptions,
        onBuildDiagnostic = onBuildDiagnostic,
        onBuildStarted = onBuildStarted,
        manifest = descriptor(),
        languageId = LanguageId.C,
        commandPrefix = "c",
        extensions = CFamilyFiles.C_EXTENSIONS + CFamilyFiles.C_HEADER_EXTENSIONS,
        aliases = listOf("C"),
        cStandard = cStandard,
    ) {
    public companion object {
        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "C Language Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "C23 language support with clangd, clang-format and CMake/Meson integration",
                activationEvents = listOf("onLanguage:c"),
                contributes =
                    Contributions(
                        languages =
                            listOf(
                                LanguageContribution(
                                    id = "c",
                                    extensions = CFamilyFiles.C_EXTENSIONS + CFamilyFiles.C_HEADER_EXTENSIONS,
                                    aliases = listOf("C", "c"),
                                ),
                            ),
                        commands =
                            listOf(
                                CommandContribution("c.configure", "Configure", CATEGORY),
                                CommandContribution("c.build", "Build", CATEGORY),
                                CommandContribution("c.test", "Run Tests", CATEGORY),
                                CommandContribution("c.clean", "Clean", CATEGORY),
                                CommandContribution("c.install", "Install", CATEGORY),
                                CommandContribution("c.switchHeader", "Switch Between Source and Header", CATEGORY),
                                CommandContribution("c.conanInstall", "Install Conan Dependencies", CATEGORY),
                                CommandContribution("c.captureMake", "Capture Make Build with Bear", CATEGORY),
                                CommandContribution("c.writeClangdConfig", "Write .clangd Config", CATEGORY),
                            ),
                    ),
            )

        /** The plugin identifier used by the plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.c"

        private const val CATEGORY = "C"
    }
}
