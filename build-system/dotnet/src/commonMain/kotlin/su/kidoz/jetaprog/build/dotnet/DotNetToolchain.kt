package su.kidoz.jetaprog.build.dotnet

/** Executables and host environment shared by the .NET CLI, Roslyn and debugger. */
public data class DotNetToolchain(
    val cli: String = "dotnet",
    val roslyn: String = "roslyn-language-server",
    val debugger: String = "netcoredbg",
    val environment: Map<String, String> = emptyMap(),
    val csharpier: String = "dotnet-csharpier",
    val ilspy: String = "ilspycmd",
    val fsautomation: String = "fsautomation",
    val logDirectory: String? = null,
    val roslynLogLevel: String = "Warning",
    val inlayHintsEnabled: Boolean = true,
    /** Resolved executable or managed DLL for language services and source debugging. */
    val dotPrologServer: String? = null,
    /** Loose-file mode. Project sessions use the SDK's evaluated settings. */
    val dotPrologMode: String = "modern",
) {
    /** Launch the managed server without mixing build output into the protocol stream. */
    public val dotPrologCommand: List<String>?
        get() = dotPrologServer?.let { if (it.endsWith(".dll", true)) listOf(cli, it) else listOf(it) }

    /** Project evaluation runs on the same host as build and run. */
    public val dotPrologEnvironment: Map<String, String>
        get() = environment + ("DOTPROLOG_DOTNET_PATH" to cli)
}
