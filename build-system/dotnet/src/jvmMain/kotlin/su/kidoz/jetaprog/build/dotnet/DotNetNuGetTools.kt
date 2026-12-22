package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.w3c.dom.Element
import org.xml.sax.InputSource
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** A configured NuGet package source from nuget.config. */
public data class NuGetSource(
    val name: String,
    val value: String,
    val enabled: Boolean,
    val configFile: String,
)

/** A .NET CLI tool entry from global/local tool listing or a tool manifest. */
public data class DotNetCliTool(
    val packageId: String,
    val version: String,
    val commands: List<String>,
)

/** Reads and updates `nuget.config` sources and .NET CLI tool manifests. */
public class DotNetNuGetTools(
    private val processes: ProcessExecutor,
    private val tools: DotNetToolchain,
) {
    /** Find `NuGet.Config` or `nuget.config` walking upward from a project or directory. */
    public fun findNuGetConfig(start: String): File? {
        var dir = File(start).let { if (it.isDirectory) it else it.parentFile }
        while (dir != null) {
            val match = dir.listFiles()?.firstOrNull { it.isFile && it.name.equals("nuget.config", ignoreCase = true) }
            if (match != null) return match
            dir = dir.parentFile
        }
        return null
    }

    /** Read package sources and disabled flags from the nearest nuget.config. */
    public suspend fun sources(start: String): List<NuGetSource> =
        withContext(Dispatchers.IO) {
            val file = findNuGetConfig(start) ?: return@withContext emptyList()
            parseNuGetSources(file.readText(), file.absolutePath)
        }

    /** Add or update a package source in the nearest nuget.config (creating one in the directory if absent). */
    public suspend fun upsertSource(
        start: String,
        name: String,
        value: String,
    ): Unit =
        withContext(Dispatchers.IO) {
            require(name.isNotBlank() && value.isNotBlank()) { "Source name and URL are required" }
            require(!name.any { it == '"' || it == '\'' }) { "Source name cannot contain quotes" }
            val dir =
                File(start).let {
                    if (it.isDirectory ||
                        it.extension.isEmpty()
                    ) {
                        it
                    } else {
                        it.parentFile ?: File(".")
                    }
                }
            dir.mkdirs()
            val file = findNuGetConfig(dir.path) ?: File(dir, "NuGet.Config")
            val doc =
                parseXml(file.takeIf { it.isFile }?.readText() ?: "<configuration><packageSources /></configuration>")
            val root = doc.documentElement
            val sourcesElement: Element =
                root.getElementsByTagName("packageSources").item(0) as? Element
                    ?: doc.createElement("packageSources").also { root.appendChild(it) }
            val existing =
                (0 until sourcesElement.childNodes.length)
                    .mapNotNull { sourcesElement.childNodes.item(it) as? Element }
                    .firstOrNull { it.tagName == "add" && it.getAttribute("key") == name }
            val element = existing ?: doc.createElement("add").also { sourcesElement.appendChild(it) }
            element.setAttribute("key", name.trim())
            element.setAttribute("value", value.trim())
            file.writeText(writeXml(doc))
        }

    /** Remove a package source from its nuget.config. */
    public suspend fun removeSource(source: NuGetSource): Unit =
        withContext(Dispatchers.IO) {
            val file = File(source.configFile)
            if (!file.isFile) return@withContext
            val doc = parseXml(file.readText())
            val elements = doc.getElementsByTagName("add")
            for (i in (elements.length - 1) downTo 0) {
                val element = elements.item(i) as? Element ?: continue
                if (element.getAttribute("key") == source.name && element.parentNode?.nodeName == "packageSources") {
                    element.parentNode.removeChild(element)
                }
            }
            file.writeText(writeXml(doc))
        }

    /** Enable or disable a package source in its nuget.config. */
    public suspend fun setSourceEnabled(
        source: NuGetSource,
        enabled: Boolean,
    ): Unit =
        withContext(Dispatchers.IO) {
            val file = File(source.configFile)
            if (!file.isFile) return@withContext
            val doc = parseXml(file.readText())
            val root = doc.documentElement
            var disabled = root.getElementsByTagName("disabledPackageSources").item(0) as? Element
            val elements = doc.getElementsByTagName("add")
            for (i in 0 until elements.length) {
                val element = elements.item(i) as? Element ?: continue
                if (element.getAttribute("key") == source.name &&
                    element.parentNode?.nodeName == "disabledPackageSources"
                ) {
                    element.parentNode.removeChild(element)
                }
            }
            if (!enabled) {
                val disabledElement: Element =
                    disabled ?: doc.createElement("disabledPackageSources").also { root.appendChild(it) }
                val entry = doc.createElement("add")
                entry.setAttribute("key", source.name)
                entry.setAttribute("value", "true")
                disabledElement.appendChild(entry)
            }
            file.writeText(writeXml(doc))
        }

    /** Find `.config/dotnet-tools.json` walking upward from a path. */
    public fun findToolManifest(start: String): File? {
        var dir = File(start).let { if (it.isDirectory) it else it.parentFile }
        while (dir != null) {
            val manifest = File(dir, ".config/dotnet-tools.json")
            if (manifest.isFile) return manifest
            dir = dir.parentFile
        }
        return null
    }

    /** List local tools for the directory (or global tools when global is true). */
    public suspend fun listTools(
        directory: String,
        global: Boolean,
    ): List<DotNetCliTool> {
        val args =
            if (global) {
                listOf(
                    "tool",
                    "list",
                    "--global",
                    "--format",
                    "json",
                )
            } else {
                listOf("tool", "list", "--format", "json")
            }
        val result = run(directory, args, checkExit = false)
        return parseToolList(result)
    }

    /** Restore tools pinned in the local tool manifest (`dotnet tool restore`). */
    public suspend fun restoreTools(directory: String): String =
        run(directory, listOf("tool", "restore"), checkExit = true)

    /** Install or update a tool globally or in the local manifest. */
    public suspend fun installTool(
        directory: String,
        packageId: String,
        version: String? = null,
        global: Boolean = false,
        update: Boolean = false,
    ): String {
        require(Regex("""^[A-Za-z0-9][A-Za-z0-9._-]*$""").matches(packageId)) { "Invalid package ID" }
        val scope = if (global) "--global" else "--local"
        val verb = if (update) "update" else "install"
        val args =
            buildList {
                addAll(listOf("tool", verb, scope, packageId))
                if (!version.isNullOrBlank() && !update) addAll(listOf("--version", version))
            }
        return run(directory, args, checkExit = true)
    }

    /** Uninstall a global or local tool. */
    public suspend fun uninstallTool(
        directory: String,
        packageId: String,
        global: Boolean = false,
    ): String {
        val scope = if (global) "--global" else "--local"
        return run(directory, listOf("tool", "uninstall", scope, packageId), checkExit = true)
    }

    private suspend fun run(
        directory: String,
        args: List<String>,
        checkExit: Boolean,
    ): String =
        withContext(Dispatchers.IO) {
            val dir = File(directory).let { if (it.isDirectory) it else it.parentFile ?: File(".") }
            val config =
                ProcessConfig(
                    command = listOf(tools.cli) + args,
                    workingDirectory = dir.path,
                    environment = tools.environment + mapOf("DOTNET_CLI_UI_LANGUAGE" to "en", "DOTNET_NOLOGO" to "1"),
                    timeoutMillis = 300_000L,
                )
            val result = processes.executeRaw(config).getOrThrow()
            if (checkExit) check(result.isSuccess) { (result.stdout + "\n" + result.stderr).trim().takeLast(3000) }
            result.stdout
        }

    private fun parseXml(text: String): org.w3c.dom.Document =
        xmlFactory().newDocumentBuilder().parse(InputSource(StringReader(text)))

    private fun xmlFactory(): DocumentBuilderFactory =
        DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            isExpandEntityReferences = false
        }

    private fun writeXml(doc: org.w3c.dom.Document): String {
        val writer = StringWriter()
        TransformerFactory
            .newInstance()
            .newTransformer()
            .apply {
                setOutputProperty(OutputKeys.INDENT, "yes")
                setOutputProperty(OutputKeys.ENCODING, "utf-8")
            }.transform(DOMSource(doc), StreamResult(writer))
        return writer.toString()
    }
}

