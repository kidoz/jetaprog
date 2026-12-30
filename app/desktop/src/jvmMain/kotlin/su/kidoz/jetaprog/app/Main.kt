package su.kidoz.jetaprog.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.database.rememberDatabasePassword
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeymapManager
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.keymap.ShortcutSequence
import su.kidoz.jetaprog.app.mcp.MCP_STDIO_FLAG
import su.kidoz.jetaprog.app.mcp.runMcpBridge
import su.kidoz.jetaprog.app.ui.LocalSystemAttention
import su.kidoz.jetaprog.app.ui.MainScreen
import su.kidoz.jetaprog.app.ui.OpenProjectDialog
import su.kidoz.jetaprog.app.ui.PendingProjectDialog
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.rememberJetaProgIcon
import su.kidoz.jetaprog.app.ui.debug.isWatchShortcut
import su.kidoz.jetaprog.app.ui.dialogs.LocalModalFocus
import su.kidoz.jetaprog.app.ui.dialogs.ModalFocusStack
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalAppearance
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.platform.attention.JvmSystemAttention
import su.kidoz.jetaprog.settings.model.Theme
import su.kidoz.jetaprog.settings.window.WindowBounds
import su.kidoz.jetaprog.settings.window.WindowStateStore
import java.awt.Cursor
import java.awt.Desktop
import java.awt.Window
import java.io.File
import kotlin.math.roundToInt

/**
 * Main entry point for the JetaProg IDE desktop application.
 */
public fun main(args: Array<String>) {
    // Direct IDE launches bypass Gradle JVM arguments. IntelliJ caches the flag on first use.
    System.setProperty("ide.can.use.coroutines.fork", "false")
    if (args.firstOrNull() == MCP_STDIO_FLAG) {
        runMcpBridge(args.getOrNull(1) ?: ".")
        return
    }
    if (args.firstOrNull() == "--remember-mcp-password") {
        rememberDatabasePassword(args)
        return
    }
    val project = startupProject(args)
    application {
        val windows = remember { ProjectWindows(project) }
        DesktopWindows(windows, onLastClose = ::exitApplication)
    }
}

/** Only open an explicit directory. Platform launch arguments must not select a workspace. */
internal fun startupProject(args: Array<String>): String? {
    if (args.firstOrNull() != "--open-project") return null
    require(args.size == 2 && args[1].isNotBlank()) { "Expected --open-project <directory>" }
    val project = File(args[1]).canonicalFile
    require(project.isDirectory) { "Project directory unavailable: $project" }
    return project.path
}

@Composable
internal fun DesktopWindows(
    windows: ProjectWindows,
    onLastClose: () -> Unit,
) {
    DesktopAutoSave(windows)
    val desktopScope = rememberCoroutineScope()
    DisposableEffect(windows) {
        val desktop =
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().takeIf { it.isSupported(Desktop.Action.APP_QUIT_HANDLER) }
            } else {
                null
            }
        desktop?.setQuitHandler { _, response ->
            // The OS must not terminate the process while a project is waiting for a decision.
            response.cancelQuit()
            desktopScope.launch { windows.requestQuit() }
        }
        onDispose { desktop?.setQuitHandler(null) }
    }
    val entries = windowEntries(windows.open)
    if (DefaultKeymap.isMac && entries.isNotEmpty()) DockMenu(windows, entries)
    WindowLifecycle(windows, onLastClose) { projectWindow, windowState ->
        // Quit can continue in another window after this one leaves the composition.
        IdeWindow(projectWindow, windowState, desktopScope, entries)
    }
}

/** Window disposal and the last-close effect share the desktop composition and its lifetime. */
@Composable
internal fun WindowLifecycle(
    windows: ProjectWindows,
    onLastClose: () -> Unit,
    content: @Composable (ProjectWindows.ProjectWindow, WindowState) -> Unit,
) {
    // Only shutdown work belongs here. Session cancellation can itself need the AWT event thread.
    val cleanup = rememberCoroutineScope()
    windows.open.forEach { projectWindow ->
        key(projectWindow) {
            val app = projectWindow.app
            val store = app.windowStateStore
            // Restore before the window is shown so it doesn't jump on the first frame.
            val restored = remember { if (windows.open.size == 1) restoreMainWindowBounds(store) else null }
            val state = rememberMainWindowState(restored)
            DisposableEffect(projectWindow) {
                onDispose {
                    projectWindow.focus = {}
                    cleanup.launch { app.shutdown() }
                }
            }
            PersistWindowState(state, restored, store, cleanup)
            content(projectWindow, state)
        }
    }
    if (windows.open.isEmpty()) {
        LaunchedEffect(Unit) {
            // Compose disposes the removed windows before starting this effect.
            cleanup.coroutineContext.job.children
                .toList()
                .joinAll()
            onLastClose()
        }
    }
}

