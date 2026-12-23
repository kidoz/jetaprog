package su.kidoz.jetaprog.build.gradle

import org.gradle.tooling.GradleConnector
import org.gradle.tooling.ProjectConnection
import java.io.File

/** Disconnecting the last connector asks Gradle to stop only daemons started by this client when idle. */
internal fun <T> withGradleConnection(
    root: File,
    version: String? = null,
    action: (ProjectConnection) -> T,
): T {
    val connector = GradleConnector.newConnector()
    try {
        connector.forProjectDirectory(root)
        if (version == null) connector.useBuildDistribution() else connector.useGradleVersion(version)
        return connector.connect().use(action)
    } finally {
        connector.disconnect()
    }
}
