package su.kidoz.jetaprog.app.viewmodel

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.acp.protocol.AcpConnection
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.app.agent.MAX_IMAGE_ATTACHMENTS_PER_MESSAGE
import su.kidoz.jetaprog.app.agent.MAX_IMAGE_ATTACHMENT_BYTES
import su.kidoz.jetaprog.app.agent.decodeImageThumbnail
import su.kidoz.jetaprog.app.agent.encodeImageAttachment
import su.kidoz.jetaprog.app.agent.formatImageByteSize
import su.kidoz.jetaprog.app.agent.mimeTypeForImageFile
import su.kidoz.jetaprog.app.agent.normalizeImageMimeType
import su.kidoz.jetaprog.app.agent.readImageAttachmentFile
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How long teardown waits for the IDE's off-thread client shutdown before it gives up on waiting. */
private const val SHUTDOWN_TIMEOUT_SECONDS = 10L

private class ImagePromptTransport(
    private val imageSupported: Boolean,
) : AcpTransport {
    val inbound = Channel<String>(Channel.UNLIMITED)
    val sentPrompts = mutableListOf<JsonArray>()
    override val incoming: Flow<String> = inbound.receiveAsFlow()

    // `dispose` closes each connection on an IO thread, and that close reads the Main dispatcher.
    // Teardown calls `awaitClosed` to wait for it before swapping that dispatcher out.
    private val opened = AtomicInteger()
    private val closures = Semaphore(0)

    override suspend fun send(line: String) {
        val request = AcpConnection.defaultJson.parseToJsonElement(line).jsonObject
        val id = request["id"] ?: return
        when (request.getValue("method").jsonPrimitive.content) {
            "initialize" -> {
                opened.incrementAndGet()
                inbound.send(
                    """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":false,"promptCapabilities":{"image":$imageSupported,"embeddedContext":false}}}}""",
                )
            }

            "session/new" -> {
                inbound.send("""{"jsonrpc":"2.0","id":$id,"result":{"sessionId":"s1"}}""")
            }

            "session/prompt" -> {
                val promptBlocks =
                    request
                        .getValue("params")
                        .jsonObject
                        .getValue("prompt")
                        .jsonArray
                sentPrompts += promptBlocks
                inbound.send("""{"jsonrpc":"2.0","id":$id,"result":{"stopReason":"end_turn"}}""")
            }
        }
    }

    /**
     * Blocks until the IDE has closed every connection it opened here, for at most
     * [SHUTDOWN_TIMEOUT_SECONDS]. Returns at once when no connection was opened.
     */
    fun awaitClosed() {
        // The outcome is dropped on purpose: a timeout only keeps teardown from hanging.
        closures.tryAcquire(opened.get(), SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    override suspend fun close() {
        inbound.close()
        closures.release()
    }
}

/** Covers image encoding/validation helpers and ACP `ContentBlock.Image` ViewModel dispatch. */
@OptIn(ExperimentalCoroutinesApi::class, InternalComposeUiApi::class)
class AgentImageAttachmentTest {
    private val fileSystem = mockk<FileSystem>()
    private val files = mutableMapOf<String, String>()
    private val viewModels = mutableListOf<AgentSessionViewModel>()
    private val transports = mutableListOf<ImagePromptTransport>()
    private val tempDir: File = Files.createTempDirectory("agent-image-test").toFile()

    @BeforeTest
    fun setUp() {
        // Headless agent tests can decode attachments before a Compose window exists.
        registerSkikoComposeImplementation()
        Dispatchers.setMain(StandardTestDispatcher())
        coEvery { fileSystem.exists(any()) } answers
            { files.containsKey(firstArg()) || firstArg<String>().endsWith("agent-history") }
        coEvery { fileSystem.createDirectory(any()) } returns Result.success(Unit)
        coEvery { fileSystem.readText(any(), any()) } answers { Result.success(files.getValue(firstArg())) }
        coEvery { fileSystem.writeText(any(), any(), any()) } answers {
            files[firstArg()] = secondArg()
            Result.success(Unit)
        }
        coEvery { fileSystem.listDirectory(any()) } answers {
            val directory = firstArg<String>()
            Result.success(
                files.keys.filter { it.startsWith("$directory/") }.map { path ->
                    FileEntry(path.substringAfterLast('/'), path, false, true, false, 0, 0, false)
                },
            )
        }
    }

    @AfterTest
    fun tearDown() {
        viewModels.forEach { it.dispose() }
        // `dispose` hands the client's close to an IO thread and returns at once. That close reads the
        // Main dispatcher, so wait for it before the next line swaps the dispatcher out.
        transports.forEach { it.awaitClosed() }
        Dispatchers.resetMain()
        clearSkikoComposeImplementation()
        tempDir.deleteRecursively()
    }

    @Test
    fun imageHelpersValidateMimeTypeSizeAndThumbnailDecoding() {
        assertEquals("image/jpeg", normalizeImageMimeType("IMAGE/JPG"))
        assertEquals("image/png", mimeTypeForImageFile("capture.PNG"))
        assertNull(mimeTypeForImageFile("notes.txt"))
        assertEquals("512 B", formatImageByteSize(512))
        assertEquals("42 KB", formatImageByteSize(42 * 1024))
        assertEquals("1.5 MB", formatImageByteSize(1536 * 1024))

        val pngBytes = samplePngBytes()
        val encoded = encodeImageAttachment("i1", "ui.png", "image/png", pngBytes).getOrThrow()
        assertEquals("ui.png", encoded.label)
        assertEquals("image/png", encoded.mimeType)
        assertEquals(pngBytes.size, encoded.byteSize)
        assertNotNull(decodeImageThumbnail(encoded.base64Data))

        assertTrue(encodeImageAttachment("i2", "empty.png", "image/png", ByteArray(0)).isFailure)
        assertTrue(encodeImageAttachment("i3", "bad.svg", "image/svg+xml", pngBytes).isFailure)
        assertTrue(
            encodeImageAttachment("i4", "huge.png", "image/png", ByteArray(MAX_IMAGE_ATTACHMENT_BYTES + 1)).isFailure,
        )

        val pngFile = File(tempDir, "bug.png").apply { writeBytes(pngBytes) }
        val loaded = readImageAttachmentFile(pngFile).getOrThrow()
        assertEquals("bug.png", loaded.label)
        val txtFile = File(tempDir, "notes.txt").apply { writeText("hello") }
        assertTrue(readImageAttachmentFile(txtFile).isFailure)
    }

    @Test
    fun thumbnailBoundsTheLongEdgeWithoutUpscalingOrChangingTheAttachment() {
        val raster = BufferedImage(1024, 576, BufferedImage.TYPE_INT_ARGB)
        val graphics = raster.createGraphics()
        try {
            graphics.color = java.awt.Color.RED
            graphics.fillRect(0, 0, raster.width / 2, raster.height)
        } finally {
            graphics.dispose()
        }
        val bytes =
            ByteArrayOutputStream().use { out ->
                ImageIO.write(raster, "png", out)
                out.toByteArray()
            }
        val image = encodeImageAttachment("large", "wide.png", "image/png", bytes).getOrThrow()
        val preview = assertNotNull(decodeImageThumbnail(image.base64Data))
        assertEquals(128, preview.width)
        assertEquals(72, preview.height)
        val pixels = preview.toPixelMap()
        assertEquals(1f, pixels[2, 2].red)
        assertEquals(0f, pixels[100, 2].alpha)
        assertTrue(bytes.contentEquals(Base64.getDecoder().decode(image.base64Data)))

        val tiny = assertNotNull(decodeImageThumbnail(Base64.getEncoder().encodeToString(samplePngBytes())))
        assertEquals(4, tiny.width)
        assertEquals(4, tiny.height)
        assertNull(decodeImageThumbnail("invalid!"))
        assertNull(decodeImageThumbnail(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))))
    }

    @Test
    fun capabilityGateRefusesImagesWhenAgentDoesNotAdvertiseSupport() =
        runTest {
            val transport = ImagePromptTransport(imageSupported = false)
            val vm = createViewModel(transport)
            vm.dispatch(AgentIntent.EnsureConnected)
            runCurrent()

            assertFalse(vm.state.value.imageAttachmentsSupported)
            val b64 = Base64.getEncoder().encodeToString(samplePngBytes())
            vm.dispatch(AgentIntent.AttachImage("shot.png", "image/png", b64, 68))
            runCurrent()

            assertTrue(
                vm.state.value.composerImages
                    .isEmpty(),
            )
            assertTrue(
                vm.state.value.error
                    .orEmpty()
                    .contains("does not support image attachments"),
            )
        }

    @Test
    fun attachingAnImageLeavesAnUnrelatedErrorVisible() =
        runTest {
            val transport = ImagePromptTransport(imageSupported = true)
            val vm = createViewModel(transport)
            vm.dispatch(AgentIntent.EnsureConnected)
            runCurrent()

            // A failure the user has not yet seen, unrelated to images.
            val unread = "Revert blocked: this file has unsaved editor changes."
            vm.dispatch(AgentIntent.ReportImageError(unread))
            runCurrent()
            assertEquals(unread, vm.state.value.error)

            val pngBytes = samplePngBytes()
            vm.dispatch(
                AgentIntent.AttachImage(
                    "shot.png",
                    "image/png",
                    Base64.getEncoder().encodeToString(pngBytes),
                    pngBytes.size,
                ),
            )
            runCurrent()

            // The image attaches, and the earlier error stays on screen.
            assertEquals(1, vm.state.value.composerImages.size)
            assertEquals(unread, vm.state.value.error)
        }

    @Test
    fun sendsTextAndImageBlocksAndImageOnlyPromptsWhenSupported() =
        runTest {
            val transport = ImagePromptTransport(imageSupported = true)
            val vm = createViewModel(transport)
            vm.dispatch(AgentIntent.EnsureConnected)
            runCurrent()

            assertTrue(vm.state.value.imageAttachmentsSupported)
            assertTrue(
                vm.state.value.capabilitySummary
                    .any { it.contains("images") },
            )

            val pngBytes = samplePngBytes()
            val b64 = Base64.getEncoder().encodeToString(pngBytes)

            // Attach an image and enforce the per-message limit.
            repeat(MAX_IMAGE_ATTACHMENTS_PER_MESSAGE) { idx ->
                vm.dispatch(AgentIntent.AttachImage("shot-$idx.png", "image/png", b64, pngBytes.size))
            }
            runCurrent()
            assertEquals(MAX_IMAGE_ATTACHMENTS_PER_MESSAGE, vm.state.value.composerImages.size)

            vm.dispatch(AgentIntent.AttachImage("overflow.png", "image/png", b64, pngBytes.size))
            runCurrent()
            assertEquals(MAX_IMAGE_ATTACHMENTS_PER_MESSAGE, vm.state.value.composerImages.size)
            assertTrue(
                vm.state.value.error
                    .orEmpty()
                    .contains("up to $MAX_IMAGE_ATTACHMENTS_PER_MESSAGE"),
            )

            // Remove three so one image remains with the prompt.
            vm.state.value.composerImages.drop(1).forEach { img ->
                vm.dispatch(AgentIntent.RemoveImage(img.id))
            }
            runCurrent()
            assertEquals(1, vm.state.value.composerImages.size)

            vm.dispatch(AgentIntent.SetComposerInput("Fix the header alignment"))
            vm.dispatch(AgentIntent.Send("Fix the header alignment"))
            runCurrent()

            assertTrue(
                vm.state.value.composerImages
                    .isEmpty(),
            )
            assertEquals(1, transport.sentPrompts.size)
            val firstBlocks = transport.sentPrompts[0]
            assertEquals(2, firstBlocks.size)
            assertEquals(
                "text",
                firstBlocks[0]
                    .jsonObject
                    .getValue("type")
                    .jsonPrimitive.content,
            )
            assertEquals(
                "image",
                firstBlocks[1]
                    .jsonObject
                    .getValue("type")
                    .jsonPrimitive.content,
            )
            assertEquals(
                "image/png",
                firstBlocks[1]
                    .jsonObject
                    .getValue("mimeType")
                    .jsonPrimitive.content,
            )
            assertEquals(
                b64,
                firstBlocks[1]
                    .jsonObject
                    .getValue("data")
                    .jsonPrimitive.content,
            )

            val firstUserTurn =
                vm.state.value.turns
                    .filterIsInstance<Turn.User>()
                    .first()
            assertTrue("shot-0.png" in firstUserTurn.context)

            // Image-only submission sends the image block without requiring typed text.
            vm.dispatch(AgentIntent.AttachImage("only.png", "image/png", b64, pngBytes.size))
            runCurrent()
            vm.dispatch(AgentIntent.Send(""))
            runCurrent()

            assertEquals(2, transport.sentPrompts.size)
            val secondBlocks = transport.sentPrompts[1]
            assertEquals(1, secondBlocks.size)
            assertEquals(
                "image",
                secondBlocks[0]
                    .jsonObject
                    .getValue("type")
                    .jsonPrimitive.content,
            )
            val secondUserTurn =
                vm.state.value.turns
                    .filterIsInstance<Turn.User>()
                    .last()
            assertEquals("Attached image", secondUserTurn.text)
            assertTrue("only.png" in secondUserTurn.context)
        }

    private fun createViewModel(transport: ImagePromptTransport): AgentSessionViewModel =
        AgentSessionViewModel(
            projectPath = "/project",
            fileSystem = fileSystem,
            transportFactory = { transport },
        ).also {
            viewModels += it
            transports += transport
        }

    private fun samplePngBytes(): ByteArray {
        val img = BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB)
        return ByteArrayOutputStream().use { out ->
            ImageIO.write(img, "png", out)
            out.toByteArray()
        }
    }
}
