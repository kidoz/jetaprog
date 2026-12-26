package su.kidoz.jetaprog.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import su.kidoz.jetaprog.app.ui.editor.ImageViewport
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.search.TextSearchQuery

/** Positions survive a hidden panel without retaining its composition or document contents. */
internal class WorkspaceViewports {
    class Editor(
        val x: Int,
        val y: Int,
    )

    class Terminal(
        val line: Int,
        val lineId: Long?,
        val offset: Int,
        val x: Int,
        val following: Boolean,
    )

    class Search(
        val query: TextSearchQuery,
    ) {
        val collapsed = mutableStateMapOf<String, Boolean>()
        var line = 0
        var offset = 0
    }

    val browser = BrowserHistory()
    val editors = mutableMapOf<DocumentUri, Editor>()
    val images = mutableMapOf<DocumentUri, ImageViewport>()
    var lastCaretSync: Long? = null

    data class DiffKey(
        val path: String,
        val staged: Boolean?,
        val commit: String?,
        val root: String = "",
    )

    class DiffPosition(
        val aligned: Int,
        val unified: Int,
        val offset: Int,
    )

    var unifiedDiff by mutableStateOf(false)
    val diffPositions = LinkedHashMap<DiffKey, DiffPosition>()

    val terminals = mutableMapOf<Int, Terminal>()
    var search: Search? = null
    var replaceMode by mutableStateOf(false)
}

private val LocalViewports = staticCompositionLocalOf<WorkspaceViewports?> { null }

@Composable
internal fun WorkspaceViewportHost(
    session: Any,
    content: @Composable () -> Unit,
) {
    key(session) {
        val viewports = remember { WorkspaceViewports() }
        CompositionLocalProvider(LocalViewports provides viewports, content = content)
    }
}

@Composable
internal fun rememberWorkspaceViewports(): WorkspaceViewports =
    LocalViewports.current ?: remember { WorkspaceViewports() }
