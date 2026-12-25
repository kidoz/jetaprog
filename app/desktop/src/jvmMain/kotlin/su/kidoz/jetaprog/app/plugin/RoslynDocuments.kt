package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import java.io.File

private val ROSLYN_LANGUAGES = setOf("csharp", "razor")

/**
 * Route C# files belonging to the selected, evaluated build (including linked sources),
 * Razor files under owned C# project directories, and VB files from `.vbproj` compilations.
 * When MSBuild evaluation failed (`problem != null`) fall back to project-directory ownership
 * so Roslyn's own MSBuild loader can still open the solution and report diagnostics.
 */
internal fun DotNetWorkspace.roslynOwnersByLanguage(
    urisByLanguage: Map<String, Set<String>>,
): Map<String, Map<String, String>> {
    val scope = entry ?: return emptyMap()
    if (!evaluated) return emptyMap()
    val result = mutableMapOf<String, MutableMap<String, String>>()
    for ((language, uris) in urisByLanguage) {
        for (uri in uris) {
            if (uri.startsWith("library:")) continue
            val path = uri.filePath()
            val normalized = path.replace('\\', '/')
            val owner =
                when (language) {
                    "csharp" -> {
                        val inCompile =
                            targets.any { it.path.endsWith(".csproj", ignoreCase = true) && path in it.sources }
                        val isScript = path.endsWith(".csx", ignoreCase = true)
                        val fallback =
                            problem != null && path.endsWith(".cs", ignoreCase = true) && underProjectDir(normalized)
                        inCompile || ((isScript || fallback) && isOwnedTargetSource(normalized, ".csproj"))
                    }

                    "razor" -> {
                        (path.endsWith(".razor", ignoreCase = true) || path.endsWith(".cshtml", ignoreCase = true)) &&
                            underProjectDir(normalized, ".csproj")
                    }

                    "vb" -> {
                        val inCompile =
                            targets.any { it.path.endsWith(".vbproj", ignoreCase = true) && path in it.sources }
                        (inCompile || (problem != null && underProjectDir(normalized, ".vbproj"))) &&
                            path.endsWith(".vb", ignoreCase = true)
                    }

                    else -> {
                        false
                    }
                }
            if (owner) result.getOrPut(language, ::mutableMapOf)[uri] = scope
        }
    }
    return result
}

internal fun DotNetWorkspace.roslynDocuments(uris: Set<String>): Map<String, String> {
    val byLanguage =
        uris
            .groupBy { uri ->
                val lower = uri.substringAfterLast('.', "").lowercase()
                when (lower) {
                    "razor", "cshtml" -> "razor"
                    "vb" -> "vb"
                    else -> "csharp"
                }
            }.mapValues { entry -> entry.value.toSet() }
    return roslynOwnersByLanguage(byLanguage).values.flatMap { it.keys }.associateWith { entry ?: "" }
}

private fun DotNetWorkspace.underProjectDir(
    normalizedPath: String,
    projectSuffix: String = ".csproj",
): Boolean =
    targets.any { target ->
        if (!target.path.endsWith(projectSuffix, ignoreCase = true)) return@any false
        val dir =
            File(target.path)
                .parentFile
                ?.absolutePath
                ?.replace('\\', '/')
                ?.trimEnd('/') ?: return@any false
        normalizedPath.startsWith("$dir/")
    }

private fun DotNetWorkspace.isOwnedTargetSource(
    normalizedPath: String,
    projectSuffix: String,
): Boolean {
    if (underProjectDir(normalizedPath, projectSuffix)) return true
    val rootDir =
        entry?.let {
            File(it)
                .parentFile
                ?.absolutePath
                ?.replace('\\', '/')
                ?.trimEnd('/')
        } ?: return false
    return normalizedPath.endsWith(".csx", ignoreCase = true) && normalizedPath.startsWith("$rootDir/")
}

/** A CLI command or dependency can keep the plugin active after the last C# document closes. */
internal fun CoroutineScope.observeRoslynDocuments(
    plugin: DotNetPlugin,
    registry: LanguageRegistry,
    workspace: StateFlow<DotNetWorkspace>,
    idleMillis: StateFlow<Long>,
): Job =
    launch {
        val sources =
            registry.openDocuments
                .map { open -> open.filterValues { it in ROSLYN_LANGUAGES } }
                .distinctUntilChanged()
        var selected: String? = null
        try {
            combine(workspace, sources, idleMillis, ::Triple).collectLatest { (model, openRoslyn, timeout) ->
                if (model.loading) return@collectLatest
                val grouped = openRoslyn.entries.groupBy({ it.value }, { it.key }).mapValues { it.value.toSet() }
                val ownersByLanguage = model.roslynOwnersByLanguage(grouped)
                for (language in ROSLYN_LANGUAGES) {
                    registry.routeDocuments(language, ownersByLanguage[language].orEmpty())
                }
                if (selected != model.entry || !model.evaluated) {
                    plugin.synchronize(null)
                    selected = null
                }
                val libraryOpen =
                    openRoslyn.keys.any {
                        it.startsWith("library:") &&
                            registry.ownsLibrary(it, model.entry)
                    }
                if (ownersByLanguage.values.any { it.isNotEmpty() } || libraryOpen) {
                    selected = model.entry
                    plugin.synchronize(model, selected)
                } else if (selected != null && timeout > 0) {
                    delay(timeout)
                    plugin.synchronize(null)
                    selected = null
                }
            }
        } finally {
            withContext(NonCancellable) {
                for (language in ROSLYN_LANGUAGES) registry.routeDocuments(language, emptyMap())
            }
        }
    }
