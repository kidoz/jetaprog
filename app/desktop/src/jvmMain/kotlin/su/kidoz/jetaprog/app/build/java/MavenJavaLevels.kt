package su.kidoz.jetaprog.app.build.java

import org.w3c.dom.Element
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.IOException
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** Passive, workspace-local POM hints. Never resolve external parents, DTDs or plugins. */
internal class MavenJavaLevels(
    private val root: File,
) {
    private val builder =
        DocumentBuilderFactory
            .newInstance()
            .apply {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
                setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            }.newDocumentBuilder()
            .apply { setErrorHandler(DefaultHandler()) }

    fun read(
        pom: File,
        module: String,
    ): List<JavaScope> {
        val properties = mutableMapOf<String, String>()
        val shared = mutableMapOf<String, String>()
        val test = mutableMapOf<String, String>()
        val main = mutableMapOf<String, String>()
        val roots = mutableMapOf<String, String>()
        for (project in inheritanceChain(pom)) {
            project.child("properties")?.let { properties.putAll(it.values()) }
            val build = project.child("build") ?: continue
            build.value("sourceDirectory")?.let { roots["main"] = it }
            build.value("testSourceDirectory")?.let { roots["test"] = it }
            val managed = build.child("pluginManagement")?.child("plugins")
            val plugins = listOfNotNull(managed, build.child("plugins")).flatMap { it.children() }
            for (plugin in plugins.filter { it.value("artifactId") == "maven-compiler-plugin" }) {
                plugin.child("configuration")?.let { shared.putAll(it.options()) }
                for (execution in plugin.child("executions")?.children().orEmpty()) {
                    val options = execution.child("configuration")?.options() ?: continue
                    val goals =
                        execution
                            .child("goals")
                            ?.children()
                            .orEmpty()
                            .map { it.textContent.trim() }
                    if ("compile" in goals || execution.value("id") == "default-compile") main.putAll(options)
                    if ("testCompile" in goals || execution.value("id") == "default-testCompile") test.putAll(options)
                }
            }
        }
        return listOf("main", "test").map { name ->
            val options = shared + if (name == "test") test else main

            fun setting(key: String): String? {
                val raw = options[key] ?: properties["maven.compiler.$key"] ?: return null
                return expand(raw, properties)
            }

            fun option(key: String): String? {
                val special = if (name == "test") setting("test" + key.replaceFirstChar { it.uppercase() }) else null
                return special ?: setting(key)
            }
            val rawRelease = option("release")
            val release = rawRelease.javaRelease()
            val source = rawRelease ?: option("source")
            val base = standardScope(module, name)
            val custom =
                roots[name]?.let { expand(it, properties) }?.let {
                    pom.parentFile
                        .resolve(it)
                        .normalize()
                        .relativeToOrNull(root)
                        ?.invariantSeparatorsPath
                }
            base.copy(
                roots = custom?.let { listOf(it) } ?: base.roots,
                version = source.javaRelease(),
                origin =
                    when {
                        source == null -> "No Maven compiler level found"
                        rawRelease != null -> "pom.xml · release"
                        else -> "pom.xml · source"
                    },
                preview = setting("enablePreview").toBoolean(),
                api = release,
                target = release ?: option("target").javaRelease(),
            )
        }
    }

    private fun inheritanceChain(pom: File): List<Element> {
        val chain = mutableListOf<Element>()
        val visited = mutableSetOf<File>()
        var file = pom
        while (visited.add(file.canonicalFile)) {
            val project = parse(file) ?: break
            chain.add(project)
            val parent = project.child("parent") ?: break
            val relative = parent.value("relativePath") ?: "../pom.xml"
            if (relative.isBlank()) break
            val candidate = file.parentFile.resolve(relative).normalize()
            file = if (candidate.isDirectory) candidate.resolve("pom.xml") else candidate
            if (!file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()) || !file.isFile) break
        }
        return chain.asReversed()
    }

    private fun parse(file: File): Element? =
        try {
            builder.parse(file).documentElement
        } catch (_: SAXException) {
            null
        } catch (_: IOException) {
            null
        }

    private fun Element.children(): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    private fun Element.child(name: String): Element? = children().firstOrNull { it.tagName == name }

    private fun Element.value(name: String): String? = child(name)?.textContent?.trim()

    private fun Element.values(): Map<String, String> = children().associate { it.tagName to it.textContent.trim() }

    private fun Element.options(): Map<String, String> {
        val flags = child("compilerArgs")?.children().orEmpty()
        return if (flags.any { it.textContent.trim() == "--enable-preview" }) {
            values() + ("enablePreview" to "true")
        } else {
            values()
        }
    }

    private fun expand(
        raw: String,
        properties: Map<String, String>,
    ): String {
        var current = raw
        val visited = mutableSetOf<String>()
        while (current.startsWith("\${") && current.endsWith("}") && visited.add(current)) {
            current = properties[current.substring(2, current.lastIndex)] ?: break
        }
        return current
    }
}
