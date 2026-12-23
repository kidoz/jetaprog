package su.kidoz.jetaprog.app.tooling

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.plugins.api.services.LanguageDiagnostic
import su.kidoz.jetaprog.plugins.support.LanguageRegistry

/** Publishes build compiler output as replaceable per-source diagnostics in the editor Problems view. */
internal class NativeBuildDiagnosticsPublisher(
    private val scope: CoroutineScope,
    private val registry: () -> LanguageRegistry,
) {
    private val mutex = Mutex()
    private val pending = mutableMapOf<String, MutableMap<String, MutableList<LanguageDiagnostic>>>()
    private val publishedUris = mutableMapOf<String, Set<String>>()
    private val jobs = mutableMapOf<String, Job>()

    fun clearAll() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock {
                jobs.values.forEach { it.cancel() }
                jobs.clear()
                pending.clear()
                val previous = publishedUris.values.flatten().toSet()
                publishedUris.clear()
                previous.forEach { uri -> registry().publishExternalDiagnostics("build", uri, emptyList()) }
            }
        }
    }

    fun report(
        filePath: String,
        line: Int,
        column: Int?,
        severity: String,
        message: String,
    ) {
        val uri = fileUri(filePath)
        val startColumn = ((column ?: 1) - 1).coerceAtLeast(0)
        val startLine = (line - 1).coerceAtLeast(0)
        val level =
            when (severity) {
                "error", "fatal error" -> DiagnosticSeverity.ERROR
                "warning" -> DiagnosticSeverity.WARNING
                else -> DiagnosticSeverity.INFORMATION
            }
        val diagnostic =
            LanguageDiagnostic(
                range = TextRange(TextPosition(startLine, startColumn), TextPosition(startLine, startColumn + 1)),
                message = message,
                severity = level,
                source = "build",
            )
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock {
                val byFile = pending.getOrPut("build") { mutableMapOf() }
                val list = byFile.getOrPut(uri) { mutableListOf() }
                if (list.size < MAX_PER_FILE) list.add(diagnostic)
                jobs["build"]?.cancel()
                jobs["build"] =
                    scope.launch {
                        delay(FLUSH_DELAY_MS)
                        flush("build")
                    }
            }
        }
    }

    private suspend fun flush(source: String) =
        mutex.withLock {
            val byFile = pending.remove(source).orEmpty()
            val previous = publishedUris[source].orEmpty()
            val allUris = previous + byFile.keys
            for (uri in allUris) {
                registry().publishExternalDiagnostics(source, uri, byFile[uri].orEmpty().toList())
            }
            if (byFile.isEmpty()) publishedUris.remove(source) else publishedUris[source] = byFile.keys.toSet()
        }

    private companion object {
        const val FLUSH_DELAY_MS = 250L
        const val MAX_PER_FILE = 200
    }
}
