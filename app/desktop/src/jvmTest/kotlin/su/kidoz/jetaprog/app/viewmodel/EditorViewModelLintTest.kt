package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintEngine
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.LintProviderRegistry
import su.kidoz.jetaprog.lint.providers.DockerfileLintProvider
import su.kidoz.jetaprog.lint.providers.JsonLintProvider
import su.kidoz.jetaprog.lint.providers.MakefileLintProvider
import su.kidoz.jetaprog.lint.providers.XmlLintProvider
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.services.LintService
import su.kidoz.jetaprog.plugins.runtime.services.LintServiceImpl
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelLintTest {
    private val fileSystem = mockk<FileSystem>()
    private val settingsService = mockk<SettingsService>()
    private val lintService = mockk<LintService>()

    /** Stands in for plugins registering their lint rules after activation. */
    private val providerChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { fileSystem.readText(any(), any()) } returns Result.success("fun main() {}")
        // Keep virtual time from running save actions while checking the unsaved buffer.
        val settings = AllSettings(editor = EditorSettings(autoSave = false))
        every { settingsService.getCurrentSettings() } returns settings
        every { settingsService.settings } returns MutableStateFlow(settings)
        every { lintService.observeProviderChanges() } returns providerChanges
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun jsonHighlightsAndClearsSyntaxErrorsAfterAnEdit() =
        runTest {
            coEvery { fileSystem.readText(any(), any()) } returns Result.success("""{"a":1,}""")
            val engine = DefaultLintEngine()
            val registry = LintProviderRegistry(engine).apply { register(JsonLintProvider()) }
            val service = LintServiceImpl(engine, registry)
            service.setConfiguration(LintConfiguration(lintOnType = true, lintOnTypeDelayMs = 0))
            val editor = EditorViewModel(fileSystem, settingsService, lintService = service)
            try {
                editor.perform(EditorIntent.OpenFile("/p/data.json"))
                val state = editor.state.first { it.diagnostics.isNotEmpty() }
                assertEquals(TokenType.PROPERTY, state.tokens.tokenAt(1)?.type)
                val error = state.diagnostics.single()
                assertEquals("json/syntax", error.code)
                assertEquals(DiagnosticSeverity.ERROR, error.severity)
                assertEquals(TextRange(TextPosition(0, 6), TextPosition(0, 7)), error.range)
                editor.perform(EditorIntent.UpdateContent("""{"a":1}"""))
                editor.state.first { it.diagnostics.isEmpty() && it.workspaceDiagnostics.isEmpty() }
            } finally {
                editor.dispose()
            }
        }

    @Test
    fun dockerfileHighlightsAndClearsBothDiagnosticViewsAfterAnUnsavedEdit() = checkDockerfile(lintOnType = true)

    @Test
    fun dockerfileRechecksOnSaveByDefault() = checkDockerfile(lintOnType = false)

    private fun checkDockerfile(lintOnType: Boolean) =
        runTest {
            val broken = "FROM scratch\nCOPY <<'END' /example.txt\nCOPI is text here\nEND\nCOPI example.txt /backup.txt"
            coEvery { fileSystem.readText(any(), any()) } returns Result.success(broken)
            coEvery { fileSystem.writeText(any(), any(), any()) } returns Result.success(Unit)
            val engine = DefaultLintEngine()
            val registry = LintProviderRegistry(engine).apply { register(DockerfileLintProvider()) }
            val service = LintServiceImpl(engine, registry)
            if (lintOnType) service.setConfiguration(LintConfiguration(lintOnType = true, lintOnTypeDelayMs = 0))
            val editor = EditorViewModel(fileSystem, settingsService, lintService = service)
            try {
                editor.perform(EditorIntent.OpenFile("/p/Dockerfile"))
                val state = editor.state.first { it.diagnostics.isNotEmpty() }
                assertEquals(TokenType.KEYWORD, state.tokens.tokenAt(0)?.type)
                assertEquals(TokenType.STRING, state.tokens.tokenAt(broken.indexOf("COPI"))?.type)
                val error = state.diagnostics.single()
                assertEquals("dockerfile/syntax", error.code)
                assertEquals(TextRange(TextPosition(4, 0), TextPosition(4, 4)), error.range)
                assertEquals(error, state.workspaceDiagnostics.single().diagnostic)
                editor.perform(EditorIntent.UpdateContent(broken.replace("COPI example", "COPY example")))
                if (!lintOnType) editor.perform(EditorIntent.Save)
                editor.state.first { it.diagnostics.isEmpty() && it.workspaceDiagnostics.isEmpty() }
                coVerify(exactly = if (lintOnType) 0 else 1) { fileSystem.writeText(any(), any(), any()) }
            } finally {
                editor.dispose()
            }
        }

    @Test
    fun makefileHighlightsTheTargetAndClearsTheRecipeErrorAfterAnEdit() =
        runTest {
            val broken = "all:\n    @echo done"
            coEvery { fileSystem.readText(any(), any()) } returns Result.success(broken)
            val engine = DefaultLintEngine()
            val registry = LintProviderRegistry(engine).apply { register(MakefileLintProvider()) }
            val service = LintServiceImpl(engine, registry)
            service.setConfiguration(LintConfiguration(lintOnType = true, lintOnTypeDelayMs = 0))
            val editor = EditorViewModel(fileSystem, settingsService, lintService = service)
            try {
                editor.perform(EditorIntent.OpenFile("/p/Makefile"))
                val state = editor.state.first { it.diagnostics.isNotEmpty() }
                assertEquals(TokenType.FUNCTION, state.tokens.tokenAt(0)?.type)
                val error = state.diagnostics.single()
                assertEquals("makefile/syntax", error.code)
                assertEquals(TextRange(TextPosition(1, 0), TextPosition(1, 4)), error.range)
                assertEquals(error, state.workspaceDiagnostics.single().diagnostic)
                editor.perform(EditorIntent.UpdateContent(broken.replace("    ", "\t")))
                editor.state.first { it.diagnostics.isEmpty() && it.workspaceDiagnostics.isEmpty() }
            } finally {
                editor.dispose()
            }
        }

    @Test
    fun xmlShowsTheBrokenClosingTagAndClearsBothDiagnosticViewsAfterAnUnsavedEdit() =
        runTest {
            val broken = "<project id='a > b'>\n<name>demo</project>"
            coEvery { fileSystem.readText(any(), any()) } returns Result.success(broken)
            val engine = DefaultLintEngine()
            val registry = LintProviderRegistry(engine).apply { register(XmlLintProvider()) }
            val service = LintServiceImpl(engine, registry)
            service.setConfiguration(LintConfiguration(lintOnType = true, lintOnTypeDelayMs = 0))
            val editor = EditorViewModel(fileSystem, settingsService, lintService = service)
            try {
                editor.perform(EditorIntent.OpenFile("/p/pom.xml"))
                val state = editor.state.first { it.diagnostics.isNotEmpty() }
                assertEquals(TokenType.PARAMETER, state.tokens.tokenAt(broken.indexOf("id"))?.type)
                assertEquals(TokenType.STRING, state.tokens.tokenAt(broken.indexOf('>'))?.type)
                val error = state.diagnostics.single()
                assertEquals("xml/syntax", error.code)
                assertEquals(DiagnosticSeverity.ERROR, error.severity)
                assertEquals(TextRange(TextPosition(1, 12), TextPosition(1, 19)), error.range)
                assertEquals(error, state.workspaceDiagnostics.single().diagnostic)
                editor.perform(EditorIntent.UpdateContent(broken.replace("demo", "demo</name>")))
                editor.state.first { it.diagnostics.isEmpty() && it.workspaceDiagnostics.isEmpty() }
            } finally {
                editor.dispose()
            }
        }

    @Test
    fun openingAnotherTabDoesNotCancelTheFirstDocumentsLint() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            every { lintService.getConfiguration() } returns LintConfiguration()
            coEvery { lintService.lintFile(any(), any(), any()) } coAnswers {
                val name = firstArg<String>().substringAfterLast('/')
                if (name == "A.kt") {
                    started.complete(Unit)
                    release.await()
                }
                listOf(lintResult(name))
            }
            val model = editorViewModel()
            try {
                model.perform(EditorIntent.OpenFile("/p/A.kt"))
                started.await()
                model.perform(EditorIntent.OpenFile("/p/B.kt"))
                model.state.first { it.diagnostics.singleOrNull()?.message == "B.kt" }
                release.complete(Unit)
                val state = model.state.first { it.workspaceDiagnostics.size == 2 }
                assertEquals(listOf("A.kt", "B.kt"), state.workspaceDiagnostics.map { it.diagnostic.message })
                assertEquals("B.kt", state.diagnostics.single().message)
                model.perform(EditorIntent.SwitchTab(0))
                assertEquals(
                    "A.kt",
                    model.state.value.diagnostics
                        .single()
                        .message,
                )
                model.perform(EditorIntent.CloseAllTabs(discardChanges = true))
                assertTrue(
                    model.state.value.workspaceDiagnostics
                        .isEmpty(),
                )
            } finally {
                model.dispose()
            }
        }

    @Test
    fun levelChangesRefreshBackgroundJavaProblemsAndLeaveOtherLanguagesAlone() =
        runTest {
            every { lintService.getConfiguration() } returns LintConfiguration()
            coEvery { lintService.lintFile(any(), "java", any()) } returns listOf(lintResult("Requires Java 16"))
            coEvery { lintService.lintFile(any(), "kotlin", any()) } returns listOf(lintResult("Unresolved name"))
            val editor = editorViewModel()
            try {
                editor.perform(EditorIntent.OpenFile("/p/Point.java"))
                editor.perform(EditorIntent.OpenFile("/p/Main.kt"))
                editor.state.first { it.workspaceDiagnostics.size == 2 }
                coEvery { lintService.lintFile(any(), "java", any()) } returns emptyList()
                editor.refreshJavaLanguageLevel()
                val updated = editor.state.first { it.workspaceDiagnostics.size == 1 }
                assertEquals(
                    "Unresolved name",
                    updated.workspaceDiagnostics
                        .single()
                        .diagnostic.message,
                )
                coVerify(exactly = 1) { lintService.lintFile(any(), "kotlin", any()) }
            } finally {
                editor.dispose()
            }
        }

    @Test
    fun closingATabCancelsItsInFlightLint() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            every { lintService.getConfiguration() } returns LintConfiguration()
            coEvery { lintService.lintFile(any(), any(), any()) } coAnswers {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
            val model = editorViewModel()
            try {
                model.perform(EditorIntent.OpenFile("/p/A.kt"))
                started.await()
                model.perform(EditorIntent.CloseTab(0))
                cancelled.await()
                assertTrue(
                    model.state.value.workspaceDiagnostics
                        .isEmpty(),
                )
            } finally {
                model.dispose()
            }
        }

    @Test
    fun openFilePublishesLintDiagnostics() =
        runTest {
            every { lintService.getConfiguration() } returns LintConfiguration()
            coEvery { lintService.lintFile(any(), any(), any()) } returns listOf(lintResult("syntax error"))
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.OpenFile("/project/src/Main.kt"))
            val diagnostics = viewModel.state.first { it.diagnostics.isNotEmpty() }.diagnostics

            assertEquals("syntax error", diagnostics.single().message)
            assertEquals(DiagnosticSeverity.ERROR, diagnostics.single().severity)
            viewModel.dispatch(EditorIntent.RequestHover(TextPosition.Zero))
            val hover = viewModel.state.first { it.hoverState.isVisible }.hoverState
            assertEquals(MarkedString.Markdown("Error (lint:kotlin): syntax error"), hover.contents.single())
            viewModel.dispose()
        }

    @Test
    fun typingSkipsExclusionChecksWhenLintOnTypeIsDisabled() =
        runTest {
            val configuration = mockk<LintConfiguration>()
            every { configuration.enabled } returns true
            every { configuration.lintOnType } returns false
            every { configuration.isExcluded(any()) } returns true
            every { lintService.getConfiguration() } returns configuration
            val model = editorViewModel()
            try {
                model.perform(EditorIntent.OpenFile("/p/A.kt"))
                model.perform(EditorIntent.UpdateContent("fun edited() {}"))
                verify(exactly = 1) { configuration.isExcluded(any()) }
            } finally {
                model.dispose()
            }
        }

    @Test
    fun dotNetLiveChecksUseUnsavedContentAndRespectProjectSettings() =
        runTest {
            every { lintService.getConfiguration() } returns LintConfiguration(lintOnType = false)
            coEvery { lintService.lintFile(any(), "slnf", any()) } returns listOf(lintResult("initial"))
            val editor = editorViewModel()
            try {
                editor.defaultDotNetLintOnType = true
                editor.perform(EditorIntent.OpenFile("/p/Filter.slnf"))
                editor.state.first { it.diagnostics.isNotEmpty() }
                coEvery { lintService.lintFile(any(), "slnf", "{") } returns listOf(lintResult("edited"))
                editor.perform(EditorIntent.UpdateContent("{"))
                editor.state.first { it.diagnostics.singleOrNull()?.message == "edited" }
                editor.defaultDotNetLintOnType = false
                editor.perform(EditorIntent.UpdateContent("{}"))
                coVerify(exactly = 0) { lintService.lintFile(any(), "slnf", "{}") }
            } finally {
                editor.dispose()
            }
        }

    @Test
    fun typingReLintsWhenLintOnTypeEnabled() =
        runTest {
            every { lintService.getConfiguration() } returns LintConfiguration(lintOnType = true)
            coEvery { lintService.lintFile(any(), any(), any()) } returns listOf(lintResult("stale"))
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.OpenFile("/project/src/Main.kt"))
            viewModel.state.first { it.diagnostics.isNotEmpty() }

            val editedContent = "fun main() { val x = 1 }"
            coEvery { lintService.lintFile(any(), any(), any()) } returns listOf(lintResult("fresh"))
            viewModel.dispatch(EditorIntent.UpdateContent(editedContent))
            val diagnostics =
                viewModel.state
                    .first { state -> state.diagnostics.any { it.message == "fresh" } }
                    .diagnostics

            assertEquals("fresh", diagnostics.single().message)
            coVerify { lintService.lintFile(any(), any(), editedContent) }
            viewModel.dispose()
        }

    @Test
    fun lintSkippedWhenDisabled() =
        runTest {
            every { lintService.getConfiguration() } returns LintConfiguration(enabled = false)
            val viewModel = editorViewModel()

            viewModel.dispatch(EditorIntent.OpenFile("/project/src/Main.kt"))
            viewModel.state.first { it.tabs.isNotEmpty() }

            assertTrue(
                viewModel.state.value.diagnostics
                    .isEmpty(),
            )
            coVerify(exactly = 0) { lintService.lintFile(any(), any(), any()) }
            viewModel.dispose()
        }

    @Test
    fun lateRegisteredRulesRelintTheOpenDocument() =
        runTest {
            every { lintService.getConfiguration() } returns LintConfiguration()
            // The Kotlin plugin activates lazily on first open, so the initial
            // pass runs with no rules registered yet.
            coEvery { lintService.lintFile(any(), any(), any()) } returns emptyList()
            val viewModel = editorViewModel()
            viewModel.dispatch(EditorIntent.OpenFile("/project/src/Main.kt"))
            viewModel.state.first { it.tabs.isNotEmpty() }
            assertTrue(
                viewModel.state.value.diagnostics
                    .isEmpty(),
                "no diagnostics expected before rules are registered",
            )

            // The plugin finishes activating and contributes its rules.
            coEvery { lintService.lintFile(any(), any(), any()) } returns listOf(lintResult("unresolved reference"))
            providerChanges.emit(Unit)

            // Diagnostics must appear without the user touching the document.
            val diagnostics = viewModel.state.first { it.diagnostics.isNotEmpty() }.diagnostics
            assertEquals("unresolved reference", diagnostics.single().message)
            viewModel.dispose()
        }

    @Test
    fun restoredFilesAreLintedWhenFirstShown() =
        runTest {
            coEvery { fileSystem.exists(any()) } returns true
            every { lintService.getConfiguration() } returns LintConfiguration()
            coEvery { lintService.lintFile(any(), any(), any()) } returns listOf(lintResult("problem"))
            val model = editorViewModel()
            try {
                model.perform(EditorIntent.RestoreSession(listOf("/p/A.kt", "/p/B.kt"), 0))
                model.state.first { it.diagnostics.isNotEmpty() }
                coVerify(exactly = 0) { lintService.lintFile(fileUri("/p/B.kt"), any(), any()) }
                model.perform(EditorIntent.SwitchTab(1))
                model.state.first { it.diagnostics.isNotEmpty() }
                model.perform(EditorIntent.SwitchTab(0))
                coVerify(exactly = 1) { lintService.lintFile(fileUri("/p/A.kt"), any(), any()) }
                coVerify(exactly = 1) { lintService.lintFile(fileUri("/p/B.kt"), any(), any()) }
            } finally {
                model.dispose()
            }
        }

    private fun editorViewModel(): EditorViewModel =
        EditorViewModel(
            fileSystem = fileSystem,
            settingsService = settingsService,
            lintService = lintService,
        )

    private fun lintResult(message: String): LintResult =
        LintResult(
            ruleId = LintRuleId.of("kotlin", "syntax-error"),
            message = message,
            range = TextRange(TextPosition(0, 0), TextPosition(0, 1)),
            severity = LintSeverity.ERROR,
            category = LintCategory.CORRECTNESS,
        )
}
