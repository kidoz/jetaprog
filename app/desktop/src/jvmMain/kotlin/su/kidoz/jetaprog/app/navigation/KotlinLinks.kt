package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinCrossFileDefinition
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinHierarchy
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinReference
import su.kidoz.jetaprog.plugins.kotlin.server.KotlinDefinitionCache
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Only project-source answers from the embedded compiler have a locally verifiable context. */
internal class KotlinLinks(
    private val cache: NavigationLinks,
    private val classpath: (String) -> List<String>,
) : KotlinDefinitionCache {
    private data class Inputs(
        val environment: String,
        val revisions: Map<String, String>,
        val lengths: Map<String, Int>,
    )

    override suspend fun definition(
        path: String,
        source: String,
        offset: Int,
        context: List<String>,
        analyze: () -> KotlinCrossFileDefinition?,
    ): KotlinCrossFileDefinition? {
        val inputs = inputs(path, source, context) ?: return analyze()
        val key = LinkQuery(path, "kotlin-definition", offset)
        lookup(key, inputs)?.singleOrNull()?.let { target ->
            return KotlinCrossFileDefinition(target.path.takeUnless { it == path }, target.offset, target.end)
        }
        val result = analyze() ?: return null
        val target = LinkTarget(result.filePath ?: path, result.startOffset, result.endOffset, "definition")
        if (target.path in inputs.revisions && inputs == inputs(path, source, context)) {
            cache.remember(LinkRecord(key, inputs.environment, inputs.revisions, listOf(target)))
        }
        return result
    }

    suspend fun hierarchy(
        path: String,
        source: String,
        offset: Int,
        context: List<String>,
        analyze: () -> KotlinHierarchy?,
    ): KotlinHierarchy? {
        val key = LinkQuery(path, "kotlin-hierarchy", offset)
        val inputs = inputs(path, source, context) ?: return analyze()
        val cached = lookup(key, inputs)
        if (cached != null) {
            fun location(target: LinkTarget) =
                KotlinCrossFileDefinition(target.path.takeUnless { it == path }, target.offset, target.end)
            return KotlinHierarchy(
                location(cached.first()),
                cached.filter { it.role == "parent" }.map(::location),
                cached.filter { it.role == "child" }.map(::location),
                cached.first().role == "type",
            )
        }
        val value = analyze() ?: return null

        fun target(
            location: KotlinCrossFileDefinition,
            role: String,
        ) = LinkTarget(location.filePath ?: path, location.startOffset, location.endOffset, role)
        val targets =
            listOf(target(value.root, if (value.isType) "type" else "member")) +
                value.parents.map { target(it, "parent") } + value.children.map { target(it, "child") }
        if (inputs == inputs(path, source, context)) {
            cache.remember(LinkRecord(key, inputs.environment, inputs.revisions, targets))
        }
        return value
    }

    suspend fun references(
        path: String,
        source: String,
        offset: Int,
        context: List<String>,
        analyze: () -> List<KotlinReference>?,
    ): List<KotlinReference>? {
        val key = LinkQuery(path, "kotlin-references", offset)
        val inputs = inputs(path, source, context) ?: return analyze()
        lookup(key, inputs)?.let { cached ->
            return cached.map {
                KotlinReference(
                    it.path.takeUnless { file -> file == path },
                    it.offset,
                    it.end,
                    it.role == "declaration",
                )
            }
        }
        val result = analyze() ?: return null
        if (result.size in 1..500 && inputs == inputs(path, source, context)) {
            val targets =
                result.map {
                    LinkTarget(
                        it.filePath ?: path,
                        it.startOffset,
                        it.endOffset,
                        if (it.isDeclaration) "declaration" else "reference",
                    )
                }
            cache.remember(LinkRecord(key, inputs.environment, inputs.revisions, targets))
        }
        return result
    }

    private suspend fun lookup(
        key: LinkQuery,
        inputs: Inputs,
    ): List<LinkTarget>? {
        cache.prepare()
        val record = cache.lookup(key) ?: return null
        if (record.environment != inputs.environment || record.inputs != inputs.revisions) return null
        if (record.inputs.keys.toList() != inputs.revisions.keys.toList()) return null
        val invalid =
            record.targets.any { it.offset < 0 || it.end <= it.offset || it.end > (inputs.lengths[it.path] ?: 0) }
        if (invalid) return null
        cache.reused()
        return record.targets
    }

    private suspend fun inputs(
        path: String,
        source: String,
        context: List<String>,
    ): Inputs? =
        withContext(Dispatchers.IO) {
            try {
                if (context.size >= 96) return@withContext null
                val environment = classpathDigest(classpath(path)) ?: return@withContext null
                val revisions = mutableMapOf<String, String>()
                val lengths = mutableMapOf<String, Int>()
                for (file in listOf(path) + context) {
                    val disk = File(file)
                    if (!disk.isFile || disk.length() > 1_000_000L) return@withContext null
                    val text = disk.readText()
                    if (file == path && text != source) return@withContext null
                    revisions[file] = navigationDigest(text.encodeToByteArray())
                    lengths[file] = text.length
                }
                // Earlier records can contain partial references and PSI offsets for CRLF or BOM-prefixed files.
                Inputs("v2:$environment", revisions, lengths)
            } catch (_: IOException) {
                null
            }
        }

    /** A changing directory or a large classpath is cheaper to leave to the compiler. */
    private fun classpathDigest(paths: List<String>): String? {
        if (paths.isEmpty() || paths.size > 64 || paths.any { !File(it).isFile }) return null
        val digest = MessageDigest.getInstance("SHA-256")
        digest
            .update((KotlinVersion.CURRENT.toString() + System.getProperty("java.runtime.version")).encodeToByteArray())
        var remaining = 32L * 1024 * 1024
        val buffer = ByteArray(16384)
        for (path in paths) {
            val jar = File(path)
            if (!jar.isFile || jar.length() > remaining) return null
            digest.update(navigationDigest(path.encodeToByteArray()).encodeToByteArray())
            val data = MessageDigest.getInstance("SHA-256")
            jar.inputStream().use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    remaining -= count
                    if (remaining < 0) return null
                    data.update(buffer, 0, count)
                }
            }
            digest.update(data.digest())
        }
        return digest.digest().toHexString()
    }
}