@Composable
private fun IdeWindow(
    projectWindow: ProjectWindows.ProjectWindow,
    windowState: WindowState,
    transitionScope: CoroutineScope,
    entries: List<WindowEntry>,
) {
    val lastWindow = entries.size == 1
    val app = projectWindow.app
    val modals = remember { ModalFocusStack() }
    val iconPainter = rememberJetaProgIcon()

    val pendingTransition by app.pendingProjectTransition.collectAsState()
    // The stored appearance setting picks the palette, from the first frame on; SYSTEM follows the OS.
    val appearance by app.appearanceSettings.collectAsState(initial = app.currentAppearance)
    val darkTheme =
        when (appearance.theme) {
            Theme.DARK -> true
            Theme.LIGHT -> false
            Theme.SYSTEM -> isSystemInDarkTheme()
        }
    val requestExit: () -> Unit = {
        transitionScope.launch { app.requestExit(projectWindow::close) }
    }

    val handleShortcut: (KeyEvent) -> Boolean = { app.session.value?.handleKeyEvent(it, modals.isOpen) ?: false }
    val customFrame = DefaultKeymap.isMac
    Window(
        onCloseRequest = requestExit,
        title = windowTitle(app),
        state = windowState,
        icon = iconPainter,
        undecorated = customFrame,
        // Focused watches handle editing and reordering before global navigation shortcuts.
        onPreviewKeyEvent = {
            (!isWatchShortcut(it) || app.keymapManager.sequence.pending.value != null) && handleShortcut(it)
        },
        onKeyEvent = { isWatchShortcut(it) && handleShortcut(it) },
    ) {
        val focused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(focused) {
            if (focused) projectWindow.markFocused() else app.keymapManager.sequence.reset()
        }

        // Initialize the application (registers language providers, etc.)
        LaunchedEffect(Unit) {
            window.minimumSize = java.awt.Dimension(MIN_WINDOW_WIDTH, MIN_WINDOW_HEIGHT)
            projectWindow.focus = {
                windowState.isMinimized = false
                window.toFront()
                window.requestFocus()
            }
            projectWindow.initialize()
        }

        val displayDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalModalFocus provides modals,
            LocalKeymapManager provides app.keymapManager,
        ) {
            JetaProgTheme(darkTheme = darkTheme, uiScale = appearance.uiScale) {
                CompositionLocalProvider(LocalAppearance provides appearance) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = LocalIntelliJColors.current.background,
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            // What the system shows of the agent sessions while the user is in another program.
                            val systemAttention = remember(window) { JvmSystemAttention(window) }
                            Column(modifier = Modifier.fillMaxSize()) {
                                if (customFrame) {
                                    IdeTitleBar(
                                        app = app,
                                        onMinimize = { windowState.isMinimized = true },
                                        onToggleMaximize = { toggleMaximize(windowState) },
                                        onClose = requestExit,
                                    )
                                }
                                CompositionLocalProvider(
                                    LocalSystemAttention provides systemAttention,
                                    LocalWindowEntries provides entries,
                                ) {
                                    MainScreen(projectWindow)
                                }
                            }
                            ShortcutHint(app.keymapManager)
                            // Edge/corner handles that resize the undecorated window.
                            if (customFrame && windowState.placement == WindowPlacement.Floating) {
                                CompositionLocalProvider(
                                    LocalDensity provides displayDensity,
                                ) { WindowResizeHandles(window) }
                            }
                            projectWindow.choice?.let { path ->
                                OpenProjectDialog(
                                    path = path,
                                    onCurrent = { transitionScope.launch { projectWindow.chooseCurrent() } },
                                    onNew = projectWindow::chooseNew,
                                    onCancel = projectWindow::cancelChoice,
                                )
                            }
                            pendingTransition?.let { transition ->
                                PendingProjectDialog(
                                    projectWindow,
                                    transition,
                                    lastWindow || projectWindow.quitting,
                                    transitionScope,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun toggleMaximize(windowState: WindowState) {
    windowState.placement =
        if (windowState.placement == WindowPlacement.Maximized) {
            WindowPlacement.Floating
        } else {
            WindowPlacement.Maximized
        }
}

/** Leave room for code and Project without exceeding the first display. */
private val DEFAULT_WINDOW_SIZE by lazy {
    val screen = currentScreens().firstOrNull()
    DpSize(
        minOf(Dimensions.initialWidth, screen?.width ?: Dimensions.initialWidth).dp,
        minOf(Dimensions.initialHeight, screen?.height ?: Dimensions.initialHeight).dp,
    )
}

/** How long the window must stay unchanged before its bounds are stored. */
internal const val WINDOW_STATE_SETTLE_MILLIS = 1_000L

/** The stored bounds when they fit the connected displays; null opens the window with the default placement. */
private fun restoreMainWindowBounds(store: WindowStateStore): WindowBounds? =
    store.load()?.let { fitToScreens(it, currentScreens(), MIN_WINDOW_WIDTH, MIN_WINDOW_HEIGHT) }

/** The state to open the window with: the stored [restored] bounds, or Compose's default placement. */
@Composable
private fun rememberMainWindowState(restored: WindowBounds?): WindowState =
    rememberWindowState(
        placement = if (restored?.maximized == true) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = restored?.let { WindowPosition.Absolute(it.x.dp, it.y.dp) } ?: WindowPosition.PlatformDefault,
        size = restored?.let { DpSize(it.width.dp, it.height.dp) } ?: DEFAULT_WINDOW_SIZE,
    )

/**
 * Keeps [store] current with the window's restorable bounds: once the window has settled after
 * a change, and once more when the window goes away.
 *
 * @param restored The bounds the window opened with, which stand in for its floating bounds until it floats.
 */
@Composable
internal fun PersistWindowState(
    windowState: WindowState,
    restored: WindowBounds?,
    store: WindowStateStore,
    cleanup: CoroutineScope,
) {
    val tracker = remember { FloatingBoundsTracker(restored) }

    LaunchedEffect(windowState) {
        snapshotFlow { windowObservationOf(windowState) }
            .persistWhenSettled(tracker, WINDOW_STATE_SETTLE_MILLIS) { store.save(it) }
    }

    DisposableEffect(Unit) {
        onDispose {
            // The settled write is cancelled with the effect above, so record the final state here.
            tracker.record(windowObservationOf(windowState))?.let { bounds -> cleanup.launch { store.save(bounds) } }
        }
    }
}

/**
 * Custom macOS-style title bar: traffic-light window controls on the left and a
 * centered, dynamic document title. The whole bar is a drag handle for the window.
 */
@Composable
private fun FrameWindowScope.IdeTitleBar(
    app: JetaProgApplication,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
) {
    val title = windowTitle(app)
    WindowDraggableArea(
        modifier =
            Modifier.pointerInput(onToggleMaximize) {
                detectTapGestures(onDoubleTap = { onToggleMaximize() })
            },
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.titleBarHeight.dp)
                    .background(LocalIntelliJColors.current.toolWindowHeader),
        ) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(LocalIntelliJColors.current.background),
            )
            Row(
                modifier = Modifier.align(Alignment.CenterStart).padding(start = Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrafficLight(color = LocalIntelliJColors.current.windowCloseButton, label = "Close", onClick = onClose)
                TrafficLight(
                    color = LocalIntelliJColors.current.windowMinimizeButton,
                    label = "Minimize",
                    onClick = onMinimize,
                )
                TrafficLight(
                    color = LocalIntelliJColors.current.windowZoomButton,
                    label = "Zoom",
                    onClick = onToggleMaximize,
                )
            }
            Text(
                text = title,
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = (Dimensions.compactActionSize * 3 + Spacing.md).dp),
            )
        }
    }
}

/** A single 12dp macOS traffic-light button. */
@Composable
private fun TrafficLight(
    color: Color,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(Dimensions.compactActionSize.dp)
                .focusOutline()
                .semantics { contentDescription = label }
                .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(Dimensions.trafficLightDiameter.dp).background(color, CircleShape))
    }
}

