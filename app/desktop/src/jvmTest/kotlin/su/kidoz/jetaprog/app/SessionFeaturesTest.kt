package su.kidoz.jetaprog.app

import androidx.compose.ui.input.key.Key
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.command.CommandPaletteIntent
import su.kidoz.jetaprog.app.gradle.GradleSyncState
import su.kidoz.jetaprog.app.keymap.CommandActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.keyDown
import su.kidoz.jetaprog.app.keymap.keyUp
import su.kidoz.jetaprog.app.navigation.WorkspaceSymbolIndexService
import su.kidoz.jetaprog.app.plugin.createSolution
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.TextEditData
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.editor.state.EditorIntent
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration

class SessionFeaturesTest {
    @Test
    fun solutionOpeningStatusAndStoppingLeaveUnusedFeaturesCold() =
        withProject({ createSolution(it) }) { session, _ ->
            session.configurationViewModel.perform(ConfigurationIntent.Stop)
            assertFalse(session.currentBuild().isRunning)
            assertFalse(session.currentDebug().hasSession)
            assertTrue(
                session.pluginReports
                    .first()
                    .loadedFeatures
                    .isEmpty(),
            )
            assertTrue(session.searchIndexedSymbols("", 10).isEmpty())
            assertNull(session.debugger.current.value)
            assertNull(session.gradle.tools.current.value)
            assertNull(session.tests.current.value)
            assertNull(session.packages.current.value)
            assertFalse(session.workspaceIndex.started)
            assertFalse(session.kotlinIndex.started)
            assertTrue(session.initializedWorkspaceExtractors.isEmpty())
            assertSame(assertNotNull(session.tests.activate(showPanel = true)), session.tests.current.value)
            assertEquals(listOf("Test Explorer (open)"), session.pluginReports.first().loadedFeatures)
            session.tests.hidePanel()
            assertEquals(listOf("Test Explorer (idle, unloads after 2 min)"), session.loadedFeatures())
            assertNull(session.packages.current.value)
            assertSame(assertNotNull(session.packages.activate()), session.packages.current.value)
        }

    @Test
    fun solutionSearchIgnoresSiblingKotlinFilesUntilExplicitlyRequested() =
        withProject({ root ->
            root.resolve("Sample.cs").writeText("public class SampleService {}")
            root.resolve("Other.kts").writeText("class SampleScript")
            createSolution(root)
        }) { session, root ->
            val script = root.resolve("Other.kts").path
            session.kotlinIndex.changed(script)
            assertFalse(session.kotlinIndex.releaseIfIdle(Duration.ZERO))
            assertEquals(listOf("SampleService"), session.searchIndexedSymbols("Sample", 20).map { it.name })
            assertNull(session.currentKotlinSymbolIndex)
            assertEquals(setOf("csharp"), session.initializedWorkspaceExtractors)

            val structure = session.navigationService.getFileStructure(script)
            assertTrue(structure.any { it.target.name == "SampleScript" })
            val index = assertNotNull(session.currentKotlinSymbolIndex)
            assertEquals("SampleScript", session.searchIndexedSymbols("SampleScript", 20).single().name)
            assertFalse(session.kotlinIndex.started)
            assertSame(index, session.currentKotlinSymbolIndex)
        }

    @Test
    fun serverWritesRemainVisibleToTheMonitorAfterEviction() =
        withProject({ root ->
            root.resolve("Sample.kt").writeText("class Sample")
            root
        }) { session, root ->
            val file = root.resolve("Sample.kt").path
            session.navigationService.getFileStructure(file)
            val index = assertNotNull(session.currentKotlinSymbolIndex)
            assertTrue(session.kotlinIndex.releaseIfIdle(Duration.ZERO))
            assertFalse(session.kotlinIndex.resident)
            index.indexFile(file)
            assertTrue(session.kotlinIndex.resident)
            assertFalse(session.kotlinIndex.releaseIfIdle(Duration.ZERO))
            assertTrue(session.kotlinIndex.releaseIfIdle(Duration.ZERO))
            assertFalse(session.kotlinIndex.resident)
            assertFalse(index.hasIndexedFiles)
        }

