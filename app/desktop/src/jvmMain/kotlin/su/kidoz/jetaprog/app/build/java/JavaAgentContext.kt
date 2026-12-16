package su.kidoz.jetaprog.app.build.java

import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.java.JavaFeature
import su.kidoz.jetaprog.settings.model.JavaLevelOverride
import java.io.File

private const val MAX_SCOPES = 8
private const val MAX_LABEL = 100

internal fun String.javaContextLabel(): String =
    takeLast(MAX_LABEL)
        .map {
            if (it.isISOControl()) ' ' else it
        }.joinToString("")

/** Render only version metadata. No file contents, absolute paths or raw compiler arguments. */
internal fun JavaLevels.agentContext(
    files: List<String>,
    overrides: Map<String, JavaLevelOverride>,
): String? {
    val rows = linkedSetOf<String>()
    val releases = linkedSetOf<Pair<Int, Boolean>>()
    val targets =
        if (files.isEmpty()) {
            projectTargets(overrides)
        } else {
            files
                .asSequence()
                .distinct()
                .filter { LanguageDefinitionRegistry.detect(it) == LanguageId.JAVA }
                .mapNotNull { file ->
                    val scope = forFile(file) ?: return@mapNotNull null
                    val relative =
                        File(file).normalize().invariantSeparatorsPath.removePrefix(workspace.trimEnd('/') + "/")
                    "$relative (${scope.label})" to scope
                }
        }
    for ((label, scope) in targets) {
        val effective = scope.effective(overrides) ?: continue
        val build = scope.effective(emptyMap())
        val details = scope.details(build, effective)
        rows.add("${label.javaContextLabel()} — $details")
        if (rows.size > MAX_SCOPES) break
        if (build != null && !build.stale) releases.add(build.version.toInt() to build.preview)
    }
    if (rows.isEmpty()) return null
    return buildString {
        appendLine("Java language levels (use the build level for compatibility)")
        rows.take(MAX_SCOPES).forEach { appendLine(it) }
        if (rows.size > MAX_SCOPES) appendLine("Additional scopes omitted. Check the target file's build settings.")
        for ((release, preview) in releases) {
            val features = JavaFeature.entries.filter { it.available(release, preview) }
            if (features.isNotEmpty()) {
                val suffix = if (preview) " preview" else ""
                appendLine("Java $release$suffix features: ${features.joinToString { it.title }}")
            }
        }
    }.trimEnd()
}

/** Group equivalent source sets so large projects leave room for distinct compiler settings. */
private fun JavaLevels.projectTargets(overrides: Map<String, JavaLevelOverride>): Sequence<Pair<String, JavaScope>> =
    scopes
        .ifEmpty { listOf(standardScope(".", "main")) }
        .groupBy { it.copy(module = "", roots = emptyList()) to overrides[it.module] }
        .values
        .asSequence()
        .map { group ->
            val scope = group.first()
            val label = if (group.size == 1) scope.label else "${group.size} modules / ${scope.name}"
            label to scope
        }

private fun JavaScope.details(
    build: LanguageLevel?,
    effective: LanguageLevel,
): String =
    buildList {
        if (build != null) {
            val status =
                when {
                    build.stale -> ", stale"
                    build.estimated -> ", estimated"
                    else -> ""
                }
            add("${build.description()} (${build.origin}$status)")
            api?.let { add("platform API $it") }
            if (build.platformApi?.inferredFromSource == true) {
                add("API portability baseline ${build.version} inferred from source")
            }
            target?.let { add("bytecode $it") }
            toolchain?.let { add("JDK toolchain $it") }
        } else {
            add("build level unknown")
        }
        if (effective != build) add("${effective.origin} (editor only): ${effective.description()}")
    }.joinToString(", ")

private fun LanguageLevel.description(): String = "Java $version, preview ${if (preview) "on" else "off"}"
