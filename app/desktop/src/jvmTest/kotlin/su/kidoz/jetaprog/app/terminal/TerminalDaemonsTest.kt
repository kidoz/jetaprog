package su.kidoz.jetaprog.app.terminal

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.settings.model.TerminalProfile
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TerminalDaemonsTest {
    @Test
    fun keepsProfileFlagsScriptsAndExplicitDaemonChoices() {
        val env = mutableMapOf("GRADLE_OPTS" to "-Xmx1g", "PROMPT_COMMAND" to "my_hook")
        val script = listOf("bash", "-c", "echo script")
        assertEquals(script, avoidTerminalDaemons(script, env))
        assertEquals("my_hook", env["PROMPT_COMMAND"])
        assertEquals("-Xmx1g -Dorg.gradle.daemon=false", env["GRADLE_OPTS"])
        val direct = listOf("codex.exe", "resume", "--last")
        assertEquals(listOf("codex.exe", "--no-daemon", "resume", "--last"), avoidTerminalDaemons(direct, env))
        assertEquals("-Xmx1g -Dorg.gradle.daemon=false", env["GRADLE_OPTS"])
        env["GRADLE_OPTS"] = "-Dorg.gradle.daemon=true"
        for (flag in listOf("--no-daemon", "--remote", "--remote=ws://localhost")) {
            val command = listOf("codex", flag)
            assertEquals(command, avoidTerminalDaemons(command, env))
        }
        assertEquals("-Dorg.gradle.daemon=true", env["GRADLE_OPTS"])
    }

    @Test
    fun interactiveShellsForwardArgumentsAndKeepStartupFiles() =
        runBlocking {
            for (shell in listOf("/bin/bash", "/bin/zsh").filter { File(it).canExecute() }) {
                val root = createTempDirectory("daemon test").toFile()
                try {
                    root.resolve(".zshenv").writeText("export STARTED=yes\n")
                    root.resolve(".zshrc").writeText("export READY=yes\n")
                    val executable = root.resolve("codex")
                    executable.writeText("#!/bin/sh\nprintf '<%s>' \"\$@\" >> calls\nexit 7\n")
                    assertTrue(executable.setExecutable(true))
                    val profile =
                        TerminalProfile(
                            executable = shell,
                            arguments = "-i",
                            environment = "HOME=$root\nZDOTDIR=$root\nPATH=$root:/usr/bin:/bin\nGRADLE_OPTS=-Xmx1g",
                        )
                    val backend =
                        PtyTerminalBackend.start(root.path, profile = profile, avoidDaemons = true).getOrThrow()
                    try {
                        val input =
                            $$"""
                            codex 'a b' '' 'x;y'
                            echo "$? $GRADLE_OPTS" > status
                            codex --no-daemon resume
                            codex --remote abc
                            echo "$STARTED $READY $ZDOTDIR" > startup
                            exit
                            """.trimIndent() + "\n"
                        backend.write(input.encodeToByteArray())
                        withTimeout(10_000) { backend.output.toList() }
                        assertEquals(
                            "<--no-daemon><a b><><x;y><--no-daemon><resume><--remote><abc>",
                            root.resolve("calls").readText(),
                        )
                        assertEquals("7 -Xmx1g -Dorg.gradle.daemon=false", root.resolve("status").readText().trim())
                        if (shell.endsWith("zsh")) {
                            assertEquals("yes yes $root", root.resolve("startup").readText().trim())
                        }
                    } finally {
                        backend.dispose()
                    }
                } finally {
                    root.deleteRecursively()
                }
            }
        }
}