    @Test
    fun plainTextFixesAndCompletionsLeaveKotlinAssistanceUnused() =
        withProject({ root ->
            root.resolve("notes.txt").writeText("Wid")
            root
        }) { session, root ->
            val editor = session.editorViewModel
            editor.perform(EditorIntent.OpenFile(root.resolve("notes.txt").path))
            editor.perform(EditorIntent.RequestQuickFixes)
            assertNull(session.currentKotlinQuickFixes)
            editor.perform(EditorIntent.MoveCursor(TextPosition(0, 3)))
            editor.perform(EditorIntent.ApplyCompletion(CompletionItem(label = "Widget")))
            // Check after the editor's queued auto-import request.
            withContext(Dispatchers.Main) {
                assertEquals("Widget", editor.state.value.content)
                assertNull(session.currentKotlinQuickFixes)
                assertFalse(session.kotlinIndex.resident)
                assertNull(session.currentKotlinSymbolIndex)
            }
        }

    @Test
    fun scriptQuickFixesStayLazyWhenTheServerSuppliesImports() =
        withProject({ root ->
            root.resolve("sample.kts").writeText("import java.io.File\n\nWid")
            root
        }) { session, root ->
            val editor = session.editorViewModel
            editor.perform(EditorIntent.OpenFile(root.resolve("sample.kts").path))
            assertNull(session.currentKotlinQuickFixes)
            editor.perform(EditorIntent.MoveCursor(TextPosition(2, 3)))
            val edit = TextEditData(TextRange(TextPosition.Zero, TextPosition.Zero), "import example.Widget\n")
            val item = CompletionItem(label = "Widget", additionalTextEdits = listOf(edit))
            val completed = editor.perform(EditorIntent.ApplyCompletion(item))
            assertEquals("import example.Widget\nimport java.io.File\n\nWidget", completed.content)
            assertNull(session.currentKotlinQuickFixes)

            editor.perform(EditorIntent.MoveCursor(TextPosition(1, 8)))
            val menu = editor.perform(EditorIntent.RequestQuickFixes).quickFixState
            assertNotNull(session.currentKotlinQuickFixes)
            val index = menu.fixes.indexOfFirst { it.title == "Remove unused import java.io.File" }
            assertTrue(index >= 0)
            val fixed = editor.perform(EditorIntent.ApplyQuickFix(index))
            assertEquals("import example.Widget\n\nWidget", fixed.content)
        }

    @Test
    fun kotlinCompletionCreatesTheServiceAndQuickFixesReuseIt() =
        withProject({ root ->
            root.resolve("Widget.kt").writeText("package example\n\nclass Widget")
            root.resolve("Main.kt").writeText("val item = Wid")
            root
        }) { session, root ->
            val editor = session.editorViewModel
            editor.perform(EditorIntent.OpenFile(root.resolve("Main.kt").path))
            assertNull(session.currentKotlinQuickFixes)
            editor.perform(EditorIntent.MoveCursor(TextPosition(0, 14)))
            editor.perform(EditorIntent.ApplyCompletion(CompletionItem(label = "Widget")))
            val imported = withTimeout(5000) { editor.state.first { "import example.Widget" in it.content } }
            assertEquals("import example.Widget\n\nval item = Widget", imported.content)
            val service = assertNotNull(session.currentKotlinQuickFixes)
            editor.perform(EditorIntent.RequestQuickFixes)
            assertSame(service, session.currentKotlinQuickFixes)
        }

    @Test
    fun unrelatedNavigationAndUnsupportedRenameSkipKotlinServices() =
        withProject({ root ->
            root.resolve("notes.txt").writeText("Sample")
            root
        }) { session, root ->
            val path = root.resolve("notes.txt").path
            session.editorViewModel.perform(EditorIntent.OpenFile(path))
            session.navigationService.findUsages(path, TextPosition.Zero)
            session.startRename()
            val message = withTimeout(5000) { session.renameMessages.first() }
            assertEquals("Rename is available for Kotlin and C# files.", message)
            assertFalse(session.kotlinRenameInitialized)
            assertFalse(session.kotlinSearchInitialized)
        }

    @Test
    fun kotlinUsageSearchWorksWithoutOpeningAnEditorOrStartingRename() =
        withProject({ root ->
            root.resolve("Sample.kt").writeText("class Sample")
            root.resolve("Use.kt").writeText("val sample = Sample()")
            root
        }) { session, root ->
            val file = root.resolve("Sample.kt").path
            session.navigationService.getFileStructure(file)
            assertFalse(session.kotlinSearchInitialized)
            val usages = assertNotNull(session.navigationService.findUsages(file, TextPosition(0, 6)))
            assertTrue(usages.groups.any { it.fileName == "Use.kt" })
            assertTrue(session.kotlinSearchInitialized)
            assertFalse(session.kotlinAnalyzerInitialized)
            assertFalse(session.kotlinRenameInitialized)
            assertNull(session.currentTextSearch)
        }

