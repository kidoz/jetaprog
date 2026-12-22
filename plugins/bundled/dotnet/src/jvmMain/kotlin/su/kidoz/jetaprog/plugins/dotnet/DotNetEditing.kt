package su.kidoz.jetaprog.plugins.dotnet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.dotnet.DotNetDocument
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit
import java.io.File
import java.io.IOException

private val buildLanguages = listOf(LanguageId.MSBUILD, LanguageId.SLN, LanguageId.SLNX, LanguageId.SLNF)
private val languageIds = buildLanguages.map { it.value }

internal class DotNetEditing(
    private val root: String?,
    private val model: (() -> DotNetWorkspace)?,
) : AbstractLintProvider("dotnet", ".NET projects and solutions", languageIds) {
    init {
        registerRule(BuildRule())
    }

    private fun workspace(): DotNetWorkspace = model?.invoke() ?: DotNetWorkspace()

    private suspend fun analyze(document: TextDocument): DotNetDocument {
        val path = document.uri.value.filePath()
        val text = document.getText()
        return withContext(Dispatchers.IO) { DotNetDocument.analyze(path, text, root, workspace()) }
    }

    fun register(context: PluginContext) {
        val selector = DocumentSelector(languages = buildLanguages)
        val languages = context.languages
        with(context.subscriptions) {
            add(context.lint.registerProvider(this@DotNetEditing))
            add(
                languages.registerHoverProvider(selector) { document, position ->
                    val text = document.getText()
                    val at = document.offsetAt(position)
                    val word =
                        text.take(at).takeLastWhile { it.isLetterOrDigit() } +
                            text.drop(at).takeWhile { it.isLetterOrDigit() }
                    documentation(
                        document.languageId,
                        word,
                    )?.let { Hover(listOf(MarkedString.Markdown("**$word** — $it"))) }
                },
            )
            add(
                languages.registerDefinitionProvider(selector) { document, position ->
                    val offset = document.offsetAt(position)
                    analyze(document).links.filter { offset in it.start..it.end }.map {
                        Location(fileUri(it.file), TextRange.Empty)
                    }
                },
            )
            add(
                languages.registerCodeActionProvider(selector) { document, range, _ ->
                    val offset = document.offsetAt(range.start)
                    analyze(document).issues.mapNotNull { issue ->
                        val replacement = issue.replacement ?: return@mapNotNull null
                        if (offset !in issue.start..issue.end) return@mapNotNull null
                        val target = TextRange(document.positionAt(issue.start), document.positionAt(issue.end))
                        val edits = mutableListOf(TextEdit(target, replacement))
                        issue.closingStart?.let { closing ->
                            val from = document.positionAt(closing)
                            val to = document.positionAt(closing + issue.end - issue.start)
                            edits.add(TextEdit(TextRange(from, to), replacement))
                        }
                        CodeAction(
                            if (replacement.isEmpty()) "Remove trailing comma" else "Change to $replacement",
                            CodeActionKind.QuickFix,
                            edit = WorkspaceEdit(mapOf(document.uri.value to edits)),
                        )
                    }
                },
            )
            add(
                languages.registerCompletionProvider(
                    selector,
                    CompletionProvider { document, position, _ ->
                        val offset = document.offsetAt(position)
                        val before = document.getText().take(offset)
                        val prefix = before.takeLastWhile { it.isLetterOrDigit() }
                        val range = TextRange(document.positionAt(offset - prefix.length), position)
                        val items =
                            candidates(document.languageId, before.dropLast(prefix.length))
                                .filter { it.startsWith(prefix, true) }
                                .map {
                                    CompletionItem(
                                        it,
                                        CompletionItemKind.Property,
                                        detail = documentation(document.languageId, it),
                                        range = range,
                                    )
                                }
                        if (items.isEmpty()) null else CompletionList(items)
                    },
                    triggerCharacters = listOf('<', '"', '(', ' '),
                ),
            )
        }
    }

    private inner class BuildRule :
        AbstractLintRule(
            LintRuleDescriptor(
                LintRuleId.of("dotnet", "project-file"),
                "Project and solution validation",
                "Checks .NET project files, solution membership and SDK diagnostics.",
                LintCategory.CORRECTNESS,
                LintSeverity.ERROR,
                languages = languageIds,
            ),
        ) {
        override suspend fun check(context: LintContext): List<LintResult> =
            withContext(Dispatchers.IO) {
                val path = context.uri.filePath()
                val state = workspace()
                // LintContext indexes logical lines with one separator, even for Windows files.
                val source = context.content.replace("\r\n", "\n")
                val doc = DotNetDocument.analyze(path, source, root, state)
                val results =
                    doc.issues.map { issue ->
                        createResult(
                            issue.message,
                            context.rangeFromOffsets(issue.start, issue.end),
                            if (issue.warning) LintSeverity.WARNING else LintSeverity.ERROR,
                        )
                    }
                val sdk = state.diagnostics.filter { it.path == path }
                if (sdk.isEmpty() || !isSaved(path, context.content)) return@withContext results
                results +
                    sdk.map { issue ->
                        val row = ((issue.line ?: 1) - 1).coerceIn(0, context.lines.lastIndex)
                        val width = context.lines[row].length
                        val col = ((issue.column ?: 1) - 1).coerceIn(0, width)
                        val end = if (issue.column == null) width else (col + 1).coerceAtMost(width)
                        createResult(
                            issue.message,
                            TextRange(TextPosition(row, col), TextPosition(row, end)),
                            if (issue.warning) LintSeverity.WARNING else LintSeverity.ERROR,
                        )
                    }
            }
    }

    private fun isSaved(
        path: String,
        text: String,
    ): Boolean =
        try {
            val file = File(path)
            file.isFile && file.length() <= 4_000_000 &&
                file.readText().replace("\r\n", "\n") == text.replace("\r\n", "\n")
        } catch (_: IOException) {
            false
        }
}

