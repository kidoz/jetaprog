package su.kidoz.jetaprog.app.terminal

import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** The Screen server owns the shell. The IDE only owns the independent PTY attachment. */
internal object PersistentShell {
    private val idPattern = Regex("jetaprog-[a-f0-9]{32}")
    private val program by lazy {
        listOf("/usr/bin/screen", "/opt/homebrew/bin/screen", "/usr/local/bin/screen")
            .firstOrNull { File(it).canExecute() }
    }

    val available get() = program != null

    fun newId(): String = "jetaprog-" + UUID.randomUUID().toString().replace("-", "")

    fun valid(id: String): Boolean = idPattern.matches(id)

    class Ended : IOException("The persistent shell has exited.")

    fun attach(
        id: String,
        directory: String,
        create: Boolean,
    ): Result<TerminalBackend> =
        runCatching {
            require(valid(id))
            val screen = checkNotNull(program) { "GNU Screen is unavailable." }
            if (create) {
                check(control(directory, "-c", "/dev/null", "-dmS", id) == 0) { "Could not start GNU Screen." }
                // The creating process returns before the server has published its socket.
                var retries = 40
                while (!exists(id) && retries-- > 0) Thread.sleep(25)
            }
            if (!exists(id)) throw Ended()
            // Never take a display away from a different client or create a shell on reconnect.
            PtyTerminalBackend
                .start(
                    listOf(screen, "-r", id),
                    directory,
                    environment = environment(),
                ).getOrThrow()
        }

    // Plain -ls exits 1 even on a match on macOS. Quiet listing returns 8 for no socket,
    // 9 for an attached session and 10 for one available to reattach.
    fun exists(id: String): Boolean = valid(id) && control(null, "-q", "-ls", id) in 9..10

    fun end(id: String): Boolean = valid(id) && (control(null, "-S", id, "-X", "quit") == 0 || !exists(id))

    private fun environment() =
        // GNU Screen does not forward the Kitty graphics commands consumed by the IDE.
        TerminalProcessConfiguration.environment(overrides = "TERM_PROGRAM=JetaProg").toMutableMap().apply {
            remove("STY")
            remove("WINDOW")
            put("TERM", "xterm-256color")
        }

    private fun control(
        directory: String?,
        vararg args: String,
    ): Int {
        val screen = checkNotNull(program) { "GNU Screen is unavailable." }
        val process =
            ProcessBuilder(screen, *args)
                .directory(directory?.let(::File))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .apply {
                    environment().clear()
                    environment().putAll(PersistentShell.environment())
                }.start()
        try {
            check(process.waitFor(3, TimeUnit.SECONDS)) { "GNU Screen timed out." }
            return process.exitValue()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
