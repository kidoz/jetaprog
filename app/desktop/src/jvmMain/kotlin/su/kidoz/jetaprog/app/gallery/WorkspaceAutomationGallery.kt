package su.kidoz.jetaprog.app.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import su.kidoz.jetaprog.app.WorkflowTemplate
import su.kidoz.jetaprog.app.WorkspaceRecovery
import su.kidoz.jetaprog.app.ui.agent.TemplateEditor
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme

@Composable
internal fun WorkspaceAutomationSpecimen() {
    val example =
        WorkflowTemplate(
            "Fix bug",
            "Reproduce the bug and add a regression test.",
            checks = "./gradlew test",
            automatic = true,
        )
    var sample by remember { mutableStateOf(WorkspaceRecovery(templates = listOf(example))) }
    TemplateEditor(sample, { old, next ->
        sample = sample.copy(templates = sample.templates.filterNot { it == old } + listOfNotNull(next))
    })
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun WorkspaceAutomationPreview() {
    JetaProgTheme { WorkspaceAutomationSpecimen() }
}
