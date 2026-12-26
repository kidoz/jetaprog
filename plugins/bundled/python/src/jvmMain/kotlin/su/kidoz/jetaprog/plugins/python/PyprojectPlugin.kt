package su.kidoz.jetaprog.plugins.python

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.python.parsePythonManifest
import su.kidoz.jetaprog.common.completion.CompletionItem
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
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import java.io.File

/** Local pyproject assistance that works before Python or a language server is installed. */
public class PyprojectPlugin :
    BasePlugin(
        descriptor(),
    ) {
    override suspend fun onActivate() {
        val selector = DocumentSelector(languages = listOf(LanguageId.TOML))
        context.subscriptions.add(
            context.languages.registerCompletionProvider(
                selector,
                CompletionProvider { document, position, _ ->
                    if (!isManifest(document.uri.value)) return@CompletionProvider null
                    val prefix = document.getText().take(document.offsetAt(position))
                    val keys = pyprojectKeys(prefix)
                    CompletionList(keys.map { (key, help) -> CompletionItem(key, detail = help) })
                },
                triggerCharacters = listOf('['),
            ),
        )
        context.subscriptions.add(
            context.languages.registerHoverProvider(
                selector,
                HoverProvider { document, position ->
                    if (!isManifest(document.uri.value)) return@HoverProvider null
                    val lines = document.getText().lines()
                    val line = lines.getOrNull(position.line)?.trim() ?: return@HoverProvider null
                    val key = line.substringBefore('=').trim().trim('[', ']')
                    val help =
                        if (line.startsWith('[')) {
                            sections[key]
                        } else {
                            val table = currentTable(lines.take(position.line))
                            keysBySection[table]?.get(key)
                        }
                    help?.let { Hover(contents = listOf(MarkedString.Markdown(it))) }
                },
            ),
        )
        context.subscriptions.add(
            context.languages.registerDefinitionProvider(
                selector,
                DefinitionProvider { document, position ->
                    val path = document.uri.value.filePath()
                    if (!isManifest(path)) return@DefinitionProvider emptyList()
                    val content = document.getText()
                    val lines = content.lines()
                    if (currentTable(lines.take(position.line)) !in scriptTables) return@DefinitionProvider emptyList()
                    val key =
                        lines
                            .getOrNull(position.line)
                            ?.substringBefore('=')
                            ?.trim()
                            ?.trim('"', '\'')
                    withContext(Dispatchers.IO) {
                        val reference =
                            parsePythonManifest(
                                content,
                            ).project.scripts.firstOrNull { it.name == key }?.entryPoint
                        listOfNotNull(reference?.let { definition(File(path).parentFile, it) })
                    }
                },
            ),
        )
        context.subscriptions.add(context.lint.registerProvider(ManifestLint()))
    }

    override suspend fun onDeactivate(): Unit = Unit

    public companion object {
        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = "su.kidoz.jetaprog.pyproject",
                name = "Python project metadata",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Completion, validation and script navigation in pyproject.toml",
                activationEvents = listOf("onFileName:pyproject.toml"),
            )
    }
}

private fun isManifest(uri: String): Boolean = File(uri.filePath()).name == "pyproject.toml"

private val scriptTables = setOf("project.scripts", "project.gui-scripts", "tool.poetry.scripts")
private val sections =
    mapOf(
        "project" to "Standard Python package metadata.",
        "project.scripts" to "Installed command names mapped to module:callable references.",
        "project.gui-scripts" to "Installed GUI entry points.",
        "project.optional-dependencies" to "Named extras installable by consumers.",
        "dependency-groups" to "Development dependencies and include-group references.",
        "build-system" to "Build backend and isolated build requirements.",
        "tool.uv" to "uv project settings.",
        "tool.uv.workspace" to "Member patterns sharing one lockfile and environment.",
        "tool.uv.sources" to "Local, Git, workspace and index overrides for dependencies.",
        "tool.poetry" to "Poetry-specific package configuration.",
        "tool.poetry.dependencies" to "Poetry constraints and source selection.",
        "tool.poetry.group.dev.dependencies" to "Poetry development requirements.",
        "tool.ruff" to "Ruff lint and formatting settings.",
        "tool.pytest.ini_options" to "pytest configuration.",
    )
private val keysBySection =
    mapOf(
        "project" to
            mapOf(
                "name" to "Distribution name.",
                "version" to "Package version.",
                "description" to "Short package summary.",
                "requires-python" to "Supported Python version specifier, for example >=3.11.",
                "dependencies" to "Array of runtime requirement strings, including extras and environment markers.",
                "dynamic" to "Fields supplied by the backend at build time.",
                "readme" to "Project description file.",
                "authors" to "Package authors and optional email addresses.",
            ),
        "build-system" to mapOf("requires" to "Build requirements.", "build-backend" to "Backend import path."),
        "tool.uv.workspace" to mapOf("members" to "Member path globs.", "exclude" to "Excluded member paths."),
        "tool.uv" to mapOf("managed" to "Enable uv project management.", "package" to "Install the root package."),
        "tool.poetry" to
            mapOf("package-mode" to "Build and install the project itself.", "packages" to "Package paths."),
    )

private fun currentTable(lines: List<String>): String? =
    lines
        .lastOrNull { it.trimStart().startsWith("[") }
        ?.substringBefore('#')
        ?.trim()
        ?.trim('[', ']')

internal fun pyprojectKeys(prefix: String): Map<String, String> {
    val line = prefix.substringAfterLast('\n').trimStart()
    if (line.startsWith('[') && ']' !in line) return sections
    if ('=' in line || '#' in line) return emptyMap()
    return keysBySection[currentTable(prefix.lines().dropLast(1))].orEmpty()
}

private fun definition(
    root: File,
    entry: String,
): Location? {
    val module = entry.substringBefore(':')
    if (!module.matches(Regex("""\w+(\.\w+)*"""))) return null
    val function = entry.substringAfter(':').substringBefore('.')
    val pattern = Regex("""^\s*(?:async\s+)?(?:def|class)\s+${Regex.escape(function)}\b""")
    for (base in listOf(root, root.resolve("src"))) {
        val relative = module.replace('.', '/')
        for (file in listOf(base.resolve("$relative.py"), base.resolve("$relative/__init__.py"))) {
            if (!file.isFile) continue
            val line = file.useLines { lines -> lines.indexOfFirst { pattern.containsMatchIn(it) } }
            if (line >= 0) return Location(fileUri(file.path), TextRange(TextPosition(line, 0), TextPosition(line, 0)))
        }
    }
    return null
}

private class ManifestLint : AbstractLintProvider("python-pyproject", "pyproject.toml", listOf("toml")) {
    init {
        registerRule(ManifestRule())
    }
}

private class ManifestRule :
    AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of("toml", "pyproject"),
            name = "Python project metadata",
            description = "Check TOML syntax and dependency groups.",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.ERROR,
            languages = listOf("toml"),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> {
        if (!isManifest(context.uri)) return emptyList()
        return parsePythonManifest(context.content).errors.map { error ->
            val number =
                Regex("""line (\d+)""")
                    .find(error)
                    ?.groupValues
                    ?.get(1)
                    ?.toIntOrNull() ?: 1
            val line = (number - 1).coerceIn(0, context.lines.lastIndex)
            createResult(error, TextRange(TextPosition(line, 0), TextPosition(line, context.lines[line].length)))
        }
    }
}
