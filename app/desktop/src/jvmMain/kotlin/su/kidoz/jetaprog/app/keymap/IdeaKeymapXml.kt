package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
import org.w3c.dom.Element
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.ShortcutSpec
import java.io.StringWriter
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.stream.XMLOutputFactory
import javax.xml.stream.XMLStreamWriter

/** IntelliJ keymap v1 stores replacements for complete action lists relative to a parent layout. */
internal object IdeaKeymapXml {
    private const val DEFAULT = "\$default"
    private const val MAC = "Mac OS X 10.5+"

    fun decode(
        bytes: ByteArray,
        warn: (String) -> Unit,
    ): KeymapFile {
        val root = parse(bytes)
        require(root.tagName == "keymap") { "Expected an IntelliJ IDEA keymap." }
        require(root.getAttribute("version").ifEmpty { "1" } == "1") { "Unsupported IntelliJ IDEA keymap version." }
        val parent = root.getAttribute("parent")
        val base =
            when (parent) {
                "", DEFAULT, MAC -> {
                    KeymapPreset.INTELLIJ
                }

                "VSCode", "VSCode (Mac OS X)" -> {
                    KeymapPreset.VS_CODE
                }

                else -> {
                    warn("Unknown parent layout. Using IntelliJ IDEA defaults.")
                    KeymapPreset.INTELLIJ
                }
            }
        val overrides = linkedMapOf<String, List<ShortcutSpec>>()
        var unknown = 0
        var skipped = 0
        // The bundled macOS keymap defines FindNext twice. IDEA uses the last complete entry.
        val entries =
            root.elements().associateBy {
                require(it.tagName == "action" && it.getAttribute("id").isNotBlank()) { "Invalid keymap action." }
                it.getAttribute("id")
            }
        for ((id, entry) in entries) {
            val action = ideaActions[id]
            if (action == null) {
                unknown++
                continue
            }
            val children = entry.elements()
            val keys = children.mapNotNull { it.shortcut()?.takeIf { key -> key.validStart(action) } }
            skipped += children.size - keys.size
            // An empty action removes inherited bindings. Unsupported gestures alone must not do that.
            if (children.isEmpty() || keys.isNotEmpty()) overrides[action] = keys.distinct().map { it.toSpec() }
        }
        require(overrides.isNotEmpty() || unknown + skipped == 0) { "No supported actions in this keymap." }
        if (unknown > 0) warn("Skipped unsupported actions ($unknown).")
        if (skipped > 0) warn("Skipped unsupported shortcuts ($skipped).")
        return KeymapFile(root.getAttribute("name"), KeymapProfile(base, overrides))
    }

    private fun parse(bytes: ByteArray): Element {
        val factory =
            DocumentBuilderFactory.newDefaultInstance().apply {
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
                setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
                setAttribute("jdk.xml.maxElementDepth", 8)
                isXIncludeAware = false
                isExpandEntityReferences = false
            }
        val builder = factory.newDocumentBuilder().apply { setErrorHandler(DefaultHandler()) }
        return try {
            builder.parse(bytes.inputStream()).documentElement
        } catch (error: SAXException) {
            throw IllegalArgumentException("Invalid IntelliJ IDEA keymap XML.", error)
        }
    }

    private fun Element.elements(): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    private fun Element.shortcut(): KeyboardShortcut? {
        if (tagName == "keyboard-gesture-shortcut" && getAttribute("modifier") == "dblClick" &&
            getAttribute("keystroke").equals("shift SHIFT", ignoreCase = true)
        ) {
            return doubleShift
        }
        if (tagName != "keyboard-shortcut") return null
        val first = parseIdeaStroke(getAttribute("first-keystroke")) ?: return null
        if (!hasAttribute("second-keystroke")) return first
        val second = parseIdeaStroke(getAttribute("second-keystroke")) ?: return null
        return if (second.key == Key.Escape) null else first.copy(second = second)
    }

    fun encode(
        name: String,
        base: KeymapPreset,
        keys: Map<String, List<KeyboardShortcut>>,
        selectionOnly: Boolean,
        warn: (String) -> Unit,
    ): ByteArray {
        val mac = DefaultKeymap.isMac
        val mapped = keys.filterKeys { it in ideaActions.values }
        if (keys.size > mapped.size) warn("Skipped JetaProg-only overrides (${keys.size - mapped.size}).")
        require(!selectionOnly || mapped.isNotEmpty()) { "No selected actions support IntelliJ IDEA XML." }
        val entries = if (selectionOnly) mapped else layoutOverrides(base, mapped, mac)
        val output = StringWriter()
        val writer = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(output)
        with(writer) {
            writeStartElement("keymap")
            writeAttribute("version", "1")
            writeAttribute("name", name)
            writeAttribute("parent", if (mac) MAC else DEFAULT)
            for ((id, action) in ideaActions) {
                val bindings = entries[action] ?: continue
                writeCharacters("\n  ")
                writeStartElement("action")
                writeAttribute("id", id)
                for (binding in bindings) writeShortcut(binding)
                if (bindings.isNotEmpty()) writeCharacters("\n  ")
                writeEndElement()
            }
            writeCharacters("\n")
            writeEndElement()
            close()
        }
        return output.toString().encodeToByteArray()
    }

    // Only full presets need to translate their base layout and any displaced defaults.
    private fun layoutOverrides(
        base: KeymapPreset,
        mapped: Map<String, List<KeyboardShortcut>>,
        mac: Boolean,
    ): Map<String, List<KeyboardShortcut>> {
        val actual = ResolvedKeymap(base, mapped, mac)
        val defaults = ResolvedKeymap(KeymapPreset.INTELLIJ, emptyMap(), mac)
        return ideaActions.values
            .filter { it in mapped || actual.keys(it) != defaults.keys(it) }
            .associateWith(actual::keys)
    }

    private fun XMLStreamWriter.writeShortcut(binding: KeyboardShortcut) {
        writeCharacters("\n    ")
        if (binding == doubleShift) {
            writeEmptyElement("keyboard-gesture-shortcut")
            writeAttribute("keystroke", "shift SHIFT")
            writeAttribute("modifier", "dblClick")
        } else {
            writeEmptyElement("keyboard-shortcut")
            writeAttribute("first-keystroke", binding.ideaStroke())
            binding.second?.let { writeAttribute("second-keystroke", it.ideaStroke()) }
        }
    }
}
