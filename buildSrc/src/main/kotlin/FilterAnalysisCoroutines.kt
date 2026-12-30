import org.gradle.api.artifacts.transform.InputArtifact
import org.gradle.api.artifacts.transform.TransformAction
import org.gradle.api.artifacts.transform.TransformOutputs
import org.gradle.api.artifacts.transform.TransformParameters
import org.gradle.api.file.FileSystemLocation
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import java.lang.module.ModuleDescriptor
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Removes the bundled JNA and IntelliJ coroutine fork from Kotlin's standalone Analysis API. */
public abstract class FilterAnalysisCoroutines : TransformAction<TransformParameters.None> {
    /** Original dependency. Preserve its name for packaging and incremental builds. */
    @get:InputArtifact
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    public abstract val inputArtifact: Provider<FileSystemLocation>

    public override fun transform(outputs: TransformOutputs) {
        val input = inputArtifact.get().asFile
        if (!input.name.startsWith("$COMPONENT-")) {
            outputs.file(input)
            return
        }

        ZipFile(input).use { source ->
            // Recheck the fork-only calls and the module descriptor whenever Kotlin changes this bundle.
            check(input.name == "$COMPONENT-2.5.0.jar" && source.hasExpectedFork()) {
                "Review the embedded coroutine fork and IntelliJ fallback in ${input.name} before packaging"
            }
            ZipOutputStream(outputs.file(input.name).outputStream().buffered()).use { target ->
                for (entry in source.entries()) {
                    val name = entry.name
                    if (name.startsWith("kotlinx/coroutines/") || name.startsWith("_COROUTINE/")) continue
                    // core:platform supplies JNA. The embedded Memory class predates Closeable.
                    if (name.startsWith("com/sun/jna/") || name in forkResources) continue
                    target.putNextEntry(ZipEntry(name).apply { time = 0L })
                    source.getInputStream(entry).use { it.copyTo(target) }
                    target.closeEntry()
                }
            }
        }
    }

    private fun ZipFile.hasExpectedFork(): Boolean {
        val version = getEntry(VERSION) ?: return false
        val descriptor = getEntry(DESCRIPTOR) ?: return false
        return getInputStream(version).bufferedReader().use { it.readText().trim() } == "1.10.2-intellij-1" &&
            getInputStream(descriptor).use { ModuleDescriptor.read(it).name() } == "kotlinx.coroutines.core"
    }

    private companion object {
        const val COMPONENT = "kotlin-analysis-api-intellij-implementation-components"
        const val VERSION = "META-INF/kotlinx_coroutines_core.version"
        const val DESCRIPTOR = "META-INF/versions/9/module-info.class"
        val forkResources =
            setOf(
                VERSION,
                DESCRIPTOR,
                "DebugProbesKt.bin",
                "META-INF/kotlinx-coroutines-core.kotlin_module",
                "META-INF/com.android.tools/proguard/coroutines.pro",
                "META-INF/com.android.tools/r8/coroutines.pro",
                "META-INF/proguard/coroutines.pro",
            )
    }
}
