package su.kidoz.jetaprog.app.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import su.kidoz.jetaprog.app.agent.GitHubPull
import su.kidoz.jetaprog.app.agent.PullCheck
import su.kidoz.jetaprog.app.agent.PullCheckout
import su.kidoz.jetaprog.app.agent.PullReport
import su.kidoz.jetaprog.app.agent.PullState
import su.kidoz.jetaprog.app.ui.agent.GitHubPullDialog
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme

@Composable
internal fun GitHubPullSpecimen() {
    val checkout = PullCheckout("/shop/postal", "example/shop", "fix/postal", "ac8d5120")
    val pull =
        GitHubPull(
            45,
            "Allow empty postal codes",
            "https://github.com/example/shop/pull/45",
            "OPEN",
            checkout.branch,
            checkout.sha,
            "main",
            false,
            statusCheckRollup =
                listOf(
                    PullCheck("Build", conclusion = "SUCCESS"),
                    PullCheck("Tests", conclusion = "FAILURE"),
                ),
        )
    var visible by remember { mutableStateOf(true) }
    var watching by remember { mutableStateOf(false) }
    if (visible) {
        GitHubPullDialog(
            PullState(PullReport(checkout, "main", pull), watching = watching),
            checkout.path,
            false,
            {},
            { watching = it },
            { visible = false },
            { visible = false },
        )
    } else {
        IntelliJButton("GitHub Pull Requests", { visible = true })
    }
}

@Suppress("UnusedPrivateMember")
@Preview
@Composable
private fun GitHubPullPreview() {
    JetaProgTheme { GitHubPullSpecimen() }
}
