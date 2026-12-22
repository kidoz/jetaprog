package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Decompiles .NET assemblies to read-only C# files using ilspycmd. */
public class IlSpyDecompiler(
    private val processes: ProcessExecutor,
    private val tools: DotNetToolchain,
    private val cacheDir: File = File(System.getProperty("java.io.tmpdir"), "jetaprog-decompiled"),
) {
    private val typeLists = ConcurrentHashMap<String, Pair<Long, List<String>>>()

    /** Decompile one fully qualified type from an assembly and return the C# source. */
    public suspend fun decompileType(
        assemblyPath: String,
        fullTypeName: String,
    ): Result<String> =
        withContext(Dispatchers.IO) {
            require(fullTypeName.isNotBlank() && fullTypeName.none(Char::isWhitespace)) { "Invalid type name" }
            val config =
                ProcessConfig(
                    command = listOf(tools.ilspy, "-t", fullTypeName, assemblyPath),
                    workingDirectory = File(assemblyPath).parent ?: ".",
                    environment = tools.environment + mapOf("DOTNET_NOLOGO" to "1"),
                    timeoutMillis = 120_000L,
                )
            processes.executeRaw(config).mapCatching { result ->
                check(result.isSuccess && result.stdout.isNotBlank()) {
                    (result.stderr + "\n" + result.stdout).trim().takeLast(1500).ifBlank { "ilspycmd failed" }
                }
                result.stdout
            }
        }

    /** List public classes and interfaces defined in an assembly. */
    public suspend fun listTypes(assemblyPath: String): List<String> =
        withContext(Dispatchers.IO) {
            val file = File(assemblyPath)
            if (!file.isFile) return@withContext emptyList()
            val key = file.canonicalPath
            val mtime = file.lastModified()
            typeLists[key]?.let { (cachedAt, list) -> if (cachedAt == mtime) return@withContext list }

            val found = linkedSetOf<String>()
            for (kind in listOf("c", "i", "s", "e", "d")) {
                val config =
                    ProcessConfig(
                        command = listOf(tools.ilspy, "-l", kind, assemblyPath),
                        workingDirectory = file.parent ?: ".",
                        environment = tools.environment + mapOf("DOTNET_NOLOGO" to "1"),
                        timeoutMillis = 120_000L,
                    )
                val result = processes.executeRaw(config).getOrNull() ?: continue
                if (result.isSuccess) {
                    result.stdout
                        .lineSequence()
                        .map { it.trim().removePrefix(":").trim() }
                        .filter {
                            it.isNotBlank() && !it.startsWith("ilspycmd:") && !it.startsWith("ICSharpCode") &&
                                '.' in it
                        }.forEach { line ->
                            // ilspycmd -l prefixes entity names like "Class Full.Name"
                            val tokens = line.split(Regex("\\s+"))
                            found += tokens.last()
                        }
                }
            }
            val list = found.toList()
            typeLists[key] = mtime to list
            list
        }

    /** Find a type by simple name or full name across candidate assemblies; returns full name and assembly. */
    public suspend fun findType(
        typeName: String,
        candidateAssemblies: List<String>,
        maxAssemblies: Int = 80,
    ): Pair<String, String>? {
        val query = typeName.removePrefix("global::").trim()
        if (query.isBlank()) return null
        for (assembly in candidateAssemblies.take(maxAssemblies)) {
            val types = listTypes(assembly)
            val match =
                if ('.' in query) {
                    types.firstOrNull { it == query || it.endsWith(".$query") }
                } else {
                    types.firstOrNull { it.substringAfterLast('.').substringBefore('`') == query }
                }
            if (match != null) return match to assembly
        }
        return null
    }

    /** Decompile a type into the read-only cache directory and return the target file. */
    public suspend fun decompileToCacheFile(
        assemblyPath: String,
        fullTypeName: String,
    ): Result<File> {
        val source = decompileType(assemblyPath, fullTypeName).getOrElse { return Result.failure(it) }
        return withContext(Dispatchers.IO) {
            runCatching {
                val folderHash =
                    MessageDigest
                        .getInstance("SHA-1")
                        .digest(assemblyPath.toByteArray())
                        .take(8)
                        .joinToString("") { byte ->
                            HEX.getOrElse((byte.toInt() ushr 4) and 0xF) { "" } +
                                HEX.getOrElse(byte.toInt() and 0xF) { "" }
                        }
                val dir = File(cacheDir, folderHash).apply { mkdirs() }
                val safeName = fullTypeName.replace('/', '_') + ".cs"
                val target = File(dir, safeName)
                val header = "// Decompiled from $assemblyPath (ilspycmd). Reference only.\n"
                val tmp = File(dir, "$safeName.tmp")
                tmp.writeText(header + source)
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                target.apply { setReadOnly() }
            }
        }
    }

    private companion object {
        val HEX = "0123456789abcdef".map { it.toString() }
    }
}
