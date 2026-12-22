package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.style.TextDecoration
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.syntax.Diagnostic
import su.kidoz.jetaprog.editor.syntax.dockerfile.DockerfileLexer
import su.kidoz.jetaprog.editor.syntax.dockerfile.DockerfileSyntax
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

@OptIn(ExperimentalTestApi::class)
class DockerfileRenderingUiTest {
    @Test
    fun rendersInstructionsAndHeredocTextDistinctlyInBothThemes() =
        runComposeUiTest {
            val text =
                "# syntax=docker/dockerfile:1\n" +
                    "ARG TAG=3.21\nFROM alpine:\${TAG} AS build\n\n" +
                    "# Generate a sample file\nCOPY <<'END' /sample.txt\nFROM is literal here\nEND\n\n" +
                    "FROM scratch\nCOPI --from=build /sample.txt /sample.txt\nCMD [\"cat\", \"/sample.txt\"]"
            val issue = DockerfileSyntax.validate(text.lines()).single()
            val file =
                EditorState(
                    activeDocumentUri = DocumentUri.file("/w/Dockerfile"),
                    languageId = LanguageId.DOCKERFILE,
                    content = text,
                    tokens = DockerfileLexer().tokenize(text),
                    diagnostics = listOf(Diagnostic(issue.range, issue.message, DiagnosticSeverity.ERROR)),
                )
            val dark = mutableStateOf(true)
            setContent { JetaProgTheme(darkTheme = dark.value) { CodeEditor(state = file, onContentChange = {}) } }
            for (theme in listOf("dark", "light")) {
                runOnIdle { dark.value = theme == "dark" }
                val displayed = displayedEditorText()
                assertEquals(text, displayed.text)

                fun colorAt(index: Int) =
                    displayed.spanStyles
                        .first { index in it.start until it.end }
                        .item.color
                val keyword = colorAt(text.indexOf("FROM"))
                assertEquals(keyword, colorAt(text.lastIndexOf("FROM")))
                assertNotEquals(keyword, colorAt(text.indexOf("FROM is literal")))
                val error = displayed.spanStyles.single { it.item.textDecoration == TextDecoration.Underline }
                assertEquals("COPI", text.substring(error.start, error.end))
                onRoot().saveUiArtifacts("dockerfile-$theme")
            }
        }
}
