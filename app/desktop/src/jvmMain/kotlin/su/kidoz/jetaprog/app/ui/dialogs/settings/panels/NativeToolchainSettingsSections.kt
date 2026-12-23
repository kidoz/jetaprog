package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingRow
import su.kidoz.jetaprog.app.ui.dialogs.settings.controls.SettingSection
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.model.CFamilyConfig
import su.kidoz.jetaprog.settings.model.CFamilyHeaderInsertion
import su.kidoz.jetaprog.settings.model.CFamilyStandard
import su.kidoz.jetaprog.settings.model.CMakeBuildType
import su.kidoz.jetaprog.settings.model.CMakeConfig
import su.kidoz.jetaprog.settings.model.MesonBackend
import su.kidoz.jetaprog.settings.model.MesonBuildType
import su.kidoz.jetaprog.settings.model.MesonConfig
import su.kidoz.jetaprog.settings.model.NativeDebugConfig
import su.kidoz.jetaprog.settings.model.NativeDebuggerType
import su.kidoz.jetaprog.settings.model.ToolsSettings

@Composable
internal fun NativeBuildSettingsSections(
    settings: ToolsSettings,
    onIntent: (SettingsIntent) -> Unit,
) {
    SettingSection(title = "CMAKE & MESON") {
        CMakeSettingsFields(settings.buildSystems.cmake, onIntent)
        MesonSettingsFields(settings.buildSystems.meson, onIntent)
    }
    CFamilySettingsSection(settings.cFamily, onIntent)
    NativeDebugSettingsSection(settings.nativeDebug, onIntent)
}

@Composable
private fun CMakeSettingsFields(
    config: CMakeConfig,
    onIntent: (SettingsIntent) -> Unit,
) {
    fun update(next: CMakeConfig) = onIntent(SettingsIntent.UpdateCMakeSettings(next))

    IntelliJTextField(
        value = config.executable,
        onValueChange = { update(config.copy(executable = it)) },
        label = "CMake executable",
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
    )
    IntelliJTextField(
        value = config.generator.orEmpty(),
        onValueChange = { update(config.copy(generator = it.ifBlank { null })) },
        label = "CMake generator (optional)",
        placeholder = "Ninja or Visual Studio 18 2026",
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
    )
    IntelliJTextField(
        value = config.buildDir,
        onValueChange = { update(config.copy(buildDir = it)) },
        label = "CMake build directory",
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
    )
    IntelliJDropdown(
        selectedItem = config.buildType,
        items = CMakeBuildType.entries,
        onItemSelected = { update(config.copy(buildType = it)) },
        label = "CMake build type",
        itemToString = { it.value },
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
    )
}

