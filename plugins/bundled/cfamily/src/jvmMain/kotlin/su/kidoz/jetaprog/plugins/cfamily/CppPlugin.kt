package su.kidoz.jetaprog.plugins.cfamily

import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest

/**
 * C++ language support plugin for JetaProg, targeting C++26.
 *
 * Provides:
 * - clangd language server integration (completion, navigation, diagnostics, code actions)
 * - clang-tidy diagnostics and clang-format formatting
 * - CMake and Meson build integration, including the compilation database clangd needs
 * - C++26 syntax highlighting via [su.kidoz.jetaprog.editor.syntax.cpp.CppLexer], covering
 *   modules, coroutines, contracts and the reflection operators
 *
 * @param cppStandard The C++ standard to configure builds and generated clangd config with.
 * @param processExecutor Launcher shared with workspace build tools.
 * @param clangdHost Optional session manager for project-specific clangd processes.
 */
public class CppPlugin(
    cppStandard: CppStandard = CppStandard.LATEST,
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
        languageId = LanguageId.CPP,
        commandPrefix = "cpp",
        extensions = CFamilyFiles.CPP_EXTENSIONS + CFamilyFiles.CPP_HEADER_EXTENSIONS,
        aliases = listOf("C++"),
        cppStandard = cppStandard,
    ) {
    public companion object {
        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "C++ Language Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "C++26 language support with clangd, clang-format and CMake/Meson integration",
                activationEvents = listOf("onLanguage:cpp"),
                contributes =
                    Contributions(
                        languages =
                            listOf(
                                LanguageContribution(
                                    id = "cpp",
                                    extensions = CFamilyFiles.CPP_EXTENSIONS + CFamilyFiles.CPP_HEADER_EXTENSIONS,
                                    aliases = listOf("C++", "cpp"),
                                ),
                            ),
                        commands =
                            listOf(
                                CommandContribution("cpp.configure", "Configure", CATEGORY),
                                CommandContribution("cpp.build", "Build", CATEGORY),
                                CommandContribution("cpp.test", "Run Tests", CATEGORY),
                                CommandContribution("cpp.clean", "Clean", CATEGORY),
                                CommandContribution("cpp.install", "Install", CATEGORY),
                                CommandContribution("cpp.switchHeader", "Switch Between Source and Header", CATEGORY),
                                CommandContribution("cpp.conanInstall", "Install Conan Dependencies", CATEGORY),
                                CommandContribution("cpp.captureMake", "Capture Make Build with Bear", CATEGORY),
                                CommandContribution("cpp.writeClangdConfig", "Write .clangd Config", CATEGORY),
                            ),
                    ),
            )

        /** The plugin identifier used by the plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.cpp"

        private const val CATEGORY = "C++"
    }
}
