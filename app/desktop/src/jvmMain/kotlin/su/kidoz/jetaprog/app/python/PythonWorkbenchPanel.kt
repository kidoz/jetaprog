package su.kidoz.jetaprog.app.python

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.python.RuffBatchMode
import su.kidoz.jetaprog.plugins.python.RuffBatchResult

/** Tabs inside the Python bottom workbench tool window. */
internal enum class PythonWorkbenchTab(
    val label: String,
) {
    Tests("Tests"),
    Console("Console"),
    Notebook("Notebooks"),
    HttpClient("HTTP Client"),
    RunTools("Run & Debug"),
    SqlAlembic("SQL & Alembic"),
    Environments("Environments"),
    Quality("Quality"),
}

/**
 * Owns Python workbench ViewModels for one project session and disposes them together.
 * Models are created lazily when their tab is first shown.
 */
internal class PythonWorkbench(
    val root: String,
    private val pythonFor: suspend (String) -> String?,
    private val processExecutor: ProcessExecutor,
    private val launchConfiguration: (RunConfiguration, Boolean) -> Unit,
    private val openFileAt: (String, Int) -> Unit,
    private val envInfo: suspend () -> PythonEnvInfo,
    private val selectInterpreter: suspend (String) -> Unit,
    private val runRuffOnActive: suspend (RuffBatchMode) -> RuffBatchResult,
    private val analysisSettings: () -> PythonAnalysisSettings = { PythonAnalysisSettings() },
    private val saveAnalysisSettings: (PythonAnalysisSettings) -> Unit = {},
    private val consoleInputs: Flow<String> = emptyFlow(),
    private val consoleFocusRequests: Flow<Unit> = emptyFlow(),
    private val sendEditorToConsole: suspend () -> Unit = {},
    private val readLaunchJson: suspend () -> String? = { null },
    private val saveConfigurations: (List<RunConfiguration>) -> Unit = {},
    private val activeEditorPath: () -> String? = { null },
    private val activeEditorSource: (() -> String?)? = null,
    private val openDatabaseProfile: (
        su.kidoz.jetaprog.database.DatabaseConnectionProfile,
        su.kidoz.jetaprog.database.DatabaseCredential,
    ) -> Unit = { _, _ -> },
) {
    val pytestRunner: PytestRunner by lazy { PytestRunner(processExecutor) }
    val consoleFocusFlow: Flow<Unit> get() = consoleFocusRequests

    private val interpreterCatalog: PythonInterpreterCatalog by lazy { PythonInterpreterCatalog(processExecutor) }

    private var testsModel: PytestTestsModel? = null
    private var envModel: PythonEnvPanelModel? = null
    private var consoleModel: PythonConsoleModel? = null
    private var runToolsModel: PythonRunToolsModel? = null
    private var notebookModel: NotebookModel? = null
    private var dbToolsModel: PythonDatabaseToolsModel? = null
    private var httpModel: HttpClientModel? = null
    private var qualityModel: PythonQualityModel? = null

    fun quality(): PythonQualityModel =
        qualityModel ?: PythonQualityModel(
            root = root,
            pythonFor = { pythonFor(root) },
            runner = PythonQualityRunner(processExecutor),
            activePythonPath = activeEditorPath,
            openFileAt = openFileAt,
        ).also { qualityModel = it }

    fun httpClient(): HttpClientModel =
        httpModel ?: HttpClientModel(
            root = root,
            pythonFor = { pythonFor(root) },
            engine = HttpClientEngine(processExecutor),
            activeEditorSource = { activeEditorSource?.invoke() },
            openFileAt = openFileAt,
        ).also { httpModel = it }

    fun databaseTools(): PythonDatabaseToolsModel =
        dbToolsModel ?: PythonDatabaseToolsModel(
            root = root,
            runAlembicCapture = { args, workingDir ->
                val python =
                    pythonFor(root)
                        ?: throw IllegalStateException("No Python interpreter available for Alembic")
                val command = listOf(python, "-m", "alembic") + args
                val result =
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        processExecutor
                            .executeRaw(
                                su.kidoz.jetaprog.platform.process.ProcessConfig(
                                    command = command,
                                    workingDirectory = workingDir,
                                    environment = pythonToolEnvironment(python, root),
                                    timeoutMillis = 90_000L,
                                    standardInput = "",
                                ),
                            ).getOrThrow()
                    }
                (if (result.stderr.isNotBlank()) result.stdout + "\n" + result.stderr else result.stdout).ifBlank {
                    "Exit code ${result.exitCode}"
                }
            },
            launchAlembic = { args, workingDir, url ->
                val config = alembicRunConfig(args, null, workingDir, url)
                launchConfiguration(config, false)
            },
            openDatabaseProfile = openDatabaseProfile,
            openFileAt = openFileAt,
        ).also { dbToolsModel = it }

    fun notebook(): NotebookModel =
        notebookModel ?: NotebookModel(
            root = root,
            pythonFor = { pythonFor(root) },
            session = NotebookKernelSession(processExecutor),
            activeEditorPath = activeEditorPath,
        ).also { notebookModel = it }

    fun runTools(): PythonRunToolsModel =
        runToolsModel ?: PythonRunToolsModel(
            root = root,
            pythonFor = { pythonFor(root) },
            readLaunchJson = readLaunchJson,
            saveConfigurations = saveConfigurations,
            launchConfiguration = launchConfiguration,
        ).also { runToolsModel = it }

    fun console(): PythonConsoleModel =
        consoleModel ?: PythonConsoleModel(
            root = root,
            pythonFor = { pythonFor(root) },
            session = PythonReplSession(processExecutor),
            externalInputs = consoleInputs,
            requestFromEditor = sendEditorToConsole,
        ).also { consoleModel = it }

    fun environments(): PythonEnvPanelModel =
        envModel ?: PythonEnvPanelModel(
            root = root,
            currentMeta = envInfo,
            catalog = interpreterCatalog,
            selectInterpreter = selectInterpreter,
            createVenv = { base, useUv -> interpreterCatalog.createVenv(root, base, useUv) },
            runRuff = runRuffOnActive,
            analysisSettings = analysisSettings,
            saveAnalysisSettings = saveAnalysisSettings,
        ).also { envModel = it }

    fun tests(): PytestTestsModel =
        testsModel ?: PytestTestsModel(
            root = root,
            pythonFor = pythonFor,
            runner = pytestRunner,
            debugPytestNodes = { args, workingDir ->
                val config =
                    RunConfiguration(
                        ConfigurationId.generate(),
                        "pytest",
                        ConfigurationType.PYTHON,
                        settings =
                            ConfigurationSettings.Python(
                                scriptPath = "",
                                module = "pytest",
                                scriptArguments = args,
                                workingDirectory = workingDir,
                            ),
                    )
                launchConfiguration(config, true)
            },
            openFileAt = openFileAt,
        ).also { testsModel = it }

    fun close() {
        testsModel?.dispose()
        envModel?.dispose()
        consoleModel?.dispose()
        runToolsModel?.dispose()
        notebookModel?.dispose()
        dbToolsModel?.dispose()
        httpModel?.dispose()
        qualityModel?.dispose()
    }
}

