package su.kidoz.jetaprog.plugins.rust

import java.io.File

/** Resolve Cargo projects from open documents without walking unrelated directories. */
public object RustProjects {
    /** Find the nearest Cargo manifest's directory within the open project. */
    public fun packageRoot(
        workspace: String,
        path: String,
    ): String? {
        val base = File(workspace).absoluteFile.normalize()
        val file = File(path).absoluteFile.normalize()
        if (!file.toPath().startsWith(base.toPath())) return null
        var directory = file.parentFile
        while (directory != null) {
            if (directory.resolve("Cargo.toml").isFile) return directory.path
            if (directory == base) break
            directory = directory.parentFile
        }
        return null
    }
}
