package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers composer image attachment chips, `+` menu gating, and context inspector image previews. */
@OptIn(ExperimentalTestApi::class)
class AgentImageAttachmentUiTest {
    @Test
    fun replacingAnImageCannotDisplayThePreviousThumbnail() =
        runComposeUiTest {
            val data = mutableStateOf(Base64.getEncoder().encodeToString(sampleThumbnailPng()))
            val rendered = AtomicReference<ImageBitmap?>()
            setContent {
                val bitmap = rememberImageThumbnail(data.value)
                SideEffect { rendered.set(bitmap) }
            }
            waitUntil { rendered.get() != null }
            assertEquals(16, rendered.get()?.width)
            runOnIdle { data.value = "invalid!" }
            runOnIdle { assertNull(rendered.get()) }
        }

    @Test
    fun composerDisplaysImageChipsEnablesImageOnlySendAndMenusGateOnCapabilityInBothThemes() {
        val sampleBytes = sampleThumbnailPng()
        val sampleB64 = Base64.getEncoder().encodeToString(sampleBytes)
        val image =
            ComposerImageAttachment(
                id = "img-1",
                label = "layout-bug.png",
                mimeType = "image/png",
                base64Data = sampleB64,
                byteSize = sampleBytes.size,
            )

        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val intents = mutableListOf<AgentIntent>()
                val state =
                    mutableStateOf(
                        AgentUiState(
                            connection = AgentConnection.CONNECTED,
                            workspacePath = "/project",
                            imageAttachmentsSupported = true,
                            composerAttachments = listOf(ComposerAttachment("Reader.kt", "src/Reader.kt")),
                            composerImages = listOf(image),
                        ),
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(440.dp, 640.dp).background(LocalIntelliJColors.current.background)) {
                            AgentSurfaceContent(
                                state = state.value,
                                dispatch = { intent ->
                                    intents += intent
                                    if (intent is AgentIntent.RemoveImage) {
                                        state.value =
                                            state.value.copy(
                                                composerImages =
                                                    state.value.composerImages.filterNot { it.id == intent.id },
                                            )
                                    }
                                },
                                showRail = false,
                            )
                        }
                    }
                }
                // Image chip appears alongside file chips, Context shows combined count (2), and Send is enabled.
                onNodeWithText("layout-bug.png", substring = true).assertIsDisplayed()
                onNodeWithText("Context (2)").assertIsDisplayed()
                onNodeWithContentDescription("Send").assertIsEnabled()
                onRoot().saveUiArtifacts("agent-image-attachments-${if (dark) "dark" else "light"}")

                // Removing the image chip dispatches RemoveImage and drops the combined context count back to 1.
                onNodeWithContentDescription("Remove layout-bug.png").performClick()
                assertTrue(AgentIntent.RemoveImage("img-1") in intents)
                onNodeWithText("Context (1)").assertIsDisplayed()

                // `+` menu offers "Attach image…" when capability is true, and hides it when unsupported.
                onNodeWithContentDescription("Add context").performClick()
                onNodeWithText("Attach image…").assertIsDisplayed()
                runOnIdle { state.value = state.value.copy(imageAttachmentsSupported = false) }
                onNodeWithText("Attach image…").assertDoesNotExist()
            }
        }
    }

    @Test
    fun contextInspectorListsAndRemovesImageAttachments() =
        runComposeUiTest {
            val intents = mutableListOf<AgentIntent>()
            val sampleBytes = sampleThumbnailPng()
            val sampleB64 = Base64.getEncoder().encodeToString(sampleBytes)
            val image =
                ComposerImageAttachment(
                    id = "img-ctx",
                    label = "Clipboard image.png",
                    mimeType = "image/png",
                    base64Data = sampleB64,
                    byteSize = sampleBytes.size,
                )
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(480.dp, 640.dp).background(LocalIntelliJColors.current.background)) {
                        AgentContextInspectorContent(
                            state =
                                AgentUiState(
                                    workspacePath = "/project",
                                    imageAttachmentsSupported = true,
                                    composerAttachments = listOf(ComposerAttachment("Reader.kt", "src/Reader.kt")),
                                    composerImages = listOf(image),
                                ),
                            dispatch = { intents += it },
                        )
                    }
                }
            }
            onNodeWithText("Attachments (2)").assertIsDisplayed()
            onNodeWithText("Clipboard image.png").assertIsDisplayed()
            onNodeWithText("image/png", substring = true).assertIsDisplayed()
            onNodeWithContentDescription("Remove Clipboard image.png from context").performClick()
            assertTrue(AgentIntent.RemoveImage("img-ctx") in intents)
        }

    private fun sampleThumbnailPng(): ByteArray {
        val img = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = Color(0x35, 0x74, 0xF0)
        g.fillRect(0, 0, 16, 16)
        g.color = Color(0x9C, 0x5B, 0xF5)
        g.fillRect(4, 4, 8, 8)
        g.dispose()
        return ByteArrayOutputStream().use { out ->
            ImageIO.write(img, "png", out)
            out.toByteArray()
        }
    }
}
