package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertEquals

/** Tall enough for every item of the bar. */
private val BAR_HEIGHT: Dp = 480.dp

/** The activity bar's badges: a count on each item whose tool window holds something new. */
@OptIn(ExperimentalTestApi::class)
class ActivityBarUiTest {
    @Test
    fun aBadgedItemShowsItsCountAndStillSelects() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val clicks = mutableListOf<ActivityBarItem>()
                setContent {
                    Bar(
                        selected = ActivityBarItem.PROJECT,
                        clicks = clicks,
                        dark = dark,
                        // A session that waits for the user, and one that merely finished.
                        badges =
                            mapOf(
                                ActivityBarItem.AGENT to ActivityBadge(count = 2, warning = true),
                                ActivityBarItem.VCS to ActivityBadge(count = 1),
                            ),
                    )
                }

                // The count is published with the item, as text and for assistive technology.
                onNodeWithContentDescription("AI Agent").assert(countIs("2"))
                onNodeWithText("2").assertIsDisplayed()
                onNodeWithText("1").assertIsDisplayed()
                onNodeWithContentDescription(
                    "Project",
                ).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
                onRoot().saveUiArtifacts("activity-bar-badges-${if (dark) "dark" else "light"}")

                onNodeWithContentDescription("AI Agent").performClick()
                assertEquals(listOf(ActivityBarItem.AGENT), clicks)
            }
        }
    }

    @Test
    fun anItemWithNothingNewCarriesNoBadge() {
        runComposeUiTest {
            setContent {
                Bar(
                    selected = null,
                    clicks = mutableListOf(),
                    dark = true,
                    badges =
                        mapOf(
                            ActivityBarItem.AGENT to ActivityBadge(count = 0),
                            ActivityBarItem.VCS to ActivityBadge(count = -1),
                        ),
                )
            }

            onNodeWithContentDescription(
                "AI Agent",
            ).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
            onNodeWithText("0").assertDoesNotExist()
        }
    }

    @Composable
    private fun Bar(
        selected: ActivityBarItem?,
        clicks: MutableList<ActivityBarItem>,
        dark: Boolean,
        badges: Map<ActivityBarItem, ActivityBadge>,
    ) {
        JetaProgTheme(darkTheme = dark) {
            Box(
                modifier =
                    Modifier
                        .size(Dimensions.activityBarWidth.dp, BAR_HEIGHT)
                        .background(LocalIntelliJColors.current.background),
            ) {
                ActivityBar(selectedItem = selected, onItemClick = { clicks += it }, badges = badges)
            }
        }
    }

    private companion object {
        fun countIs(count: String): SemanticsMatcher =
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, count)
    }
}
