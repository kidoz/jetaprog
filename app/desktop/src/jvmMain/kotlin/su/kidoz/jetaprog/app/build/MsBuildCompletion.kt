package su.kidoz.jetaprog.app.build

import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument

/** Complete the current XML name, property value or package ID without rewriting surrounding XML. */
internal class MsBuildCompletion(
    private val versionLookup: suspend (String) -> List<String> = { emptyList() },
    private val model: () -> DotNetWorkspace,
) : CompletionProvider {
    override suspend fun provideCompletionItems(
        document: TextDocument,
        position: TextPosition,
        context: su.kidoz.jetaprog.common.completion.CompletionContext,
    ): CompletionList? {
        if (document.uri.value.endsWith(".slnx", true)) return null
        val offset = document.offsetAt(position)
        val before = document.getText().take(offset)
        val prefix = before.takeLastWhile { it.isLetterOrDigit() || it in "_.-+" }
        val range = TextRange(document.positionAt(offset - prefix.length), position)

        val tag = before.substringAfterLast('<')
        val inTag = before.lastIndexOf('<') > before.lastIndexOf('>')
        if (inTag && tag.startsWith("Package") && VERSION_ATTR_END.containsMatchIn(tag)) {
            val packageId =
                INCLUDE_ATTR
                    .find(tag)
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
                    .orEmpty()
            if (packageId.isNotBlank() && packageId != "*") {
                val versions = runCatching { versionLookup(packageId) }.getOrDefault(emptyList())
                val filtered = versions.filter { it.startsWith(prefix, true) }.take(60)
                if (filtered.isNotEmpty()) {
                    return CompletionList(
                        filtered.map {
                            CompletionItem(it, CompletionItemKind.Value, detail = packageId, range = range)
                        },
                    )
                }
                return null
            }
        }

        val candidates = candidates(before.dropLast(prefix.length), document.uri.value.endsWith(".dplproj", true))
        val items = candidates.filter { it.label.startsWith(prefix, true) }.map { it.copy(range = range) }
        return if (items.isEmpty()) null else CompletionList(items)
    }

    internal fun candidates(
        before: String,
        dotProlog: Boolean = false,
    ): List<CompletionItem> =
        when {
            before.endsWith("<") -> {
                val tags = if (dotProlog) TAGS + PROLOG_PROPERTIES + PROLOG_ITEMS else TAGS
                tags.map { CompletionItem(it, CompletionItemKind.Property) }
            }

            before.endsWith("$(") -> {
                val properties = if (dotProlog) PROPERTIES + PROLOG_PROPERTIES else PROPERTIES
                properties.map { CompletionItem(it, CompletionItemKind.Property) }
            }

            dotProlog && before.endsWith("<DotPrologLanguageMode>") -> {
                values("modern", "strict-iso")
            }

            dotProlog && PROLOG_SWITCHES.any { before.endsWith("<$it>") } -> {
                values("true", "false")
            }

            dotProlog && before.endsWith("<Sdk Name=\"") -> {
                values("DotProlog.Sdk")
            }

            before.endsWith("<LangVersion>") -> {
                values("14.0", "15.0", "preview", "default")
            }

            FRAMEWORK.containsMatchIn(before) -> {
                values("net10.0", "net11.0")
            }

            PACKAGE.containsMatchIn(before) -> {
                model().targets.flatMap { it.packages }.distinctBy { it.id }.map {
                    CompletionItem(it.id, CompletionItemKind.Module, detail = it.version ?: it.restoredVersion)
                }
            }

            else -> {
                emptyList()
            }
        }

    private fun values(vararg entries: String) = entries.map { CompletionItem(it, CompletionItemKind.Value) }

    private companion object {
        val FRAMEWORK = Regex("""<TargetFrameworks?>(?:[^<]*;)?$""")
        val PACKAGE = Regex("""<Package(?:Reference|Version)\s+[^>]*\b(?:Include|Update)\s*=\s*["']$""")
        val VERSION_ATTR_END = Regex("""\bVersion\s*=\s*["'][^"']*$""")
        val INCLUDE_ATTR = Regex("""\b(?:Include|Update)\s*=\s*["']([^"']+)["']""")
        val PROLOG_SWITCHES = listOf("EnableDefaultPrologItems", "DotPrologTestProject", "DotPrologDebug")
        val PROLOG_PROPERTIES =
            PROLOG_SWITCHES + listOf("DotPrologLanguageMode", "DotPrologFlags", "DotPrologPackageDirectory")
        val PROLOG_ITEMS = listOf("Sdk", "PrologCompile", "PrologContract", "PrologMapping", "PrologClrImport")
        val PROPERTIES =
            listOf(
                "TargetFramework",
                "TargetFrameworks",
                "LangVersion",
                "OutputType",
                "AssemblyName",
                "Nullable",
                "ImplicitUsings",
                "Configuration",
                "ManagePackageVersionsCentrally",
                "CentralPackageTransitivePinningEnabled",
                "IsTestProject",
                "RootNamespace",
            )
        val TAGS =
            PROPERTIES +
                listOf(
                    "Project",
                    "Import",
                    "PropertyGroup",
                    "ItemGroup",
                    "PackageReference",
                    "PackageVersion",
                    "ProjectReference",
                )
    }
}
