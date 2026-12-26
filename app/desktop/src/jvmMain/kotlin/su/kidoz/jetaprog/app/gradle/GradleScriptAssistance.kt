package su.kidoz.jetaprog.app.gradle

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tomlj.Toml
import org.tomlj.TomlTable
import su.kidoz.jetaprog.build.gradle.importer.GradleScriptModel
import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.groovy.GroovyLexer
import su.kidoz.jetaprog.editor.syntax.kotlin.KotlinLexer
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import java.io.File

internal fun isGradleScript(path: String): Boolean = path.endsWith(".gradle") || path.endsWith(".gradle.kts")

internal fun affectsGradleScripts(path: String): Boolean =
    isGradleScript(path) || path.endsWith(".versions.toml") || path.endsWith("gradle.properties") ||
        path.endsWith("gradle-wrapper.properties") || path.replace('\\', '/').contains("/buildSrc/src/") ||
        path.replace('\\', '/').contains("/build-logic/src/")

private enum class Scope(
    val names: List<String>,
) {
    PROJECT(
        listOf(
            "plugins",
            "repositories",
            "dependencies",
            "tasks",
            "configurations",
            "group",
            "version",
            "subprojects",
            "allprojects",
            "buildscript",
        ),
    ),
    SETTINGS(
        listOf(
            "pluginManagement",
            "dependencyResolutionManagement",
            "plugins",
            "rootProject",
            "include",
            "includeBuild",
            "enableFeaturePreview",
        ),
    ),
    INIT(
        listOf(
            "initscript",
            "beforeSettings",
            "settingsEvaluated",
            "projectsLoaded",
            "projectsEvaluated",
            "beforeProject",
            "afterProject",
            "allprojects",
        ),
    ),
    APPLIED(listOf("apply", "gradle")),
}

private fun scope(path: String): Scope {
    val name = path.substringAfterLast('/').removeSuffix(".kts")
    return when {
        name == "settings.gradle" || name.endsWith(".settings.gradle") -> Scope.SETTINGS
        name == "init.gradle" || name.endsWith(".init.gradle") || "/init.d/" in path -> Scope.INIT
        name == "build.gradle" || "/src/main/kotlin/" in path || "/src/main/groovy/" in path -> Scope.PROJECT
        else -> Scope.APPLIED
    }
}

private val blocks =
    mapOf(
        "plugins" to listOf("id", "alias"),
        "repositories" to listOf("mavenCentral", "google", "maven", "mavenLocal", "gradlePluginPortal"),
        "dependencies" to
            listOf(
                "implementation",
                "api",
                "compileOnly",
                "runtimeOnly",
                "testImplementation",
                "testRuntimeOnly",
                "project",
                "platform",
            ),
        "pluginManagement" to listOf("repositories", "resolutionStrategy", "plugins", "includeBuild"),
        "dependencyResolutionManagement" to listOf("repositories", "repositoriesMode", "versionCatalogs"),
        "tasks" to listOf("register", "named", "withType", "configureEach"),
        "initscript" to listOf("repositories", "dependencies"),
        "buildscript" to listOf("repositories", "dependencies"),
    )

private val comments = setOf(TokenType.COMMENT_LINE, TokenType.COMMENT_BLOCK, TokenType.COMMENT_DOC)
private val literals = setOf(TokenType.STRING, TokenType.CHARACTER, TokenType.STRING_TEMPLATE, TokenType.STRING_ESCAPE)
private val kotlinLexer = KotlinLexer()
private val groovyLexer = GroovyLexer()

/** Track enclosing closures without counting braces in strings or comments. */
private fun TextDocument.enclosingBlocks(offset: Int): List<String>? {
    val lexer = if (fileName.endsWith(".kts")) kotlinLexer else groovyLexer
    val text = getText()
    val stack = mutableListOf<String>()
    var previous = ""
    for (token in lexer.tokenize(text.take(offset + 1))) {
        if (token.start >= offset) break
        if (token.type in comments || token.type in literals) {
            if (token.end > offset || (token.end == offset && offset == text.length)) return null
            continue
        }
        if (token.type == TokenType.WHITESPACE) continue
        val word = text.substring(token.start, token.end)
        when (word) {
            "{" -> stack.add(previous)
            "}" -> stack.removeLastOrNull()
        }
        previous = word
    }
    return stack
}

private val catalogReference = Regex("""\blibs(?:\.[A-Za-z0-9_]+)+""")
private val separators = Regex("[-_.]+")
private val sections =
    mapOf(
        "libraries" to "libs",
        "versions" to "libs.versions",
        "plugins" to "libs.plugins",
        "bundles" to "libs.bundles",
    )

