package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Goals and plans share one compact strip so supporting work never crowds the conversation. */
@Composable
internal fun AgentTaskDetails(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    modifier: Modifier = Modifier,
    detailMaxHeight: Dp = Dimensions.popupCompletionMaxHeight.dp,
    scrollable: Boolean = true,
) {
    if (state.goal == null && state.plan.isEmpty()) return
    var expanded by remember(state.activeRecordId) { mutableStateOf(false) }
    val colors = LocalIntelliJColors.current
    val complete = state.plan.count { it.status == PlanStepStatus.COMPLETED }
    val inProgress = state.plan.firstOrNull { it.status == PlanStepStatus.IN_PROGRESS }?.content
    val summary =
        state.goal?.let { "${goalStatusLabel(it.status)} · ${it.objective}" }
            ?: buildString {
                append("Plan · $complete/${state.plan.size} completed")
                if (!inProgress.isNullOrBlank()) append(" · $inProgress")
            }

    Column(
        modifier = modifier.fillMaxWidth().background(colors.toolCardBackground),
    ) {
        val bodyModifier =
            if (scrollable) {
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = detailMaxHeight + Dimensions.popupRowHeight.dp)
                    .verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxWidth()
            }
        Column(modifier = bodyModifier) {
            DisclosureRow(
                label = "Task details",
                summary = summary,
                expanded = expanded,
                onToggle = { expanded = !expanded },
                onClickLabel = "Show or hide goal and plan",
                modifier = Modifier.padding(vertical = Spacing.xxs.dp),
            )
            if (expanded) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    state.goal?.let { goal ->
                        GoalCard(
                            goal = goal,
                            onPause = { dispatch(AgentIntent.PauseGoal) },
                            onResume = { dispatch(AgentIntent.ResumeGoal) },
                            onReplace = { dispatch(AgentIntent.ReplaceGoal) },
                            onClear = { dispatch(AgentIntent.ClearGoal) },
                        )
                    }
                    PlanCard(state.plan)
                }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(Dimensions.dividerThickness.dp).background(colors.divider))
    }
}
