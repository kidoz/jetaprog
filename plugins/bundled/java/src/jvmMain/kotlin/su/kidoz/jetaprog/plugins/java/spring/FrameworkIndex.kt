package su.kidoz.jetaprog.plugins.java.spring

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException

/** Source candidates only. Runtime conditions, proxies and import order are intentionally not evaluated. */
public data class FrameworkSite(
    val file: File,
    val line: Int,
    val kind: String,
    val name: String,
    val types: Set<String> = emptySet(),
    val reference: String? = null,
) {
    public fun candidates(sites: List<FrameworkSite>): List<FrameworkSite> =
        if (reference == null) {
            emptyList()
        } else {
            sites.filter {
                it.reference == null && (it.name == reference || reference in it.types)
            }
        }
}

public object FrameworkIndex {
    private val annotations =
        Regex(
            """@(?:[\w.]+\.)?(ComponentScan|Component|Service|Repository|Configuration|RestController|Controller|""" +
                """Singleton|Factory|Bean|Autowired|Inject|GetMapping|PostMapping|PutMapping|PatchMapping|""" +
                """DeleteMapping|RequestMapping|Get|Post|Put|Delete|Patch)\b(?:\s*\(([^)]*)\))?""",
        )
    private val className = Regex("""\b(?:class|object|record)\s+(\w+)""")
    private val baseTypes = Regex("""(?:implements|extends|:)\s*([\w., ]+)""")
    private val stringLiteral = Regex(""""([^"]+)"""")
    private val qualifier = Regex("""@(?:Qualifier|Named)\s*\(\s*"([^"]+)"""")
    private val javaMember = Regex("""([\w.]+)(?:<[^>]+>)?\s+(\w+)\s*(?:\(|;|,|$)""")
    private val kotlinMember = Regex("""(?:fun\s+)?(\w+)(?:\([^)]*\))?\s*:\s*([\w.]+)""")
    private val comment = Regex("""(?s)/\*.*?\*/|//[^\n]*""")
    private val constructors = Regex("""\(([^()]*)\)""")
    private val routes = setOf("Get", "Post", "Put", "Delete", "Patch")

    public suspend fun scan(
        directory: File,
        roots: List<File>,
    ): List<FrameworkSite> =
        withContext(Dispatchers.IO) {
            val root = directory.canonicalFile.toPath()
            val found = mutableListOf<FrameworkSite>()
            val visited = hashSetOf<File>()
            val factory =
                XMLInputFactory.newFactory().apply {
                    setProperty(XMLInputFactory.SUPPORT_DTD, false)
                    setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
                }
            for (source in roots.distinct()) {
                if (!source.canonicalFile.toPath().startsWith(root)) continue
                val walk =
                    source.walkTopDown().onEnter {
                        !Files.isSymbolicLink(it.toPath()) && (it == source || !it.resolve("pom.xml").isFile)
                    }
                for (file in walk) {
                    ensureActive()
                    if (file.extension !in setOf("java", "kt", "xml") || !file.isFile ||
                        file.length() > 2_000_000
                    ) {
                        continue
                    }
                    if (Files.isSymbolicLink(file.toPath()) || !visited.add(file)) continue
                    val text = runCatching { file.readText() }.getOrNull() ?: continue
                    if (file.extension == "xml") {
                        try {
                            found += xml(factory, file, text)
                        } catch (_: XMLStreamException) {
                            // A partially edited XML resource must not hide valid source candidates.
                        }
                    } else {
                        found += code(file, text)
                    }
                }
            }
            found.sortedWith(compareBy({ it.file.path }, { it.line }))
        }

    private fun xml(
        factory: XMLInputFactory,
        file: File,
        text: String,
    ): List<FrameworkSite> =
        buildList {
            val reader = factory.createXMLStreamReader(text.reader())
            try {
                while (reader.hasNext()) {
                    if (reader.next() != XMLStreamConstants.START_ELEMENT) continue
                    val line = reader.location.lineNumber - 1

                    fun attr(name: String): String? = reader.getAttributeValue(null, name)
                    when (reader.localName) {
                        "bean" -> {
                            val type = attr("class")?.substringAfterLast('.') ?: continue
                            add(FrameworkSite(file, line, "XML bean", attr("id") ?: attr("name") ?: type, setOf(type)))
                        }

                        "component-scan" -> {
                            add(FrameworkSite(file, line, "Scan", attr("base-package") ?: continue))
                        }

                        "property", "constructor-arg", "ref" -> {
                            val ref = attr("ref") ?: attr("bean") ?: continue
                            add(FrameworkSite(file, line, "XML injection", ref, reference = ref))
                        }
                    }
                }
            } finally {
                reader.close()
            }
        }

    private fun injection(
        file: File,
        line: Int,
        declaration: String,
    ): FrameworkSite? {
        val reference =
            qualifier.find(declaration)?.groupValues?.get(1)
                ?: kotlinMember.find(declaration)?.groupValues?.get(2)
                ?: javaMember.find(declaration)?.groupValues?.get(1) ?: return null
        return FrameworkSite(file, line, "Injection", reference, reference = reference.substringAfterLast('.'))
    }

    private fun code(
        file: File,
        text: String,
    ): List<FrameworkSite> =
        buildList {
            val code = comment.replace(text) { it.value.map { c -> if (c == '\n') c else ' ' }.joinToString("") }
            val lines = code.lines()
            for ((line, content) in lines.withIndex()) {
                for (match in annotations.findAll(content)) {
                    val kind = match.groupValues[1]
                    val value = stringLiteral.find(match.groupValues[2])?.groupValues?.get(1)
                    val declaration =
                        (
                            content.drop(match.range.last + 1) + " " +
                                lines.subList(line + 1, minOf(line + 5, lines.size)).joinToString(" ")
                        ).substringBefore('{')
                    when {
                        kind == "ComponentScan" -> {
                            add(FrameworkSite(file, line, "Scan", value ?: "current package"))
                        }

                        kind in routes || kind.endsWith("Mapping") -> {
                            add(FrameworkSite(file, line, kind, value ?: "/"))
                        }

                        kind == "Autowired" || kind == "Inject" -> {
                            val member = declaration.substringBefore(';')
                            val args = constructors.find(qualifier.replace(member, ""))?.groupValues?.get(1)
                            val inputs = if (qualifier.containsMatchIn(member)) member else args ?: member
                            inputs.split(',').mapNotNullTo(this) { injection(file, line, it) }
                        }

                        kind == "Bean" -> {
                            val java = javaMember.find(declaration)
                            val kotlin = kotlinMember.find(declaration)
                            val name = value ?: kotlin?.groupValues?.get(1) ?: java?.groupValues?.get(2) ?: continue
                            val type = kotlin?.groupValues?.get(2) ?: java?.groupValues?.get(1)
                            add(FrameworkSite(file, line, kind, name, setOfNotNull(type?.substringAfterLast('.'))))
                        }

                        else -> {
                            val type = className.find(declaration)?.groupValues?.get(1) ?: continue
                            val names = mutableSetOf(type)
                            val classHeader = declaration.substringAfter(type).substringAfterLast(')')
                            baseTypes.findAll(classHeader).forEach { base ->
                                base.groupValues[1].split(',').forEach { names.add(it.trim().substringAfterLast('.')) }
                            }
                            val label =
                                if (kind.endsWith("Controller")) {
                                    type
                                } else {
                                    value
                                        ?: type.replaceFirstChar { it.lowercase() }
                                }
                            add(FrameworkSite(file, line, kind, label, names))
                            constructors
                                .find(declaration.substringAfter(type))
                                ?.groupValues
                                ?.get(1)
                                ?.split(',')
                                ?.mapNotNullTo(this) { injection(file, line, it) }
                            if (file.extension == "java") {
                                val constructor = Regex("""\b$type\s*\(([^()]*)\)""")
                                constructor.findAll(code).singleOrNull()?.let { ctor ->
                                    val index = code.take(ctor.range.first).count { it == '\n' }
                                    ctor.groupValues[1].split(',').mapNotNullTo(this) { injection(file, index, it) }
                                }
                            }
                        }
                    }
                }
            }
        }.distinct()
}
