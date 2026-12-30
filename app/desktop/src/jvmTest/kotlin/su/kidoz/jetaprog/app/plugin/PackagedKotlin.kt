package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinSemanticAnalyzer
import java.io.File
import java.util.zip.ZipFile
import kotlin.system.exitProcess

/** Runs in a fresh JVM with the packaged application JARs and no Gradle test dependencies. */
internal fun main() {
    check(System.getProperty("ide.can.use.coroutines.fork") == "false")
    checkRuntimeProviders()
    // Exercise the same default-argument entry point as JetaProgApplication during startup.
    check(runBlocking { true })
    val stdlib =
        File(
            Unit::class.java.protectionDomain.codeSource.location
                .toURI(),
        )
    val analyzer = KotlinSemanticAnalyzer { listOf(stdlib.absolutePath) }
    try {
        val source = "fun helper(): Int = 1\nfun caller(): Int = helper()"
        check(analyzer.diagnostics(source).isEmpty())
        check(analyzer.definition(source, source.lastIndexOf("helper"))?.startOffset == source.indexOf("helper"))
        val diagnostics = analyzer.diagnostics("fun broken() { missingSymbol() }")
        check(diagnostics.any { it.factoryName == "UNRESOLVED_REFERENCE" }) { diagnostics }
    } finally {
        analyzer.dispose()
    }
    // IntelliJ's shared executor keeps non-daemon threads alive after session disposal.
    exitProcess(0)
}

private fun checkRuntimeProviders() {
    val providers = mutableMapOf<String, String>()
    for (path in System.getProperty("java.class.path").split(File.pathSeparator)) {
        val file = File(path)
        if (!file.isFile) continue
        ZipFile(file).use { jar ->
            for (entry in jar.entries()) {
                val name = entry.name
                if (!name.endsWith(".class")) continue
                if (name.startsWith("kotlinx/coroutines/") || name.startsWith("_COROUTINE/")) {
                    check(!name.startsWith("kotlinx/coroutines/internal/intellij/")) { "Fork class $name in $file" }
                    val previous = providers.put(name, file.name)
                    check(previous == null) { "$name in both $previous and $file" }
                }
            }
        }
    }
    check(providers.getValue("kotlinx/coroutines/BuildersKt.class").startsWith("kotlinx-coroutines-core-jvm-"))
    // A second JNA provider makes native calls depend on launcher classpath order.
    for (name in listOf("com.sun.jna.Native", "com.sun.jna.platform.win32.Kernel32")) {
        val loader = ClassLoader.getSystemClassLoader()
        check(loader.getResources(name.replace('.', '/') + ".class").toList().size == 1) { "Duplicate $name" }
        val type = Class.forName(name, false, loader)
        val provider =
            File(
                type.protectionDomain.codeSource.location
                    .toURI(),
            )
        check(provider.name.startsWith("jna-")) { "$name loaded from $provider" }
    }
}
