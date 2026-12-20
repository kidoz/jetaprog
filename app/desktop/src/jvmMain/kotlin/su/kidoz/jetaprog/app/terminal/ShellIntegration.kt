package su.kidoz.jetaprog.app.terminal

import java.io.File

/** Leave commands, scripts and custom prompt hooks alone. No project text is interpolated into shell code. */
internal fun integrateShell(
    command: List<String>,
    environment: MutableMap<String, String>,
): List<String> {
    val shell = File(command.first()).name.lowercase().removeSuffix(".exe")
    val args = command.drop(1)
    when (shell) {
        "powershell", "pwsh" -> {
            if (args.all { it.lowercase() in setOf("-nologo", "-noprofile") }) {
                return command + listOf("-NoExit", "-Command", powerShellPrompt)
            }
        }

        "cmd" -> {
            val key = environment.keys.firstOrNull { it.equals("PROMPT", ignoreCase = true) } ?: "PROMPT"
            val prompt = environment[key] ?: "\$P\$G"
            if (args.isEmpty() && prompt.equals("\$P\$G", ignoreCase = true)) {
                environment[key] = "\$E]133;A\$E\\\$E]9;9;\$P\$E\\\$P\$G"
            }
        }

        "bash" -> {
            if (args.all { it in setOf("-l", "--login", "-i") }) {
                val hook = """printf '\033]133;D;%s\007\033]9;9;%s\007' "$?" "${'$'}PWD""""
                environment.putIfAbsent("PROMPT_COMMAND", hook)
            }
        }
    }
    return command
}

// Wrap the profile's prompt after PowerShell has loaded it. OSC 9;9 reports the current directory.
private val powerShellPrompt =
    """
    ${'$'}global:JetaProgOriginalPrompt = ${'$'}function:prompt
    function global:prompt {
        ${'$'}text = & ${'$'}global:JetaProgOriginalPrompt
        [Console]::Write(([string][char]27 + ']133;A' + [char]7 + [char]27 + ']9;9;' + ${'$'}pwd.Path + [char]7))
        ${'$'}text
    }
    """.trimIndent()