private val solutionBlocks = listOf("Project", "EndProject", "Global", "GlobalSection", "EndGlobalSection", "EndGlobal")
private val globalSections = listOf("SolutionConfigurationPlatforms", "ProjectConfigurationPlatforms", "NestedProjects")
private val solutionElements = listOf("Folder", "Project", "Configurations", "Properties")
private val itemAttributes = listOf("Include", "Update", "Remove", "Condition")

internal fun candidates(
    language: LanguageId,
    before: String,
): List<String> {
    val tag = before.substringAfterLast('<').takeWhile { it.isLetterOrDigit() }
    val inTag = before.lastIndexOf('<') > before.lastIndexOf('>') && before.lastOrNull()?.isWhitespace() == true
    return when (language) {
        LanguageId.SLN -> {
            when {
                before.trimEnd().endsWith("GlobalSection(") -> globalSections
                before.substringAfterLast('\n').isBlank() -> solutionBlocks
                else -> emptyList()
            }
        }

        LanguageId.SLNF -> {
            when {
                !before.endsWith('"') -> emptyList()
                before.dropLast(1).trimEnd().lastOrNull() !in listOf('{', ',') -> emptyList()
                before.lastIndexOf('[') > before.lastIndexOf(']') -> emptyList()
                before.contains("\"solution\"") -> listOf("path", "projects")
                else -> listOf("solution")
            }
        }

        LanguageId.SLNX -> {
            when {
                before.endsWith('<') && "<Solution" !in before -> listOf("Solution")
                before.endsWith('<') -> solutionElements
                inTag && tag == "Project" -> listOf("Path", "Id", "Type", "DisplayName")
                inTag && tag == "Folder" -> listOf("Name", "Id")
                else -> emptyList()
            }
        }

        LanguageId.MSBUILD -> {
            when {
                !inTag -> emptyList()
                tag == "Import" -> listOf("Project", "Condition", "Sdk")
                tag == "Project" -> listOf("Sdk", "DefaultTargets")
                tag == "ProjectReference" -> itemAttributes
                tag == "PackageReference" || tag == "PackageVersion" -> itemAttributes + "Version"
                else -> emptyList()
            }
        }

        else -> {
            emptyList()
        }
    }
}

private val descriptions =
    mapOf(
        "PropertyGroup" to "Groups MSBuild property assignments.",
        "ItemGroup" to "Groups MSBuild items such as package and project references.",
        "TargetFramework" to "Target framework moniker for a single framework.",
        "TargetFrameworks" to "Semicolon-separated list of target framework monikers.",
        "Import" to "Loads an MSBuild file relative to the importing file.",
        "Condition" to "Evaluates the element only when this MSBuild expression is true.",
        "PackageReference" to "NuGet dependency. Its version may come from Directory.Packages.props.",
        "PackageVersion" to "Defines a centrally managed NuGet package version.",
        "ProjectReference" to "References another project in this build.",
        "GlobalSection" to "A named block of solution-wide settings.",
        "NestedProjects" to "Maps project IDs to their parent solution folder IDs.",
        "Folder" to "Logical folder. Its name does not change the base of project paths.",
        "Solution" to "Describes the solution and its projects.",
        "solution" to "Specifies the solution and the subset of projects to load.",
        "path" to "Path to the solution relative to the filter file.",
        "projects" to "Project paths relative to the solution file.",
        "Path" to "Project path relative to the solution file.",
    )

internal fun documentation(
    language: LanguageId,
    word: String,
): String? {
    if (word != "Project") return descriptions[word]
    return if (language == LanguageId.MSBUILD) "Root element of an MSBuild file." else "Declares a solution member."
}
