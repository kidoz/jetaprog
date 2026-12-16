package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.build.java.JavaLevels
import su.kidoz.jetaprog.app.build.java.standardScope
import su.kidoz.jetaprog.common.completion.CompletionContext
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import su.kidoz.jetaprog.plugins.java.javaCompletionFilter
import su.kidoz.jetaprog.plugins.support.HybridLanguageProvider
import su.kidoz.jetaprog.plugins.support.HybridProviderConfig
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.CompletionProviderPreference
import su.kidoz.jetaprog.settings.model.LanguageConfig
import su.kidoz.jetaprog.settings.model.LanguagesSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EditorJavaCompletionTest {
    private val files = mockk<FileSystem>()
    private val settings = mockk<SettingsService>()
    private val registry = LanguageRegistry(mockk(), settings)
    private val record = CompletionItem("record", CompletionItemKind.Keyword, detail = "Record declaration")
    private val ordinary = CompletionItem("read", CompletionItemKind.Method)
    private var level = LanguageLevel("8", false, "Gradle", "lib", "main")
    private val editor by lazy { EditorViewModel(files, settings, languageRegistry = registry, javaLevel = { level }) }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        coEvery { files.readText(any(), any()) } returns Result.success("")
        every { settings.getCurrentSettings() } returns AllSettings()
        every { settings.settings } returns MutableStateFlow(AllSettings())
    }

    @AfterTest
    fun tearDown() {
        editor.dispose()
        Dispatchers.resetMain()
    }

    @Test
    fun filtersBeforeMergingServerAndNativeLabelsInEachMode() =
        runTest {
            val provider = HybridLanguageProvider(HybridProviderConfig("java"), settings)
            val symbol = CompletionItem("record", CompletionItemKind.Method, insertText = "record()", sortText = "001")
            provider.registerCompletionProvider({ _, _, _ -> CompletionList(listOf(symbol)) })
            provider.registerLspCompletionProvider({ _, _, _ -> CompletionList(listOf(record, ordinary), true) })
            for (mode in CompletionProviderPreference.entries) {
                val config = LanguageConfig(completionPreference = mode)
                val languages = LanguagesSettings(languages = mapOf("java" to config))
                every { settings.getCurrentSettings() } returns AllSettings(languages = languages)
                val result =
                    provider.provideCompletions(
                        mockk(),
                        TextPosition.Zero,
                        CompletionContext(CompletionTriggerKind.Invoked),
                        javaCompletionFilter(level, false),
                    )
                val expected =
                    when (mode) {
                        CompletionProviderPreference.Native -> listOf(symbol)
                        CompletionProviderPreference.Lsp -> listOf(ordinary)
                        CompletionProviderPreference.Hybrid -> listOf(symbol, ordinary)
                    }
                assertEquals(expected, result.items)
                assertEquals(mode != CompletionProviderPreference.Native, result.isIncomplete)
            }
        }

    @Test
    fun realRegistryUsesTheActiveSourceSetAndKeepsSmartAndPrefixFilteringCompatible() =
        runTest {
            val levels =
                JavaLevels(
                    "/repo",
                    listOf(
                        standardScope("lib", "main").copy(version = 8),
                        standardScope("lib", "test").copy(version = 17),
                    ),
                )
            val model =
                EditorViewModel(files, settings, languageRegistry = registry, javaLevel = {
                    levels.forFile(it)?.effective(emptyMap())
                })
            registry.registerCompletionProvider("java", { _, _, _ -> CompletionList(listOf(record, ordinary)) })
            try {
                model.perform(EditorIntent.OpenFile("/repo/lib/src/main/App.java"))
                model.perform(EditorIntent.RequestCompletion(filterText = "r", smart = true))
                val main = model.state.first { !it.completionState.isLoading }.completionState
                assertEquals(listOf(ordinary), main.items)
                assertTrue(
                    model
                        .perform(EditorIntent.UpdateCompletionFilter("rec"))
                        .completionState.items
                        .isEmpty(),
                )
                model.perform(EditorIntent.OpenFile("/repo/lib/src/test/App.java"))
                model.perform(EditorIntent.RequestCompletion(filterText = "rec"))
                val test = model.state.first { !it.completionState.isLoading }.completionState
                assertEquals(listOf(record), test.items)
            } finally {
                model.dispose()
            }
        }

    @Test
    fun refreshRequeriesVisiblePopupAndRejectsAnObsoleteSelection() =
        runTest {
            registry.registerCompletionProvider("java", { _, _, _ -> CompletionList(listOf(record, ordinary)) })
            editor.perform(EditorIntent.OpenFile("/repo/App.java"))
            editor.perform(EditorIntent.RequestCompletion(filterText = "r"))
            val first = editor.state.first { !it.completionState.isLoading }.completionState
            assertSame(ordinary, first.items.single())
            level = level.copy(version = "15", preview = true)
            editor.refreshJavaLanguageLevel()
            val second = editor.state.first { !it.completionState.isLoading }.completionState
            assertTrue(record in second.items)
            assertEquals("r", second.filterText)
            level = level.copy(preview = false)
            val rejected = editor.perform(EditorIntent.ApplyCompletion(record))
            assertEquals("", rejected.content)
            assertFalse(rejected.completionState.isVisible)
        }

    @Test
    fun aLevelChangeCancelsOutstandingProviderWork() =
        runTest {
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val provider =
                CompletionProvider { _, _, _ ->
                    if (started.complete(Unit)) {
                        try {
                            awaitCancellation()
                        } finally {
                            cancelled.complete(Unit)
                        }
                    }
                    CompletionList(listOf(record, ordinary))
                }
            registry.registerCompletionProvider("java", provider)
            editor.perform(EditorIntent.OpenFile("/repo/App.java"))
            editor.perform(EditorIntent.RequestCompletion())
            started.await()
            level = level.copy(version = "17")
            editor.refreshJavaLanguageLevel()
            cancelled.await()
            val popup = editor.state.first { !it.completionState.isLoading }.completionState
            assertTrue(record in popup.items)
        }

    @Test
    fun refreshingSuppliedItemsPreservesPrefixAndAllowsWidening() =
        runTest {
            editor.perform(EditorIntent.OpenFile("/repo/App.java"))
            val other = CompletionItem("size", CompletionItemKind.Method)
            editor.perform(EditorIntent.SetCompletionItems(listOf(record, ordinary, other)))
            editor.perform(EditorIntent.UpdateCompletionFilter("r"))
            level = level.copy(version = "17")
            editor.refreshJavaLanguageLevel()
            assertEquals(
                setOf(record, ordinary),
                editor.state.value.completionState.items
                    .toSet(),
            )
            val widened = editor.perform(EditorIntent.UpdateCompletionFilter(""))
            assertEquals(setOf(record, ordinary, other), widened.completionState.items.toSet())
        }

    @Test
    fun suppliedItemsRespectDescriptorImportAndLanguageBoundaries() =
        runTest {
            val module = CompletionItem("module", CompletionItemKind.Keyword)
            val supply = EditorIntent.SetCompletionItems(listOf(module, ordinary))
            level = level.copy(version = "25")
            editor.perform(EditorIntent.OpenFile("/repo/App.java"))
            assertEquals(listOf(ordinary), editor.perform(supply).completionState.items)
            editor.perform(EditorIntent.UpdateContent("import mod"))
            editor.perform(EditorIntent.MoveCursor(TextPosition(0, 10)))
            assertTrue(module in editor.perform(supply).completionState.items)
            editor.perform(EditorIntent.OpenFile("/repo/module-info.java"))
            assertTrue(module in editor.perform(supply).completionState.items)
            level = level.copy(version = "8")
            editor.refreshJavaLanguageLevel()
            assertEquals(listOf(ordinary), editor.state.value.completionState.items)
            editor.perform(EditorIntent.OpenFile("/repo/sample.kt"))
            assertEquals(supply.items, editor.perform(supply).completionState.items)
        }
}