/** Builds the window title: `project — file` when editing, otherwise a welcome label. */
@Composable
private fun windowTitle(app: JetaProgApplication): String {
    val session by app.session.collectAsState()
    val currentSession = session
    return if (currentSession == null) {
        val welcome by app.welcomeViewModel.state.collectAsState()
        val opening = welcome.opening
        if (opening != null && opening.failure == null) {
            "Opening ${File(opening.path).name.ifEmpty { opening.path }}…"
        } else {
            "JetaProg — Welcome"
        }
    } else {
        sessionTitle(currentSession)
    }
}

@Composable
private fun sessionTitle(session: ProjectSession): String {
    val editorState by session.editorViewModel.state.collectAsState()
    val project = File(session.projectPath).name
    val fileName = editorState.activeTab?.name
    return if (fileName != null) "$project — $fileName" else project
}

private const val RESIZE_BORDER = 5
private const val RESIZE_CORNER = 10
private const val MIN_WINDOW_WIDTH = 640
private const val MIN_WINDOW_HEIGHT = 420

/**
 * Overlays thin drag handles on the window's four edges and four corners so the
 * (undecorated) window can be resized, restoring the behavior native chrome gives.
 */
@Composable
private fun BoxScope.WindowResizeHandles(window: Window) {
    // Edges
    ResizeHandle(
        Modifier.align(Alignment.CenterStart).fillMaxHeight().width(RESIZE_BORDER.dp),
        Cursor.W_RESIZE_CURSOR,
    ) { dx, _ -> window.resizeWindow(left = true, dx = dx) }
    ResizeHandle(
        Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(RESIZE_BORDER.dp),
        Cursor.E_RESIZE_CURSOR,
    ) { dx, _ -> window.resizeWindow(right = true, dx = dx) }
    ResizeHandle(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(RESIZE_BORDER.dp),
        Cursor.N_RESIZE_CURSOR,
    ) { _, dy -> window.resizeWindow(top = true, dy = dy) }
    ResizeHandle(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(RESIZE_BORDER.dp),
        Cursor.S_RESIZE_CURSOR,
    ) { _, dy -> window.resizeWindow(bottom = true, dy = dy) }
    // Corners
    ResizeHandle(
        Modifier.align(Alignment.TopStart).size(RESIZE_CORNER.dp),
        Cursor.NW_RESIZE_CURSOR,
    ) { dx, dy -> window.resizeWindow(left = true, top = true, dx = dx, dy = dy) }
    ResizeHandle(
        Modifier.align(Alignment.TopEnd).size(RESIZE_CORNER.dp),
        Cursor.NE_RESIZE_CURSOR,
    ) { dx, dy -> window.resizeWindow(right = true, top = true, dx = dx, dy = dy) }
    ResizeHandle(
        Modifier.align(Alignment.BottomStart).size(RESIZE_CORNER.dp),
        Cursor.SW_RESIZE_CURSOR,
    ) { dx, dy -> window.resizeWindow(left = true, bottom = true, dx = dx, dy = dy) }
    ResizeHandle(
        Modifier.align(Alignment.BottomEnd).size(RESIZE_CORNER.dp),
        Cursor.SE_RESIZE_CURSOR,
    ) { dx, dy -> window.resizeWindow(right = true, bottom = true, dx = dx, dy = dy) }
}

