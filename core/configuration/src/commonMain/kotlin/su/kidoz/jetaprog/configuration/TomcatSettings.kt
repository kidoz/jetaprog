package su.kidoz.jetaprog.configuration

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Tomcat server configuration settings.
 */
@Serializable
@SerialName("tomcat_local")
public data class TomcatLocalSettings(
    /** Tomcat installation directory. */
    val tomcatHome: String,
    /** Deployment source for the application. */
    val deploymentSource: DeploymentSource,
    /** HTTP port for the server. */
    val httpPort: Int = 8080,
    /** HTTPS port (0 to disable). */
    val httpsPort: Int = 0,
    /** AJP port (0 to disable). */
    val ajpPort: Int = 0,
    /** JMX port (0 to disable). */
    val jmxPort: Int = 0,
    /** JVM options for the server. */
    val jvmOptions: String = "",
    /** Environment variables. */
    val environment: Map<String, String> = emptyMap(),
    /** Context path for the application. */
    val contextPath: String = "/",
    /** Whether to deploy on startup. */
    val deployOnStartup: Boolean = true,
    /** Whether to open browser after deployment. */
    val openBrowserOnStart: Boolean = false,
    /** Browser URL to open (if openBrowserOnStart is true). */
    val browserUrl: String? = null,
    /** Whether to preserve sessions on redeploy. */
    val preserveSessionsOnRedeploy: Boolean = true,
    val serverName: String = "",
    val javaHome: String = "",
    val debugPort: Int = 5005,
    val additionalDeployments: List<TomcatDeployment> = emptyList(),
) : ConfigurationSettings

/**
 * Remote Tomcat server configuration.
 */
@Serializable
@SerialName("tomcat_remote")
public data class TomcatRemoteSettings(
    /** Remote server host. */
    val host: String,
    /** HTTP port. */
    val httpPort: Int = 8080,
    /** Manager application path. */
    val managerPath: String = "/manager/text",
    /** Username for manager application. */
    val username: String,
    /** Password for manager application. */
    @kotlinx.serialization.Transient val password: String = "",
    /** Deployment source. */
    val deploymentSource: DeploymentSource,
    /** Context path for the application. */
    val contextPath: String = "/",
    /** Whether to use HTTPS for manager connection. */
    val useHttps: Boolean = false,
    val passwordVariable: String = "TOMCAT_MANAGER_PASSWORD",
    val debugHost: String = "127.0.0.1",
    val debugPort: Int = 5005,
    val additionalDeployments: List<TomcatDeployment> = emptyList(),
) : ConfigurationSettings

@Serializable
public data class TomcatDeployment(
    val contextPath: String,
    val source: DeploymentSource,
)

public val ConfigurationSettings.tomcatDeployments: List<TomcatDeployment>
    get() =
        when (this) {
            is TomcatLocalSettings -> listOf(TomcatDeployment(contextPath, deploymentSource)) + additionalDeployments
            is TomcatRemoteSettings -> listOf(TomcatDeployment(contextPath, deploymentSource)) + additionalDeployments
            else -> emptyList()
        }

private fun isPort(number: Int): Boolean = number in 1..65535

public fun ConfigurationSettings.tomcatProblem(): String? {
    when (this) {
        is TomcatLocalSettings -> {
            if (environment.keys.any { it.isBlank() || '=' in it }) return "Enter valid environment variable names."
            if (tomcatHome.isBlank()) return "Specify the Tomcat installation directory."
            val ports = listOf(httpPort, debugPort)
            if (!ports.all(::isPort) ||
                ports.distinct().size != ports.size
            ) {
                return "Choose distinct HTTP and JDWP ports (1-65535)."
            }
            if (openBrowserOnStart && !browserUrl.isNullOrBlank() &&
                !browserUrl.startsWith("http://") && !browserUrl.startsWith("https://")
            ) {
                return "Browser URL must use HTTP or HTTPS."
            }
            if (!deployOnStartup) return null
        }

        is TomcatRemoteSettings -> {
            if (!host.matches(Regex("[a-zA-Z0-9._-]+"))) return "Enter the Manager hostname without a scheme or port."
            if (!useHttps &&
                host !in setOf("localhost", "127.0.0.1")
            ) {
                return "Use HTTPS for non-local Manager connections."
            }
            if (!isPort(httpPort) || !isPort(debugPort)) return "Ports must be between 1 and 65535."
            if (!managerPath.matches(Regex("(/[A-Za-z0-9_-]+)+"))) return "Enter a Manager path such as /manager/text."
            if (username.isBlank() ||
                passwordVariable.isBlank()
            ) {
                return "Specify the Manager user and password variable."
            }
            if (debugHost.isBlank()) return "Enter a JDWP host."
        }

        else -> {
            return null
        }
    }
    val deployments = tomcatDeployments
    if (deployments.distinctBy { it.contextPath.lowercase() }.size !=
        deployments.size
    ) {
        return "Use distinct context paths."
    }
    for ((context, source) in deployments) {
        if (context.equals("/ROOT", true)) return "Use / for the root deployment."
        if (context != "/" && !context.matches(Regex("(/[a-zA-Z0-9_-][a-zA-Z0-9._-]*)+"))) {
            return "Use / or a context such as /myapp."
        }
        when (source) {
            is DeploymentSource.WarFile -> {
                if (!source.path.endsWith(".war", true)) return "Specify a WAR file."
            }

            is DeploymentSource.ExplodedWar -> {
                if (this is TomcatRemoteSettings) return "Remote deployments require a WAR."
                if (source.path.isBlank()) return "Specify an exploded WAR directory."
            }

            is DeploymentSource.GradleArtifact -> {
                if (source.taskPath.isBlank()) return "Enter the Gradle task."
            }

            is DeploymentSource.MavenArtifact -> {
                if (source.goal.isBlank()) return "Enter the Maven goal."
            }
        }
    }
    return null
}

/**
 * Source for deployment artifacts.
 */
@Serializable
public sealed interface DeploymentSource {
    /**
     * Deploy a WAR file.
     */
    @Serializable
    @SerialName("war_file")
    public data class WarFile(
        /** Path to the WAR file. */
        val path: String,
    ) : DeploymentSource

    /**
     * Deploy an exploded WAR directory.
     */
    @Serializable
    @SerialName("exploded_war")
    public data class ExplodedWar(
        /** Path to the exploded WAR directory. */
        val path: String,
    ) : DeploymentSource

    /**
     * Deploy artifact produced by a Gradle task.
     */
    @Serializable
    @SerialName("gradle_artifact")
    public data class GradleArtifact(
        /** Gradle task path that produces the artifact. */
        val taskPath: String,
        /** Path to the artifact relative to the build directory. */
        val artifactPath: String = "libs",
    ) : DeploymentSource

    /**
     * Deploy artifact produced by a Maven goal.
     */
    @Serializable
    @SerialName("maven_artifact")
    public data class MavenArtifact(
        /** Maven goal to execute. */
        val goal: String = "package",
        /** Path to the artifact relative to target directory. */
        val artifactPath: String = "",
    ) : DeploymentSource
}
