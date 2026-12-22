package su.kidoz.jetaprog.app.dotnet

import kotlinx.coroutines.CoroutineScope
import su.kidoz.jetaprog.build.dotnet.DotNetCoverageRunner
import su.kidoz.jetaprog.build.dotnet.DotNetEfRunner
import su.kidoz.jetaprog.build.dotnet.DotNetNuGetTools
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWatchRunner
import su.kidoz.jetaprog.build.dotnet.DotNetWatchSession
import su.kidoz.jetaprog.build.dotnet.NuGetClient
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.util.Collections

/** Shared CLI clients for the .NET workbench plus tracking of live `dotnet watch` sessions. */
internal class DotNetWorkbenchTools(
    private val tools: () -> DotNetToolchain,
    private val processExecutor: ProcessExecutor,
    private val scope: CoroutineScope,
) {
    private val watches = Collections.synchronizedSet(mutableSetOf<DotNetWatchSession>())
    private val efRunnerInstance by lazy { DotNetEfRunner(processExecutor, tools()) }

    fun nuGetClient(): NuGetClient = NuGetClient(processExecutor, tools())

    fun nuGetTools(): DotNetNuGetTools = DotNetNuGetTools(processExecutor, tools())

    fun efRunner(): DotNetEfRunner = efRunnerInstance

    fun coverageRunner(): DotNetCoverageRunner = DotNetCoverageRunner(processExecutor, tools())

    suspend fun startWatch(
        entry: String,
        projectPath: String,
        test: Boolean,
        onLine: (String) -> Unit,
    ): Result<DotNetWatchSession> {
        val runner = DotNetWatchRunner(processExecutor, tools())
        val result = runner.start(entry, projectPath, test, scope = scope, onLine = onLine)
        result.getOrNull()?.let { watches.add(it) }
        return result
    }

    fun closeWatch(session: DotNetWatchSession) {
        session.close()
        watches.remove(session)
    }

    fun closeActive() {
        val snapshot = synchronized(watches) { watches.toList() }
        for (session in snapshot) closeWatch(session)
    }
}