internal fun parseNuGetSources(
    text: String,
    configFile: String,
): List<NuGetSource> {
    val doc =
        runCatching {
            DocumentBuilderFactory
                .newInstance()
                .apply {
                    setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                    isExpandEntityReferences = false
                }.newDocumentBuilder()
                .parse(InputSource(StringReader(text)))
        }.getOrNull() ?: return emptyList()
    val disabled = mutableSetOf<String>()
    val disabledNodes = doc.getElementsByTagName("disabledPackageSources")
    for (i in 0 until disabledNodes.length) {
        val element = disabledNodes.item(i) as? Element ?: continue
        for (j in 0 until element.childNodes.length) {
            val child = element.childNodes.item(j) as? Element ?: continue
            if (child.tagName == "add" && child.getAttribute("value") == "true") disabled += child.getAttribute("key")
        }
    }
    val sources = mutableListOf<NuGetSource>()
    val adds = doc.getElementsByTagName("add")
    for (i in 0 until adds.length) {
        val element = adds.item(i) as? Element ?: continue
        if (element.parentNode?.nodeName != "packageSources") continue
        val key = element.getAttribute("key")
        if (key.isNotBlank()) {
            sources += NuGetSource(key, element.getAttribute("value"), key !in disabled, configFile)
        }
    }
    return sources
}

internal fun parseToolList(output: String): List<DotNetCliTool> {
    val start = output.indexOf('{')
    val end = output.lastIndexOf('}')
    if (start < 0 || end <= start) return emptyList()
    val root =
        runCatching { Json.parseToJsonElement(output.substring(start, end + 1)).jsonObject }.getOrNull()
            ?: return emptyList()
    return root["data"]?.jsonArray.orEmpty().mapNotNull { element ->
        val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
        val id = obj["packageId"]?.jsonPrimitive?.content ?: return@mapNotNull null
        val version = obj["version"]?.jsonPrimitive?.content.orEmpty()
        val commands = obj["commands"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
        DotNetCliTool(id, version, commands)
    }
}