@Composable
private fun ResizeHandle(
    modifier: Modifier,
    cursorType: Int,
    onDrag: (dx: Int, dy: Int) -> Unit,
) {
    Box(
        modifier =
            modifier
                .pointerHoverIcon(PointerIcon(Cursor(cursorType)))
                .pointerInput(Unit) {
                    detectDragGestures { _, dragAmount ->
                        onDrag(dragAmount.x.roundToInt(), dragAmount.y.roundToInt())
                    }
                },
    )
}

/** Adjusts this window's bounds (in screen pixels) for the dragged edge(s). */
private fun Window.resizeWindow(
    left: Boolean = false,
    top: Boolean = false,
    right: Boolean = false,
    bottom: Boolean = false,
    dx: Int = 0,
    dy: Int = 0,
) {
    val b = bounds
    var x = b.x
    var y = b.y
    var w = b.width
    var h = b.height
    if (right) w += dx
    if (bottom) h += dy
    if (left) {
        w -= dx
        x += dx
    }
    if (top) {
        h -= dy
        y += dy
    }
    if (w < MIN_WINDOW_WIDTH) {
        if (left) x -= MIN_WINDOW_WIDTH - w
        w = MIN_WINDOW_WIDTH
    }
    if (h < MIN_WINDOW_HEIGHT) {
        if (top) y -= MIN_WINDOW_HEIGHT - h
        h = MIN_WINDOW_HEIGHT
    }
    setBounds(x, y, w, h)
}

@Composable
private fun BoxScope.ShortcutHint(manager: KeymapManager) {
    val sequence = manager.sequence
    val pending by sequence.pending.collectAsState()
    val prefix = pending ?: return
    LaunchedEffect(prefix) {
        delay(ShortcutSequence.TIMEOUT_MS)
        if (sequence.pending.value == prefix) sequence.reset()
    }
    Text(
        "${prefix.first.toDisplayString(DefaultKeymap.isMac)}  ·  Press the second key or Esc to cancel",
        color = LocalIntelliJColors.current.textPrimary,
        fontSize = 12.sp,
        modifier =
            Modifier
                .align(Alignment.BottomCenter)
                .padding(Spacing.lg.dp)
                .popupChrome()
                .padding(Spacing.sm.dp),
    )
}
