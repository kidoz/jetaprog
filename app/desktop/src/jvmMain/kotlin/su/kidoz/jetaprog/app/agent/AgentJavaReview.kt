package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.build.java.validateAgentJava
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel

/** Recheck only changed, IDE-observed Java snapshots. Agent diff fragments are not compilation units. */
internal class AgentJavaReview(
    private val scope: CoroutineScope,
    private val buildLevel: (String) -> LanguageLevel?,
    private val publish: (Map<String, String>) -> Unit,
) {
    private data class Input(
        val text: String,
        val level: LanguageLevel,
    )

    private val jobs = mutableMapOf<String, Job>()
    private var inputs = emptyMap<String, Input>()
    private var warnings = emptyMap<String, String>()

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
                warnings = warnings - path
            }
        }
        publish(warnings)
        for ((path, input) in next) {
            if (input == previous[path]) continue
            jobs[path] =
                scope.launch {
                    val result = validateAgentJava(path, input.text, input.level)
                    if (inputs[path] != input) return@launch
                    jobs.remove(path)
                    result.warning?.let {
                        warnings = warnings + (path to it)
                        publish(warnings)
                    }
                }
        }
    }
}
