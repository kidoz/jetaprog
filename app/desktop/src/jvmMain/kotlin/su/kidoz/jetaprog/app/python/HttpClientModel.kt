package su.kidoz.jetaprog.app.python

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import su.kidoz.jetaprog.configuration.DotEnv
import su.kidoz.jetaprog.plugins.python.frameworks.PydanticSupport
import java.io.File
import java.util.UUID

@Immutable
internal data class HttpClientState(
    val filePath: String = "",
    val method: String = "GET",
    val url: String = "http://127.0.0.1:8000/",
    val headersText: String = "",
    val body: String = "",
    val bearerToken: String = "",
    val basicCredentials: String = "",
    val variables: Map<String, String> = emptyMap(),
    val requestsInFile: List<HttpRequestSpec> = emptyList(),
    val selectedRequestId: String? = null,
    val response: HttpResponseData? = null,
    val prettyResponse: Boolean = true,
    val busy: Boolean = false,
    val bodyModelClass: String = "",
    val generatedClassName: String = "GeneratedModel",
    val generatedModelCode: String = "",
    val message: String? = null,
) : State

internal sealed interface HttpClientIntent : Intent {
    data class MethodChange(
        val value: String,
    ) : HttpClientIntent

    data class UrlChange(
        val value: String,
    ) : HttpClientIntent

    data class HeadersChange(
        val value: String,
    ) : HttpClientIntent

    data class BodyChange(
        val value: String,
    ) : HttpClientIntent

    data class BearerChange(
        val value: String,
    ) : HttpClientIntent

    data class BasicChange(
        val value: String,
    ) : HttpClientIntent

    data class FilePathChange(
        val value: String,
    ) : HttpClientIntent

    data class BodyModelClassChange(
        val value: String,
    ) : HttpClientIntent

    data class GeneratedClassChange(
        val value: String,
    ) : HttpClientIntent

    data class TogglePrettyResponse(
        val value: Boolean,
    ) : HttpClientIntent

    data object Send : HttpClientIntent

    data object SaveToFile : HttpClientIntent

    data object LoadFromDisk : HttpClientIntent

    data object NewRequest : HttpClientIntent

    data class LoadRequest(
        val id: String,
    ) : HttpClientIntent

    data object FillBodyFromModel : HttpClientIntent

    data object GenerateModelFromResponse : HttpClientIntent

    data object SaveGeneratedModel : HttpClientIntent
}