@Composable
private fun MesonSettingsFields(
    config: MesonConfig,
    onIntent: (SettingsIntent) -> Unit,
) {
    fun update(next: MesonConfig) = onIntent(SettingsIntent.UpdateMesonSettings(next))

    IntelliJTextField(
        value = config.executable,
        onValueChange = { update(config.copy(executable = it)) },
        label = "Meson executable",
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
    )
    IntelliJTextField(
        value = config.buildDir,
        onValueChange = { update(config.copy(buildDir = it)) },
        label = "Meson build directory",
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
    )
    IntelliJDropdown(
        selectedItem = config.buildType,
        items = MesonBuildType.entries,
        onItemSelected = { update(config.copy(buildType = it)) },
        label = "Meson build type",
        itemToString = { it.value },
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
    )
    IntelliJDropdown(
        selectedItem = config.backend,
        items = MesonBackend.entries,
        onItemSelected = { update(config.copy(backend = it)) },
        label = "Meson backend",
        itemToString = { it.value },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun CFamilySettingsSection(
    config: CFamilyConfig,
    onIntent: (SettingsIntent) -> Unit,
) {
    fun update(next: CFamilyConfig) = onIntent(SettingsIntent.UpdateCFamilySettings(next))
    val cStandards = CFamilyStandard.entries.filter { it.clangFlag in setOf("c99", "c11", "c17", "c23") }
    val cppStandards = CFamilyStandard.entries.filter { it.clangFlag.startsWith("c++") }

    SettingSection(title = "C / C++ (clangd)") {
        IntelliJTextField(
            value = config.clangdExecutable,
            onValueChange = { update(config.copy(clangdExecutable = it)) },
            label = "clangd executable",
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
        )
        IntelliJTextField(
            value = config.clangdArguments.joinToString(" "),
            onValueChange = { text ->
                update(config.copy(clangdArguments = text.split(' ').filter { it.isNotBlank() }))
            },
            label = "Extra clangd arguments",
            placeholder = "--log=verbose",
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
        )
        IntelliJTextField(
            value = config.queryDriver,
            onValueChange = { update(config.copy(queryDriver = it)) },
            label = "Cross-compiler query-driver globs",
            placeholder = "/opt/**/g++-*,/usr/bin/arm-none-eabi-*",
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
        )
        IntelliJTextField(
            value = config.cmakeLanguageServer,
            onValueChange = { update(config.copy(cmakeLanguageServer = it)) },
            label = "CMake script language server (neocmakelsp, optional)",
            placeholder = "neocmakelsp on PATH or full executable path",
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
        )
        IntelliJTextField(
            value = config.cmakePreset,
            onValueChange = { update(config.copy(cmakePreset = it)) },
            label = "Preferred CMake configure preset",
            placeholder = "default or conan-debug",
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
        )
        IntelliJTextField(
            value = config.vcpkgToolchainFile,
            onValueChange = { update(config.copy(vcpkgToolchainFile = it)) },
            label = "vcpkg.cmake toolchain path (non-preset CMake builds)",
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
        )

        BoolRow("clang-tidy diagnostics", "Run clang-tidy checks inside clangd", config.clangTidy) {
            update(config.copy(clangTidy = it))
        }
        BoolRow(
            "Function argument placeholders",
            "Insert parameter placeholders when completing calls",
            config.argumentPlaceholders,
        ) {
            update(config.copy(argumentPlaceholders = it))
        }
        BoolRow(
            "Header insertion on completion",
            "Use IWYU header insertion when accepting completions",
            config.headerInsertion == CFamilyHeaderInsertion.IWYU,
        ) {
            update(config.copy(headerInsertion = if (it) CFamilyHeaderInsertion.IWYU else CFamilyHeaderInsertion.NEVER))
        }
        BoolRow("C++20 modules support", "Pass --experimental-modules-support to clangd", config.modulesSupport) {
            update(config.copy(modulesSupport = it))
        }
        BoolRow("Dim inactive #if regions", "Show preprocessor-inactive code in muted text", config.inactiveRegions) {
            update(config.copy(inactiveRegions = it))
        }
        BoolRow(
            "clangd file activity in status bar",
            "Show per-file clangd worker state while parsing or indexing",
            config.fileStatus,
        ) {
            update(config.copy(fileStatus = it))
        }
        BoolRow(
            "Override project C/C++ standards",
            "Also pass standard flags to CMake/Meson builds (off by default)",
            config.overrideProjectStandards,
        ) {
            update(config.copy(overrideProjectStandards = it))
        }
        if (config.overrideProjectStandards) {
            IntelliJDropdown(
                selectedItem = config.overrideCStandard.takeIf { it in cStandards } ?: CFamilyStandard.C23,
                items = cStandards,
                onItemSelected = { update(config.copy(overrideCStandard = it)) },
                label = "Override C standard",
                itemToString = { it.name },
                modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
            )
            IntelliJDropdown(
                selectedItem = config.overrideCppStandard,
                items = cppStandards,
                onItemSelected = { update(config.copy(overrideCppStandard = it)) },
                label = "Override C++ standard",
                itemToString = { it.name },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun BoolRow(
    label: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    SettingRow(label = label, description = description) {
        IntelliJCheckbox(checked = checked, onCheckedChange = onChange, accessibleLabel = label)
    }
}

@Composable
private fun NativeDebugSettingsSection(
    config: NativeDebugConfig,
    onIntent: (SettingsIntent) -> Unit,
) {
    fun update(next: NativeDebugConfig) = onIntent(SettingsIntent.UpdateNativeDebugSettings(next))

    SettingSection(title = "NATIVE DEBUGGING") {
        IntelliJDropdown(
            selectedItem = config.debugger,
            items = NativeDebuggerType.entries,
            onItemSelected = { update(config.copy(debugger = it)) },
            label = "Native debug adapter",
            itemToString = {
                when (it) {
                    NativeDebuggerType.AUTO -> "Automatic (lldb-dap, fallback lldb-vscode)"
                    NativeDebuggerType.LLDB_DAP -> "lldb-dap"
                    NativeDebuggerType.GDB -> "GDB (--interpreter=dap)"
                }
            },
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
        )
        IntelliJTextField(
            value = config.executable,
            onValueChange = { update(config.copy(executable = it)) },
            label = "Debug adapter executable override",
            placeholder = "lldb-dap or gdb",
            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
        )
        IntelliJTextField(
            value = config.adapterArguments.joinToString(" "),
            onValueChange = { text ->
                update(config.copy(adapterArguments = text.split(' ').filter { it.isNotBlank() }))
            },
            label = "Extra debug adapter arguments",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
