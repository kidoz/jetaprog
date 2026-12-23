package su.kidoz.jetaprog.build.cmake

import java.io.File

public object CMakePresetLoader {
    public fun load(rootDir: File): CMakePresetCatalog {
        val files = listOf(File(rootDir, "CMakePresets.json"), File(rootDir, "CMakeUserPresets.json"))
        return CMakePresets.parse(files.filter { it.isFile }.map { it.readText() }, rootDir.absolutePath)
    }

    public fun hasPresets(rootDir: File): Boolean =
        File(rootDir, "CMakePresets.json").isFile || File(rootDir, "CMakeUserPresets.json").isFile
}
