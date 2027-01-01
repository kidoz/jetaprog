package su.kidoz.jetaprog.plugins.kotlin.analysis

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.LightVirtualFile
import org.jetbrains.kotlin.analysis.api.KaExperimentalApi
import org.jetbrains.kotlin.analysis.api.projectStructure.contextModule
import org.jetbrains.kotlin.analysis.api.standalone.buildStandaloneAnalysisAPISession
import org.jetbrains.kotlin.analysis.project.structure.builder.buildKtLibraryModule
import org.jetbrains.kotlin.analysis.project.structure.builder.buildKtSdkModule
import org.jetbrains.kotlin.analysis.project.structure.builder.buildKtSourceModule
import org.jetbrains.kotlin.config.AnalysisFlags
import org.jetbrains.kotlin.config.ApiVersion
import org.jetbrains.kotlin.config.LanguageVersion
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.jetbrains.kotlin.config.ReturnValueCheckerMode
import org.jetbrains.kotlin.idea.KotlinLanguage
import org.jetbrains.kotlin.platform.jvm.JvmPlatforms
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtPsiFactory
import java.io.File
import java.nio.file.Path

/** Immutable K2 project snapshot. Only the current editor buffer changes between requests. */
@OptIn(KaExperimentalApi::class)
internal class KotlinAnalysisSession(
    classpath: List<String>,
    context: List<File>,
    mainSource: String? = null,
    buffers: Map<String, String> = emptyMap(),
) : AutoCloseable {
    private val disposable = Disposer.newDisposable("KotlinSemanticSession")
    private val main = mainSource?.let { LightVirtualFile("Editor.kt", KotlinLanguage.INSTANCE, it) }
    private val session =
        try {
            buildStandaloneAnalysisAPISession(disposable) {
                buildKtModuleProvider {
                    val jvm = JvmPlatforms.defaultJvmPlatform
                    platform = jvm
                    val jdk =
                        buildKtSdkModule {
                            libraryName = "JDK"
                            platform = jvm
                            addBinaryRootsFromJdkHome(Path.of(System.getProperty("java.home")), isJre = false)
                        }
                    val libraries =
                        buildKtLibraryModule {
                            libraryName = "classpath"
                            platform = jvm
                            addBinaryRoots(classpath.map(::File).filter(File::exists).map(File::toPath))
                        }
                    addModule(jdk)
                    addModule(libraries)
                    addModule(
                        buildKtSourceModule {
                            moduleName = "jetaprog-kotlin-semantics"
                            platform = jvm
                            // Standalone sessions omit the CLI's default return-value check.
                            languageVersionSettings =
                                LanguageVersionSettingsImpl(
                                    LanguageVersion.LATEST_STABLE,
                                    ApiVersion.LATEST,
                                    mapOf(AnalysisFlags.returnValueCheckerMode to ReturnValueCheckerMode.CHECKER),
                                )
                            addRegularDependency(jdk)
                            addRegularDependency(libraries)
                            addSourceRoots(context.map(File::toPath))
                            main?.let { addSourceVirtualFile(it) }
                            buffers.forEach { (name, text) ->
                                addSourceVirtualFile(LightVirtualFile(name, KotlinLanguage.INSTANCE, text))
                            }
                        },
                    )
                }
            }
        } catch (failure: Throwable) {
            Disposer.dispose(disposable)
            throw failure
        }
    private val module = session.modulesWithFiles.keys.single()
    val files: List<KtFile> = session.modulesWithFiles.getValue(module).filterIsInstance<KtFile>()

    // Keep at most one editor PSI tree per snapshot so a second request can reuse K2 resolution.
    private var lastBuffer: KtFile? = null

    fun editorFile(text: String): KtFile {
        if (main != null) return files.single { it.virtualFile == main }
        lastBuffer?.takeIf { it.textMatches(text) }?.let { return it }
        return KtPsiFactory(session.project, markGenerated = false).createFile("Editor.kt", text).apply {
            contextModule = module
            lastBuffer = this
        }
    }

    override fun close() {
        Disposer.dispose(disposable)
    }
}
