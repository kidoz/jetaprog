package su.kidoz.jetaprog.build.server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.DeploymentSource
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.TomcatRemoteSettings
import su.kidoz.jetaprog.configuration.gradleCommand
import su.kidoz.jetaprog.configuration.mavenCommand
import su.kidoz.jetaprog.configuration.tomcatDeployments
import su.kidoz.jetaprog.configuration.tomcatProblem
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import java.awt.Desktop
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.Base64

/** One instance per launch. Only the local process and its private Catalina base are owned by the IDE. */
public class TomcatRunner(
    private val executor: ProcessExecutor,
    private val project: File,
    private val log: (String) -> Unit,
) {
    private var base: File? = null

    public suspend fun run(
        settings: ConfigurationSettings,
        debug: Boolean = false,
        onAttach: suspend () -> Unit = {},
    ): Int {
        settings.tomcatProblem()?.let { error(it) }
        val deployments = artifacts(settings)
        when (settings) {
            is TomcatRemoteSettings -> {
                val password = settings.password.ifEmpty { System.getenv(settings.passwordVariable).orEmpty() }
                require(password.isNotBlank()) { "Set the ${settings.passwordVariable} environment variable." }
                for ((context, file) in deployments) {
                    log("Deploying ${file.name} at $context")
                    deploy(settings, password, context, file)
                    log("Deployed $context")
                }
                if (debug) onAttach()
                return 0
            }

            is TomcatLocalSettings -> {
                val directory = withContext(Dispatchers.IO) { Files.createTempDirectory("jetaprog-tomcat-").toFile() }
                try {
                    val command =
                        withContext(Dispatchers.IO) {
                            localCommand(settings, directory, deployments, debug)
                        }
                    val url =
                        settings.browserUrl?.ifBlank { null }
                            ?: "http://127.0.0.1:${settings.httpPort}${settings.contextPath.trimEnd('/')}/"
                    log("Starting Tomcat at $url")
                    return coroutineScope {
                        val ready =
                            launch {
                                while (!listening(settings.httpPort)) delay(250)
                                base = directory
                                log("Tomcat listening on 127.0.0.1:${settings.httpPort}")
                                if (settings.openBrowserOnStart) {
                                    runCatching {
                                        withContext(
                                            Dispatchers.IO,
                                        ) { Desktop.getDesktop().browse(URI(url)) }
                                    }.onFailure { log("Cannot open $url") }
                                }
                            }
                        var attached = false
                        try {
                            execute(command) { line ->
                                if (debug && !attached && line.contains("Listening for transport dt_socket")) {
                                    attached = true
                                    onAttach()
                                }
                            }
                        } finally {
                            ready.cancelAndJoin()
                        }
                    }
                } finally {
                    base = null
                    withContext(NonCancellable + Dispatchers.IO) {
                        // Do not follow links created by deployed applications.
                        Files.walk(directory.toPath()).use { paths ->
                            paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
                        }
                    }
                }
            }

            else -> {
                error("Expected a Tomcat configuration.")
            }
        }
    }

    private suspend fun listening(port: Int): Boolean =
        withContext(Dispatchers.IO) {
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }
                true
            } catch (_: java.io.IOException) {
                false
            }
        }

    public suspend fun redeploy(settings: TomcatLocalSettings) {
        val directory = checkNotNull(base) { "Wait for Tomcat to finish starting." }
        val active = settings.copy(deployOnStartup = true)
        active.tomcatProblem()?.let { error(it) }
        val deployments = artifacts(active)
        withContext(Dispatchers.IO) {
            check(directory == base && directory.exists()) { "Tomcat has stopped." }
            writeContexts(directory, deployments, settings.preserveSessionsOnRedeploy)
        }
        log("Redeploy requested for ${deployments.keys.joinToString()}. Watch the Catalina log for completion.")
    }

    private suspend fun artifacts(settings: ConfigurationSettings): Map<String, File> {
        if (settings is TomcatLocalSettings && !settings.deployOnStartup) return emptyMap()
        val built = mutableSetOf<List<String>>()
        val files = linkedMapOf<String, File>()
        for ((context, source) in settings.tomcatDeployments) {
            val command =
                when (source) {
                    is DeploymentSource.GradleArtifact -> {
                        listOf(gradleCommand(project.path), source.taskPath)
                    }

                    is DeploymentSource.MavenArtifact -> {
                        listOf(mavenCommand(project.path)) +
                            source.goal.trim().split(Regex("\\s+"))
                    }

                    else -> {
                        emptyList()
                    }
                }
            if (command.isNotEmpty() && built.add(command)) {
                log("Building $context")
                val code = execute(ProcessConfig(command, project.path, killDescendants = true))
                check(code == 0) { "Artifact build exited with $code." }
            }
            files[context] = withContext(Dispatchers.IO) { resolveArtifact(project, source) }
        }
        return files
    }

    private suspend fun execute(
        config: ProcessConfig,
        onLine: suspend (String) -> Unit = {},
    ): Int {
        val process = executor.start(config).getOrThrow()
        try {
            var code: Int? = null
            process.output.collect { event ->
                val line =
                    when (event) {
                        is ProcessOutput.Stdout -> {
                            event.line
                        }

                        is ProcessOutput.Stderr -> {
                            event.line
                        }

                        is ProcessOutput.Exited -> {
                            code = event.exitCode
                            return@collect
                        }
                    }
                log(line)
                onLine(line)
            }
            return code ?: process.waitFor()
        } finally {
            if (process.isAlive) process.kill()
            withContext(NonCancellable) { process.waitFor() }
        }
    }
}

internal fun resolveArtifact(
    project: File,
    source: DeploymentSource,
): File {
    val target =
        when (source) {
            is DeploymentSource.WarFile -> project.resolve(source.path)
            is DeploymentSource.ExplodedWar -> project.resolve(source.path)
            is DeploymentSource.GradleArtifact -> project.resolve("build").resolve(source.artifactPath)
            is DeploymentSource.MavenArtifact -> project.resolve("target").resolve(source.artifactPath)
        }.canonicalFile
    if (source is DeploymentSource.ExplodedWar) {
        require(target.isDirectory) { "Exploded WAR directory missing: $target" }
        return target
    }
    if (target.isDirectory && source !is DeploymentSource.WarFile) {
        return target.listFiles()?.singleOrNull { it.isFile && it.extension.equals("war", true) }
            ?: error("Specify one WAR file in $target.")
    }
    require(target.isFile && target.extension.equals("war", true)) { "WAR file missing: $target" }
    return target
}

private suspend fun deploy(
    settings: TomcatRemoteSettings,
    password: String,
    context: String,
    file: File,
) {
    runInterruptible(Dispatchers.IO) {
        val scheme = if (settings.useHttps) "https" else "http"
        val path = URLEncoder.encode(context, Charsets.UTF_8)
        val manager = "$scheme://${settings.host}:${settings.httpPort}${settings.managerPath}"
        val endpoint = "$manager/deploy?path=$path&update=true"
        val credentials = Base64.getEncoder().encodeToString("${settings.username}:$password".toByteArray())
        val request =
            HttpRequest
                .newBuilder(URI(endpoint))
                .timeout(Duration.ofMinutes(3))
                .header("Authorization", "Basic $credentials")
                .header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofFile(file.toPath()))
                .build()
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build().use { client ->
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            check(response.statusCode() == 200 && response.body().startsWith("OK -")) {
                "Manager rejected $context (HTTP ${response.statusCode()}). Check manager-script access."
            }
        }
    }
}