internal class HttpClientModel(
    private val root: String,
    private val pythonFor: suspend () -> String?,
    private val engine: HttpClientEngine,
    private val activeEditorSource: () -> String?,
    private val openFileAt: (String, Int) -> Unit,
) : MviViewModel<HttpClientIntent, HttpClientState, Effect>(
        HttpClientState(filePath = File(root, "api.http").path),
    ) {
    init {
        viewModelScope.launch {
            loadEnvVariables()
            val defaultFile = File(currentState.filePath)
            if (defaultFile.isFile) loadFromPath(defaultFile)
        }
    }

    override suspend fun handleIntent(intent: HttpClientIntent) {
        when (intent) {
            is HttpClientIntent.MethodChange -> {
                updateState { copy(method = intent.value.uppercase()) }
            }

            is HttpClientIntent.UrlChange -> {
                updateState { copy(url = intent.value) }
            }

            is HttpClientIntent.HeadersChange -> {
                updateState { copy(headersText = intent.value) }
            }

            is HttpClientIntent.BodyChange -> {
                updateState { copy(body = intent.value) }
            }

            is HttpClientIntent.BearerChange -> {
                updateState { copy(bearerToken = intent.value) }
            }

            is HttpClientIntent.BasicChange -> {
                updateState { copy(basicCredentials = intent.value) }
            }

            is HttpClientIntent.FilePathChange -> {
                updateState { copy(filePath = intent.value) }
            }

            is HttpClientIntent.BodyModelClassChange -> {
                updateState { copy(bodyModelClass = intent.value) }
            }

            is HttpClientIntent.GeneratedClassChange -> {
                updateState { copy(generatedClassName = intent.value) }
            }

            is HttpClientIntent.TogglePrettyResponse -> {
                updateState { copy(prettyResponse = intent.value) }
            }

            HttpClientIntent.Send -> {
                if (currentState.busy) return
                viewModelScope.launch {
                    val python = pythonFor()
                    if (python == null) {
                        updateState { copy(message = "No Python interpreter found to execute HTTP request") }
                        return@launch
                    }
                    updateState { copy(busy = true, message = "Sending ${currentState.method}…") }
                    try {
                        val spec = currentSpecFromState()
                        val vars = mergedVariables()
                        val resolved = HttpClientSupport.substituteSpec(spec, vars)
                        val result = engine.send(python, root, resolved)
                        if (result.isSuccess) {
                            updateState { copy(busy = false, response = result.getOrThrow(), message = null) }
                        } else {
                            updateState {
                                copy(
                                    busy = false,
                                    message =
                                        result.exceptionOrNull()?.message ?: "Request failed",
                                )
                            }
                        }
                    } catch (error: Exception) {
                        updateState { copy(busy = false, message = error.message ?: "Request failed") }
                    }
                }
            }

            HttpClientIntent.SaveToFile -> {
                saveCurrentRequestToFile()
            }

            HttpClientIntent.LoadFromDisk -> {
                val path = currentState.filePath.trim()
                if (path.isNotBlank()) loadFromPath(File(path))
            }

            HttpClientIntent.NewRequest -> {
                updateState {
                    copy(
                        selectedRequestId = null,
                        method = "GET",
                        url = "http://127.0.0.1:8000/",
                        headersText = "",
                        body = "",
                        response = null,
                        message = null,
                    )
                }
            }

            is HttpClientIntent.LoadRequest -> {
                val req = currentState.requestsInFile.firstOrNull { it.id == intent.id } ?: return
                updateState {
                    copy(
                        selectedRequestId = req.id,
                        method = req.method,
                        url = req.url,
                        headersText = HttpClientSupport.formatHeadersBlock(req.headers),
                        body = req.body,
                    )
                }
            }

            HttpClientIntent.FillBodyFromModel -> {
                val source = activeEditorSource()
                if (source.isNullOrBlank()) {
                    updateState {
                        copy(
                            message = "Open a Python model file in the editor to generate a request body template",
                        )
                    }
                    return
                }
                val clsName = currentState.bodyModelClass.trim().ifBlank { null }
                val sample = HttpClientSupport.sampleBodyForModel(source, clsName)
                if (sample == null) {
                    updateState {
                        copy(
                            message = "No annotated model fields found${clsName?.let { " for class '$it'" } ?: ""}",
                        )
                    }
                    return
                }
                val headers = HttpClientSupport.parseHeadersBlock(currentState.headersText).toMutableMap()
                if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                    headers["Content-Type"] = "application/json"
                }
                updateState { copy(body = sample, headersText = HttpClientSupport.formatHeadersBlock(headers)) }
            }

            HttpClientIntent.GenerateModelFromResponse -> {
                val body = currentState.response?.body
                if (body.isNullOrBlank()) {
                    updateState { copy(message = "Send a request first; response body is empty") }
                    return
                }
                val className = currentState.generatedClassName.trim().ifBlank { "GeneratedModel" }
                val result = PydanticSupport.jsonToModel(body, className)
                if (result.isSuccess) {
                    updateState { copy(generatedModelCode = result.getOrThrow(), message = null) }
                } else {
                    updateState {
                        copy(
                            generatedModelCode = "",
                            message = "Could not generate model: ${result.exceptionOrNull()?.message}",
                        )
                    }
                }
            }

            HttpClientIntent.SaveGeneratedModel -> {
                val code = currentState.generatedModelCode
                if (code.isBlank()) return
                val className = currentState.generatedClassName.trim().ifBlank { "GeneratedModel" }
                val snake = className.replace(Regex("(?<!^)([A-Z])"), "_$1").lowercase()
                withContext(Dispatchers.IO) {
                    var candidate = File(root, "generated_$snake.py")
                    var index = 2
                    while (candidate.exists()) {
                        candidate = File(root, "generated_${snake}_$index.py")
                        index++
                    }
                    candidate.writeText(code)
                    openFileAt(candidate.absolutePath, 0)
                }
                updateState { copy(message = "Saved generated Pydantic model and opened it in editor") }
            }
        }
    }

    private fun currentSpecFromState(): HttpRequestSpec {
        val headers =
            HttpClientSupport.applyAuthHeaders(
                HttpClientSupport.parseHeadersBlock(currentState.headersText),
                currentState.bearerToken,
                currentState.basicCredentials,
            )
        val label = "${currentState.method} ${currentState.url}".take(60)
        return HttpRequestSpec(
            id = currentState.selectedRequestId ?: UUID.randomUUID().toString(),
            name = label.ifBlank { "Request" },
            method = currentState.method,
            url = currentState.url,
            headers = headers,
            body = currentState.body,
        )
    }

    private suspend fun mergedVariables(): Map<String, String> =
        withContext(Dispatchers.IO) {
            val envFile = File(root, ".env")
            val dotEnv = if (envFile.isFile) DotEnv.readFile(envFile) else emptyMap()
            dotEnv + currentState.variables
        }

    private suspend fun loadEnvVariables() {
        val vars =
            withContext(Dispatchers.IO) {
                val f = File(root, ".env")
                if (f.isFile) DotEnv.readFile(f) else emptyMap()
            }
        updateState { copy(variables = vars) }
    }

    private suspend fun saveCurrentRequestToFile() {
        val path = currentState.filePath.trim()
        if (path.isBlank()) return
        val spec = currentSpecFromState()
        withContext(Dispatchers.IO) {
            val file = File(path)
            val existing =
                if (file.isFile) {
                    HttpClientSupport.parseHttpFile(
                        file.readText(),
                    )
                } else {
                    HttpFileDocument(currentState.variables, emptyList())
                }
            val list = existing.requests.toMutableList()
            val existingIdx =
                currentState.selectedRequestId?.let { sel -> list.indexOfFirst { it.id == sel } } ?: -1
            val merged =
                if (existingIdx >= 0) {
                    val toSave = spec.copy(id = list[existingIdx].id)
                    list[existingIdx] = toSave
                    list.toList()
                } else {
                    list.add(spec)
                    list.toList()
                }
            file.parentFile?.mkdirs()
            file.writeText(HttpClientSupport.formatHttpFile(existing.variables, merged))
            updateState { copy(requestsInFile = merged, selectedRequestId = spec.id) }
        }
        updateState { copy(message = "Saved request to ${File(path).name}") }
    }

    private suspend fun loadFromPath(file: File) {
        if (!file.isFile) {
            updateState { copy(message = "File not found: ${file.path}") }
            return
        }
        val text = withContext(Dispatchers.IO) { file.readText() }
        val parsed = HttpClientSupport.parseHttpFile(text)
        val first = parsed.requests.firstOrNull()
        val dotEnvVars =
            withContext(Dispatchers.IO) {
                val env = File(root, ".env")
                if (env.isFile) DotEnv.readFile(env) else emptyMap()
            }
        updateState {
            copy(
                filePath = file.absolutePath,
                variables = dotEnvVars + parsed.variables,
                requestsInFile = parsed.requests,
                selectedRequestId = first?.id,
                method = first?.method ?: method,
                url = first?.url ?: url,
                headersText = first?.let { HttpClientSupport.formatHeadersBlock(it.headers) } ?: headersText,
                body = first?.body ?: body,
                message = "Loaded ${parsed.requests.size} request(s) from ${file.name}",
            )
        }
    }
}
