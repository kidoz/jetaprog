package su.kidoz.jetaprog.plugins.cfamily

import su.kidoz.jetaprog.build.cmake.CMakeBuildType
import su.kidoz.jetaprog.build.meson.MesonBuildType

public data class CFamilyToolOptions(
    val clangdExecutable: String = "clangd",
    val clangdArguments: List<String> = emptyList(),
    val queryDriver: String = "",
    val clangTidy: Boolean = true,
    val argumentPlaceholders: Boolean = true,
    val headerInsertion: String = "iwyu",
    val modulesSupport: Boolean = false,
    val inactiveRegions: Boolean = true,
    val fileStatus: Boolean = true,
    val overrideProjectStandards: Boolean = false,
    val overrideCStandard: CStandard = CStandard.C23,
    val overrideCppStandard: CppStandard = CppStandard.CPP26,
    val cmakeExecutable: String = "cmake",
    val cmakeBuildDir: String = "build",
    val cmakeBuildType: CMakeBuildType = CMakeBuildType.DEBUG,
    val cmakeGenerator: String? = null,
    val cmakePreset: String = "",
    val mesonExecutable: String = "meson",
    val mesonBuildDir: String = "builddir",
    val mesonBuildType: MesonBuildType = MesonBuildType.DEBUG,
    val mesonBackend: String? = "ninja",
    val vcpkgToolchainFile: String = "",
)