private fun catalogEntries(
    path: String,
    text: String,
): Map<String, Location> {
    val catalog = Toml.parse(text)
    val uri = fileUri(path)
    return buildMap {
        for ((section, prefix) in sections) {
            val table = catalog.get(section) as? TomlTable ?: continue
            for (key in table.keySet()) {
                val point = table.inputPositionOf(listOf(key)) ?: continue
                val start = TextPosition(point.line() - 1, point.column() - 1)
                val end = TextPosition(start.line, start.column + key.length)
                put("$prefix.${key.replace(separators, ".")}", Location(uri, TextRange(start, end)))
            }
        }
    }
}

/** Offline script assistance. Only the trusted project import populates [models]. */
internal class GradleScriptAssistance(
    root: String,
    private val read: suspend (String) -> String?,
) : CompletionProvider,
    DefinitionProvider {
    private val catalogPath = File(root, "gradle/libs.versions.toml").path

    @Volatile
    var models: Map<String, GradleScriptModel> = emptyMap()

    @Volatile
    private var cached: Pair<String, Map<String, Location>>? = null

    private suspend fun catalog(): Map<String, Location> {
        val text = read(catalogPath) ?: return emptyMap()
        cached?.let { if (text == it.first) return it.second }
        val entries = withContext(Dispatchers.Default) { catalogEntries(catalogPath, text) }
        cached = text to entries
        return entries
    }

    override suspend fun provideDefinition(
        document: TextDocument,
        position: TextPosition,
    ): List<Location> {
        if (!isGradleScript(document.fileName)) return emptyList()
        val line = document.getLine(position.line)
        val match =
            catalogReference.findAll(line).firstOrNull { position.column in it.range.first..it.range.last + 1 }
                ?: return emptyList()
        if (document.enclosingBlocks(document.offsetAt(position)) == null) return emptyList()
        val aliases = catalog()
        val key = match.value.removeSuffix(".get").removeSuffix(".getOrNull")
        return listOfNotNull(aliases[key])
    }

    override suspend fun provideCompletionItems(
        document: TextDocument,
        position: TextPosition,
        context: CompletionContext,
    ): CompletionList? {
        if (!isGradleScript(document.fileName)) return null
        val uri = document.uri.value
        val target = scope(uri)
        val offset = document.offsetAt(position)
        val stack = document.enclosingBlocks(offset) ?: return null
        val before = document.getLine(position.line).take(position.column)
        val expression = before.takeLastWhile { it.isLetterOrDigit() || it in "_." }
        val prefix = expression.substringAfterLast('.')
        val receiver = expression.dropLast(prefix.length).removeSuffix(".")
        val range = TextRange(document.positionAt(offset - prefix.length), position)
        val names =
            when {
                receiver == "libs" || receiver.startsWith("libs.") -> {
                    if (target == Scope.INIT || target == Scope.SETTINGS) return null
                    catalog()
                        .keys
                        .filter { it.startsWith("$receiver.") }
                        .map { it.removePrefix("$receiver.").substringBefore('.') }
                        .distinct()
                }

                receiver == "tasks" && target == Scope.PROJECT -> {
                    blocks.getValue("tasks")
                }

                receiver == "rootProject" && target == Scope.SETTINGS -> {
                    listOf("name", "projectDir", "buildFileName")
                }

                receiver.isNotEmpty() -> {
                    return null
                }

                stack.lastOrNull() == "dependencies" && stack.any { it == "initscript" || it == "buildscript" } -> {
                    listOf("classpath")
                }

                stack.isNotEmpty() -> {
                    blocks[stack.last()].orEmpty()
                }

                else -> {
                    target.names
                }
            }
        val items =
            names
                .filter { it.startsWith(prefix, true) }
                .map {
                    CompletionItem(it, CompletionItemKind.Property, detail = "Gradle", range = range)
                }.toMutableList()
        if (receiver.isEmpty() && target == Scope.PROJECT && "libs".startsWith(prefix, true) && prefix.isNotEmpty() &&
            catalog().isNotEmpty()
        ) {
            items
                .add(
                    CompletionItem("libs", CompletionItemKind.Module, detail = "Gradle version catalog", range = range),
                )
        }
        if (receiver.isEmpty() && prefix.firstOrNull()?.isUpperCase() == true && uri.endsWith(".gradle.kts")) {
            for (qualified in models[uri.filePath()]?.implicitImports.orEmpty()) {
                val name = qualified.substringAfterLast('.')
                if (name.startsWith(prefix)) {
                    items
                        .add(CompletionItem(name, CompletionItemKind.Class, detail = qualified, range = range))
                }
            }
        }
        return if (items.isEmpty()) null else CompletionList(items)
    }
}
