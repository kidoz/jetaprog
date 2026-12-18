package su.kidoz.jetaprog.build.dotnet

/** Executables and host environment shared by the .NET CLI, Roslyn and debugger. */
public data class DotNetToolchain(
    val cli: String = "dotnet",
    val roslyn: String = "roslyn-language-server",
    val debugger: String = "netcoredbg",
    val environment: Map<String, String> = emptyMap(),
)
