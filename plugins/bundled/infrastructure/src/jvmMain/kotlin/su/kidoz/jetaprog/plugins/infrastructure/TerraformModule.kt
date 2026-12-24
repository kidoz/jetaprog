package su.kidoz.jetaprog.plugins.infrastructure

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.editor.syntax.BuiltinLexers
import su.kidoz.jetaprog.editor.syntax.TokenType
import java.io.File
import java.io.IOException
import java.nio.file.Files

internal val identifier = Regex("[\\p{L}_][\\p{L}\\p{N}_-]*")

internal class TerraformModule {
    val variables = mutableMapOf<String, String>()
    val references = mutableSetOf<String>()
    val outputs = mutableSetOf<String>()
    val modules = mutableMapOf<String, String>()

    fun add(
        text: String,
        json: Boolean = false,
    ) {
        if (json) {
            addJson(text)
            return
        }
        var depth = 0
        var block = ""
        var name = ""
        val tokens = BuiltinLexers.hcl.tokenize(text).filter { it.type !in ignored }
        var header = mutableListOf<String>()
        for ((index, token) in tokens.withIndex()) {
            val word = text.substring(token.start, token.end)
            if (token.type == TokenType.BRACKET && word == "{") {
                if (depth == 0) {
                    block = header.firstOrNull().orEmpty()
                    name = header.getOrNull(1).orEmpty()
                    val label = header.getOrNull(2).orEmpty()
                    when (block) {
                        "variable" -> variables[name] = ""
                        "output" -> outputs.add(name)
                        "module" -> modules[name] = ""
                        "resource" -> references.add("$name.$label")
                        "data" -> references.add("data.$name.$label")
                    }
                    header = mutableListOf()
                }
                depth++
            } else if (token.type == TokenType.BRACKET && word == "}") {
                depth = (depth - 1).coerceAtLeast(0)
            } else if (depth == 0 && word != "\"" && identifier.matches(word)) {
                header.add(word)
            } else if (depth == 1 && token.type == TokenType.PROPERTY) {
                val value = tokens.getOrNull(index + 2) ?: continue
                when {
                    block == "locals" -> {
                        references.add("local.$word")
                    }

                    block == "variable" && word == "type" -> {
                        variables[name] = text.substring(value.start, value.end)
                    }

                    block == "module" && word == "source" && text[value.start] == '"' -> {
                        val source = tokens.getOrNull(index + 3) ?: continue
                        modules[name] = text.substring(source.start, source.end)
                    }
                }
            }
        }
    }

    private fun addJson(text: String) {
        val root =
            try {
                Json.parseToJsonElement(text) as? JsonObject ?: return
            } catch (_: SerializationException) {
                return
            }

        fun fields(key: String) = (root[key] as? JsonObject).orEmpty()
        fields("variable").forEach { (name, body) ->
            variables[name] = ((body as? JsonObject)?.get("type") as? JsonPrimitive)?.content.orEmpty()
        }
        fields("locals").keys.forEach { references.add("local.$it") }
        fields("output").keys.forEach { outputs.add(it) }
        fields("module").forEach { (name, body) ->
            modules[name] = ((body as? JsonObject)?.get("source") as? JsonPrimitive)?.content.orEmpty()
        }
        for (kind in listOf("resource", "data")) {
            fields(kind).forEach { (type, labels) ->
                (labels as? JsonObject)?.keys?.forEach { name ->
                    references.add(if (kind == "data") "data.$type.$name" else "$type.$name")
                }
            }
        }
    }
}

internal fun File.isConfig(): Boolean =
    (name.endsWith(".tf") || name.endsWith(".tf.json")) && !name.startsWith('.') && !name.startsWith('#')

/** Scan direct siblings only, with a shared budget for an explicitly referenced child. */
internal class ModuleReader(
    private val workspace: File,
    private val buffers: Map<String, String>,
) {
    private var bytesLeft = 4_000_000L

    suspend fun load(
        directory: File,
        traversal: String,
    ): TerraformModule =
        withContext(Dispatchers.IO) {
            val module = TerraformModule()
            val root = workspace.canonicalFile
            if (!directory.canonicalFile.startsWith(root)) return@withContext module
            read(directory, module)
            module.modules.forEach { (name, source) ->
                val prefix = "module.$name"
                module.references.add(prefix)
                if (traversal.startsWith("$prefix.") && (source.startsWith("./") || source.startsWith("../"))) {
                    val child = directory.resolve(source).canonicalFile
                    if (child.startsWith(root)) {
                        val nested = TerraformModule()
                        read(child, nested)
                        nested.outputs.forEach { module.references.add("$prefix.$it") }
                    }
                }
            }
            module
        }

    private suspend fun read(
        directory: File,
        module: TerraformModule,
    ) {
        val files = buffers.keys.map(::File).filter { it.parentFile == directory } + directory.listFiles().orEmpty()
        for (file in files.distinct()) {
            kotlin.coroutines.coroutineContext.ensureActive()
            if (!file.isConfig() || Files.isSymbolicLink(file.toPath())) continue
            val overlay = buffers[file.path]
            if (overlay == null && (!file.isFile || file.length() > bytesLeft)) continue
            val contents =
                try {
                    overlay ?: file.readText()
                } catch (_: IOException) {
                    continue
                }
            bytesLeft -= contents.length
            if (bytesLeft < 0) break
            module.add(contents, file.name.endsWith(".json"))
        }
    }
}
