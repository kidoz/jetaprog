package su.kidoz.jetaprog.build.dotnet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Evaluation-only SDK adapter. Call only for a trusted workspace or an explicit launch. */
public class MsBuildEvaluator(
    private val processes: ProcessExecutor,
    private val tools: DotNetToolchain = DotNetToolchain(),
    private val report: (MsBuildDiagnostic) -> Unit = {},
) {
    /** Import solution membership and all inner builds without invoking restore or build targets. */
    public suspend fun evaluate(
        workspace: DotNetWorkspace,
        configuration: String = "Debug",
    ): DotNetWorkspace =
        withContext(Dispatchers.IO) {
            val entry = File(requireNotNull(workspace.entry))
            val folder = entry.parentFile
            val projects = if (entry.path.isSolution()) members(entry) else listOf(entry)
            val targets =
                projects.flatMap { project ->
                    val outer = query(folder, project, configuration, null)
                    val frameworks = outer.properties.value("TargetFrameworks")
                    if (frameworks == null) {
                        listOf(outer.target(project))
                    } else {
                        frameworks.split(';').map { it.trim() }.filter { it.isNotBlank() }.distinct().map { framework ->
                            query(folder, project, configuration, framework).target(project)
                        }
                    }
                }
            val folders = projects.associate { it.path to workspace.solutionFolders[it.path].orEmpty() }
            workspace
                .copy(targets = targets, evaluated = true, problem = null, solutionFolders = folders)
                .select(workspace.startup?.path, workspace.startup?.framework)
        }

    private suspend fun members(entry: File): List<File> {
        val lines = execute(entry.parentFile, listOf("sln", entry.path, "list")).lines()
        val divider = lines.indexOfFirst { it.startsWith("---") }
        if (lines.any { it.startsWith("No projects found") }) return emptyList()
        check(divider >= 0) { "Cannot read project list for $entry" }
        return lines
            .drop(divider + 1)
            .filter { it.isNotBlank() }
            .map { path ->
                entry.parentFile.resolve(path.trim().replace('\\', '/')).normalize()
            }.filter { it.path.isDotNetEntry() && !it.path.isSolution() }
            .distinct()
    }

    private suspend fun query(
        folder: File,
        project: File,
        configuration: String,
        framework: String?,
    ): Evaluation {
        val result = Files.createTempFile("jetaprog-msbuild-", ".json")
        try {
            val args =
                buildList {
                    add("msbuild")
                    add(project.absolutePath)
                    add("-p:Configuration=$configuration")
                    framework?.let { add("-p:TargetFramework=$it") }
                    add("-getProperty:$PROPERTIES")
                    add(
                        "-getItem:Compile,ProjectReference,PackageReference,PackageVersion" +
                            ",FrameworkReference,Reference,PrologCompile,PrologContract,PrologMapping",
                    )
                    add("-getResultOutputFile:$result")
                }
            execute(folder, args)
            return Evaluation(Json.parseToJsonElement(Files.readString(result)).jsonObject)
        } finally {
            Files.deleteIfExists(result)
        }
    }

    private suspend fun execute(
        folder: File,
        arguments: List<String>,
    ): String {
        val result =
            processes
                .executeRaw(
                    ProcessConfig(
                        command = listOf(tools.cli) + arguments,
                        workingDirectory = folder.path,
                        environment =
                            tools.environment + mapOf("DOTNET_CLI_UI_LANGUAGE" to "en", "DOTNET_NOLOGO" to "1"),
                        timeoutMillis = TIMEOUT_MS,
                    ),
                ).getOrThrow()
        for (stream in listOf(result.stderr, result.stdout)) {
            stream.lineSequence().mapNotNull { MsBuildDiagnostics.parse(it, folder.path) }.forEach(report)
        }
        check(result.isSuccess) { (result.stderr + "\n" + result.stdout).trim().take(ERROR_LIMIT) }
        return result.stdout
    }

    private companion object {
        const val TIMEOUT_MS = 60_000L
        const val ERROR_LIMIT = 800
        const val PROPERTIES =
            "NETCoreSdkVersion,TargetFramework,TargetFrameworks,LangVersion,OutputType,StartupObject," +
                "IsTestProject,AssemblyName,TargetPath,ProjectAssetsFile,ManagePackageVersionsCentrally," +
                "DirectoryPackagesPropsPath,UsingMicrosoftNETSdkWeb"
    }
}

