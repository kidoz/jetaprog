package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.agent.projectUserData
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseKeychain
import su.kidoz.jetaprog.database.JvmDatabaseProfileStore
import java.io.File

/** Enroll a previously reviewed, paused grant without putting the password in arguments or the environment. */
internal fun rememberDatabasePassword(args: Array<String>) {
    require(args.size == 3 && DatabaseKeychain.supported && File(args[1]).isDirectory) {
        "Expected --remember-mcp-password <project> <profile name> on macOS"
    }
    val project = projectUserData(args[1])
    val profiles = JvmDatabaseProfileStore(project.parentFile.parentFile.resolve("database-connections.json"))
    val sharing = DatabaseSharingStore(project.resolve("database-sharing"))
    runBlocking {
        val saved = profiles.load().getOrThrow()
        val profile = requireNotNull(saved.singleOrNull { it.name == args[2] }) { "Expected a unique saved profile" }
        val startup = sharing.load(saved)[profile.id]
        require(startup != null && startup.needsPassword && startup.keychainId == null) {
            "Enable scoped sharing on open with a session password first"
        }
        val console = System.console()
        val credential =
            if (console != null && console.isTerminal) {
                val input = requireNotNull(console.readPassword("Database password: "))
                try {
                    DatabaseCredential.fromPassword(input.concatToString())
                } finally {
                    input.fill('\u0000')
                }
            } else {
                DatabaseCredential.fromPassword(requireNotNull(readlnOrNull()))
            }
        val current = profiles.load().getOrThrow()
        check(
            credential.hasPassword && sharing.load(current)[profile.id] == startup &&
                current.singleOrNull { it.id == profile.id } == profile,
        ) {
            "Missing password or changed settings"
        }
        checkNotNull(sharing.remember(profile, startup, credential)) { "Could not save password in macOS Keychain" }
    }
}