    @Test
    fun kotlinRenameWithoutAClasspathSkipsTheCandidateSearch() =
        withProject({ root ->
            root.resolve("Sample.kt").writeText("class Sample")
            root
        }) { session, root ->
            session.editorViewModel.perform(EditorIntent.OpenFile(root.resolve("Sample.kt").path))
            assertFalse(session.kotlinRenameInitialized)
            assertFalse(session.kotlinSearchInitialized)
            session.startRename()
            val message = withTimeout(5000) { session.renameMessages.first() }
            assertTrue("classpath" in message, message)
            assertTrue(session.kotlinRenameInitialized)
            assertFalse(session.kotlinAnalyzerInitialized)
            assertFalse(session.kotlinSearchInitialized)
        }

    @Test
    fun findInFilesKeepsBothHistoriesAcrossUnusedAndActiveSessions() =
        runBlocking {
            val root = Files.createTempDirectory("session-search").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val file = root.resolve("notes.txt").apply { writeText("originalText") }
                root.resolve(".jetaprog").mkdir()
                root.resolve(".jetaprog/workspace.json").writeText(
                    """{"searchHistory":["previous"],"replaceHistory":["earlier"]}""",
                )

                app.openProject(root.path)
                val unused = assertNotNull(app.session.value)
                assertNull(unused.currentTextSearch)
                app.closeProject()
                assertNull(unused.currentTextSearch)

                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                assertNull(session.currentTextSearch)
                val search = session.textSearchViewModel
                assertSame(search, session.currentTextSearch)
                assertEquals(listOf("previous"), search.state.value.searchHistory)
                assertEquals(listOf("earlier"), search.state.value.replaceHistory)
                assertFalse(search.state.value.isSearching)
                assertFalse(search.state.value.searched)

                search.setQuery("originalText")
                search.setReplacement("updatedText")
                search.search()
                withTimeout(5000) { search.state.first { it.searched } }
                search.requestReplaceAll()
                withTimeout(5000) { search.state.first { it.preview != null } }
                search.confirmReplaceAll()
                withTimeout(5000) { search.state.first { it.replaceSummary != null } }
                assertEquals("updatedText", file.readText())
                assertSame(search, session.textSearchViewModel)
                app.closeProject()

                app.openProject(root.path)
                val reopened = assertNotNull(app.session.value)
                assertNull(reopened.currentTextSearch)
                val state = reopened.textSearchViewModel.state.value
                assertEquals(listOf("originalText", "previous"), state.searchHistory)
                assertEquals(listOf("updatedText", "earlier"), state.replaceHistory)
                assertTrue(state.query.isEmpty())
                assertTrue(state.results.isEmpty())
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun unusedTerminalStaysUninitializedThroughShutdown() {
        lateinit var closed: ProjectSession
        withProject({ createSolution(it) }) { session, _ ->
            closed = session
            assertNull(session.currentTerminal)
        }
        assertNull(closed.currentTerminal)
    }

    @Test
    fun directTerminalActionsShareOneModelWithoutStartingAShell() =
        withProject({ it }) { session, _ ->
            assertNull(session.currentTerminal)
            session.terminalViewModel.dispatch(TerminalIntent.ResizePanel(300))
            val model = assertNotNull(session.currentTerminal)
            val state = withTimeout(5000) { model.state.first { it.panelHeight == 300 } }
            assertSame(model, session.terminalViewModel)
            assertFalse(state.isVisible)
            assertTrue(state.tabs.isEmpty())
        }

    @Test
    fun ordinaryKeysAndShutdownLeaveThePaletteUninitialized() {
        lateinit var closed: ProjectSession
        withProject({ it }) { session, _ ->
            closed = session
            assertNull(session.currentCommandPalette.value)
            session.handleKeyEvent(keyDown(Key.A))
            session.handleKeyEvent(keyUp(Key.A))
            assertNull(session.currentCommandPalette.value)
        }
        assertNull(closed.currentCommandPalette.value)
    }

    @Test
    fun paletteShortcutCreatesOneModelAndReopeningRefreshesCommands() =
        runBlocking {
            val root = Files.createTempDirectory("session-palette").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                app.keymapManager.setShortcut(CommandActions.COMMAND_PALETTE, KeyboardShortcut(Key.F7, ctrl = true))
                val shortcut = keyDown(Key.F7, isCtrlPressed = true)
                assertFalse(session.handleKeyEvent(shortcut, modalOpen = true))
                assertNull(session.currentCommandPalette.value)

                val registration = session.commandService.registerCommand("sample.build") { "done" }
                assertTrue(session.handleKeyEvent(shortcut))
                val model = assertNotNull(session.currentCommandPalette.value)
                val opened = withTimeout(5000) { model.state.first { it.isVisible } }
                assertTrue(opened.results.any { it.id == "sample.build" })
                assertFalse(session.handleKeyEvent(shortcut))
                val report = session.pluginReports.first()
                assertTrue(report.plugins.none { it.active })

                model.perform(CommandPaletteIntent.Hide)
                registration.dispose()
                assertTrue(session.handleKeyEvent(shortcut))
                assertSame(model, session.currentCommandPalette.value)
                val reopened = withTimeout(5000) { model.state.first { it.isVisible } }
                assertTrue(reopened.results.none { it.id == "sample.build" })
                app.closeProject()
                assertNull(withTimeout(5000) { model.effects.firstOrNull() })
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun workspaceExtractorsFollowTheFilesActuallyIndexed() =
        withProject({ root ->
            root.resolve("Widget.java").writeText("public class WidgetService {}")
            root.resolve("web.js").writeText("export class WidgetView {}")
            root.resolve("api.tsx").writeText("export interface WidgetProps {}")
            root.resolve("app.go").writeText("type WidgetModel struct {}")
            root.resolve("rules.dpli").writeText("widget_rule(X).")
            root.resolve(".Justfile").writeText("widget_recipe:\n  echo ready")
            root.resolve("build").mkdir()
            root.resolve("build/Generated.cs").writeText("public class WidgetGenerated {}")
            val oversized = WorkspaceSymbolIndexService.MAX_INDEXED_FILE_BYTES.toInt() + 1
            root.resolve("large.sql").writeText(" ".repeat(oversized))
            root
        }) { session, root ->
            assertTrue(session.initializedWorkspaceExtractors.isEmpty())
            session.navigationService.getFileStructure(root.resolve("Widget.java").path)
            assertEquals(setOf("java"), session.initializedWorkspaceExtractors)
            val hits = session.searchIndexedSymbols("widget", 20)
            assertEquals(
                setOf("WidgetService", "WidgetView", "WidgetProps", "WidgetModel", "widget_rule", "widget_recipe"),
                hits.map { it.name }.toSet(),
            )
            assertEquals(setOf("java", "typescript", "go", "dotprolog", "just"), session.initializedWorkspaceExtractors)
        }

    @Test
    fun idleWorkspaceReleaseDropsExtractorsAndRebuildsOnlyTheNextRequestedLanguage() =
        withProject({ root ->
            root.resolve("Sample.java").writeText("public class SampleBefore {}")
            root.resolve("rules.pl").writeText("sample_rule(X).")
            root
        }) { session, root ->
            assertEquals(2, session.searchIndexedSymbols("sample", 20).size)
            assertFalse(session.workspaceIndex.releaseIfIdle(Duration.INFINITE))
            assertEquals(setOf("java", "dotprolog"), session.initializedWorkspaceExtractors)
            assertTrue(session.workspaceIndex.releaseIfIdle(Duration.ZERO))
            assertTrue(session.initializedWorkspaceExtractors.isEmpty())

            val java = root.resolve("Sample.java")
            // Deliver the event directly so a real watcher update cannot overlap the next idle check.
            session.workspaceIndex.changed(java.path)
            assertTrue(session.initializedWorkspaceExtractors.isEmpty())
            val outline = session.navigationService.getFileStructure(java.path)
            assertTrue(outline.any { it.target.name == "SampleBefore" })
            assertEquals(setOf("java"), session.initializedWorkspaceExtractors)
            assertFalse(session.workspaceIndex.started)
            assertTrue(session.workspaceIndex.releaseIfIdle(Duration.ZERO))
            assertTrue(session.initializedWorkspaceExtractors.isEmpty())

            java.writeText("public class SampleAfter {}")
            val rebuilt = session.searchIndexedSymbols("sample", 20)
            assertEquals(setOf("SampleAfter", "sample_rule"), rebuilt.map { it.name }.toSet())
            assertEquals(setOf("java", "dotprolog"), session.initializedWorkspaceExtractors)
        }

    @Test
    fun firstSearchIncludesPreviouslyUnopenedFilesAndLocalStructureSkipsWorkspaceScan() =
        withProject({ root ->
            root.resolve("Widget.kt").writeText("class WidgetFactory")
            root.resolve("Widget.java").writeText("public class WidgetService {}")
            root
        }) { session, root ->
            assertFalse(session.workspaceIndex.started)
            assertFalse(session.kotlinIndex.started)
            val structure = session.navigationService.getFileStructure(root.resolve("Widget.java").path)
            assertTrue(structure.any { it.target.name == "WidgetService" })
            assertTrue(session.workspaceIndex.resident)
            assertFalse(session.kotlinIndex.resident)
            assertFalse(session.workspaceIndex.started)
            assertTrue(session.searchIndexedSymbols("  ", 20).isEmpty())
            assertTrue(session.searchIndexedSymbols("Widget", 0).isEmpty())
            assertFalse(session.workspaceIndex.started)
            assertNull(session.currentKotlinSymbolIndex)
            val results =
                kotlinx.coroutines.coroutineScope {
                    List(2) { async { session.searchIndexedSymbols("Widget", 20) } }.awaitAll()
                }
            for (matches in results) {
                assertEquals(setOf("WidgetService", "WidgetFactory"), matches.map { it.name }.toSet())
            }
            assertTrue(session.workspaceIndex.started)
            assertTrue(session.kotlinIndex.started)
            assertNotNull(session.currentKotlinSymbolIndex)
            assertEquals(listOf("Workspace index", "Kotlin index"), session.loadedFeatures())
        }

    @Test
    fun pressureEvictionDropsOldSymbolsAndRebuildsEachIndexIndependently() =
        withProject({ root ->
            root.resolve("Old.kt").writeText("class SampleOld")
            root.resolve("Sample.java").writeText("class SampleBefore {}")
            root
        }) { session, root ->
            assertEquals(2, session.searchIndexedSymbols("Sample", 20).size)
            assertTrue(session.workspaceIndex.releaseIfIdle(Duration.ZERO))
            assertTrue(session.kotlinIndex.started)
            assertEquals(listOf("Kotlin index"), session.loadedFeatures())
            assertTrue(session.kotlinIndex.releaseIfIdle(Duration.ZERO))
            assertFalse(session.workspaceIndex.resident)
            assertFalse(session.kotlinIndex.resident)
            assertTrue(
                session.pluginReports
                    .first()
                    .loadedFeatures
                    .isEmpty(),
            )
            assertTrue(root.resolve("Old.kt").delete())
            root.resolve("New.kt").writeText("class SampleNew")
            val java = root.resolve("Sample.java")
            java.writeText("class SampleAfter {}")
            val structure = session.navigationService.getFileStructure(java.path)
            assertTrue(structure.any { it.target.name == "SampleAfter" })
            assertFalse(session.workspaceIndex.started)
            assertFalse(session.kotlinIndex.started)
            val rebuilt = session.searchIndexedSymbols("Sample", 20)
            assertEquals(setOf("SampleNew", "SampleAfter"), rebuilt.map { it.name }.toSet())
            assertTrue(session.workspaceIndex.started)
            assertTrue(session.kotlinIndex.started)
        }

    @Test
    fun javaLevelsWaitForAnOpenJavaDocumentEvenInMixedProjects() =
        withProject({ root ->
            root.resolve("App.java").writeText("class App {}")
            root.resolve("notes.txt").writeText("notes")
            root.resolve("pom.xml").writeText(
                "<project><properties><maven.compiler.release>17</maven.compiler.release></properties></project>",
            )
            root
        }) { session, root ->
            val file = root.resolve("App.java")
            session.editorViewModel.perform(EditorIntent.OpenFile(root.resolve("notes.txt").path))
            assertTrue(
                session.javaLevels
                    .first()
                    .scopes
                    .isEmpty(),
            )
            assertNull(session.javaAgentContext(listOf(root.resolve("notes.txt").path)))
            assertFalse(session.javaLevelsStarted)
            session.editorViewModel.perform(EditorIntent.OpenFile(file.path))
            withTimeout(10_000) { session.javaLevels.first { it.forFile(file.path)?.version == 17 } }
            assertEquals("17", session.buildModelService.languageLevel(file.path, "java")?.version)
        }

    @Test
    fun firstAgentRequestForAProposedJavaFileUsesBuildSettingsWithoutStartingGradle() =
        withProject({ root ->
            root.resolve("build.gradle.kts").writeText("sourceCompatibility = 11")
            root.resolve("App.kt").writeText("class App")
            root
        }) { session, root ->
            assertNull(session.javaAgentContext(emptyList()))
            assertFalse(session.javaLevelsStarted)
            val path = root.resolve("Proposed.java").path
            val context = assertNotNull(session.javaAgentContext(listOf(path)))
            assertTrue("Java 11" in context, context)
            assertTrue(session.javaLevelsStarted)
            assertNull(session.gradle.tools.current.value)
        }

    @Test
    fun buildMetadataDoesNotRequireTaskDiscoveryOrImport() =
        withProject({ root ->
            root.resolve("settings.gradle").writeText("rootProject.name = 'sample'")
            root
        }) { session, root ->
            assertEquals(root.path, session.currentBuild().project?.rootPath)
            assertNull(session.gradle.tools.current.value)
            val source = root.resolve("App.kt").apply { writeText("class App") }
            session.editorViewModel.perform(EditorIntent.OpenFile(source.path))
            withTimeout(10_000) { session.gradle.syncState.first { it == GradleSyncState.Syncing } }
            val tools = assertNotNull(session.gradle.tools.current.value)
            assertTrue(tools.syncInitialized)
            assertSame(session.gradleImportCoordinator, tools.sync)
            assertFalse(session.currentBuild().isVisible)
            assertFalse(session.currentBuild().tasksDiscovered)
            assertFalse(tools.panelInitialized)
            session.gradle.showPanel()
            assertTrue(tools.panelInitialized)
            assertSame(session.gradleViewModel, tools.panel)
            withContext(Dispatchers.Main) { assertTrue(tools.panel.isDiscoveringTasks) }
        }

    @Test
    fun savedBreakpointsAreReadyBeforeTheFirstToggle() =
        withProject({ root ->
            root.resolve(".jetaprog").mkdir()
            root.resolve(".jetaprog/debug-prefs.json").writeText(
                """{"breakpoints":[{"file":"main.py","line":2}]}""",
            )
            root
        }) { session, _ ->
            val debugger = assertNotNull(session.debugger.current.value)
            val state = debugger.perform(DebugIntent.ToggleBreakpoint("main.py", 3))
            assertEquals(setOf(2, 3), state.breakpoints.map { it.line }.toSet())
        }

    @Test
    fun rebuildPreservesDirtySymbolsAndDoesNotActivateUnusedServices() =
        withProject({ root ->
            root.resolve("Widget.java").writeText("public class WidgetDisk {}")
            root.resolve("Widget.kt").writeText("class WidgetSaved")
            root
        }) { session, root ->
            val editor = session.editorViewModel
            val command = "project.rebuildProjectIndexes"
            session.commandService.executeCommand(command)
            assertFalse(session.workspaceIndex.started)
            assertFalse(session.kotlinIndex.started)
            assertNull(session.currentTextSearch)
            assertFalse(session.searchIndex.resident)
            editor.perform(EditorIntent.OpenFile(root.resolve("Widget.java").path))
            editor.perform(EditorIntent.UpdateContent("public class WidgetLive {}"))
            editor.perform(EditorIntent.OpenFile(root.resolve("Widget.kt").path))
            editor.perform(EditorIntent.UpdateContent("class WidgetEdited"))

            suspend fun symbols() = session.searchIndexedSymbols("Widget", 20).map { it.name }.toSet()
            assertEquals(setOf("WidgetLive", "WidgetEdited"), symbols())
            assertEquals("Project indexes refreshed", session.commandService.executeCommand(command))
            assertEquals(setOf("WidgetLive", "WidgetEdited"), symbols())
            editor.perform(EditorIntent.CloseTab(1, discardChanges = true))
            editor.perform(EditorIntent.CloseTab(0, discardChanges = true))
            assertEquals(setOf("WidgetDisk", "WidgetSaved"), symbols())
        }

    @Test
    fun watchedDirectoryMovesReconcileFileNamesAndBothSymbolStores() =
        withProject({ root ->
            val dir = root.resolve("src/main/kotlin/a/build").apply { mkdirs() }
            dir.resolve("MovedJava.java").writeText("class MovedJava {}")
            dir.resolve("MovedKotlin.kt").writeText("class MovedKotlin")
            root
        }) { session, root ->
            val old = root.resolve("src/main/kotlin/a/build")
            val moved = root.resolve("renamed")

            suspend fun paths(): Set<String> = session.searchIndexedSymbols("Moved", 20).map { it.filePath }.toSet()

            suspend fun files() =
                session.navigationService
                    .searchFiles("Moved")
                    .map { it.target.filePath }
                    .toSet()
            val oldPaths = old.listFiles()!!.map { it.path }.toSet()
            assertEquals(oldPaths, paths())
            assertEquals(oldPaths, files())
            assertTrue(old.renameTo(moved))
            val newPaths = moved.listFiles()!!.map { it.path }.toSet()
            withTimeout(10_000) {
                while (paths() != newPaths || files() != newPaths) delay(50)
            }
            assertTrue(moved.deleteRecursively())
            withTimeout(10_000) {
                while (paths().isNotEmpty() || files().isNotEmpty()) delay(50)
            }
        }

    @Test
    fun genericReferencesIncludeFilesWithoutDeclarations() =
        withProject({ root ->
            root.resolve("A.java").writeText("class Widget {}")
            root.resolve("Use.java").writeText("Widget.run();")
            root
        }) { session, root ->
            val usages = session.navigationService.findUsages(root.resolve("A.java").path, TextPosition(0, 7))
            assertTrue(assertNotNull(usages).groups.any { it.fileName == "Use.java" })
        }

    @Test
    fun scriptNavigationFollowsImportsAndRebindsAfterReplacement() =
        withProject({ root ->
            root.resolve("a.js").writeText("export function run() {}")
            root.resolve("b.js").writeText("export function run() {}")
            root.resolve("main.js").writeText("import { run } from './b.js'\nrun()\n// run\nconst label = 'run'")
            root
                .resolve("demo.py")
                .writeText("class Base:\n def go(self): pass\nclass Child(Base):\n def go(self): pass")
            root
        }) { session, root ->
            val api = session.navigationService
            val main = root.resolve("main.js").path
            val py = root.resolve("demo.py").path
            val target = root.resolve("b.js")
            val call = TextPosition(1, 1)
            assertEquals(target.path, api.getDefinition(main, call)?.filePath)
            val local = su.kidoz.jetaprog.editor.navigation.SearchScope.FILE
            assertEquals(2, api.findUsages(main, call, local)?.totalCount)
            assertFalse(session.workspaceIndex.started)
            val hits = assertNotNull(api.findUsages(main, call))
            assertTrue(hits.approximate)
            assertEquals(3, hits.totalCount)
            assertEquals(setOf("b.js", "main.js"), hits.groups.map { it.fileName }.toSet())
            assertEquals(
                "main.js",
                api
                    .getCallHierarchy(target.path, TextPosition(0, 17))
                    ?.children
                    ?.single()
                    ?.target
                    ?.name,
            )
            assertEquals(
                "Child",
                api
                    .getTypeHierarchy(py, TextPosition(0, 7))
                    ?.children
                    ?.single()
                    ?.target
                    ?.name,
            )
            assertEquals(1, api.getSuperSymbol(py, TextPosition(3, 6))?.position?.line)
            assertEquals(
                3,
                api
                    .getImplementations(py, TextPosition(1, 6))
                    .single()
                    .position.line,
            )
            target.writeText("export function other() {}")
            session.workspaceIndex.changed(target.path)
            assertNull(api.getDefinition(main, call))
            session.rebuildProjectIndexes()
            assertNull(api.getDefinition(main, call))
        }

    private fun withProject(
        prepare: (File) -> File,
        verify: suspend (ProjectSession, File) -> Unit,
    ) = runBlocking {
        val root = Files.createTempDirectory("session-features").toRealPath().toFile()
        val app = JetaProgApplication(mcpPort = 0)
        try {
            app.openProject(prepare(root).path)
            verify(assertNotNull(app.session.value), root)
        } finally {
            app.shutdown()
            root.deleteRecursively()
        }
    }
}
