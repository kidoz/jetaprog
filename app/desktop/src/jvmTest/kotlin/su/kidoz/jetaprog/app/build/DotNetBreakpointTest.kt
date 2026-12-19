package su.kidoz.jetaprog.app.build

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.app.debug.DebugPrefsStore
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.DebugStatus
import su.kidoz.jetaprog.app.ui.debug.SourceLocation
import su.kidoz.jetaprog.app.ui.debug.VarView
import su.kidoz.jetaprog.app.viewmodel.DebugViewModel
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.dap.service.DotNetExceptionFilter
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DotNetBreakpointTest {
    private val processes = JvmProcessExecutor()
    private val files = JvmFileSystem()
    private val thrown = setOf(DotNetExceptionFilter.THROWN)

    @Test
    fun projectSettingsRoundTripAndMutePreservesChoices() =
        runBlocking {
            val root = Files.createTempDirectory("Breakpoints").toRealPath().toFile()
            val service = DebugService(processes, this)
            val model = DebugViewModel(service, root.path, files)
            try {
                val store = DebugPrefsStore(files, root.path)
                val added = model.perform(DebugIntent.ToggleBreakpoint(root.resolve("Program.cs").path, 4))
                val bp = added.breakpoints.single().copy(condition = "  i == 2  ")
                model.perform(DebugIntent.ApplyBreakpoints(listOf(bp), thrown))
                model.perform(DebugIntent.SetBreakpointsMuted(true))
                assertTrue(model.dotNetBreakpoints().exceptions.isEmpty())
                assertFalse(
                    model
                        .dotNetBreakpoints()
                        .lines
                        .single()
                        .enabled,
                )
                assertEquals(
                    "i == 2",
                    store
                        .load()
                        .breakpoints
                        .single()
                        .condition,
                )
                assertEquals(thrown, store.load().dotNetExceptions)
                model.perform(DebugIntent.SetBreakpointsMuted(false))
                assertEquals(thrown, model.dotNetBreakpoints().exceptions)
                val cleared = bp.copy(condition = "  ", enabled = false)
                model.perform(DebugIntent.ApplyBreakpoints(listOf(cleared), emptySet()))
                assertNull(
                    store
                        .load()
                        .breakpoints
                        .single()
                        .condition,
                )
                assertTrue(store.load().dotNetExceptions.isEmpty())
                assertFalse(
                    model
                        .dotNetBreakpoints()
                        .lines
                        .single()
                        .enabled,
                )
            } finally {
                model.dispose()
                service.dispose()
                root.deleteRecursively()
            }
        }

    @Test
    fun legacyWatchesStartEnabledAndKeepTheirOrderAndEnabledStateAfterReopening() =
        runBlocking {
            val root = Files.createTempDirectory("Watch order ").toRealPath().toFile()
            root.resolve(".jetaprog").mkdirs()
            root.resolve(".jetaprog/debug-prefs.json").writeText("""{"watches":["data","count","index"]}""")
            val service = DebugService(processes, this)
            val model = DebugViewModel(service, root.path, files)
            try {
                val legacy = withTimeout(5_000) { model.state.first { it.watches.isNotEmpty() } }
                assertTrue(legacy.watches.all { it.enabled })
                model.perform(DebugIntent.SetWatchEnabled("index", false))
                model.perform(DebugIntent.EditWatch("index", "offset"))
                model.perform(DebugIntent.MoveWatch("offset", "data"))
                model.perform(DebugIntent.AddWatch("data.Next", enabled = false))
                val reopened = DebugViewModel(service, root.path, files)
                try {
                    val state = withTimeout(5_000) { reopened.state.first { it.watches.isNotEmpty() } }
                    assertEquals(listOf("offset", "data", "count", "data.Next"), state.watches.map { it.expr })
                    assertEquals(listOf(false, true, true, false), state.watches.map { it.enabled })
                    val store = DebugPrefsStore(files, root.path)
                    assertEquals(setOf("offset", "data.Next"), store.load().disabledWatches)
                    reopened.perform(DebugIntent.RemoveWatch("data.Next"))
                    reopened.perform(DebugIntent.SetWatchEnabled("offset", true))
                    assertTrue(store.load().disabledWatches.isEmpty())
                } finally {
                    reopened.dispose()
                }
            } finally {
                model.dispose()
                service.dispose()
                root.deleteRecursively()
            }
        }

    @Test
    @EnabledIfEnvironmentVariable(named = "JETAPROG_NETCOREDBG", matches = ".+")
    fun conditionalStopsAndCaughtExceptionsOnBothSdks() =
        runBlocking {
            val versions = processes.execute(listOf("dotnet", "--list-sdks")).getOrThrow().stdout
            for (major in listOf("10", "11")) {
                val sdk = versions.lines().last { it.startsWith("$major.") }.substringBefore(' ')
                launchExample(major, sdk)
            }
        }

    private suspend fun inspectObject(model: DebugViewModel) {
        val result = model.perform(DebugIntent.EvaluateExpression("data")).quickEvaluation
        val root = result?.variables?.singleOrNull()
        assertTrue(root != null && root.expandable, result.toString())

        suspend fun expand(row: VarView): List<VarView> {
            val state = model.perform(DebugIntent.ToggleEvaluationVariable(row.reference))
            return state.quickEvaluation?.variables.orEmpty()
        }

        val members = expand(root)
        val values = members.singleOrNull { it.name == "Values" }
        assertTrue(values != null && values.expandable, members.toString())
        val rows = expand(values)
        assertEquals("20", rows.singleOrNull { it.name == "[0]" && it.depth == 2 }?.value, rows.toString())
        assertEquals("22", rows.singleOrNull { it.name == "[1]" && it.depth == 2 }?.value, rows.toString())
        val element = rows.single { it.name == "[1]" }
        val expression = checkNotNull(element.evaluateName) { rows.toString() }
        val watch = model.perform(DebugIntent.AddVariableWatch(element)).watches.last()
        assertEquals(expression, watch.expr)
        assertEquals(
            "22",
            model
                .perform(DebugIntent.RefreshWatch(watch.id))
                .watches
                .last()
                .value,
        )
        model.perform(DebugIntent.RemoveWatch(watch.id))
        val list = members.singleOrNull { it.name == "Numbers" }
        assertTrue(list != null && list.expandable, members.toString())
        val collection = expand(list)
        assertEquals("2", collection.singleOrNull { it.name == "Count" && it.depth == 2 }?.value, collection.toString())
        assertEquals(listOf(root), expand(root))
    }

    private suspend fun inspectWatch(model: DebugViewModel) {
        val added = model.perform(DebugIntent.AddWatch("data")).watches.single()
        val root = added.variables.singleOrNull()
        assertTrue(root != null && root.expandable, added.toString())
        val members = model.perform(DebugIntent.ToggleWatchVariable(added.id, root.reference)).watches.single()
        val values = members.variables.singleOrNull { it.name == "Values" }
        assertTrue(values != null && values.expandable, members.toString())
        val nested = model.perform(DebugIntent.ToggleWatchVariable(added.id, values.reference)).watches.single()
        assertEquals(
            "22",
            nested.variables.singleOrNull { it.name == "[1]" && it.depth == 2 }?.value,
            nested.toString(),
        )
    }

    private suspend fun launchExample(
        major: String,
        sdk: String,
    ) = coroutineScope {
        val root = Files.createTempDirectory("CSharp breakpoints ").toRealPath().toFile()
        val tools = DotNetToolchain(debugger = System.getenv("JETAPROG_NETCOREDBG"))
        lateinit var model: DebugViewModel
        val service = DebugService(processes, this, { model.dotNetBreakpoints() }) { tools }
        model = DebugViewModel(service, root.path, files)
        try {
            root.resolve("global.json").writeText("""{"sdk":{"version":"$sdk","rollForward":"disable"}}""")
            root.resolve("Demo.csproj").writeText(
                """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><OutputType>Exe</OutputType>
                <TargetFramework>net$major.0</TargetFramework></PropertyGroup></Project>""",
            )
            val source = root.resolve("Program.cs")
            source.writeText(
                """
                using System; string greeting = "Привет"; var data = new Sample();
                for (int i = 0; i < 5; i++)
                {
                    Console.WriteLine(greeting + i);
                }
                try {
                    throw new InvalidOperationException("caught");
                } catch (InvalidOperationException) {}
                try {
                    throw new ArgumentException("ignored");
                } catch (ArgumentException) {}
                var task = System.Threading.Tasks.Task.Run(() => {
                    throw new FormatException("handled by Task");
                });
                try { task.Wait(); } catch (AggregateException) {}
                try { throw new Exception("cleared"); } catch (Exception) {}
                class Sample {
                    private int reads;
                    public int Next => ++reads;
                    public int[] Values { get; } = [20, 22];
                    public System.Collections.Generic.List<int> Numbers { get; } = [1, 2];
                }
                """.trimIndent(),
            )
            val build = processes.execute(listOf("dotnet", "build"), workingDirectory = root.path).getOrThrow()
            assertTrue(build.isSuccess, build.stdout + build.stderr)
            val added = model.perform(DebugIntent.ToggleBreakpoint(source.path, 4))
            val bp = added.breakpoints.single().copy(condition = "i == 2")
            model.perform(DebugIntent.ApplyBreakpoints(listOf(bp), thrown))
            val program = root.resolve("bin/Debug/net$major.0/Demo.dll").path
            val config =
                RunConfiguration(
                    ConfigurationId.generate(),
                    "Demo",
                    ConfigurationType.DOTNET_DEBUG,
                    settings = ConfigurationSettings.DotNetDebug(programPath = program),
                )
            withTimeout(30000) {
                val session = service.startDebugSession(config, root.path).getOrThrow()
                val line = SourceLocation(source.path, 4)
                val first = model.state.first { it.stoppedAt == line && "i" in it.variableValues }
                assertEquals("2", first.variableValues["i"])
                assertTrue(first.variableTypes["i"].orEmpty().isNotBlank())
                val local = first.variables.single { it.name == "i" }
                assertEquals("i", local.evaluateName)
                val variableWatch = model.perform(DebugIntent.AddVariableWatch(local)).watches.single()
                assertEquals("2", variableWatch.value)
                assertEquals(listOf("i"), DebugPrefsStore(files, root.path).load().watches)
                model.perform(DebugIntent.RemoveWatch(variableWatch.id))
                val manual = model.perform(DebugIntent.AddVariableWatch(local, enabled = false)).watches.single()
                assertFalse(manual.enabled)
                assertEquals("—", manual.value)
                assertEquals(setOf("i"), DebugPrefsStore(files, root.path).load().disabledWatches)
                val refreshedLocal = model.perform(DebugIntent.RefreshWatch(manual.id)).watches.single()
                assertEquals("2", refreshedLocal.value)
                assertFalse(refreshedLocal.enabled)
                model.perform(DebugIntent.RemoveWatch(manual.id))
                val deferred = model.perform(DebugIntent.AddWatch("data.Next", enabled = false)).watches.single()
                assertFalse(deferred.enabled)
                assertEquals("—", deferred.value)
                val opened = model.perform(DebugIntent.OpenQuickEvaluate(deferred.expr))
                assertEquals(deferred.expr, opened.quickEvaluation?.expression)
                assertNull(opened.quickEvaluation?.result)
                assertEquals(deferred, opened.watches.single())
                model.perform(DebugIntent.CloseQuickEvaluate)
                // The getter increments a counter, so its first explicit read must return one.
                val firstRead = model.perform(DebugIntent.RefreshWatch("data.Next")).watches.single()
                assertEquals("1", firstRead.value)
                assertFalse(firstRead.enabled)
                model.perform(DebugIntent.RemoveWatch("data.Next"))
                inspectWatch(model)
                model.perform(DebugIntent.OpenQuickEvaluate("i + 40"))
                val number = model.perform(DebugIntent.EvaluateExpression("i + 40")).quickEvaluation
                assertEquals("42", number?.result)
                assertTrue(number?.type.orEmpty().isNotBlank())
                val saved = model.perform(DebugIntent.AddWatch("i + 40"))
                assertEquals("42", saved.watches.last().value)
                assertEquals(listOf("data", "i + 40"), DebugPrefsStore(files, root.path).load().watches)
                val edited = model.perform(DebugIntent.EditWatch("i + 40", " i + 41 "))
                assertEquals("43", edited.watches.last().value)
                assertEquals(saved.watches.first(), edited.watches.first())
                assertEquals(listOf("data", "i + 41"), DebugPrefsStore(files, root.path).load().watches)
                val reordered = model.perform(DebugIntent.MoveWatch("i + 41", "data"))
                assertEquals(edited.watches.reversed(), reordered.watches)
                assertEquals(listOf("i + 41", "data"), DebugPrefsStore(files, root.path).load().watches)
                val disabled = model.perform(DebugIntent.SetWatchEnabled("i + 41", false))
                assertEquals(reordered.watches.last(), disabled.watches.last())
                val once = model.perform(DebugIntent.RefreshWatch("i + 41"))
                assertEquals("43", once.watches.first().value)
                assertFalse(once.watches.first().enabled)
                assertEquals(disabled.watches.last(), once.watches.last())
                assertEquals(setOf("i + 41"), DebugPrefsStore(files, root.path).load().disabledWatches)
                val text = model.perform(DebugIntent.EvaluateExpression("greeting")).quickEvaluation
                assertTrue(text?.result.orEmpty().contains("Привет"), text.toString())
                inspectObject(model)
                val bad = model.perform(DebugIntent.EvaluateExpression("missingName")).quickEvaluation
                assertTrue(bad?.error.orEmpty().isNotBlank(), bad.toString())
                assertTrue(bad?.variables.orEmpty().isEmpty())
                assertEquals("3", model.perform(DebugIntent.EvaluateExpression("i + 1")).quickEvaluation?.result)
                val invalid = bp.copy(condition = "missingName == 3")
                model.perform(DebugIntent.ApplyBreakpoints(listOf(invalid), thrown))
                model.perform(DebugIntent.Resume)
                val failure =
                    model.state.first {
                        it.stoppedAt == line && it.variableValues["i"] == "3" &&
                            it.watches
                                .last()
                                .variables
                                .isNotEmpty()
                    }
                assertFalse(failure.watches.first().enabled)
                assertEquals("—", failure.watches.first().value)
                val enabled = model.perform(DebugIntent.SetWatchEnabled("i + 41", true))
                assertEquals("44", enabled.watches.first().value)
                val data = failure.watches.last()
                assertFalse(data.variables.single().expanded)
                model.perform(DebugIntent.RemoveWatch("data"))
                model.perform(DebugIntent.RemoveWatch("i + 41"))
                assertNull(failure.quickEvaluation)
                assertTrue(failure.conditionError.orEmpty().contains("missingName"))
                model.perform(DebugIntent.ApplyBreakpoints(listOf(bp.copy(condition = "i == 4")), thrown))
                model.perform(DebugIntent.OpenQuickEvaluate("data.Next"))
                val evaluated = model.perform(DebugIntent.EvaluateExpression("data.Next")).quickEvaluation
                val reads = checkNotNull(evaluated?.result).toInt()
                val savedDisabled = model.perform(DebugIntent.AddWatch("data.Next", enabled = false))
                assertEquals(evaluated, savedDisabled.quickEvaluation)
                assertFalse(savedDisabled.watches.single().enabled)
                assertEquals("—", savedDisabled.watches.single().value)
                val history = savedDisabled.evaluationHistory
                assertEquals("data.Next", history.first())
                val recalled = model.perform(DebugIntent.OpenQuickEvaluate(history.first()))
                assertNull(recalled.quickEvaluation?.result)
                assertEquals(history, recalled.evaluationHistory)
                model.perform(DebugIntent.Resume)
                val next = model.state.first { it.stoppedAt == line && it.variableValues["i"] == "4" }
                assertEquals(history, next.evaluationHistory)
                assertEquals(savedDisabled.watches, next.watches)
                val refreshed = model.perform(DebugIntent.RefreshWatch("data.Next")).watches.single()
                assertEquals((reads + 1).toString(), refreshed.value)
                model.perform(DebugIntent.RemoveWatch("data.Next"))
                model.perform(DebugIntent.Resume)
                val exception = model.state.first { it.stoppedAt == SourceLocation(source.path, 7) }
                assertTrue(exception.pausedException.orEmpty().contains("InvalidOperationException"))
                val unhandled = setOf(DotNetExceptionFilter.USER_UNHANDLED)
                model.perform(DebugIntent.ApplyBreakpoints(emptyList(), unhandled))
                model.perform(DebugIntent.Resume)
                val task = model.state.first { it.stoppedAt == SourceLocation(source.path, 13) }
                assertTrue(task.pausedException.orEmpty().contains("FormatException"))
                model.perform(DebugIntent.ApplyBreakpoints(emptyList(), emptySet()))
                model.perform(DebugIntent.Resume)
                model.state.first { it.status == DebugStatus.TERMINATED }
                assertEquals(0, session.exitCode.value)
            }
        } finally {
            model.dispose()
            service.dispose()
            root.deleteRecursively()
        }
    }
}
