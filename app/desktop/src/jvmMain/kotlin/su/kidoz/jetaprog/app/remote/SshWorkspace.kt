package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.settings.model.TerminalProfile
import java.security.MessageDigest
import java.text.Normalizer

internal const val MAX_FILE_BYTES = 1024 * 1024
internal const val MAX_TOTAL_BYTES = 12 * MAX_FILE_BYTES
internal const val MAX_FILES = 1500
internal const val SSH_PROFILE = "jetaprog.remote.ssh"
private const val TIMEOUT_MS = 60000L
private const val MAX_PORT = 65535
private val excluded =
    listOf("node_modules", "vendor", "target", "dist", "build", "out", "__pycache__", "id_rsa", "id_ed25519")
private val suffixes = listOf(".pem", ".key", ".p12", ".pfx", ".jks", ".keystore")
private val destination = Regex("""(?:[a-zA-Z0-9_][a-zA-Z0-9_.-]*@)?[a-zA-Z0-9_][a-zA-Z0-9_.-]*""")
private val reserved = Regex("""(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\..*)?""")
private val helper by lazy {
    checkNotNull(SshEndpoint::class.java.getResourceAsStream("/ssh/workspace.py")).bufferedReader().use {
        it.readText()
    }
}

private val gitCommon by lazy {
    val common = helper.substringBefore("# Explorer operations")
    check(common != helper)
    common + gitResource("workspace_git_common.py")
}

private fun gitResource(name: String): String =
    checkNotNull(SshEndpoint::class.java.getResource("/ssh/$name")).readText()

private val publicationHelper by lazy { gitCommon + gitResource("workspace_publish.py") }
private val verificationHelper by lazy { gitCommon + gitResource("workspace_verify.py") }
private val worktreeHelper by lazy { gitCommon + gitResource("workspace_worktrees.py") }
private val revisionHelper by lazy { gitCommon + gitResource("workspace_revision.py") }
private val gitHelper by lazy { revisionHelper + gitResource("workspace_git.py") }
private val integrationHelper by lazy { revisionHelper + gitResource("workspace_integration.py") }
private val conflictHelper by lazy { gitCommon + gitResource("workspace_conflict.py") }
private val stashHelper by lazy { gitCommon + gitResource("workspace_stash.py") }
private val commitHelper by lazy { gitCommon + gitResource("workspace_commit.py") }
private val syncHelper by lazy { gitCommon + gitResource("workspace_sync.py") }

internal fun String.digest(): String = MessageDigest.getInstance("SHA-256").digest(encodeToByteArray()).toHexString()

internal fun allowedSegment(name: String): Boolean =
    name.isNotEmpty() && !name.startsWith('.') && !name.endsWith(' ') && !name.endsWith('.') &&
        name.none { it.isISOControl() || it in "/\\:*?\"<>|" } && !reserved.matches(name) &&
        name !in excluded && suffixes.none { name.endsWith(it, true) }

internal fun String.quoted(): String = "'" + replace("'", "'\\''") + "'"

