package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RemoteChatUiTest {
    @Test
    fun sendsReviewsAndReconnects() =
        runDesktopComposeUiTest(460, 750) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            ChatFixture(scope).use { fixture ->
                val chat = fixture.model()
                try {
                    setContent {
                        val state by chat.state.collectAsState()
                        JetaProgTheme { RemoteChatPanel(fixture.host, state, chat::dispatch) }
                    }

                    fun awaitText(value: String) {
                        waitUntil(timeoutMillis = 15000) {
                            onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()
                        }
                    }
                    awaitText("Connect")
                    onNodeWithContentDescription("Remote ACP executable").performTextReplacement(fixture.adapter.path)
                    onNodeWithText("Connect").performClick()
                    awaitText("Send")
                    onNodeWithText("Send").assertIsNotEnabled()
                    onNodeWithContentDescription("Message remote agent").performTextReplacement("permission")
                    onNodeWithText("Send").performClick()
                    awaitText("Allow once")
                    onNodeWithText("Run tests").assertIsDisplayed()
                    onNodeWithText("Allow once").performClick()
                    awaitText("Send")
                    assertEquals(
                        "Reply once",
                        chat.state.value.lines
                            .last()
                            .text,
                    )
                    onNodeWithText("Disconnect").performClick()
                    awaitText("Reconnect")
                    onNodeWithText("Reconnect").performClick()
                    awaitText("Send")
                    assertEquals(1, fixture.events.count { it == "session/load" })
                    onNodeWithText("Disconnect").performClick()
                    awaitText("New chat")
                    onNodeWithText("New chat").performClick()
                    awaitText("Send")
                    assertEquals(0, chat.state.value.lines.size)
                } finally {
                    runBlocking { chat.shutdown() }
                    scope.cancel()
                }
            }
        }

    @Test
    fun approvalInCompactAndFullWidthPanels() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 405 else 760, 640) {
                val intents = mutableListOf<ChatIntent>()
                val state =
                    RemoteChatState(
                        status = ChatStatus.BUSY,
                        lines =
                            listOf(
                                ChatLine("You", "Run the shipping tests and summarize any failures."),
                                ChatLine("Agent", "I found the shipping tests in the shop module."),
                                ChatLine("Tool", "Inspect test targets · completed"),
                            ),
                        approval = ChatApproval("Run the shipping tests", "make test-shipping", "once"),
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        RemoteChatPanel(SshEndpoint("dev@studio", "/srv/shop"), state) { intents += it }
                    }
                }
                onNodeWithText("Allow once").assertIsDisplayed()
                onNodeWithText("Deny").assertIsDisplayed()
                onNodeWithText("Waiting for approval").assertIsDisplayed()
                onNodeWithText(ChatStatus.BUSY.label).assertDoesNotExist()
                onNodeWithText("/srv/shop").assertIsDisplayed()
                onRoot().saveUiArtifacts("remote-chat-$dark")
                onNodeWithText("Stop").assertIsDisplayed().performClick()
                assertEquals(listOf<ChatIntent>(ChatIntent.Stop), intents)
            }
        }
    }
}
