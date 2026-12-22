package su.kidoz.jetaprog.build.dotnet

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.Locator
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

internal fun DotNetDocument.checkXml(solution: Boolean) {
    val handler = BuildXmlHandler(this, solution)
    val parser =
        SAXParserFactory
            .newDefaultInstance()
            .apply {
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }.newSAXParser()
    parser.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
    parser.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
    try {
        parser.parse(InputSource(StringReader(text.removePrefix("\uFEFF"))), handler)
    } catch (error: SAXParseException) {
        val offset = handler.offset(error.lineNumber, error.columnNumber)
        report(offset.coerceAtMost(text.lastIndex), 1, error.message ?: "Malformed XML")
    }
}

private class BuildXmlHandler(
    private val doc: DotNetDocument,
    private val solution: Boolean,
) : DefaultHandler() {
    private lateinit var locator: Locator
    private val text = doc.text
    private val lines =
        buildList {
            add(if (text.startsWith('\uFEFF')) 1 else 0)
            text.forEachIndexed { index, c ->
                if (c == '\n' || (c == '\r' && text.getOrNull(index + 1) != '\n')) add(index + 1)
            }
        }
    private val stack = ArrayDeque<String>()
    private val pendingRenames = mutableMapOf<Int, Int>()
    private val paths = mutableSetOf<String>()
    private val folders = mutableSetOf<String>()
    private var conditional = -1
    private var contentStart = 0
    private var start = 0
    private var end = 0
    private val policies =
        doc.workspace.targets
            .filter { it.path == doc.file.path }
            .map { it.nuGet }

    override fun setDocumentLocator(locator: Locator) {
        this.locator = locator
    }

    fun offset(
        line: Int,
        column: Int,
    ): Int = (lines.getOrNull(line - 1) ?: 0) + column - 1

    override fun startElement(
        uri: String,
        localName: String,
        name: String,
        attrs: Attributes,
    ) {
        end = offset(locator.lineNumber, locator.columnNumber).coerceIn(0, text.length)
        start = text.lastIndexOf('<', end - 1) + 1
        contentStart = end
        if (conditional < 0 && (attrs.getValue("Condition") != null || name == "Choose")) conditional = stack.size
        val expected = if (solution) "Solution" else "Project"
        when {
            stack.isEmpty() -> if (name != expected) doc.report(start, name.length, "Expected <$expected> root")
            stack.first() != expected -> Unit
            solution -> solutionElement(name, attrs)
            else -> buildElement(name, attrs)
        }
        stack.addLast(name)
    }

    override fun endElement(
        uri: String,
        localName: String,
        name: String,
    ) {
        stack.removeLast()
        pendingRenames.remove(stack.size)?.let { opening ->
            val close = offset(locator.lineNumber, locator.columnNumber)
            doc.closeElement(opening, text.lastIndexOf("</", close - 1) + 2)
        }
        if (conditional == stack.size) conditional = -1
        if (name == "TargetFramework" && stack.lastOrNull() == "PropertyGroup") {
            val value = text.substring(contentStart, text.indexOf('<', contentStart).coerceAtLeast(contentStart))
            if (';' in value && value.literalFramework()) {
                doc.report(contentStart, value.length, "Use TargetFrameworks for multiple frameworks", warning = true)
            }
        }
    }

    private fun String.literalFramework(): Boolean = !contains("$(") && !contains('&')

    private fun attribute(
        key: String,
        value: String,
    ): Int {
        val raw = text.substring(start, end)
        val match = Regex("""\s$key\s*=\s*["']""").find(raw)
        return match?.let { start + it.range.last + 1 } ?: text.indexOf(value, start).coerceAtLeast(start)
    }

    private fun solutionElement(
        name: String,
        attrs: Attributes,
    ) {
        val parent = stack.last()
        when {
            name == "Project" && parent in setOf("Solution", "Folder") -> {
                val path = attrs.getValue("Path").orEmpty()
                if (path.isBlank()) {
                    doc.report(start, name.length, "Project requires Path")
                    return
                }
                val at = attribute("Path", path)
                if (!paths.add(path.solutionKey())) doc.report(at, path.length, "Duplicate project path")
                doc.reference(path, at)
            }

            name == "Project" -> {
                doc.report(start, name.length, "Place Project under Solution or Folder")
            }

            name == "Folder" && parent == "Solution" -> {
                val folder = attrs.getValue("Name").orEmpty()
                if (!folder.startsWith('/') || !folder.endsWith('/') || folder.length < 3 || "//" in folder) {
                    doc.report(start, name.length, "Expected a folder name such as /src/")
                } else if (!folders.add(folder.lowercase())) {
                    doc.report(start, name.length, "Duplicate solution folder")
                }
            }

            name == "Folder" -> {
                doc.report(start, name.length, "Declare folders directly under Solution")
            }

            parent == "Solution" && name !in solutionChildren -> {
                unknown(name, solutionChildren, true)
            }
        }
    }

    private fun unknown(
        name: String,
        allowed: Set<String>,
        warning: Boolean,
    ) {
        val replacement =
            allowed.singleOrNull { candidate ->
                candidate.equals(name, true) ||
                    (
                        candidate.length == name.length + 1 &&
                            candidate.indices.any { candidate.removeRange(it, it + 1) == name }
                    )
            }
        if (replacement != null && !text.startsWith("/>", end - 2)) pendingRenames[stack.size] = start
        doc.report(start, name.length, "Unrecognized element <$name> under <${stack.last()}>", warning, replacement)
    }

    private fun buildElement(
        name: String,
        attrs: Attributes,
    ) {
        val parent = stack.last()
        if ("ProjectExtensions" in stack || "UsingTask" in stack) return
        if (stack.size == 1 && name !in projectChildren) unknown(name, projectChildren, false)
        if (parent == "ImportGroup" && name != "Import") unknown(name, setOf("Import"), false)
        if (name == "Import" && parent in setOf("Project", "ImportGroup")) {
            val path = attrs.getValue("Project")
            if (path.isNullOrBlank()) {
                doc.report(start, name.length, "Import requires Project")
            } else if (path.literalPath() && attrs.getValue("Sdk") == null) {
                doc.reference(path, attribute("Project", path), check = conditional < 0)
            }
        }
        if (parent != "ItemGroup" || "Target" in stack) return
        val actions = listOf("Include", "Update", "Remove").mapNotNull { attrs.getValue(it) }
        if (actions.size != 1 || actions.first().isBlank()) {
            doc.report(start, name.length, "Specify exactly one nonempty Include, Update or Remove")
            return
        }
        val include = attrs.getValue("Include") ?: return
        if (name == "ProjectReference" && include.literalPath() &&
            doc.file.extension.lowercase() !in setOf("props", "targets")
        ) {
            doc.reference(include, attribute("Include", include), check = conditional < 0)
        }
        if (conditional >= 0 || !include.literalPath()) return
        if (name == "PackageVersion" && !paths.add(include.lowercase())) {
            doc.report(start, name.length, "Duplicate central package version for $include", true)
        }
        if (name == "PackageReference" && doc.workspace.evaluated && doc.workspace.problem == null &&
            policies.isNotEmpty() && policies.all { it.central }
        ) {
            val version = attrs.getValue("Version")
            if (version != null) {
                doc.report(start, name.length, "Move Version to Directory.Packages.props for central management", true)
            } else if (attrs.getValue("VersionOverride") == null &&
                policies.all { include.lowercase() !in it.versions && include.lowercase() !in it.readOnly }
            ) {
                doc.report(start, name.length, "No evaluated central version for $include", true)
            }
        }
    }

    private companion object {
        val solutionChildren = setOf("Configurations", "Folder", "Project", "Properties", "Description")
        val projectChildren =
            setOf(
                "PropertyGroup",
                "ItemGroup",
                "ItemDefinitionGroup",
                "Import",
                "ImportGroup",
                "Choose",
                "Target",
                "ProjectExtensions",
                "UsingTask",
                "Sdk",
            )
    }
}
