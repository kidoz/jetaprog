package su.kidoz.jetaprog.app.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.acp.protocol.CreateTerminalRequest
import su.kidoz.jetaprog.acp.protocol.PermissionToolCall
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

private val sensitiveName = Regex("PASS|SECRET|TOKEN|KEY|CREDENTIAL|AUTH|COOKIE", RegexOption.IGNORE_CASE)

internal fun CreateTerminalRequest.approvalText(
    directory: String,
    root: String,
): String =
    buildString {
        append(formatTerminalCommand(command, args))
        if (directory != root) append("\nWorking directory: ${displayArgument(directory)}")
        for (variable in env) {
            val value = if (sensitiveName.containsMatchIn(variable.name)) "••••" else displayArgument(variable.value)
            append("\n${displayArgument(variable.name)}=$value")
        }
    }

internal data class ApprovedCommand(
    val executable: String,
    val args: List<String>,
    val cwd: String,
) {
    fun display(root: String): String =
        formatTerminalCommand(executable, args) +
            if (cwd == root) "" else "\nWorking directory: ${displayArgument(cwd)}"
}

private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun PermissionToolCall.commandForApproval(resolve: (String) -> String?): ApprovedCommand? {
    val input = rawInput as? JsonObject ?: return null
    if (input.keys.any { it !in setOf("command", "cmd", "args", "cwd") }) return null
    if ("command" in input && "cmd" in input) return null
    val executable = input.string("command") ?: input.string("cmd") ?: return null
    // A shell command string has no reliable argv boundaries. Display it but never reuse it.
    if ("args" !in input && executable.any { it.isWhitespace() }) return null
    val args =
        if ("args" in input) {
            val values = input["args"] as? JsonArray ?: return null
            values.map { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content ?: return null }
        } else {
            emptyList()
        }
    val cwd = if ("cwd" in input) input.string("cwd") ?: return null else "."
    return ApprovedCommand(executable, args, resolve(cwd) ?: return null)
}

/** A terminal callback has no tool ID. Only a fully specified matching operation can consume a grant. */
internal class AgentApprovals {
    private data class Edit(
        val path: String,
        val digest: String,
    )

    private val commands = ConcurrentHashMap<String, ApprovedCommand>()
    private val edits = ConcurrentHashMap<String, Edit>()

    fun record(
        id: String,
        command: ApprovedCommand,
    ) {
        commands[id] = command
    }

    fun record(
        id: String,
        path: String,
        content: String,
    ) {
        edits[id] = Edit(path, digest(content))
    }

    fun consume(command: ApprovedCommand): Boolean = commands.consumeOnce(command)

    fun consume(
        path: String,
        content: String,
    ): Boolean = edits.isNotEmpty() && edits.consumeOnce(Edit(path, digest(content)))

    fun remove(id: String) {
        commands.remove(id)
        edits.remove(id)
    }

    fun clear() {
        commands.clear()
        edits.clear()
    }

    private fun digest(content: String): String =
        MessageDigest.getInstance("SHA-256").digest(content.encodeToByteArray()).toHexString()

    private fun <T> ConcurrentHashMap<String, T>.consumeOnce(expected: T): Boolean {
        val id = entries.firstOrNull { it.value == expected }?.key ?: return false
        return remove(id, expected)
    }
}
