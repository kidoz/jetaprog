package su.kidoz.jetaprog.build.dotnet

import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

private val projectLine = Regex("""(?im)^\s*Project\("[^"]+"\)\s*=\s*"[^"]*"\s*,\s*"([^"]+)"""")
private val frameworkVersion = Regex("""net(10|11)\.0(?:-.*)?""")

private fun xml(text: String): Element? {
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

private fun Element.elements(name: String): List<Element> {
    val nodes = getElementsByTagName(name)
    return List(nodes.length) { nodes.item(it) as Element }
}

internal actual fun solutionMembers(
    path: String,
    text: String,
): List<String>? =
    if (path.endsWith(".slnx", true)) {
        xml(text)?.takeIf { it.tagName == "Solution" }?.elements("Project")?.map { it.getAttribute("Path") }
    } else {
        projectLine
            .findAll(text)
            .map { it.groupValues[1] }
            .toList()
            .takeIf { it.isNotEmpty() || text.contains("Microsoft Visual Studio Solution File") }
    }

internal actual fun passiveTargets(
    path: String,
    text: String,
): List<DotNetTarget> {
    val root = xml(text) ?: return emptyList()
    val properties = root.elements("PropertyGroup").filter { !it.hasAttribute("Condition") }

    fun value(name: String): String? =
        properties
            .flatMap { it.elements(name) }
            .lastOrNull { !it.hasAttribute("Condition") }
            ?.textContent
            ?.trim()
            ?.takeUnless { it.contains("$(") }
    val sdk = root.getAttribute("Sdk")
    val packages = root.elements("PackageReference").map { it.getAttribute("Include") }
    val frameworks = (value("TargetFramework") ?: value("TargetFrameworks")).orEmpty().split(';')
    return frameworks.map { token ->
        val framework = token.trim().ifBlank { null }
        DotNetTarget(
            path = path,
            framework = framework,
            executable = isExecutable(value("OutputType"), sdk),
            test = value("IsTestProject").toBoolean() || packages.any { it.equals("Microsoft.NET.Test.Sdk", true) },
            assembly = value("AssemblyName") ?: File(path).nameWithoutExtension,
            language =
                value("LangVersion") ?: framework
                    ?.let { frameworkVersion.matchEntire(it) }
                    ?.let { if (it.groupValues[1] == "10") "14.0" else "15.0" },
            sdk = sdk,
        )
    }
}

internal fun isExecutable(
    output: String?,
    sdk: String,
): Boolean =
    output.equals("Exe", true) || output.equals("WinExe", true) ||
        (output == null && sdk.contains("Microsoft.NET.Sdk.Web", true))
