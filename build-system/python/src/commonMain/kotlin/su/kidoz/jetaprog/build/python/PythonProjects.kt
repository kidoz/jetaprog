package su.kidoz.jetaprog.build.python

import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.nio.file.FileSystems
import java.nio.file.Path

/** Reads project metadata without invoking a package manager or following directory symlinks. */
public class PythonProjects(
    private val files: FileSystem,
    private val preference: (String) -> PythonBuildTool? = { null },
) {
    /** Read a single saved project, including lockfile evidence. */
    public suspend fun read(root: String): PythonManifest {
        val path = "$root/pyproject.toml"
        val text = if (files.exists(path)) files.readText(path).getOrNull() else ""
        if (text == null) return PythonManifest(PythonProject(root), errors = listOf("Cannot read $path"))
        val pin = "$root/.python-version"
        val version =
            if (files.exists(
                    pin,
                )
            ) {
                files
                    .readText(pin)
                    .getOrNull()
                    ?.lineSequence()
                    ?.firstOrNull()
                    ?.trim()
            } else {
                null
            }
        return parsePythonManifest(
            text,
            root,
            uvLock = files.exists("$root/uv.lock"),
            poetryLock = files.exists("$root/poetry.lock"),
            preferred = preference(root),
        ).copy(versionRequest = version)
    }

    /** Returns the owning project followed by included uv members. */
    public suspend fun workspace(root: String): List<PythonManifest> {
        val owner = read(root)
        if (owner.errors.isNotEmpty() || owner.project.buildTool != PythonBuildTool.UV || owner.members.isEmpty()) {
            return listOf(owner)
        }
        val matches = mutableListOf(owner)
        val includes = owner.members.mapNotNull { glob(it) }
        val excludes = owner.excludes.mapNotNull { glob(it) }
        val depth = owner.members.maxOf { if ("**" in it) 32 else it.count { c -> c == '/' } + 1 }

        suspend fun visit(
            directory: String,
            level: Int,
        ) {
            for (file in files
                .listDirectory(directory)
                .getOrNull()
                .orEmpty()
                .sortedBy { it.name }) {
                if (!file.isDirectory || file.isSymbolicLink || file.name in ignored) continue
                val relative = Path.of(root).relativize(Path.of(file.path))
                if (excludes.any { it.matches(relative) }) continue
                if (includes.any { it.matches(relative) } && files.exists("${file.path}/pyproject.toml")) {
                    val member = read(file.path)
                    matches +=
                        member.copy(
                            workspaceRoot = root,
                            project = member.project.copy(buildTool = PythonBuildTool.UV),
                            locked = owner.locked,
                            versionRequest = member.versionRequest ?: owner.versionRequest,
                        )
                }
                if (level < depth) visit(file.path, level + 1)
            }
        }
        visit(root, 1)
        return matches
    }

    private fun glob(pattern: String) =
        runCatching {
            FileSystems.getDefault().getPathMatcher("glob:${pattern.removePrefix("./").trimEnd('/')}")
        }.getOrNull()

    private val ignored = setOf(".git", ".venv", "venv", "node_modules", "__pycache__", ".tox", ".gradle")
}
