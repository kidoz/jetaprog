package su.kidoz.jetaprog.plugins.meson

import su.kidoz.jetaprog.build.meson.MesonProject
import java.io.File
import java.io.IOException

/** Resolve Meson builds from ancestors of an open file without searching sibling directories. */
public object MesonProjects {
    private val declaration = Regex("""^\s*project\s*\(""")

    /** Return the owning project or the workspace build when there is no active document. */
    public fun resolve(
        workspace: String,
        path: String?,
    ): MesonProject? {
        val base = File(workspace).absoluteFile.normalize()
        val start = path?.let { File(it).absoluteFile.normalize().parentFile } ?: base
        if (!start.toPath().startsWith(base.toPath())) return null
        var fallback: File? = null
        for (root in generateSequence(start) { if (it == base) null else it.parentFile }) {
            val script = root.resolve("meson.build")
            if (!script.isFile) continue
            // A subdir() script is part of the parent build. An embedded project has its own project().
            if (declaresProject(script)) return project(root)
            if (fallback == null) fallback = root
        }
        return fallback?.let(::project)
    }

    private fun declaresProject(script: File): Boolean =
        try {
            script.useLines { lines -> lines.any(declaration::containsMatchIn) }
        } catch (_: IOException) {
            false
        }

    private fun project(root: File): MesonProject {
        // Preserve configured Vala builds while sharing the default with C and C++.
        val folder =
            listOf("builddir", "build").firstOrNull {
                root.resolve("$it/meson-private/coredata.dat").isFile
            } ?: "builddir"
        return MesonProject(rootPath = root.path, buildDir = folder)
    }
}
