package su.kidoz.jetaprog.build.maven

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

public data class MavenDependency(
    val group: String,
    val artifact: String,
    val version: String = "",
    val scope: String = "compile",
    val type: String = "jar",
    val classifier: String = "",
    val optional: Boolean = false,
    val origin: String? = null,
    val children: List<MavenDependency> = emptyList(),
) {
    public val id: String get() = "$group:$artifact"

    public fun flatten(): List<MavenDependency> = listOf(this) + children.flatMap { it.flatten() }
}

public data class MavenModule(
    val directory: File,
    val group: String,
    val artifact: String,
    val version: String,
    val packaging: String,
    val declared: List<MavenDependency>,
    val managed: List<MavenDependency>,
    val plugins: Set<String>,
    val sources: List<File>,
    val outputs: List<File>,
    val release: String?,
    val source: String? = null,
    val tree: List<MavenDependency>? = null,
    val classpaths: Map<String, List<String>> = emptyMap(),
) {
    public val dependencies: List<MavenDependency> get() = tree?.flatMap { it.flatten() } ?: declared

    public fun runGoals(): List<String> =
        buildList {
            if (packaging == "pom") return@buildList
            if ("spring-boot-maven-plugin" in plugins) add("spring-boot:run")
            if ("micronaut-maven-plugin" in plugins) add("mn:run")
            add("compile exec:java")
        }

    public fun owns(file: File): Boolean = file.toPath().startsWith(directory.toPath())

    public fun runtime(
        group: String,
        artifact: String,
    ): Boolean =
        dependencies.any {
            it.group == group && it.artifact == artifact && it.scope in setOf("compile", "runtime")
        }
}

public data class MavenProject(
    val modules: List<MavenModule>,
    val problems: List<String> = emptyList(),
) {
    public fun owner(file: File): MavenModule? =
        file.canonicalFile.let { path -> modules.filter { it.owns(path) }.maxByOrNull { it.directory.path.length } }
}

internal fun Element.elements(name: String): List<Element> =
    (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.localName == name }

internal fun Element.child(name: String): Element? = elements(name).firstOrNull()

internal fun Element.value(name: String): String? = child(name)?.textContent?.trim()?.ifBlank { null }

internal fun parsePom(text: String): Element {
    val factory = DocumentBuilderFactory.newInstance()
    factory.isNamespaceAware = true
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    val builder = factory.newDocumentBuilder()
    builder.setErrorHandler(DefaultHandler())
    return builder.parse(org.xml.sax.InputSource(text.reader())).documentElement
}

private fun Element.origin(): String? {
    var node = nextSibling
    while (node?.nodeType == Node.TEXT_NODE && node.textContent.isBlank()) node = node.nextSibling
    return node?.takeIf { it.nodeType == Node.COMMENT_NODE }?.textContent?.trim()
}

private fun Element.dependencies(): List<MavenDependency> =
    child("dependencies")?.elements("dependency").orEmpty().map {
        MavenDependency(
            it.value("groupId").orEmpty(),
            it.value("artifactId").orEmpty(),
            it.value("version").orEmpty(),
            it.value("scope") ?: "compile",
            it.value("type") ?: "jar",
            it.value("classifier").orEmpty(),
            it.value("optional").toBoolean(),
            it.child("version")?.origin(),
        )
    }

private fun Element.module(dir: File): MavenModule {
    val build = child("build")
    val plugins = build?.child("plugins")?.elements("plugin").orEmpty()
    val compiler = plugins.firstOrNull { it.value("artifactId") == "maven-compiler-plugin" }?.child("configuration")
    val props = child("properties")

    fun location(
        key: String,
        fallback: String,
    ): File = dir.resolve(build?.value(key) ?: fallback).normalize()

    return MavenModule(
        dir,
        value("groupId") ?: child("parent")?.value("groupId").orEmpty(),
        requireNotNull(value("artifactId")) { "Missing artifactId in $dir" },
        value("version") ?: child("parent")?.value("version").orEmpty(),
        value("packaging") ?: "jar",
        dependencies(),
        child("dependencyManagement")?.dependencies().orEmpty(),
        plugins.mapNotNull { it.value("artifactId") }.toSet(),
        listOf(
            location("sourceDirectory", "src/main/java"),
            location("testSourceDirectory", "src/test/java"),
            dir.resolve("src/main/kotlin"),
            dir.resolve("src/test/kotlin"),
        ) +
            listOf("resources", "testResources").flatMap { key ->
                build
                    ?.child(
                        key,
                    )?.elements(key.dropLast(1))
                    .orEmpty()
                    .mapNotNull { it.value("directory")?.let(dir::resolve) }
            },
        listOf(
            location("outputDirectory", "target/classes"),
            location("testOutputDirectory", "target/test-classes"),
        ),
        compiler?.value("release") ?: props?.value("maven.compiler.release"),
        compiler?.value("source") ?: props?.value("maven.compiler.source"),
    )
}

/** Local facts for editing before the first sync. Does not follow module or parent links. */
public fun readMavenModule(
    directory: File,
    text: String = directory.resolve("pom.xml").readText(),
): MavenModule = parsePom(text.removePrefix("\uFEFF")).module(directory)

private fun Element.members(): List<String> =
    (child("modules")?.elements("module").orEmpty() + child("subprojects")?.elements("subproject").orEmpty())
        .map { it.textContent.trim() }

/** Follow aggregation links only. Parents can be outside the reactor. */
public fun readMavenProject(
    root: File,
    effectivePom: String? = null,
): MavenProject {
    val base = root.canonicalFile
    val effective = effectivePom?.let { parsePom(it) }
    val projects = effective?.let { if (it.localName == "projects") it.elements("project") else listOf(it) }.orEmpty()
    val modules = linkedMapOf<File, MavenModule>()
    val problems = mutableListOf<String>()

    fun visit(directory: File) {
        val dir = directory.canonicalFile
        require(dir.toPath().startsWith(base.toPath())) { "Module outside project: $dir" }
        if (dir in modules) return
        val file = dir.resolve("pom.xml")
        require(file.canonicalFile.toPath().startsWith(base.toPath())) { "External POM: $file" }
        val raw = parsePom(file.readText().removePrefix("\uFEFF"))
        val matches = projects.filter { it.value("artifactId") == raw.value("artifactId") }
        val model =
            matches.singleOrNull() ?: matches.singleOrNull {
                it.value("groupId") == (raw.value("groupId") ?: raw.child("parent")?.value("groupId"))
            }
        if (effective != null && model == null) problems += "No unique effective POM for $dir"
        val project = model ?: raw
        modules[dir] = project.module(dir)
        project.members().forEach { path ->
            val member = dir.resolve(path)
            visit(if (member.name == "pom.xml") member.parentFile else member)
        }
    }
    visit(base)
    return MavenProject(modules.values.toList(), problems)
}

internal fun dependencyTree(text: String): List<MavenDependency> {
    fun children(node: JsonObject): List<MavenDependency> =
        node["children"]?.jsonArray.orEmpty().map { entry ->
            val item = entry.jsonObject

            fun field(key: String): String = item[key]?.jsonPrimitive?.content.orEmpty()

            MavenDependency(
                field("groupId"),
                field("artifactId"),
                field("version"),
                field("scope"),
                field("type"),
                field("classifier"),
                field("optional").toBoolean(),
                children = children(item),
            )
        }

    return children(Json.parseToJsonElement(text).jsonObject)
}
