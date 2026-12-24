package su.kidoz.jetaprog.build.dotnet

import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

private val projectLine =
    Regex("""(?im)^\s*Project\("([^"]+)"\)\s*=\s*"([^"]*)"\s*,\s*"([^"]+)"(?:\s*,\s*"([^"]+)")?""")
private val nesting = Regex("""(?m)^\s*(\{[^}\r\n]+})\s*=\s*(\{[^}\r\n]+})""")
internal const val SOLUTION_FOLDER = "{2150E333-8FDC-42A3-9474-1A3956D46DE8}"
private val frameworkVersion = Regex("""net(10|11)\.0(?:-.*)?""")

internal fun parseDotNetXml(text: String): Element? {
    val factory =
        DocumentBuilderFactory.newDefaultInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        }
    return try {
        val parser = factory.newDocumentBuilder()
        parser.setErrorHandler(DefaultHandler())
        parser.parse(InputSource(StringReader(text.removePrefix("\uFEFF")))).documentElement
    } catch (_: SAXException) {
        null
    }
}

internal fun Element.elements(name: String): List<Element> {
    val nodes = getElementsByTagName(name)
    return List(nodes.length) { nodes.item(it) as Element }
}

internal actual fun solutionMembers(
    path: String,
    text: String,
): Map<String, List<String>>? {
    if (path.endsWith(".slnx", true)) {
        val root = parseDotNetXml(text)?.takeIf { it.tagName == "Solution" } ?: return null
        return root.elements("Project").associate { project ->
            val folder = (project.parentNode as? Element)?.takeIf { it.tagName == "Folder" }
            val names =
                folder
                    ?.getAttribute("Name")
                    .orEmpty()
                    .split('/', '\\')
                    .filter { it.isNotBlank() }
            project.getAttribute("Path") to names
        }
    }
    val lines = projectLine.findAll(text.removePrefix("\uFEFF")).map { it.groupValues }.toList()
    if (lines.isEmpty() && !text.contains("Microsoft Visual Studio Solution File")) return null
    val (folders, projects) = lines.partition { it[1].equals(SOLUTION_FOLDER, true) }
    val names = folders.associate { it[4].lowercase() to it[2] }
    val section = text.substringAfter("GlobalSection(NestedProjects)", "").substringBefore("EndGlobalSection")
    val parents = nesting.findAll(section).associate { it.groupValues[1].lowercase() to it.groupValues[2].lowercase() }
    return projects.associate { project ->
        val seen = mutableSetOf<String>()
        val ancestors =
            generateSequence(parents[project[4].lowercase()]) { parents[it] }
                .takeWhile { seen.add(it) }
                .mapNotNull { names[it] }
                .toList()
        project[3] to ancestors.reversed()
    }
}

/** Only literal, unconditional includes can be shown before MSBuild evaluates this project. */
private fun Element.includes(kind: String): List<Element> =
    elements(kind).filter { item ->
        val group = item.parentNode as? Element
        val include = item.getAttribute("Include")
        include.isNotBlank() && !include.contains("$(") && include.none { it in "*?;" } &&
            group?.tagName == "ItemGroup" && group.parentNode == this &&
            !item.hasAttribute("Condition") && !group.hasAttribute("Condition")
    }

private fun Element.metadata(key: String): String? =
    (getAttribute(key).ifBlank { elements(key).firstOrNull()?.textContent.orEmpty() })
        .trim()
        .takeIf { it.isNotBlank() && !it.contains("$(") }

internal actual fun passiveTargets(
    path: String,
    text: String,
): List<DotNetTarget> {
    val root = parseDotNetXml(text) ?: return emptyList()
    val properties = root.elements("PropertyGroup").filter { !it.hasAttribute("Condition") }

    fun value(name: String): String? =
        properties
            .flatMap { it.elements(name) }
            .lastOrNull { !it.hasAttribute("Condition") }
            ?.textContent
            ?.trim()
            ?.takeUnless { it.contains("$(") }
    val sdk = root.getAttribute("Sdk")
    val packages =
        root.includes("PackageReference").map {
            PackageReference(it.getAttribute("Include"), it.metadata("VersionOverride") ?: it.metadata("Version"))
        }
    val parent = File(path).parentFile ?: File(".")

    fun fullPath(item: Element) = parent.resolve(item.getAttribute("Include").replace('\\', '/')).normalize().path
    val sources = listOf("Compile", "PrologCompile", "PrologContract", "PrologMapping").flatMap { root.includes(it) }
    val links = sources.mapNotNull { item -> item.metadata("Link")?.let { fullPath(item) to it } }.toMap()
    val references = root.includes("ProjectReference").map(::fullPath)
    val frameworksUsed = root.includes("FrameworkReference").map { it.getAttribute("Include") }
    val assemblies = root.includes("Reference").map { it.getAttribute("Include").substringBefore(',') }
    val frameworks = (value("TargetFramework") ?: value("TargetFrameworks")).orEmpty().split(';')
    return frameworks.map { token ->
        val framework = token.trim().ifBlank { null }
        DotNetTarget(
            path = path,
            framework = framework,
            executable = isExecutable(value("OutputType"), sdk),
            test =
                value("IsTestProject").toBoolean() || value("DotPrologTestProject").toBoolean() ||
                    packages.any { it.id.equals("Microsoft.NET.Test.Sdk", true) },
            assembly = value("AssemblyName") ?: File(path).nameWithoutExtension,
            language =
                value("LangVersion") ?: framework
                    ?.let { frameworkVersion.matchEntire(it) }
                    ?.let { if (it.groupValues[1] == "10") "14.0" else "15.0" },
            sdk = sdk,
            packages = packages,
            references = references,
            frameworkReferences = frameworksUsed,
            assemblyReferences = assemblies,
            sources = sources.map(::fullPath).toSet(),
            sourceLinks = links,
        )
    }
}

internal fun isExecutable(
    output: String?,
    sdk: String,
): Boolean =
    output.equals("Exe", true) || output.equals("WinExe", true) ||
        (output == null && sdk.contains("Microsoft.NET.Sdk.Web", true))
