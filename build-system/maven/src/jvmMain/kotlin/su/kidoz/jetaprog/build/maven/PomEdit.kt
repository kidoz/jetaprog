package su.kidoz.jetaprog.build.maven

import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Only an unambiguous direct dependency in the selected POM is editable here. */
public class PomEdit internal constructor(
    public val file: File,
    public val before: String,
    public val after: String,
    public val removed: String,
    public val inserted: String,
) {
    public fun apply() {
        val temp = Files.createTempFile(file.parentFile.toPath(), ".jetaprog-pom-", ".xml")
        try {
            Files.writeString(temp, after)
            check(!Files.isSymbolicLink(file.toPath()) && file.readText() == before) {
                "The POM changed. Preview the edit again."
            }
            Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

private val coordinatePart = Regex("[A-Za-z0-9_][A-Za-z0-9_.+-]*")
private val hiddenXml = Regex("""(?s)<!--.*?-->|<!\[CDATA\[.*?]]>|<\?.*?\?>""")

public fun MavenModule.previewDependency(
    coordinate: String,
    remove: Boolean = false,
): PomEdit {
    val parts = coordinate.trim().split(':')
    require(parts.size in 2..3 && parts.all(coordinatePart::matches)) { "Use group:artifact[:version]." }
    val (group, artifact) = parts
    val version = parts.getOrNull(2)
    val file = directory.resolve("pom.xml")
    val text = file.readText()
    val xml = parsePom(text.removePrefix("\uFEFF"))
    val masked = hiddenXml.replace(text) { " ".repeat(it.value.length) }
    val newline = if ("\r\n" in text) "\r\n" else "\n"

    fun edit(
        start: Int,
        end: Int,
        insertion: String,
    ): PomEdit {
        val after = text.replaceRange(start, end, insertion)
        parsePom(after.removePrefix("\uFEFF"))
        return PomEdit(file, text, after, text.substring(start, end), insertion)
    }

    // Match lexical positions to DOM nodes. Decline unusual syntax instead of reserializing the POM.
    fun range(element: Element): IntRange {
        val name = element.tagName
        val nodes = xml.getElementsByTagName(name)
        val index = (0 until nodes.length).first { nodes.item(it) == element }
        val matches = Regex("""(?s)<$name\s*>.*?</$name\s*>""").findAll(masked).toList()
        require(matches.size == nodes.length) { "Edit this POM structure in the editor." }
        return matches[index].range
    }

    val container = xml.child("dependencies")
    val direct =
        container?.elements("dependency").orEmpty().filter {
            it.value("groupId") == group && it.value("artifactId") == artifact
        }
    require(direct.size <= 1) { "Multiple declarations match. Select one in the editor." }
    val existing = direct.singleOrNull()
    if (existing != null) {
        val location = range(existing)
        if (remove) return edit(location.first, location.last + 1, "")
        requireNotNull(version) { "Specify the new version." }
        val tag = requireNotNull(existing.child("version")) { "Edit the managing parent or BOM." }
        val old = tag.textContent.trim()
        require(coordinatePart.matches(old)) { "Edit the shared version property in the editor." }
        val span = range(tag)
        val start = masked.indexOf('>', span.first) + 1
        val end = masked.lastIndexOf('<', span.last)
        require(text.substring(start, end).trim() == old) { "Edit the version in the editor." }
        return edit(start, end, version)
    }
    require(!remove) { "No matching direct declaration in this POM." }
    val managedVersion =
        managed.any {
            it.group == group && it.artifact == artifact && it.type == "jar" && it.classifier.isEmpty()
        }
    require(managedVersion || version != null) { "Specify a version or import dependency management." }
    val offset =
        if (container == null) {
            masked.lastIndexOf("</project>")
        } else {
            masked.lastIndexOf("</dependencies>", range(container).last)
        }
    require(offset >= 0) { "Edit the dependencies block in the editor." }
    val indent = text.substring(0, offset).substringAfterLast('\n').takeWhile { it == ' ' || it == '\t' }
    val blockIndent = if (container == null) indent + "    " else indent
    val entry = blockIndent + "    "
    val block =
        buildList {
            if (container == null) add("$blockIndent<dependencies>")
            add("$entry<dependency>")
            add("$entry    <groupId>$group</groupId>")
            add("$entry    <artifactId>$artifact</artifactId>")
            if (!managedVersion) add("$entry    <version>$version</version>")
            add("$entry</dependency>")
            if (container == null) add("$blockIndent</dependencies>")
        }.joinToString(newline)
    return edit(offset, offset, block.removePrefix(indent) + newline + indent)
}
