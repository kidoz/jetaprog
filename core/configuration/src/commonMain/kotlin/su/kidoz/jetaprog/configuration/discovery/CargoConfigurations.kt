package su.kidoz.jetaprog.configuration.discovery

import su.kidoz.jetaprog.build.cargo.CargoMetadata
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import java.io.File

/** Generate stable, editable targets from Cargo's resolved member list. */
public fun CargoMetadata.configurations(projectPath: String): List<RunConfiguration> {
    val project = File(projectPath).canonicalFile
    val workspace = File(root).canonicalFile
    require(workspace.startsWith(project)) { "Open the Cargo workspace at $root to import its members." }
    val directory = workspace.relativeTo(project).invariantSeparatorsPath.ifEmpty { null }
    return buildList {
        fun target(
            name: String,
            type: ConfigurationType,
            settings: ConfigurationSettings,
        ) {
            val label = if (directory == null) name else "$directory · $name"
            add(
                RunConfiguration(
                    ConfigurationId("cargo:${directory.orEmpty()}:$name"),
                    label,
                    type,
                    settings = settings,
                ),
            )
        }

        fun tasks(
            label: String,
            pkg: String?,
        ) {
            val all = pkg == null
            val build =
                ConfigurationSettings.CargoBuild(
                    packageName = pkg,
                    workingDirectory = directory,
                    workspace = all,
                )
            target("$label Build", ConfigurationType.CARGO_BUILD, build)
            target("$label Check", ConfigurationType.CARGO_BUILD, build.copy(checkOnly = true))
            target(
                "$label Test",
                ConfigurationType.CARGO_TEST,
                ConfigurationSettings.CargoTest(
                    packageName = pkg,
                    workingDirectory = directory,
                    workspace = all,
                ),
            )
            target(
                "$label Clippy",
                ConfigurationType.CARGO_CLIPPY,
                ConfigurationSettings.CargoClippy(
                    packageName = pkg,
                    workingDirectory = directory,
                    workspace = all,
                ),
            )
        }

        val members = crates.filter { File(it.manifest).canonicalFile.startsWith(project) }
        if (members.size > 1 || members.none { File(it.manifest).canonicalFile.parentFile == workspace }) {
            tasks("Cargo Workspace", null)
        }
        for (member in members) {
            val pkg = member.name
            tasks(pkg, pkg)
            for (item in member.targets) {
                val name = item.name
                val features = item.requiredFeatures
                when {
                    "bin" in item.kind || ("example" in item.kind && "bin" in item.crateTypes) -> {
                        val example = "example" in item.kind
                        val label =
                            when {
                                example -> "$pkg Example $name"
                                name == pkg -> "$pkg Run"
                                else -> "$pkg Run $name"
                            }
                        target(
                            label,
                            ConfigurationType.CARGO_RUN,
                            ConfigurationSettings.CargoRun(
                                packageName = pkg,
                                workingDirectory = directory,
                                features = features,
                                bin = name.takeUnless { example },
                                example = name.takeIf { example },
                            ),
                        )
                    }

                    "test" in item.kind -> {
                        target(
                            "$pkg Test $name",
                            ConfigurationType.CARGO_TEST,
                            ConfigurationSettings.CargoTest(
                                packageName = pkg,
                                workingDirectory = directory,
                                integrationTest = name,
                                features = features,
                            ),
                        )
                    }
                }
            }
        }
    }
}
