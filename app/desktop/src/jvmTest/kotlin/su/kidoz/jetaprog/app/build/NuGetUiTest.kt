package su.kidoz.jetaprog.app.build

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.NuGetHit
import su.kidoz.jetaprog.build.dotnet.NuGetPolicy
import su.kidoz.jetaprog.build.dotnet.PackageReference
import su.kidoz.jetaprog.build.dotnet.nuGetChange
import kotlin.test.Test
import kotlin.test.assertEquals

internal fun packageFixture(): DotNetWorkspace {
    val web =
        DotNetTarget(
            "/repo/Web.csproj",
            "net10.0",
            true,
            false,
            "Web",
            "14.0",
            packages = listOf(PackageReference("Serilog", "4.0.0")),
            nuGet = NuGetPolicy(true, "/repo/Directory.Packages.props", mapOf("serilog" to "4.0.0")),
        )
    return DotNetWorkspace(
        entry = "/repo/Shop.slnx",
        targets = listOf(web, web.copy(path = "/repo/Worker.csproj")),
        evaluated = true,
    )
}

@OptIn(ExperimentalTestApi::class)
class NuGetUiTest {
    @Test
    fun reviewShowsSharedScopeBeforeConfirmation() =
        runComposeUiTest {
            val workspace = packageFixture()
            val project = workspace.targets.first().path
            val dark = mutableStateOf(true)
            val state = mutableStateOf(NuGetState(visible = true, project = project))
            val events = mutableListOf<NuGetIntent>()
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    Box(Modifier.width(Dimensions.dialogFilePickerWidth.dp)) {
                        NuGetPanel("/repo", workspace, state.value) { events.add(it) }
                    }
                }
            }
            onNodeWithText("Installed · 1").assertIsDisplayed()
            onNodeWithContentDescription("Package search").performTextReplacement("Seri")
            assertEquals(NuGetIntent.Query("Seri"), events.last())
            state.value = state.value.copy(term = "Seri")
            onNodeWithText("Include prerelease").performClick()
            assertEquals(NuGetIntent.Prerelease(true), events.last())
            onNodeWithText("Search").performClick()
            assertEquals(NuGetIntent.Search(), events.last())
            state.value = state.value.copy(results = listOf(NuGetHit("Serilog", "4.2.0", "Local")))
            onNodeWithText("Serilog").performClick()
            assertEquals(NuGetIntent.Select("Serilog", "4.2.0"), events.last())
            state.value = state.value.copy(selected = "Serilog", version = "4.2.0")
            onNodeWithText("Versions").performClick()
            assertEquals(NuGetIntent.Search(exact = true), events.last())
            onRoot().saveUiArtifacts("nuget-dark")
            onNodeWithText("Update").performClick()
            assertEquals(NuGetIntent.Review(false), events.last())
            dark.value = false
            state.value = state.value.copy(review = workspace.nuGetChange(project, "Serilog", "4.2.0"))
            onNodeWithText("/repo/Worker.csproj").assertIsDisplayed()
            onNodeWithText("/repo/Directory.Packages.props").assertIsDisplayed()
            onRoot().saveUiArtifacts("nuget-light")
            onNodeWithText("Back").performClick()
            assertEquals(NuGetIntent.CancelReview, events.last())
            onNodeWithText("Confirm update").performClick()
            assertEquals(NuGetIntent.Apply, events.last())
        }
}
