package su.kidoz.jetaprog.app.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ui.editor.CodeEditor
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.navigation.index.InMemorySymbolIndex
import su.kidoz.jetaprog.editor.navigation.index.SymbolExtractorRegistry
import su.kidoz.jetaprog.editor.navigation.index.SymbolIndexer
import su.kidoz.jetaprog.editor.state.EditorState
import java.awt.Canvas
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime
import java.awt.event.KeyEvent as AwtKeyEvent

/** Wall time through Compose idle, including dispatch and layout. Never assert a machine-specific latency. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
internal fun editorProbe(
    project: File,
    archive: File,
) = runComposeUiTest {
    val content = (1..300).joinToString("\n") { "line $it" }
    val model = mutableStateOf(EditorState(content = content))
    setContent {
        JetaProgTheme {
            Box(Modifier.size(600.dp, 300.dp)) {
                CodeEditor(
                    state = model.value,
                    onContentChange = {
                        model.value =
                            model.value.copy(content = it, documentVersion = model.value.documentVersion + 1)
                    },
                    onCursorMove = { model.value = model.value.copy(cursor = Cursor(it)) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
    val field = onNode(hasSetTextAction())
    field.requestFocus()
    val root = checkNotNull(field.fetchSemanticsNode().root)
    val canvas = Canvas()
    val times = mutableMapOf<String, MutableList<Long>>()

    fun sample(
        name: String,
        action: () -> Unit,
    ) {
        val duration =
            measureTime {
                action()
                waitForIdle()
            }
        times.getOrPut(name) { mutableListOf() }.add(duration.inWholeMicroseconds)
    }

    fun cycle() {
        sample("type") {
            runOnIdle {
                val event = AwtKeyEvent(canvas, AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, 'x')
                root
                    .sendKeyEvent(
                        KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = 'x'.code, nativeEvent = event),
                    )
            }
        }
        sample("move") { runOnIdle { root.sendKeyEvent(KeyEvent(Key.DirectionRight, KeyEventType.KeyDown)) } }
        sample("scroll") { onRoot().performMouseInput { click(Offset(594f, 200f)) } }
    }
    repeat(10) { cycle() }
    val scope = CoroutineScope(Dispatchers.IO)
    val registry =
        SymbolExtractorRegistry().apply {
            register(pythonSyntax)
            register(webSyntax)
        }
    val symbols = InMemorySymbolIndex()
    val scripts = ScriptIndex(scope, ScriptCache { archive })
    val service = WorkspaceSymbolIndexService(SymbolIndexer(symbols, registry)).also { it.scripts = scripts }
    try {
        for ((pass, enabled) in listOf(false, true, true, false).withIndex()) {
            times.clear()
            val session =
                SessionIndex(
                    scope,
                    scan = { service.indexWorkspace(project.path, publish = it) },
                    update = { service.indexProjectFile(project.path, it) },
                    clearIfIdle = { false },
                )
            val job = if (enabled) scope.launch { session.warm { false } } else null
            if (enabled) waitUntil(timeoutMillis = 5000) { symbols.fileCount > 0 }
            repeat(40) { cycle() }
            val indexed = symbols.fileCount
            val p95 = times.mapValues { it.value.sorted()[37] }
            println("INDEX_EDITOR pass=$pass enabled=$enabled files=$indexed p95Micros=$p95")
            if (job != null) {
                runBlocking { job.join() }
                assertEquals(2000, symbols.fileCount)
                symbols.clear()
                scripts.clear()
            }
        }
        assertEquals(170, model.value.content.count { it == 'x' })
        assertTrue(model.value.cursor.position.line > 0)
        assertTrue(field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > 0)
    } finally {
        scope.cancel()
        scripts.clear()
    }
}
