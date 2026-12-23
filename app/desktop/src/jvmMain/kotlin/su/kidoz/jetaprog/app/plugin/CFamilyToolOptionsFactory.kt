package su.kidoz.jetaprog.app.plugin

import su.kidoz.jetaprog.build.cmake.CMakeBuildType
import su.kidoz.jetaprog.build.meson.MesonBuildType
import su.kidoz.jetaprog.plugins.cfamily.CFamilyToolOptions
import su.kidoz.jetaprog.plugins.cfamily.CStandard
import su.kidoz.jetaprog.plugins.cfamily.CppStandard
import su.kidoz.jetaprog.settings.model.ToolsSettings

internal fun ToolsSettings.toCFamilyOptions(): CFamilyToolOptions {
    val cmake = buildSystems.cmake
    val meson = buildSystems.meson
    val family = cFamily
    val cmakeType = CMakeBuildType.entries.firstOrNull { it.name == cmake.buildType.name } ?: CMakeBuildType.DEBUG
    val mesonType =
        MesonBuildType.entries.firstOrNull { it.name.lowercase() == meson.buildType.value } ?: MesonBuildType.DEBUG
    return CFamilyToolOptions(
        clangdExecutable = family.clangdExecutable.ifBlank { "clangd" },
        clangdArguments = family.clangdArguments,
        queryDriver = family.queryDriver,
        clangTidy = family.clangTidy,
        argumentPlaceholders = family.argumentPlaceholders,
        headerInsertion = family.headerInsertion.clangdValue,
        modulesSupport = family.modulesSupport,
        inactiveRegions = family.inactiveRegions,
        fileStatus = family.fileStatus,
        overrideProjectStandards = family.overrideProjectStandards,
        overrideCStandard =
            CStandard.entries.firstOrNull { it.flag == family.overrideCStandard.clangFlag } ?: CStandard.C23,
        overrideCppStandard =
            CppStandard.entries.firstOrNull { it.flag == family.overrideCppStandard.clangFlag } ?: CppStandard.CPP26,
        cmakeExecutable = cmake.executable.ifBlank { "cmake" },
        cmakeBuildDir = cmake.buildDir.ifBlank { "build" },
        cmakeBuildType = cmakeType,
        cmakeGenerator = cmake.generator?.takeIf { it.isNotBlank() },
        cmakePreset = family.cmakePreset,
        mesonExecutable = meson.executable.ifBlank { "meson" },
        mesonBuildDir = meson.buildDir.ifBlank { "builddir" },
        mesonBuildType = mesonType,
        mesonBackend = meson.backend.value,
        vcpkgToolchainFile = family.vcpkgToolchainFile,
    )
}
