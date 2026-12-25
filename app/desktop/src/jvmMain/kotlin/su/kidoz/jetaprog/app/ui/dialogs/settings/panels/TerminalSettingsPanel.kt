package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.terminal.TerminalProcessConfiguration
import su.kidoz.jetaprog.app.terminal.availableProfiles
import su.kidoz.jetaprog.app.terminal.detectTerminalProfiles
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.model.TerminalCursor
import su.kidoz.jetaprog.settings.model.TerminalOptions
import su.kidoz.jetaprog.settings.model.TerminalProfile
import su.kidoz.jetaprog.settings.model.TerminalSettings
import su.kidoz.jetaprog.settings.model.TerminalTabTitle
import java.util.UUID

@Composable
internal fun TerminalSettingsPanel(
    settings: TerminalSettings,
    onIntent: (SettingsIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val profile = settings.defaultProfile()
    val detected by produceState(emptyList<TerminalProfile>()) { value = detectTerminalProfiles() }
    val profiles = settings.availableProfiles(detected)
    val automatic = profile.id == TerminalProfile.AUTOMATIC

    fun update(next: TerminalSettings) = onIntent(SettingsIntent.SetTerminal(next))

    fun edit(next: TerminalProfile) = update(settings.withProfile(next))

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(vertical = Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Terminal", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Note("Changes apply to new tabs. Running shells keep their current settings.")
            }
            IntelliJButton("Restore defaults", { update(TerminalSettings()) }, style = ButtonStyle.SECONDARY)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            IntelliJDropdown(
                selectedItem = profile,
                items = profiles,
                onItemSelected = { update(settings.withProfile(it).copy(defaultProfileId = it.id)) },
                label = "Default shell",
                itemToString = { it.name },
                modifier = Modifier.weight(1f),
            )
            IntelliJButton("Add profile", {
                val index = generateSequence(1) { it + 1 }.first { n -> profiles.none { it.name == "Custom $n" } }
                val next = TerminalProfile(UUID.randomUUID().toString(), "Custom $index")
                update(settings.withProfile(next).copy(defaultProfileId = next.id))
            })
        }
        if (automatic) {
            Note("Automatic uses the system shell. On Windows, PowerShell is preferred and cmd.exe is the fallback.")
        } else {
            IntelliJTextField(profile.name, { edit(profile.copy(name = it)) }, label = "Profile name")
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                IntelliJTextField(
                    profile.executable,
                    { edit(profile.copy(executable = it)) },
                    label = "Executable path",
                    modifier = Modifier.weight(1f),
                )
                IntelliJButton("Browse…", {
                    chooseFile("shell", profile.executable)?.let { edit(profile.copy(executable = it)) }
                })
            }
        }
        IntelliJTextField(
            profile.arguments,
            { edit(profile.copy(arguments = it)) },
            label = "Shell arguments",
            placeholder = "One argument per line, without surrounding quotes",
            singleLine = false,
            inputModifier = Modifier.heightIn(min = 48.dp, max = 120.dp),
        )
        IntelliJTextField(
            profile.directory,
            { edit(profile.copy(directory = it)) },
            label = "Starting directory",
            placeholder = "Project root",
        )
        Note("Use ~ for your home folder or enter a path relative to the project root.")
        IntelliJTextField(
            profile.environment,
            { edit(profile.copy(environment = it)) },
            label = "Environment variables",
            placeholder = "NAME=value, one per line",
            singleLine = false,
            inputModifier = Modifier.heightIn(min = 54.dp, max = 144.dp),
        )
        Note("Values override the inherited environment. They are saved as plain text in User settings.")
        settings.issue()?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
        if (!automatic) {
            IntelliJButton(if (detected.any { it.id == profile.id }) "Reset profile" else "Remove profile", {
                update(
                    settings.copy(
                        profiles = settings.profiles.filterNot { it.id == profile.id },
                        defaultProfileId = TerminalProfile.AUTOMATIC,
                    ),
                )
            }, style = ButtonStyle.SECONDARY)
        }
        if (TerminalProcessConfiguration.isWindows()) {
            IntelliJCheckbox(settings.useConPty, { update(settings.copy(useConPty = it)) }, label = "Use ConPTY")
        }
        TerminalControls(settings.options) { update(settings.copy(options = it)) }
    }
}

