package su.kidoz.jetaprog.build.cargo

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor

/** Cargo's resolved workspace, including implicit targets and inherited package settings. */
@Serializable
public data class CargoMetadata(
    @SerialName("workspace_root") val root: String,
    @SerialName("workspace_members") val members: List<String>,
    val packages: List<CargoMember>,
) {
    /** Use Cargo's membership rather than guessing from manifest paths. */
    public val crates: List<CargoMember> get() = packages.filter { it.id in members }

    /** Read local manifests only, without resolving or fetching registry dependencies. */
    public companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Query the selected crate using the host's trust-aware executor. */
        public suspend fun load(
            executor: ProcessExecutor,
            directory: String,
        ): CargoMetadata {
            val result =
                executor
                    .executeRaw(
                        ProcessConfig(
                            command = listOf("cargo", "metadata", "--offline", "--no-deps", "--format-version=1"),
                            workingDirectory = directory,
                            timeoutMillis = 15000,
                        ),
                    ).getOrThrow()
            check(result.isSuccess) { result.stderr.ifBlank { "Cargo metadata failed (${result.exitCode})" } }
            return json.decodeFromString(result.stdout)
        }
    }
}

/** Package identity and targets reported by Cargo. */
@Serializable
public data class CargoMember(
    val id: String,
    val name: String,
    val edition: String,
    @SerialName("manifest_path") val manifest: String,
    val targets: List<CargoMemberTarget>,
)

/** A build target and the features Cargo requires to enable it. */
@Serializable
public data class CargoMemberTarget(
    val name: String,
    val kind: List<String>,
    @SerialName("crate_types") val crateTypes: List<String> = emptyList(),
    @SerialName("required-features") val requiredFeatures: List<String> = emptyList(),
)
