package su.kidoz.jetaprog.app.build.java

import su.kidoz.jetaprog.build.gradle.importer.GradleImportModel
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.api.services.PlatformApi
import su.kidoz.jetaprog.settings.model.JavaLevelOverride
import java.io.File

internal const val PROJECT_LEVEL = "*"

internal fun String?.javaRelease(): Int? =
    this
        ?.trim()
        ?.removePrefix("JDK_")
        ?.removePrefix("VERSION_")
        ?.removePrefix("1_")
        ?.removePrefix("1.")
        ?.toIntOrNull()
        ?.takeIf { it > 0 }

/** Paths are normalized relative to the workspace, including custom source roots. */
internal data class JavaScope(
    val module: String,
    val name: String,
    val roots: List<String>,
    val version: Int? = null,
    val origin: String = "No compiler setting found",
    val preview: Boolean = false,
    val toolchain: Int? = null,
    val api: Int? = null,
    val target: Int? = null,
    val estimated: Boolean = true,
    val stale: Boolean = false,
) {
    val label: String get() = "${if (module == ".") "Root" else module} / $name"

    fun effective(overrides: Map<String, JavaLevelOverride>): LanguageLevel? {
        val choice = overrides[module] ?: overrides[PROJECT_LEVEL]
        val release = choice?.version ?: version ?: return null
        return LanguageLevel(
            version = release.toString(),
            preview = choice?.preview ?: preview,
            origin =
                when {
                    module in overrides -> "Module override"
                    choice != null -> "Project override"
                    else -> origin
                },
            module = module,
            sourceSet = name,
            estimated = choice == null && estimated,
            stale = choice == null && stale,
            platformApi =
                if (stale) {
                    null
                } else {
                    (api ?: version)?.let {
                        PlatformApi(it, estimated, inferredFromSource = api == null)
                    }
                },
        )
    }
}

internal fun standardScope(
    module: String,
    name: String,
): JavaScope = JavaScope(module, name, listOf((if (module == ".") "" else "$module/") + "src/$name"))

/** A session snapshot. Lookups never access the filesystem or run a build. */
internal data class JavaLevels(
    val workspace: String,
    val scopes: List<JavaScope> = emptyList(),
) {
    fun forFile(path: String?): JavaScope? {
        if (path == null) return null
        val normalized = File(path).normalize().invariantSeparatorsPath
        val prefix = workspace.trimEnd('/') + "/"
        if (!normalized.startsWith(prefix)) return null
        val relative = normalized.removePrefix(prefix)
        val matches =
            scopes.mapNotNull { scope ->
                scope.roots
                    .filter { relative.startsWith("$it/") }
                    .maxOfOrNull { it.length }
                    ?.let { scope to it }
            }
        val longest = matches.maxOfOrNull { it.second }
        val candidates = matches.filter { it.second == longest }.map { it.first }
        if (candidates.size > 1) {
            return JavaScope(".", "Shared sources", emptyList(), origin = "Multiple compilations match this file")
        }
        candidates.singleOrNull()?.let { return it }
        return scopes
            .filter { it.module == "." || relative.startsWith("${it.module}/") }
            .filter { it.name == "main" }
            .maxByOrNull { it.module.length }
            ?: standardScope(".", "main")
    }
}

internal fun importedScopes(
    root: File,
    model: GradleImportModel,
): List<JavaScope> =
    model.modules.flatMap { module ->
        val fallback = module.languageLevel.javaRelease() ?: model.languageLevel.javaRelease()
        val compiled =
            module.javaCompilations.map { set ->
                val release = set.release.javaRelease()
                JavaScope(
                    module.path,
                    set.name,
                    set.roots.mapNotNull { File(it).relativeToOrNull(root)?.invariantSeparatorsPath },
                    version = release ?: set.source.javaRelease() ?: fallback,
                    origin =
                        when {
                            release != null -> "Gradle options.release"
                            set.source != null -> "Gradle sourceCompatibility"
                            else -> "Gradle IDEA model"
                        },
                    preview = set.preview,
                    toolchain = set.toolchain.javaRelease(),
                    api = release,
                    target = release ?: set.target.javaRelease(),
                    estimated = release == null && set.source.javaRelease() == null,
                )
            }
        compiled.ifEmpty {
            listOf("main" to module.sourceRoots, "test" to module.testRoots).map { (name, paths) ->
                val base = standardScope(module.path, name)
                base.copy(
                    roots = base.roots + paths.map { File(module.path, it).normalize().invariantSeparatorsPath },
                    version = fallback,
                    origin = "Gradle IDEA model",
                )
            }
        }
    }
