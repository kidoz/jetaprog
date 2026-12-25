package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.agent.ZCODE_AGENT_ID
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Use the advertised setting ID even when it differs from its category. */
internal fun AgentUiState.modelOption(): AgentConfigOption? {
    configOptions?.let { options -> return options.firstOrNull { it.category == "model" && it.booleanValue == null } }
    val current = model ?: return null
    return AgentConfigOption(
        "model",
        "Model",
        current.id,
        availableModels.map { AgentConfigValue(it.id, it.displayName) },
        category = "model",
    )
}

/** Claude, Codex and ZCode use effort, Grok uses reasoning_effort and Kimi uses thinking. */
internal fun List<AgentConfigOption>.reasoningOption(): AgentConfigOption? =
    firstOrNull { it.category == "thought_level" && it.booleanValue == null && it.values.isNotEmpty() }

private const val EMPTY_MODELS = "No models available. Check the agent's sign-in and model settings, then reconnect."

internal fun AgentUiState.modelGuidance(): String? {
    if (!sessionReady || connection != AgentConnection.CONNECTED || error != null) return null
    val option = modelOption()
    if (option != null && option.values.isNotEmpty()) return null
    if (agent?.id == ZCODE_AGENT_ID) {
        return "No models available. In ZCode → Settings → Model settings, enable a model with an API key, then retry."
    }
    return EMPTY_MODELS.takeIf { option != null }
}

/** Shared by the header, session settings and the legacy composer selector. */
@Composable
internal fun AgentModelPopup(
    model: AgentConfigOption,
    options: List<AgentConfigOption>?,
    offsetY: Int,
    dispatch: (AgentIntent) -> Unit,
    dismiss: () -> Unit,
    back: (() -> Unit)? = null,
) {
    val effort = options?.reasoningOption()
    var showEffort by remember(model.currentValue, effort?.id) { mutableStateOf(false) }
    Popup(
        offset = IntOffset(0, offsetY),
        onDismissRequest = dismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            Modifier
                .width(Dimensions.menuWidth.dp)
                .popupChrome(Dimensions.cornerRadius.dp)
                .heightIn(max = Dimensions.popupListMaxHeight.dp)
                .padding(vertical = Spacing.xs.dp),
        ) {
            if (showEffort && effort != null) {
                IntelliJButton("Back to models", onClick = { showEffort = false })
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AgentConfigChoices(effort) {
                        dismiss()
                        dispatch(AgentIntent.SetConfigOption(effort.id, it))
                    }
                }
            } else {
                if (back != null) IntelliJButton("Back to settings", onClick = back)
                if (effort != null) {
                    PopupListRow(selected = false, onClick = { showEffort = true }) {
                        Text(
                            "${effort.name}: ${effort.displayValue()}",
                            color = LocalIntelliJColors.current.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                ModelSearch(model, dismiss) { value ->
                    dismiss()
                    if (options == null) {
                        dispatch(AgentIntent.SetModel(value))
                    } else {
                        dispatch(AgentIntent.SetConfigOption(model.id, value))
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelSearch(
    model: AgentConfigOption,
    dismiss: () -> Unit,
    select: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val focus = remember { FocusRequester() }
    var query by remember(model.id) { mutableStateOf("") }
    val results =
        remember(model.values, query) {
            val term = query.trim()
            model.values.filter {
                it.name.contains(term, true) || it.value.contains(term, true) || it.group?.contains(term, true) == true
            }
        }
    val duplicates =
        remember(model.values) {
            model.values
                .groupingBy { it.name }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        }
    var index by remember(results, model.currentValue) {
        mutableIntStateOf(results.indexOfFirst { it.value == model.currentValue }.coerceAtLeast(0))
    }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = index)
    LaunchedEffect(focus) { focus.requestFocus() }
    LaunchedEffect(results, index) {
        if (results.isNotEmpty()) list.revealSelection(index)
    }
    IntelliJTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = "Search models",
        modifier = Modifier.padding(Spacing.sm.dp),
        inputModifier =
            Modifier
                .focusRequester(focus)
                .semantics { contentDescription = "Search models" }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionDown -> index = (index + 1).coerceAtMost(results.lastIndex.coerceAtLeast(0))
                        Key.DirectionUp -> index = (index - 1).coerceAtLeast(0)
                        Key.Enter, Key.NumPadEnter -> results.getOrNull(index)?.let { select(it.value) }
                        Key.Escape -> dismiss()
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                },
    )
    model.description?.let {
        Text(
            it,
            modifier = Modifier.padding(horizontal = Spacing.sm.dp),
            color = colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (results.isEmpty()) {
        Text(
            if (model.values.isEmpty()) EMPTY_MODELS else "No matching models",
            color = colors.textSecondary,
            modifier = Modifier.padding(Spacing.sm.dp),
        )
    }
    LazyColumn(Modifier.fillMaxWidth(), state = list) {
        itemsIndexed(results) { position, choice ->
            if (choice.group != null && choice.group != results.getOrNull(position - 1)?.group) {
                Text(choice.group, color = colors.textSecondary, modifier = Modifier.padding(Spacing.sm.dp))
            }
            val detail = if (choice.name in duplicates) choice.value else choice.description
            val extra = if (detail == null) 0 else Dimensions.popupRowHeightCompact
            PopupListRow(
                selected = position == index,
                height = (Dimensions.popupRowHeight + extra).dp,
                onClick = { select(choice.value) },
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        choice.name,
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    detail?.let {
                        Text(
                            it,
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (choice.value == model.currentValue) {
                    Icon(Icons.Default.Check, "Current model", tint = colors.accent)
                }
            }
        }
    }
}