@Serializable
internal data class SshEndpoint(
    val host: String,
    val folder: String,
    val port: String = "",
) {
    val label: String get() = host + port.takeIf { it.isNotBlank() }?.let { ":$it" }.orEmpty() + " · $folder"
    val id: String get() = Json.encodeToString(this).digest()
    val problem: String? get() =
        when {
            !destination.matches(host) -> "Enter an SSH alias, hostname or user@host."

            port.isNotEmpty() && port.toIntOrNull() !in 1..MAX_PORT -> "Use a port from 1 to 65535 or leave it blank."

            !folder.startsWith("/") || folder.trim('/') == "" || folder.any { it.isISOControl() } ||
                folder.split('/').any { it == ".." || it == "." } -> "Enter an absolute remote project folder."

            else -> null
        }

    private fun arguments(terminal: Boolean): List<String> {
        require(problem == null) { problem.orEmpty() }
        return buildList {
            add(if (terminal) "-tt" else "-T")
            addAll(listOf("-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes", "-o", "ConnectTimeout=10"))
            addAll(listOf("-o", "ClearAllForwardings=yes", "-o", "ForwardAgent=no", "-o", "ForwardX11=no"))
            if (port.isNotEmpty()) addAll(listOf("-p", port))
            add(host)
        }
    }

    fun terminal(launch: RemoteCommand? = null): TerminalProfile {
        val command = launch?.preview ?: "cd ${folder.quoted()} && exec \"\$SHELL\" -i"
        return TerminalProfile(
            id = SSH_PROFILE,
            name = if (launch == null) "SSH · $host" else "SSH · $host · ${launch.label}",
            executable = "ssh",
            arguments = (arguments(true) + command).joinToString("\n"),
        )
    }

    fun agentCommand(adapter: String): List<String> {
        val launch = RemoteAgent.CUSTOM.command(this, adapter)
        return listOf("ssh", "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=2") +
            arguments(false) + launch.preview
    }

    fun forwardCommand(port: Int): List<String> {
        require(port in 1..MAX_PORT)
        return listOf("ssh", "-W", "127.0.0.1:$port", "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=2") +
            arguments(false)
    }

    fun publicationCommand(): List<String> =
        listOf("ssh") + arguments(false) + "python3 -c ${publicationHelper.quoted()}"

    fun verificationCommand(): List<String> =
        listOf("ssh", "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=2") +
            arguments(false) + "python3 -c ${verificationHelper.quoted()}"

    fun transferCommand(git: GitRequest? = null): List<String> {
        val script =
            when {
                git == null -> helper
                git.action.isWorktree -> worktreeHelper
                git.action.isIntegration -> integrationHelper
                git.action.isConflict -> conflictHelper
                git.action.isStash -> stashHelper
                git.action.isCommit -> commitHelper
                git.action.isSync -> syncHelper
                else -> gitHelper
            }
        return listOf("ssh") + arguments(false) + "python3 -c ${script.quoted()}"
    }
}

@Serializable
internal data class RemoteText(
    val path: String,
    val text: String,
    val executable: Boolean = false,
    val version: String = "",
) {
    val hash: String get() = text.digest()
}

@Serializable
internal data class Upload(
    val path: String,
    val text: String,
    val executable: Boolean,
    val expected: String?,
    val version: String? = null,
)

@Serializable
private data class Transfer(
    val root: String,
    val upload: Upload?,
    val resolved: String?,
    val maxBytes: Int,
    val maxTotal: Int,
    val maxFiles: Int,
    val excluded: List<String>,
    val suffixes: List<String>,
    val probe: Boolean,
    val resources: Boolean,
    val verify: Map<String, String>,
    val listing: FolderQuery?,
    val paths: List<String>,
    val change: FolderChange?,
    val search: SearchQuery?,
    val checkPath: String?,
    val git: GitRequest?,
)

@Serializable
internal data class RemoteSnapshot(
    val resolved: String = "",
    val files: List<RemoteText> = emptyList(),
    val skipped: Int = 0,
    val error: String? = null,
    val uploaded: Boolean = false,
    val changed: Boolean = false,
    val verified: Boolean = false,
    val resources: HostResources? = null,
    val page: FolderPage? = null,
    val results: SearchResults? = null,
    val status: FileStatus? = null,
    val git: GitStatus? = null,
) {
    fun validated(): RemoteSnapshot {
        error?.let { error(it.take(200)) }
        check(resolved.startsWith("/") && resolved != "/" && files.size <= MAX_FILES) { "Invalid workspace response." }
        val names = mutableSetOf<String>()
        var bytes = 0
        for (file in files) {
            val size = file.text.encodeToByteArray().size
            bytes += size
            val key = Normalizer.normalize(file.path, Normalizer.Form.NFC).lowercase()
            check(file.path.split('/').all(::allowedSegment) && names.add(key)) {
                "Remote filenames are unsupported or overlap. Choose another directory."
            }
            check(size <= MAX_FILE_BYTES && bytes <= MAX_TOTAL_BYTES && '\u0000' !in file.text) {
                "Invalid remote text."
            }
        }
        return this
    }
}

