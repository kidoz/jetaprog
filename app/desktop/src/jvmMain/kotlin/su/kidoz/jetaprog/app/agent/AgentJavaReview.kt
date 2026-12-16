package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.build.java.JavaAgentValidation
import su.kidoz.jetaprog.app.build.java.validateAgentJava
import su.kidoz.jetaprog.app.ui.agent.JavaFixPreview
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel

/** Recheck only changed, IDE-observed Java snapshots. Agent diff fragments are not compilation units. */
internal class AgentJavaReview(
    private val scope: CoroutineScope,
    private val buildLevel: (String) -> LanguageLevel?,
    private val publish: (Map<String, JavaAgentValidation>, JavaFixPreview?) -> Unit,
) {
    private data class Input(
        val text: String,
        val level: LanguageLevel,
    )

    private val jobs = mutableMapOf<String, Job>()
    private var inputs = emptyMap<String, Input>()
    private var reports = emptyMap<String, JavaAgentValidation>()
    private var preview: JavaFixPreview? = null
    private var previewJob: Job? = null
    private var nextId = 0L
    private var replacement: String? = null

    fun refresh(contents: Map<String, String>) {
        val next =
            contents
                .mapNotNull { (path, text) ->
                    val level = buildLevel(path) ?: return@mapNotNull null
                    path to Input(text, level)
                }.toMap()
        if (inputs == next) return
        val previous = inputs
        inputs = next
        for (path in previous.keys) {
            if (next[path] != previous[path]) {
                jobs.remove(path)?.cancel()
                reports = reports - path
                if (preview?.path == path) clearPreview()
            }
        }
        publish(reports, preview)
        for ((path, input) in next) {
            if (input == previous[path]) continue
            jobs[path] =
                scope.launch {
                    val result = validateAgentJava(path, input.text, input.level)
                    if (inputs[path] != input) return@launch
                    jobs.remove(path)
                    if (result.incompatible) {
                        reports = reports + (path to result)
                        publish(reports, preview)
                    }
                }
        }
    }

    /** A page change or refreshed source replaces this report. */
    fun report(path: String): JavaAgentValidation? = reports[path]

    fun matchesSource(
        path: String,
        source: String,
    ): Boolean = inputs[path]?.text == source

    fun showPage(
        path: String,
        page: Int,
    ) {
        val report = reports[path]?.selectPage(page) ?: return
        if (preview?.path == path) clearPreview()
        reports = reports + (path to report)
        publish(reports, preview)
    }

    fun request(
        path: String,
        offsets: Set<Int>,
        together: Boolean,
    ) {
        val input = inputs[path] ?: return
        val selection = reports[path]?.selectJavaFixes(offsets, together) ?: return
        clearPreview()
        val checking = selection.checking(path, ++nextId)
        preview = checking
        publish(reports, preview)
        previewJob =
            scope.launch {
                val result = prepareJavaFixes(checking, input.text, input.level, selection.locations)
                if (preview != checking) return@launch
                if (buildLevel(path) != input.level) {
                    cancel()
                    return@launch
                }
                preview = result.preview
                replacement = result.updated
                publish(reports, preview)
            }
    }

    /** The UI sends only the preview ID. Never accept replacement text from an intent. */
    fun verifiedReplacement(
        id: Long,
        path: String,
        current: String,
    ): String? {
        val input = inputs[path] ?: return null
        if (preview?.id != id || preview?.path != path || current != input.text) return null
        return replacement.takeIf { buildLevel(path) == input.level }
    }

    fun cancel(id: Long? = preview?.id) {
        if (id == null || preview?.id != id) return
        clearPreview()
        publish(reports, null)
    }

    private fun clearPreview() {
        previewJob?.cancel()
        previewJob = null
        preview = null
        replacement = null
    }
}
