package su.kidoz.jetaprog.app.ui.dialogs.configuration

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.configuration.BeforeLaunchTask
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.DeploymentSource
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.TomcatDeployment
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.TomcatRemoteSettings
import su.kidoz.jetaprog.configuration.tomcatDeployments

@Composable
internal fun TomcatEditor(
    config: RunConfiguration,
    configurations: List<RunConfiguration>,
    change: (RunConfiguration) -> Unit,
) {
    val settings = config.settings
    val local = settings as? TomcatLocalSettings
    val remote = settings as? TomcatRemoteSettings

    fun update(value: ConfigurationSettings) = change(config.copy(settings = value))
    val pages = listOf("Server", "Deployment", "Before launch")
    var page by remember(config.id) { mutableStateOf(pages.first()) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (name in pages) IntelliJButton(name, { page = name }, enabled = page != name)
    }
    when (page) {
        "Server" -> {
            if (local != null) {
                val servers =
                    configurations
                        .mapNotNull { it.settings as? TomcatLocalSettings }
                        .filter { it.serverName.isNotBlank() }
                        .associate { it.serverName to it.tomcatHome }
                if (servers.isNotEmpty()) {
                    IntelliJDropdown(
                        local.serverName,
                        servers.keys.toList() + "",
                        { update(local.copy(serverName = it, tomcatHome = servers[it].orEmpty())) },
                        label = "Registered installation",
                        itemToString = { it.ifBlank { "New installation" } },
                    )
                }
                Field(
                    "Installation name (reuse within this project)",
                    local.serverName,
                ) { update(local.copy(serverName = it)) }
                Field("Tomcat home", local.tomcatHome) { update(local.copy(tomcatHome = it)) }
                Field("Java home (blank uses IDE runtime)", local.javaHome) { update(local.copy(javaHome = it)) }
                Port("HTTP port", local.httpPort) { update(local.copy(httpPort = it)) }
                Port("JDWP port", local.debugPort) { update(local.copy(debugPort = it)) }
                Field("JVM options", local.jvmOptions) { update(local.copy(jvmOptions = it)) }
                var env by remember {
                    mutableStateOf(
                        local.environment.entries.joinToString("\n") { "${it.key}=${it.value}" },
                    )
                }
                IntelliJTextField(
                    env,
                    { value ->
                        env = value
                        val pairs =
                            value.lines().filter { it.isNotBlank() }.associate {
                                it.substringBefore('=').trim() to it.substringAfter('=', "")
                            }
                        update(local.copy(environment = pairs))
                    },
                    Modifier.fillMaxWidth(),
                    label = "Environment (NAME=value per line)",
                    singleLine = false,
                )
                IntelliJCheckbox(local.openBrowserOnStart, {
                    update(local.copy(openBrowserOnStart = it))
                }, label = "Open browser after startup")
                if (local.openBrowserOnStart) {
                    Field("Browser URL (blank uses application context)", local.browserUrl.orEmpty()) {
                        update(local.copy(browserUrl = it))
                    }
                }
            } else if (remote != null) {
                Field("Manager host", remote.host) { update(remote.copy(host = it)) }
                Port("Manager port", remote.httpPort) { update(remote.copy(httpPort = it)) }
                IntelliJCheckbox(remote.useHttps, { update(remote.copy(useHttps = it)) }, label = "Use HTTPS")
                Field("Manager path", remote.managerPath) { update(remote.copy(managerPath = it)) }
                Field("Manager username", remote.username) { update(remote.copy(username = it)) }
                Field(
                    "Password environment variable",
                    remote.passwordVariable,
                ) { update(remote.copy(passwordVariable = it)) }
                Field("JDWP host (use a local tunnel)", remote.debugHost) { update(remote.copy(debugHost = it)) }
                Port("JDWP port", remote.debugPort) { update(remote.copy(debugPort = it)) }
            }
        }

        "Deployment" -> {
            if (local != null) {
                IntelliJCheckbox(
                    local.deployOnStartup,
                    { update(local.copy(deployOnStartup = it)) },
                    label = "Deploy on startup",
                )
                IntelliJCheckbox(local.preserveSessionsOnRedeploy, {
                    update(local.copy(preserveSessionsOnRedeploy = it))
                }, label = "Preserve sessions on redeploy")
            }
            val items = settings.tomcatDeployments

            fun replace(values: List<TomcatDeployment>) {
                val (context, source) = values.first()
                val extras = values.drop(1)
                if (local != null) {
                    update(
                        local.copy(contextPath = context, deploymentSource = source, additionalDeployments = extras),
                    )
                }
                if (remote != null) {
                    update(
                        remote.copy(
                            contextPath = context,
                            deploymentSource = source,
                            additionalDeployments = extras,
                        ),
                    )
                }
            }
            items.forEachIndexed { index, item ->
                HorizontalDivider()

                fun changeItem(value: TomcatDeployment) = replace(items.toMutableList().apply { set(index, value) })
                Field("Application context", item.contextPath) { changeItem(item.copy(contextPath = it)) }
                SourceEditor(item.source, local != null) { changeItem(item.copy(source = it)) }
                if (items.size > 1) {
                    IntelliJButton("Remove deployment", { replace(items.filterIndexed { i, _ -> i != index }) })
                }
            }
            IntelliJButton("Add deployment", {
                replace(items + TomcatDeployment("/app${items.size}", DeploymentSource.WarFile("")))
            })
        }

        else -> {
            Text(
                "Tasks run in order before building deployment artifacts.",
                color = LocalIntelliJColors.current.textSecondary,
            )
            val tasks = config.beforeLaunch

            fun replace(values: List<BeforeLaunchTask>) = change(config.copy(beforeLaunch = values))
            tasks.forEachIndexed { index, task ->
                fun setTask(value: BeforeLaunchTask) = replace(tasks.toMutableList().apply { set(index, value) })
                when (task) {
                    is BeforeLaunchTask.GradleTask -> {
                        Field("Gradle task", task.taskPath) { setTask(task.copy(taskPath = it)) }
                    }

                    is BeforeLaunchTask.ShellCommand -> {
                        Field("Shell command", task.command) { setTask(task.copy(command = it)) }
                    }

                    is BeforeLaunchTask.RunConfiguration -> {
                        val choices =
                            configurations.filter {
                                it.id != config.id &&
                                    it.settings.tomcatDeployments.isEmpty() &&
                                    it.settings !is ConfigurationSettings.Compound
                            }
                        IntelliJDropdown(
                            task.configurationId,
                            choices.map { it.id },
                            { setTask(task.copy(configurationId = it)) },
                            itemToString = { id -> choices.find { it.id == id }?.name ?: "Missing configuration" },
                        )
                    }

                    else -> {
                        Text(task.toString(), color = LocalIntelliJColors.current.textPrimary)
                    }
                }
                IntelliJButton("Remove task", { replace(tasks.filterIndexed { i, _ -> i != index }) })
            }
            val other =
                configurations.firstOrNull {
                    it.id != config.id && it.settings.tomcatDeployments.isEmpty() &&
                        it.settings !is ConfigurationSettings.Compound
                }
            IntelliJDropdown(
                "Add task",
                listOf("Build", "Gradle", "Shell") + if (other != null) listOf("Configuration") else emptyList(),
                {
                    val task =
                        when (it) {
                            "Build" -> BeforeLaunchTask.Build
                            "Gradle" -> BeforeLaunchTask.GradleTask("build")
                            "Shell" -> BeforeLaunchTask.ShellCommand("")
                            else -> BeforeLaunchTask.RunConfiguration(requireNotNull(other).id)
                        }
                    replace(tasks + task)
                },
            )
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    change: (String) -> Unit,
) {
    IntelliJTextField(value, change, Modifier.fillMaxWidth(), label = label)
}

@Composable
private fun Port(
    label: String,
    value: Int,
    change: (Int) -> Unit,
) {
    Field(label, value.takeIf { it > 0 }?.toString().orEmpty()) {
        if (it.length <= 5 && it.all(Char::isDigit)) change(it.toIntOrNull() ?: 0)
    }
}

@Composable
private fun SourceEditor(
    source: DeploymentSource,
    local: Boolean,
    change: (DeploymentSource) -> Unit,
) {
    val choices =
        linkedMapOf<String, DeploymentSource>(
            "WAR file" to DeploymentSource.WarFile(""),
            "Gradle WAR" to DeploymentSource.GradleArtifact("war"),
            "Maven WAR" to DeploymentSource.MavenArtifact(),
        )
    if (local) choices["Exploded WAR"] = DeploymentSource.ExplodedWar("")
    val selected =
        choices.entries
            .find { it.value::class == source::class }
            ?.key
            .orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        IntelliJDropdown(selected, choices.keys.toList(), { change(choices.getValue(it)) }, label = "Artifact")
        when (source) {
            is DeploymentSource.WarFile -> {
                Field("WAR path", source.path) { change(source.copy(path = it)) }
            }

            is DeploymentSource.ExplodedWar -> {
                Field("Directory", source.path) { change(source.copy(path = it)) }
            }

            is DeploymentSource.GradleArtifact -> {
                Field("Gradle task", source.taskPath) { change(source.copy(taskPath = it)) }
                Field("WAR under build/", source.artifactPath) { change(source.copy(artifactPath = it)) }
            }

            is DeploymentSource.MavenArtifact -> {
                Field("Maven goals", source.goal) { change(source.copy(goal = it)) }
                Field(
                    "WAR under target/ (blank auto-detects)",
                    source.artifactPath,
                ) { change(source.copy(artifactPath = it)) }
            }
        }
    }
}
