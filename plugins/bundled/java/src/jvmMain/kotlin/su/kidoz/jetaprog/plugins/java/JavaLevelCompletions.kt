package su.kidoz.jetaprog.plugins.java

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.completion.CompletionSource
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.plugins.api.services.BuildModelService
import su.kidoz.jetaprog.plugins.api.services.CompletionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.api.services.TextDocument

/** Contribute native templates only when the file's source level is known. */
internal class JavaLevelCompletions(
    private val build: BuildModelService,
) : CompletionProvider {
    override suspend fun provideCompletionItems(
        document: TextDocument,
        position: TextPosition,
        context: CompletionContext,
    ): CompletionList? {
        val level = build.languageLevel(document.uri.value.filePath(), "java") ?: return null
        val prefix = document.getLine(position.line).take(position.column).trimStart()
        return javaTemplates(level, prefix, document.fileName == "module-info.java")
            .takeIf { it.isNotEmpty() }
            ?.let { CompletionList(it) }
    }
}

private data class Template(
    val feature: JavaFeature,
    val label: String,
    val text: String,
)

private val templates =
    listOf(
        Template(JavaFeature.MODULES, "module", "module $0 {\n}"),
        Template(JavaFeature.RECORDS, "record", "record $0() {}"),
        Template(JavaFeature.SEALED, "sealed", "sealed interface $0 {}"),
        Template(JavaFeature.VAR, "var", "var $0 = "),
        Template(JavaFeature.LAMBDAS, "lambda", "() -> $0"),
        Template(JavaFeature.DIAMOND, "arraylist", "new java.util.ArrayList<$0>()"),
    )

internal fun javaTemplates(
    level: LanguageLevel,
    prefix: String,
    descriptor: Boolean,
): List<CompletionItem> {
    val version = level.version.toIntOrNull() ?: return emptyList()
    if (prefix.isEmpty() || level.stale || version <= 0) return emptyList()
    return templates
        .filter {
            (it.feature == JavaFeature.MODULES) == descriptor && it.label.startsWith(prefix) &&
                it.feature.available(version, level.preview)
        }.map {
            CompletionItem(
                label = it.label,
                kind = CompletionItemKind.Snippet,
                detail = "Java $version · ${it.feature.title}",
                insertText = it.text,
                insertTextIsSnippet = true,
                source = CompletionSource.Templates,
            )
        }
}
