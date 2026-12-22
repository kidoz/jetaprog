package su.kidoz.jetaprog.app.python

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.awt.datatransfer.StringSelection

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PythonFrameworkSections(
    state: PythonToolsState,
    env: PythonEnvironment,
    ready: Boolean,
    dispatch: (PythonIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val typography = MaterialTheme.typography
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val copyToClipboard: (
        String,
    ) -> Unit = { text -> scope.launch { clipboard.setClipEntry(ClipEntry(StringSelection(text))) } }
    val uriHandler = LocalUriHandler.current
    val interpreterReady = ready && env.executable != null

    HorizontalDivider(color = colors.border)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("FastAPI applications and endpoints", color = colors.textPrimary, style = typography.titleSmall)
            IntelliJButton(
                if (state.scanningFrameworks) "Scanning…" else "Scan endpoints",
                { dispatch(PythonIntent.RefreshFrameworks) },
                enabled = !state.scanningFrameworks && env.executable != null,
            )
        }
        if (state.fastApiApps.isEmpty() && state.endpoints.isEmpty()) {
            Text(
                text =
                    if (state.endpointsScanned) {
                        "No FastAPI() instances or routes found in ${env.root}."
                    } else {
                        "Scan to discover FastAPI apps and route endpoints."
                    },
                color = colors.textSecondary,
                style = typography.bodySmall,
            )
        }

        var host by remember(env.root) { mutableStateOf("127.0.0.1") }
        var port by remember(env.root) { mutableStateOf("8000") }
        var reload by remember(env.root) { mutableStateOf(true) }
        var requestMethod by remember { mutableStateOf("GET") }
        var requestUrl by remember(env.root) { mutableStateOf("http://127.0.0.1:8000/") }
        var requestBody by remember { mutableStateOf("") }
        var endpointFilter by remember { mutableStateOf("") }

        val app = state.fastApiApps.firstOrNull()
        if (app != null) {
            var selectedApp by remember(state.fastApiApps) { mutableStateOf(app) }
            IntelliJDropdown(
                selectedItem = selectedApp,
                items = state.fastApiApps,
                onItemSelected = { selectedApp = it },
                label = "Application for uvicorn",
                itemToString = { it.displayLabel },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = "Host",
                    modifier = Modifier.weight(1f),
                )
                IntelliJTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = "Port",
                    modifier = Modifier.weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Checkbox(checked = reload, onCheckedChange = { reload = it })
                    Text("Reload", color = colors.textPrimary, style = typography.bodySmall)
                }
            }
            val portNum = port.toIntOrNull() ?: 8000
            val baseUrl = "http://$host:$portNum"
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton("Run", {
                    dispatch(
                        PythonIntent.LaunchFastApi(
                            selectedApp,
                            host,
                            portNum,
                            reload,
                            1,
                            debug = false,
                            saveOnly = false,
                        ),
                    )
                }, enabled = interpreterReady)
                IntelliJButton("Debug", {
                    dispatch(
                        PythonIntent.LaunchFastApi(
                            selectedApp,
                            host,
                            portNum,
                            reload,
                            1,
                            debug = true,
                            saveOnly = false,
                        ),
                    )
                }, enabled = interpreterReady)
                IntelliJButton("Save config", {
                    dispatch(
                        PythonIntent.LaunchFastApi(
                            selectedApp,
                            host,
                            portNum,
                            reload,
                            1,
                            debug = false,
                            saveOnly = true,
                        ),
                    )
                }, enabled = interpreterReady)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton(
                    "Open Swagger /docs",
                    {
                        try {
                            uriHandler.openUri("$baseUrl/docs")
                        } catch (_: Exception) {
                            // Browser launch is best effort.
                        }
                    },
                    enabled = portNum in 1..65535,
                )
                IntelliJButton(
                    "OpenAPI JSON",
                    { dispatch(PythonIntent.OpenApiSchema(selectedApp)) },
                    enabled = interpreterReady,
                )
            }
        }

        if (state.endpoints.isNotEmpty()) {
            IntelliJTextField(
                value = endpointFilter,
                onValueChange = { endpointFilter = it },
                label = "Filter endpoints (path, method or handler)",
                modifier = Modifier.fillMaxWidth(),
            )
            val filtered =
                state.endpoints.filter {
                    endpointFilter.isBlank() ||
                        it.path.contains(endpointFilter, ignoreCase = true) ||
                        it.handler.contains(endpointFilter, ignoreCase = true) ||
                        it.method.equals(endpointFilter, ignoreCase = true)
                }
            for (endpoint in filtered.take(25)) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = Spacing.xxs.dp),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${endpoint.method}  ${endpoint.path}",
                            color = colors.textPrimary,
                            style = typography.bodySmall,
                        )
                        val missingNames = endpoint.missingParams.joinToString()
                        val missing = if (missingNames.isNotEmpty()) " · missing: $missingNames" else ""
                        Text(
                            "${endpoint.handler}$missing",
                            color = if (missing.isEmpty()) colors.textSecondary else colors.warning,
                            style = typography.bodySmall,
                        )
                    }
                    IntelliJButton("Open", { dispatch(PythonIntent.OpenEndpoint(endpoint.filePath, endpoint.line)) })
                    IntelliJButton(
                        "Try",
                        {
                            requestMethod = if (endpoint.method == "WEBSOCKET") "GET" else endpoint.method
                            requestUrl =
                                "http://$host:${port.toIntOrNull() ?: 8000}" +
                                endpoint.path.replace(Regex("""\{[^}]+\}"""), "1")
                        },
                    )
                }
            }
            if (filtered.size > 25) {
                Text(
                    "…and ${filtered.size - 25} more endpoints. Use the filter above to narrow them down.",
                    color = colors.textSecondary,
                    style = typography.bodySmall,
                )
            }

            IntelliJDropdown(
                selectedItem = requestMethod,
                items = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"),
                onItemSelected = { requestMethod = it },
                label = "HTTP method",
                modifier = Modifier.fillMaxWidth(),
            )
            IntelliJTextField(
                value = requestUrl,
                onValueChange = { requestUrl = it },
                label = "Request URL",
                modifier = Modifier.fillMaxWidth(),
            )
            IntelliJTextField(
                value = requestBody,
                onValueChange = { requestBody = it },
                label = "JSON request body (optional)",
                singleLine = false,
                modifier = Modifier.fillMaxWidth(),
            )
            IntelliJButton(
                "Send HTTP request",
                { dispatch(PythonIntent.RunEndpoint(requestMethod, requestUrl.trim(), requestBody)) },
                enabled = interpreterReady && requestUrl.isNotBlank(),
            )
        }

        HorizontalDivider(color = colors.border)
        Text("Pydantic tools", color = colors.textPrimary, style = typography.titleSmall)
        var modelClassName by remember { mutableStateOf("") }
        IntelliJTextField(
            value = modelClassName,
            onValueChange = { modelClassName = it },
            label = "Model class in active file (JSON Schema)",
            placeholder = "User",
            modifier = Modifier.fillMaxWidth(),
        )
        val pyPath = state.path?.takeIf { it.endsWith(".py") }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton(
                "Model JSON Schema",
                { dispatch(PythonIntent.ModelJsonSchema(pyPath!!, modelClassName.trim())) },
                enabled = interpreterReady && pyPath != null && modelClassName.isNotBlank(),
            )
            IntelliJButton(
                "Copy last output",
                { copyToClipboard(state.output) },
                enabled = state.output.isNotBlank(),
            )
        }
        if (pyPath == null) {
            Text(
                "Open a model's .py file in the editor to generate its JSON Schema.",
                color = colors.textSecondary,
                style = typography.bodySmall,
            )
        }

        var jsonClassName by remember { mutableStateOf("GeneratedModel") }
        var jsonSample by remember { mutableStateOf("") }
        IntelliJTextField(
            value = jsonClassName,
            onValueChange = { jsonClassName = it },
            label = "New model class name",
            modifier = Modifier.fillMaxWidth(),
        )
        IntelliJTextField(
            value = jsonSample,
            onValueChange = { jsonSample = it },
            label = "Sample JSON to generate a Pydantic model",
            singleLine = false,
            modifier = Modifier.fillMaxWidth(),
        )
        IntelliJButton(
            "Generate model from JSON",
            { dispatch(PythonIntent.JsonToModel(jsonSample, jsonClassName.ifBlank { "GeneratedModel" })) },
            enabled = jsonSample.isNotBlank(),
        )

        HorizontalDivider(color = colors.border)
        Text("structguru structured logging", color = colors.textPrimary, style = typography.titleSmall)
        Text(
            "Run uvicorn or a Python app with structguru JSON output (the default) and toggle 'Structured' in the Run output toolbar to filter records by level and search fields such as request_id.",
            color = colors.textSecondary,
            style = typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton(
                "Copy FastAPI logging setup",
                {
                    copyToClipboard(STRUCTGURU_FASTAPI_SNIPPET)
                    dispatch(PythonIntent.ShowText(STRUCTGURU_FASTAPI_SNIPPET))
                },
            )
        }
    }
}

private const val STRUCTGURU_FASTAPI_SNIPPET: String =
    """from structguru import configure
from structguru.integrations.asgi import StructguruMiddleware

configure(service="my-service", level="INFO", format="json")
app.add_middleware(StructguruMiddleware, log_request=True)
"""
