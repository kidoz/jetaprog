package su.kidoz.jetaprog.plugins.infrastructure

import org.snakeyaml.engine.v2.nodes.Tag
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.text.TextRange
import java.util.IdentityHashMap

internal const val CARET = "__jetaprog_cursor__"

/** Give List entries the same schema discovery and name lookup as separate YAML documents. */
internal fun List<Field>.resourcesInStream(): List<Field> {
    val pending = ArrayDeque(this)
    val seen = IdentityHashMap<Field, Boolean>()
    val result = mutableListOf<Field>()
    while (pending.isNotEmpty()) {
        val node = pending.removeFirst()
        if (seen.put(node, true) != null) continue
        if (node.string("apiVersion") == "v1" && node.string("kind") == "List") {
            node["items"]?.items?.asReversed()?.forEach(pending::addFirst)
        } else {
            result.add(node)
        }
    }
    return result
}

internal class Kubernetes(
    documents: List<Field>,
    private val completing: Boolean = false,
    private val uri: String = "",
) {
    private val documents = documents.resourcesInStream()
    private val custom = CustomResources()
    private val resources by lazy { custom.resources + KubernetesSchemas.resources }
    val problems = mutableListOf<Problem>()
    val suggestions = mutableListOf<CompletionItem>()
    private var namespace = ""
    private var budget = 100_000

    fun inspect() {
        if (documents.any { "/" in it.string("apiVersion") || it.string("apiVersion") == CARET }) {
            custom.addAdjacent(uri)
        }
        documents.forEach(custom::add)
        documents.forEach(::resource)
    }

    private fun resource(node: Field) {
        if (--budget < 0) return
        val version = node.string("apiVersion")
        val kind = node.string("kind")
        if (version.isEmpty() && kind.isEmpty()) return
        if (completing) {
            if (version == CARET && kind.isEmpty()) {
                values(resources.keys.map { it.substringBeforeLast('/') })
                return
            }
            if (version == CARET && kind.isNotEmpty()) {
                values(resources.keys.filter { it.endsWith("/$kind") }.map { it.substringBeforeLast('/') })
                return
            }
            if (kind == CARET && version.isNotEmpty()) {
                values(
                    resources.keys.filter { it.substringBeforeLast('/') == version }.map { it.substringAfterLast('/') },
                )
                return
            }
            if (CARET in node.entries && (kind.isEmpty() || version.isEmpty())) {
                if (kind.isEmpty() &&
                    resources.keys.any { it.substringBeforeLast('/') == version }
                ) {
                    key("kind", Schema("string"), true)
                }
                if (version.isEmpty() &&
                    resources.keys.any { it.endsWith("/$kind") }
                ) {
                    key("apiVersion", Schema("string"), true)
                }
                return
            }
        }
        if (version.isEmpty() || kind.isEmpty() || kind == "Kustomization" ||
            (kind == "Config" && version == "v1")
        ) {
            return
        }
        val schema = resources["$version/$kind"]
        if (schema == null) {
            if (node["metadata"] != null && problems.size < 100) {
                problems.add(
                    Problem(
                        "No local Kubernetes schema for this API version and kind",
                        node.getValueRange("kind"),
                        true,
                    ),
                )
            }
            return
        }
        namespace = node.namespace()
        check(node, schema, node.range, kind)
    }

    private fun check(
        node: Field,
        definition: Schema,
        location: TextRange,
        name: String,
    ) {
        if (--budget < 0 || problems.size >= 100) return
        val schema = KubernetesSchemas.resolve(definition)
        if (completing && node.value == CARET) {
            val defaults = if (schema.type == "boolean") listOf("true", "false") else emptyList()
            values(schema.choices.ifEmpty { defaults }, schema.type)
            return
        }
        if (node.tag == Tag.NULL) return
        if (!completing && !matches(node.tag, schema.type)) {
            val range = if (node.tag in containers) location else node.range
            problems.add(Problem("Expected ${schema.type} for $name", range))
            return
        }
        if (!completing && schema.choices.isNotEmpty() && node.value !in schema.choices) {
            problems.add(Problem("Expected one of ${schema.choices.joinToString()}", node.range))
        }
        if (node.tag == Tag.SEQ) {
            val item = schema.items ?: return
            for (child in node.items) {
                if (budget <= 0) break
                check(child, item, child.range, name)
            }
        } else if (node.tag == Tag.MAP) {
            mapping(node, schema, location, definition.ref.substringAfterLast('.'))
        }
    }

    private fun mapping(
        node: Field,
        schema: Schema,
        location: TextRange,
        owner: String,
    ) {
        if (completing && CARET in node.entries) {
            for ((key, field) in schema.fields) {
                if (key !in node.entries) key(key, KubernetesSchemas.resolve(field), key in schema.required)
            }
            return
        }
        if (!completing && "<<" !in node.entries) {
            for (key in schema.required) {
                if (key !in node.entries &&
                    problems.size < 100
                ) {
                    problems.add(Problem("Missing required field '$key'", location))
                }
            }
        }
        for ((key, value) in node.entries) {
            if (budget <= 0 || problems.size >= 100) return
            val field = schema.fields[key] ?: schema.additional
            val range = node.keys.getValue(key)
            if (completing && value.value == CARET) {
                values(suggestionsFor(owner, key))
            }
            if (field != null) {
                check(value, field, range, key)
            } else if (!completing && !schema.open && schema.fields.isNotEmpty() && key != "<<") {
                problems.add(Problem("Unknown Kubernetes field '$key'", range))
            }
        }
    }

    private fun Field.namespace() = this["metadata"]?.string("namespace").orEmpty().ifEmpty { "default" }

    // Some built-in API fields are plain strings in OpenAPI. Offer common values without
    // treating the suggestions as an exhaustive validation constraint.
    private fun suggestionsFor(
        owner: String,
        key: String,
    ): List<String> =
        when ("$owner.$key") {
            "ServiceSpec.type" -> listOf("ClusterIP", "NodePort", "LoadBalancer", "ExternalName")
            "Container.imagePullPolicy" -> listOf("Always", "IfNotPresent", "Never")
            "PodSpec.restartPolicy" -> listOf("Always", "OnFailure", "Never")
            "ContainerPort.protocol", "ServicePort.protocol" -> listOf("TCP", "UDP", "SCTP")
            "SecretKeySelector.name", "SecretEnvSource.name", "SecretVolumeSource.secretName" -> names("Secret")
            "ConfigMapKeySelector.name", "ConfigMapEnvSource.name", "ConfigMapVolumeSource.name" -> names("ConfigMap")
            else -> emptyList()
        }

    private fun names(kind: String): List<String> =
        documents
            .filter { it.string("apiVersion") == "v1" && it.string("kind") == kind && it.namespace() == namespace }
            .mapNotNull { it["metadata"]?.string("name")?.takeIf(String::isNotBlank) }

    private fun Field.getValueRange(name: String): TextRange = entries.getValue(name).range

    private fun key(
        name: String,
        field: Schema,
        required: Boolean,
    ) {
        val detail = (if (required) "required " else "") + field.type
        suggestions.add(
            CompletionItem(
                name,
                CompletionItemKind.Property,
                detail = detail,
                sortText = if (required) "0$name" else "1$name",
            ),
        )
    }

    private fun values(
        options: List<String>,
        type: String = "string",
    ) {
        options.distinct().forEach { suggestions.add(CompletionItem(it, CompletionItemKind.Value, detail = type)) }
    }

    private fun matches(
        tag: Tag,
        type: String,
    ): Boolean =
        when (type) {
            "integer" -> tag == Tag.INT
            "number" -> tag == Tag.INT || tag == Tag.FLOAT
            "boolean" -> tag == Tag.BOOL
            "integer or string" -> tag == Tag.INT || tag == Tag.STR
            "string" -> tag == Tag.STR
            "array" -> tag == Tag.SEQ
            "object" -> tag == Tag.MAP
            else -> true
        }

    private companion object {
        val containers = setOf(Tag.MAP, Tag.SEQ)
    }
}
