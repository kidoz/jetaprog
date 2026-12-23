package su.kidoz.jetaprog.platform.process

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

/**
 * Stop a shell or agent using its own [stopRoot] operation and reap its attached jobs.
 * Snapshot before closing the root, since the OS may immediately reparent the children.
 * On Unix a job can have its own process group, but detached daemons start a new session.
 */
public fun terminateAttachedProcesses(
    root: ProcessHandle?,
    stopRoot: () -> Unit,
) {
    val children =
        runCatching { root?.attachedChildren().orEmpty() }
            .onFailure { logger.warn(it) { "Could not enumerate attached jobs" } }
            .getOrDefault(emptyList())
    try {
        children.forEach { it.destroy() }
    } finally {
        stopRoot()
        finishTermination(children)
    }
}

private fun ProcessHandle.attachedChildren(): List<ProcessHandle> {
    if (!isAlive) return emptyList()
    val session = if (Platform.isWindows()) null else libc.getsid(pid().toInt())
    if (session == -1) return emptyList()
    return descendants().use { processes ->
        processes
            .filter { session == null || libc.getsid(it.pid().toInt()) == session }
            .toList()
            .asReversed()
    }
}

private interface PosixSessions : Library {
    fun getsid(pid: Int): Int
}

private val libc by lazy { Native.load(Platform.C_LIBRARY_NAME, PosixSessions::class.java) }
