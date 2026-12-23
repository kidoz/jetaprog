package su.kidoz.jetaprog.dap.service

import su.kidoz.jetaprog.platform.process.CommandResolver

public data class NativeDebugOptions(
    /** `auto` or `lldb-dap` selects LLDB; `gdb` selects GDB's built-in DAP server. */
    val debugger: String = "auto",
    val executable: String = "",
    val adapterArguments: List<String> = emptyList(),
)

internal data class ResolvedNativeDebug(
    val adapter: DebugAdapterConfig,
    val adapterId: String,
)

internal fun resolveNativeDebug(
    options: NativeDebugOptions,
    workspacePath: String,
    findExecutable: (String) -> String? = { CommandResolver.find(it) },
): ResolvedNativeDebug {
    if (options.debugger.equals("gdb", ignoreCase = true)) {
        val binary = options.executable.ifBlank { findExecutable("gdb") ?: "gdb" }
        val args =
            buildList {
                if (options.adapterArguments.none { it.contains("interpreter=dap") }) {
                    add("--interpreter=dap")
                }
                addAll(options.adapterArguments)
            }
        return ResolvedNativeDebug(
            adapter =
                DebugAdapterConfig(
                    command = listOf(binary) + args,
                    workingDirectory = workspacePath,
                    isNative = true,
                ),
            adapterId = "gdb",
        )
    }

    val candidates =
        listOf(options.executable).filter { it.isNotBlank() } +
            listOf("lldb-dap", "lldb-dap-23", "lldb-dap-22", "lldb-dap-21", "lldb-dap-20", "lldb-vscode")
    val binary =
        candidates.firstNotNullOfOrNull { candidate -> findExecutable(candidate) }
            ?: options.executable.ifBlank { "lldb-dap" }
    return ResolvedNativeDebug(
        adapter =
            DebugAdapterConfig(
                command = listOf(binary) + options.adapterArguments,
                workingDirectory = workspacePath,
                isNative = true,
            ),
        adapterId = "lldb-dap",
    )
}
