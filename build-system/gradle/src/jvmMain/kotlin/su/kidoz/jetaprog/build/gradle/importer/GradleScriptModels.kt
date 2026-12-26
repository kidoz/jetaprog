package su.kidoz.jetaprog.build.gradle.importer

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import org.gradle.kotlin.dsl.tooling.models.KotlinBuildScriptModel
import org.gradle.tooling.CancellationToken
import org.gradle.tooling.GradleConnectionException
import org.gradle.tooling.ProjectConnection
import su.kidoz.jetaprog.build.gradle.GradleDaemonJavaHome
import java.io.File

private val logger = KotlinLogging.logger {}

/** Only an existing trusted sync may request extra models for its own open scripts. */
internal fun ProjectConnection.scriptModels(
    root: File,
    buildFiles: List<String>,
    paths: List<String>,
    token: CancellationToken,
): Map<String, GradleScriptModel> {
    val requested = paths.filter { it.endsWith(".gradle.kts") }
    if (requested.isEmpty()) return emptyMap()
    val eligible = buildFiles.mapTo(mutableSetOf()) { File(it).normalize() }
    if (!root.resolve("settings.gradle").exists()) eligible.add(root.resolve("settings.gradle.kts"))
    val javaHome = GradleDaemonJavaHome.resolve(root)
    return buildMap {
        for (path in requested.distinct()) {
            if (token.isCancellationRequested) throw CancellationException("Gradle sync cancelled")
            try {
                val script = File(path).canonicalFile
                if (!script.startsWith(root) || script !in eligible || !script.isFile) continue
                val request = model(KotlinBuildScriptModel::class.java).withCancellationToken(token)
                javaHome?.let { request.setJavaHome(it) }
                val key = KotlinBuildScriptModel.SCRIPT_GRADLE_PROPERTY_NAME
                val result = request.withArguments("-P$key=$script").get()
                put(path, GradleScriptModel(result.classPath.map { it.absolutePath }, result.implicitImports.toList()))
            } catch (error: GradleConnectionException) {
                if (token.isCancellationRequested) throw CancellationException("Gradle sync cancelled", error)
                logger.info(error) { "Gradle script model unavailable for $path" }
            } catch (error: UnsupportedOperationException) {
                logger.info(error) { "Gradle does not expose a compatible script model for $path" }
            } catch (error: java.io.IOException) {
                logger.info(error) { "Cannot locate Gradle script $path" }
            }
        }
    }
}
