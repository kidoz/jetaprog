package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.net.HttpURLConnection
import java.net.URI
import javax.swing.text.MutableAttributeSet
import javax.swing.text.html.HTML
import javax.swing.text.html.HTMLEditorKit
import javax.swing.text.html.parser.ParserDelegator

private const val PAGE_LIMIT = 1024 * 1024
private const val PAGE_TIMEOUT = 8000

internal data class ReaderLine(
    val text: String,
    val href: String? = null,
    val heading: Boolean = false,
)

internal data class ReaderPage(
    val url: String,
    val lines: List<ReaderLine>,
)

/** Kept only in memory. Rendering or restoring a split never contacts a website. */
internal class BrowserHistory {
    var address by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    private var pages by mutableStateOf(emptyList<ReaderPage>())
    var index by mutableStateOf(-1)
        private set
    val current get() = pages.getOrNull(index)
    val canForward get() = index < pages.lastIndex

    fun select(position: Int) {
        address = pages.getOrNull(position)?.url ?: return
        index = position
        error = null
    }

    fun visit(page: ReaderPage) {
        pages = (pages.take(index + 1) + page).takeLast(10)
        select(pages.lastIndex)
    }
}

private fun webAddress(input: String): URI {
    val uri = URI(input.trim())
    require(uri.scheme?.lowercase() in listOf("https", "http") && uri.host != null && uri.userInfo == null) {
        "Enter an HTTP or HTTPS address without credentials."
    }
    return uri
}

internal suspend fun readPage(input: String): ReaderPage =
    withContext(Dispatchers.IO) {
        var uri = webAddress(input)
        repeat(5) {
            val connection = uri.toURL().openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = PAGE_TIMEOUT
                connection.readTimeout = PAGE_TIMEOUT
                connection.useCaches = false
                val code = connection.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val next = connection.getHeaderField("Location") ?: error("Missing redirect address.")
                    uri = webAddress(uri.resolve(next).toString())
                    return@repeat
                }
                check(code in 200..299) { "HTTP $code" }
                val type =
                    connection.contentType
                        .orEmpty()
                        .substringBefore(';')
                        .trim()
                        .lowercase()
                check(
                    type in listOf("text/html", "text/plain", "application/xhtml+xml"),
                ) { "Open this type externally." }
                val bytes = connection.inputStream.use { it.readNBytes(PAGE_LIMIT + 1) }
                check(bytes.size <= PAGE_LIMIT) { "Page exceeds 1 MiB. Open it externally." }
                val text = bytes.decodeToString()
                val lines = if (type == "text/plain") listOf(ReaderLine(text)) else parseReaderPage(uri, text)
                return@withContext ReaderPage(uri.toString(), lines)
            } finally {
                connection.disconnect()
            }
        }
        error("Too many redirects.")
    }

internal fun parseReaderPage(
    uri: URI,
    text: String,
): List<ReaderLine> {
    val lines = mutableListOf<ReaderLine>()
    val parser =
        object : HTMLEditorKit.ParserCallback() {
            var href: String? = null
            var heading = false
            var skip = false

            override fun handleStartTag(
                tag: HTML.Tag,
                attributes: MutableAttributeSet,
                pos: Int,
            ) {
                when (tag) {
                    HTML.Tag.SCRIPT, HTML.Tag.STYLE -> {
                        skip = true
                    }

                    HTML.Tag.TITLE, HTML.Tag.H1, HTML.Tag.H2, HTML.Tag.H3 -> {
                        heading = true
                    }

                    HTML.Tag.A -> {
                        val target = attributes.getAttribute(HTML.Attribute.HREF)?.toString() ?: return
                        href = runCatching { webAddress(uri.resolve(target).toString()).toString() }.getOrNull()
                    }
                }
            }

            override fun handleEndTag(
                tag: HTML.Tag,
                pos: Int,
            ) {
                when (tag) {
                    HTML.Tag.SCRIPT, HTML.Tag.STYLE -> skip = false
                    HTML.Tag.TITLE, HTML.Tag.H1, HTML.Tag.H2, HTML.Tag.H3 -> heading = false
                    HTML.Tag.A -> href = null
                }
            }

            override fun handleText(
                data: CharArray,
                pos: Int,
            ) {
                val value = data.concatToString().trim()
                if (!skip && value.isNotEmpty()) lines.add(ReaderLine(value, href, heading))
            }
        }
    ParserDelegator().parse(text.reader(), parser, true)
    return lines
}

@Composable
internal fun WorkspaceBrowser(history: BrowserHistory) {
    val colors = LocalIntelliJColors.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val scroll = rememberLazyListState()

    fun browse(address: String) {
        if (history.loading) return
        scope.launch {
            if (history.loading) return@launch
            history.loading = true
            history.error = null
            try {
                history.visit(readPage(address))
                scroll.scrollToItem(0)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                history.error = exception.message ?: "Page unavailable."
            } finally {
                history.loading = false
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJTextField(
            history.address,
            { history.address = it },
            label = "Web address",
            placeholder = "https://",
            inputModifier =
                Modifier.onPreviewKeyEvent {
                    if (it.key == Key.Enter && it.type == KeyEventType.KeyDown && history.address.isNotBlank()) {
                        browse(history.address)
                        true
                    } else {
                        false
                    }
                },
            enabled = !history.loading,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            IntelliJButton(
                "Back",
                onClick = { history.select(history.index - 1) },
                enabled = history.index > 0 && !history.loading,
            )
            IntelliJButton(
                "Forward",
                onClick = { history.select(history.index + 1) },
                enabled = history.canForward && !history.loading,
            )
            IntelliJButton(
                if (history.loading) "Loading…" else "Go",
                onClick = { browse(history.address) },
                enabled = history.address.isNotBlank() && !history.loading,
            )
            IntelliJButton("Open externally", onClick = {
                runCatching { uriHandler.openUri(webAddress(history.address).toString()) }
                    .onFailure { history.error = "Unable to open address." }
            }, enabled = history.address.isNotBlank())
        }
        history.error?.let { Text(it, color = colors.error) }
        val page = history.current
        if (page == null || page.lines.isEmpty()) {
            Text("Reader view shows text and links. Open interactive pages externally.", color = colors.textSecondary)
        } else {
            Text(page.url, color = colors.textSecondary, maxLines = 1)
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = scroll,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                items(page.lines) { line ->
                    if (line.href != null) {
                        IntelliJButton(line.text, onClick = { browse(line.href) }, enabled = !history.loading)
                    } else {
                        SelectionContainer {
                            val typography = MaterialTheme.typography
                            Text(
                                line.text,
                                color = colors.textPrimary,
                                style = if (line.heading) typography.titleMedium else typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}