@Composable
private fun TerminalControls(
    options: TerminalOptions,
    change: (TerminalOptions) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    IntelliJCheckbox(
        options.shellIntegration,
        { change(options.copy(shellIntegration = it)) },
        label = "Enable shell integration",
    )
    Note("Show the current folder and command status when the shell reports them.")
    IntelliJCheckbox(
        options.avoidDaemons,
        { change(options.copy(avoidDaemons = it)) },
        label = "Avoid persistent Gradle and Codex daemons",
    )
    Note("Stop Gradle after each build. Start Codex without a shared server in Bash, Zsh and Codex profiles.")
    IntelliJCheckbox(
        options.confirmClose,
        { change(options.copy(confirmClose = it)) },
        label = "Confirm before closing a running terminal",
    )
    Text("Appearance", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
    IntelliJDropdown(
        selectedItem = options.tabTitle,
        items = TerminalTabTitle.entries,
        onItemSelected = { change(options.copy(tabTitle = it)) },
        label = "Tab title",
        itemToString = {
            it.name
                .lowercase()
                .replace('_', ' ')
                .replaceFirstChar(Char::uppercase)
        },
        modifier = Modifier.fillMaxWidth(),
    )
    Note(
        when (options.tabTitle) {
            TerminalTabTitle.AUTOMATIC -> "Show the application title and detected program, or the shell and folder."
            TerminalTabTitle.APPLICATION_TITLE -> "Show the title sent by the application, such as a CLI task name."
            TerminalTabTitle.RUNNING_PROGRAM -> "Detect the executable started by a Windows shell when possible."
            TerminalTabTitle.SHELL_AND_DIRECTORY -> "Show the shell and the folder reported by shell integration."
        },
    )
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
        var empty by remember { mutableStateOf(false) }
        IntelliJTextField(
            value = if (empty && options.scrollbackLines == 0) "" else options.scrollbackLines.toString(),
            onValueChange = { value ->
                if (value.length <= 6 && value.all { it.isDigit() }) {
                    empty = value.isEmpty()
                    change(options.copy(scrollbackLines = value.toIntOrNull() ?: 0))
                }
            },
            label = "Scrollback lines",
            error = if (options.scrollbackLines !in 0..100_000) "Use 0–100,000." else null,
            modifier = Modifier.weight(1f),
        )
        IntelliJDropdown(
            selectedItem = options.cursor,
            items = TerminalCursor.entries,
            onItemSelected = { change(options.copy(cursor = it)) },
            label = "Cursor shape",
            itemToString = { it.name.lowercase().replaceFirstChar(Char::uppercase) },
            modifier = Modifier.weight(1f),
        )
    }
    IntelliJCheckbox(options.blinkCursor, { change(options.copy(blinkCursor = it)) }, label = "Blink cursor")
    IntelliJCheckbox(options.useEditorFont, { change(options.copy(useEditorFont = it)) }, label = "Use editor font")
    Text("Clipboard", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
    IntelliJCheckbox(
        options.copyOnSelection,
        { change(options.copy(copyOnSelection = it)) },
        label = "Copy on selection",
    )
    IntelliJCheckbox(
        options.pasteOnRightClick,
        { change(options.copy(pasteOnRightClick = it)) },
        label = "Paste on right-click",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
        IntelliJDropdown(
            selectedItem = options.ctrlCopy,
            items = listOf(false, true),
            onItemSelected = { change(options.copy(ctrlCopy = it)) },
            label = "Copy selection",
            itemToString = { if (it) "Ctrl+C" else "Ctrl+Shift+C" },
            modifier = Modifier.weight(1f),
        )
        IntelliJDropdown(
            selectedItem = options.ctrlPaste,
            items = listOf(false, true),
            onItemSelected = { change(options.copy(ctrlPaste = it)) },
            label = "Paste",
            itemToString = { if (it) "Ctrl+V" else "Ctrl+Shift+V" },
            modifier = Modifier.weight(1f),
        )
    }
    Note("Without a selection, Ctrl+C interrupts the running command. Shift+Insert also pastes.")
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth(),
        color = LocalIntelliJColors.current.textSecondary,
        style = MaterialTheme.typography.bodySmall,
    )
}
