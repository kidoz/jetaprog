package su.kidoz.jetaprog.app.python

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun HttpClientPanel(
    model: HttpClientModel,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState()
    HttpClientContent(state, model::dispatch, modifier)
}

@Composable
internal fun HttpClientContent(
    state: HttpClientState,
    dispatch: (HttpClientIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    val methods = listOf("GET", "POST", "PUT", "PATCH", "DELETE")

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJButton("Send", {
                dispatch(HttpClientIntent.Send)
            }, enabled = !state.busy && state.url.isNotBlank(), style = ButtonStyle.PRIMARY)
            IntelliJButton("Save to .http", { dispatch(HttpClientIntent.SaveToFile) })
            IntelliJButton("Load .http", { dispatch(HttpClientIntent.LoadFromDisk) })
            IntelliJButton("New", { dispatch(HttpClientIntent.NewRequest) })
            state.message?.let {
                Text(
                    it,
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HorizontalDivider(color = colors.border)

        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.sm.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                IntelliJTextField(
                    value = state.filePath,
                    onValueChange = { dispatch(HttpClientIntent.FilePathChange(it)) },
                    label = ".http file",
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                    methods.forEach { m ->
                        IntelliJButton(
                            m,
                            { dispatch(HttpClientIntent.MethodChange(m)) },
                            style = if (state.method == m) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                        )
                    }
                }
                IntelliJTextField(
                    value = state.url,
                    onValueChange = { dispatch(HttpClientIntent.UrlChange(it)) },
                    placeholder = "http://127.0.0.1:8000/path or {{BASE_URL}}/path",
                    modifier = Modifier.fillMaxWidth(),
                )
                IntelliJTextField(
                    value = state.headersText,
                    onValueChange = { dispatch(HttpClientIntent.HeadersChange(it)) },
                    label = "Headers (Key: Value per line)",
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.xxl.dp * 3),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    IntelliJTextField(
                        value = state.bearerToken,
                        onValueChange = { dispatch(HttpClientIntent.BearerChange(it)) },
                        placeholder = "Bearer token (optional)",
                        modifier = Modifier.weight(1f),
                    )
                    IntelliJTextField(
                        value = state.basicCredentials,
                        onValueChange = { dispatch(HttpClientIntent.BasicChange(it)) },
                        placeholder = "Basic user:pass (optional)",
                        modifier = Modifier.weight(1f),
                    )
                }
                IntelliJTextField(
                    value = state.body,
                    onValueChange = { dispatch(HttpClientIntent.BodyChange(it)) },
                    label = "Request body",
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.xxl.dp * 4),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IntelliJTextField(
                        value = state.bodyModelClass,
                        onValueChange = { dispatch(HttpClientIntent.BodyModelClassChange(it)) },
                        placeholder = "Pydantic class name (blank = first)",
                        modifier = Modifier.weight(1f),
                    )
                    IntelliJButton("Body template from model", { dispatch(HttpClientIntent.FillBodyFromModel) })
                }

                if (state.requestsInFile.isNotEmpty()) {
                    Text(
                        "Saved requests in file",
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    state.requestsInFile.forEach { req ->
                        Text(
                            "${req.method}  ${req.name}",
                            color = if (req.id == state.selectedRequestId) colors.accent else colors.textPrimary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier =
                                Modifier
                                    .clickable { dispatch(HttpClientIntent.LoadRequest(req.id)) }
                                    .background(
                                        if (req.id ==
                                            state.selectedRequestId
                                        ) {
                                            colors.treeSelectionBackground
                                        } else {
                                            colors.background
                                        },
                                    ).fillMaxWidth()
                                    .padding(vertical = Spacing.xxs.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.sm.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                val resp = state.response
                if (resp != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "HTTP ${resp.statusCode} ${resp.reason}",
                            color = if (resp.statusCode in 200..299) colors.success else colors.error,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "${resp.elapsedMs} ms",
                            color = colors.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        IntelliJCheckbox(
                            checked = state.prettyResponse,
                            onCheckedChange = { dispatch(HttpClientIntent.TogglePrettyResponse(it)) },
                            label = "Pretty JSON",
                        )
                    }
                    Text(
                        resp.headers.entries
                            .take(8)
                            .joinToString("\n") { "${it.key}: ${it.value}" },
                        color = colors.textMuted,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    SelectionContainer {
                        Text(
                            text =
                                if (state.prettyResponse) {
                                    HttpClientSupport.prettyJsonOrSelf(
                                        resp.body,
                                    )
                                } else {
                                    resp.body
                                },
                            color = colors.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                } else {
                    Text(
                        "Response body will appear here after Send.",
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                HorizontalDivider(color = colors.border)
                Text(
                    "Generate Pydantic model from response",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IntelliJTextField(
                        value = state.generatedClassName,
                        onValueChange = { dispatch(HttpClientIntent.GeneratedClassChange(it)) },
                        modifier = Modifier.weight(1f),
                    )
                    IntelliJButton("Generate model", { dispatch(HttpClientIntent.GenerateModelFromResponse) })
                    IntelliJButton("Save & open", {
                        dispatch(HttpClientIntent.SaveGeneratedModel)
                    }, enabled = state.generatedModelCode.isNotBlank())
                }
                if (state.generatedModelCode.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            state.generatedModelCode,
                            color = colors.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}
