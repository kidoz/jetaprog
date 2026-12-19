package su.kidoz.jetaprog.plugins.kotlin.analysis

import su.kidoz.jetaprog.common.Disposable

/** Supplies an analyzer only when the requested file has a usable classpath. */
public fun interface KotlinSemanticAnalyzerProvider {
    /** Returns null while the file's module is unavailable or still being imported. */
    public fun forFile(filePath: String): KotlinSemanticAnalyzer?
}

/** Shares one analyzer per project and checks the current module classpath on every request. */
public class LazyKotlinSemanticAnalyzer(
    private val classpathProvider: (String?) -> List<String>,
) : KotlinSemanticAnalyzerProvider,
    Disposable {
    private var instance: KotlinSemanticAnalyzer? = null
    private var disposed = false

    /** Whether an analysis request has created the analyzer. */
    public val isInitialized: Boolean
        @Synchronized get() = instance != null

    @Synchronized
    override fun forFile(filePath: String): KotlinSemanticAnalyzer? {
        if (disposed || classpathProvider(filePath).isEmpty()) return null
        return instance ?: KotlinSemanticAnalyzer(classpathProvider).also { instance = it }
    }

    /** Release compiler environments during idle unload without starting an unused analyzer. */
    @Synchronized
    public fun clearCaches() {
        instance?.clearCaches()
    }

    @Synchronized
    override fun dispose() {
        disposed = true
        instance?.dispose()
        instance = null
    }
}