@Composable
internal fun PythonWorkbenchPanel(
    workbench: PythonWorkbench,
    modifier: Modifier = Modifier,
) {
    var selectedTab by remember(workbench) { mutableStateOf(PythonWorkbenchTab.Tests) }
    val colors = LocalIntelliJColors.current
    LaunchedEffect(workbench) {
        workbench.consoleFocusFlow.collect { selectedTab = PythonWorkbenchTab.Console }
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(Dimensions.tabHeight.dp)
                .background(colors.surface),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                PythonWorkbenchTab.entries.forEach { tab ->
                    val active = tab == selectedTab
                    Text(
                        text = tab.label,
                        color = if (active) colors.textPrimary else colors.textSecondary,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        style = MaterialTheme.typography.bodySmall,
                        modifier =
                            Modifier
                                .clickable { selectedTab = tab }
                                .background(if (active) colors.tabBackgroundSelected else colors.surface)
                                .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                    )
                }
            }
        }
        HorizontalDivider(color = colors.border)
        when (selectedTab) {
            PythonWorkbenchTab.Tests -> PytestTestsPanel(workbench.tests(), Modifier.weight(1f))
            PythonWorkbenchTab.Console -> PythonConsolePanel(workbench.console(), Modifier.weight(1f))
            PythonWorkbenchTab.Environments -> PythonEnvPanel(workbench.environments(), Modifier.weight(1f))
            PythonWorkbenchTab.RunTools -> PythonRunToolsPanel(workbench.runTools(), Modifier.weight(1f))
            PythonWorkbenchTab.Notebook -> NotebookPanel(workbench.notebook(), Modifier.weight(1f))
            PythonWorkbenchTab.SqlAlembic -> PythonDatabaseToolsPanel(workbench.databaseTools(), Modifier.weight(1f))
            PythonWorkbenchTab.HttpClient -> HttpClientPanel(workbench.httpClient(), Modifier.weight(1f))
            PythonWorkbenchTab.Quality -> PythonQualityPanel(workbench.quality(), Modifier.weight(1f))
        }
    }
}
