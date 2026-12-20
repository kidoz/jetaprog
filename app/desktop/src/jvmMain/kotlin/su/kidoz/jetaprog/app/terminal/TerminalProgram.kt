package su.kidoz.jetaprog.app.terminal

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File

/**
 * Windows has no POSIX foreground process group. After Enter, look briefly for one
 * direct child. Following descendants would replace an agent with its workers.
 * Once found, only check that handle until it exits or the prompt returns.
 */
internal fun terminalProgram(shellPid: Long): Flow<String?> =
    flow {
        val shell = ProcessHandle.of(shellPid).orElse(null) ?: return@flow
        repeat(6) {
            delay(350)
            if (!shell.isAlive) return@flow
            val child = shell.children().use { it.limit(2).toList().singleOrNull() } ?: return@repeat
            val command = child.info().command().orElse(null) ?: return@repeat
            val executable = File(command).name
            if (executable.equals("conhost.exe", ignoreCase = true)) return@repeat
            emit(executable)
            while (child.isAlive) delay(350)
            emit(null)
            return@flow
        }
    }.catch {
        // Process metadata may be unavailable. Never interrupt the terminal on a failed lookup.
    }.flowOn(Dispatchers.IO)