/** OpenSSH handles identity selection and the known-hosts store. Only JSON goes to stdin. */
internal class SshTransport(
    private val processes: ProcessExecutor,
) {
    suspend fun exchange(
        target: SshEndpoint,
        upload: Upload? = null,
        resolved: String? = null,
        probe: Boolean = false,
        resources: Boolean = false,
        verify: Map<String, String> = emptyMap(),
        listing: FolderQuery? = null,
        paths: List<String> = emptyList(),
        change: FolderChange? = null,
        search: SearchQuery? = null,
        checkPath: String? = null,
        git: GitRequest? = null,
    ): RemoteSnapshot =
        withContext(Dispatchers.IO) {
            require(paths.size <= MAX_FILES && paths.all { it.split('/').all(::allowedSegment) })
            if (listing != null) {
                require(listing.offset >= 0 && listing.limit == FOLDER_PAGE_SIZE)
                require(listing.folder.isEmpty() || listing.folder.split('/').all(::allowedSegment))
            }
            if (change != null) {
                require(listing != null && !listing.trash && resolved != null && change.problem(listing.folder) == null)
            }
            if (search != null) {
                require(resolved != null && search.problem == null)
                require(listing == null && change == null && paths.isEmpty() && upload == null && verify.isEmpty())
            }
            if (checkPath != null) {
                require(resolved != null && checkPath.split('/').all(::allowedSegment))
                require(listing == null && change == null && paths.isEmpty() && upload == null && verify.isEmpty())
                require(search == null && !resources && !probe)
            }
            if (git != null) {
                require(resolved != null && git.valid())
                require(listing == null && change == null && paths.isEmpty() && upload == null && verify.isEmpty())
                require(search == null && !resources && !probe && checkPath == null)
            }
            val request =
                Transfer(
                    target.folder,
                    upload,
                    resolved,
                    MAX_FILE_BYTES,
                    MAX_TOTAL_BYTES,
                    MAX_FILES,
                    excluded,
                    suffixes,
                    probe,
                    resources,
                    verify,
                    listing,
                    paths,
                    change,
                    search,
                    checkPath,
                    git,
                )
            val config =
                ProcessConfig(
                    command = target.transferCommand(git),
                    timeoutMillis = TIMEOUT_MS,
                    standardInput = Json.encodeToString(request),
                )
            val result =
                processes.executeRaw(config).getOrElse {
                    if (it is CancellationException) throw it
                    error("Could not run OpenSSH. Check installation and connection timeout.")
                }
            if (!result.isSuccess) {
                val reason =
                    when {
                        "host key" in result.stderr.lowercase() -> "Verify the host key in OpenSSH before connecting."
                        "Permission denied" in result.stderr -> "Check your SSH key or agent and remote permissions."
                        "python3" in result.stderr -> "The remote host needs Python 3."
                        else -> "Unable to connect. Check the SSH alias, port and remote folder."
                    }
                error(reason)
            }
            val snapshot =
                try {
                    Json.decodeFromString<RemoteSnapshot>(result.stdout)
                } catch (_: IllegalArgumentException) {
                    error("Unexpected SSH response. Check Python 3 and shell startup output.")
                }
            if (change != null && !snapshot.changed && snapshot.error != null) {
                throw FolderChangeRejected(snapshot.error.take(200))
            }
            snapshot.validated().also {
                check(it.uploaded == (upload != null) && it.verified == verify.isNotEmpty()) {
                    "Unexpected transfer response."
                }
                check(it.changed == (change != null)) { "Unconfirmed change. Refresh the folder and check Trash." }
                check((it.page != null) == (listing != null)) { "Unexpected directory response." }
                if (listing != null) {
                    check(it.files.isEmpty()) { "Unexpected file contents." }
                    checkNotNull(it.page).validate(listing.offset, listing.trash)
                }
                check((it.results != null) == (search != null)) { "Unexpected search response." }
                if (search != null) {
                    check(it.files.isEmpty()) { "Unexpected file contents." }
                    checkNotNull(it.results).validate(search)
                }
                check((it.git != null) == (git != null)) { "Unexpected Git response." }
                if (git != null) {
                    check(it.files.isEmpty()) { "Unexpected file contents." }
                    checkNotNull(it.git).validate(git)
                    it.git.worktrees?.let { list -> check(list.current == resolved) }
                }
                check(it.status?.path == checkPath) { "Unexpected file status." }
                if (checkPath != null) {
                    check(it.files.isEmpty() && it.status?.version?.isBlank() != true) { "Invalid file status." }
                }
                if (paths.isNotEmpty()) {
                    check(it.files.map { file -> file.path } == paths) { "Unexpected file selection." }
                }
                if (resolved != null) check(it.resolved == resolved) { "Remote folder changed. Compare again." }
            }
        }
}