private fun JsonObject.value(key: String): String? = get(key)?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

private class Evaluation(
    private val result: JsonObject,
) {
    val properties = result.getValue("Properties").jsonObject

    private fun items(name: String): List<JsonObject> =
        result["Items"]
            ?.jsonObject
            ?.get(name)
            ?.jsonArray
            .orEmpty()
            .map { it.jsonObject }

    fun target(project: File): DotNetTarget {
        val framework = properties.value("TargetFramework")
        val sdk = if (properties.value("UsingMicrosoftNETSdkWeb").toBoolean()) "Microsoft.NET.Sdk.Web" else ""
        val policy = policy(project)
        val packages = packages(project, framework, policy)
        val sources = listOf("Compile", "PrologCompile", "PrologContract", "PrologMapping").flatMap(::items)
        val links =
            sources
                .mapNotNull { item ->
                    val path = item.value("FullPath") ?: return@mapNotNull null
                    item.value("Link")?.let { path to it }
                }.toMap()
        return DotNetTarget(
            path = project.path,
            framework = framework,
            executable = isExecutable(properties.value("OutputType"), sdk),
            test =
                properties.value("IsTestProject")?.toBoolean()
                    ?: packages.any { it.id.equals("Microsoft.NET.Test.Sdk", true) },
            assembly = properties.value("AssemblyName") ?: project.nameWithoutExtension,
            language = properties.value("LangVersion"),
            startupObject = properties.value("StartupObject"),
            sdkVersion = properties.value("NETCoreSdkVersion"),
            output = properties.value("TargetPath"),
            sources = sources.mapNotNull { it.value("FullPath") }.toSet(),
            sourceLinks = links,
            frameworkReferences = items("FrameworkReference").mapNotNull { it.value("Identity") },
            assemblyReferences = items("Reference").mapNotNull { it.value("Identity")?.substringBefore(',') },
            packages = packages,
            nuGet = policy,
            references = items("ProjectReference").mapNotNull { it.value("FullPath") },
            sdk = sdk,
        )
    }

    private fun policy(project: File): NuGetPolicy {
        val central = properties.value("ManagePackageVersionsCentrally").toBoolean()
        val path = properties.value("DirectoryPackagesPropsPath")?.takeIf { central }
        val restricted = mutableSetOf<String>()
        val pins = mutableMapOf<String, String>()
        if (central) {
            for (item in items("PackageVersion")) {
                val id = item.value("Identity")?.lowercase() ?: continue
                if (item.value("DefiningProjectFullPath") != path || id in pins) restricted.add(id)
                item.value("Version")?.let { pins[id] = it }
            }
        }
        for (item in items("PackageReference")) {
            val id = item.value("Identity")?.lowercase() ?: continue
            if (item.value("DefiningProjectFullPath") != project.path ||
                item.value("IsImplicitlyDefined").toBoolean() || item.value("VersionOverride") != null
            ) {
                restricted.add(id)
            }
        }
        return NuGetPolicy(central, path, pins, restricted)
    }

    private fun packages(
        project: File,
        framework: String?,
        policy: NuGetPolicy,
    ): List<PackageReference> {
        val assets = properties.value("ProjectAssetsFile")?.let { File(it) }
        val resolved =
            if (assets != null && assets.isFile && assets.lastModified() >= project.lastModified()) {
                restoredPackages(assets, framework)
            } else {
                emptyMap()
            }
        return items("PackageReference").mapNotNull { item ->
            val id = item.value("Identity") ?: return@mapNotNull null
            val requested =
                item.value("VersionOverride") ?: item.value("Version") ?: policy.versions[id.lowercase()]
            PackageReference(id, requested, resolved[id.lowercase()])
        }
    }

    private fun restoredPackages(
        file: File,
        framework: String?,
    ): Map<String, String> =
        try {
            val assets = Json.parseToJsonElement(file.readText()).jsonObject
            val entries = assets["targets"]?.jsonObject?.get(framework.orEmpty())?.jsonObject
            entries.orEmpty().filterValues { it.jsonObject.value("type") == "package" }.keys.associate {
                it.substringBefore('/').lowercase() to it.substringAfter('/')
            }
        } catch (_: IOException) {
            emptyMap()
        } catch (_: IllegalArgumentException) {
            emptyMap()
        }
}
