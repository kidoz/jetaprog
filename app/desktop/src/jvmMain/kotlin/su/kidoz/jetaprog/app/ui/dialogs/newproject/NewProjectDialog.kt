package su.kidoz.jetaprog.app.ui.dialogs.newproject

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.project.BuildTool
import su.kidoz.jetaprog.app.project.License
import su.kidoz.jetaprog.app.project.ProjectLanguage
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.HorizontalSplitter
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.NewProjectViewModel

/**
 * New Project wizard dialog.
 */
@Composable
public fun NewProjectDialog(
    viewModel: NewProjectViewModel,
    onBrowseLocation: () -> Unit,
) {
    val state by viewModel.state.collectAsState()

    DialogOverlay(
        isVisible = state.isVisible,
        onDismiss = { if (!state.isCreating) viewModel.dispatch(NewProjectIntent.Hide) },
    ) {
        DialogContainer(
            modifier = Modifier.width(Dimensions.dialogNewProjectWidth.dp),
        ) {
            key(state.currentStep, state.creationError) {
                Column(
                    Modifier
                        .weight(
                            1f,
                            fill = false,
                        ).verticalScroll(rememberScrollState())
                        .focusRestorer()
                        .focusGroup(),
                ) {
                    // Title
                    Text(
                        text = "New Project",
                        color = LocalIntelliJColors.current.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )

                    Spacer(modifier = Modifier.height(Spacing.lg.dp))

                    // Step indicator
                    StepIndicator(state)

                    Spacer(modifier = Modifier.height(Spacing.lg.dp))
                    HorizontalSplitter()
                    Spacer(modifier = Modifier.height(Spacing.lg.dp))

                    // Step content
                    when {
                        state.currentStep == 0 -> {
                            Step1Content(
                                state = state,
                                onNext = { viewModel.dispatch(NewProjectIntent.NextStep) },
                                onProjectNameChange = { viewModel.dispatch(NewProjectIntent.SetProjectName(it)) },
                                onProjectLocationChange = {
                                    viewModel.dispatch(
                                        NewProjectIntent.SetProjectLocation(it),
                                    )
                                },
                                onLanguageChange = { viewModel.dispatch(NewProjectIntent.SetLanguage(it)) },
                                onBuildToolChange = { viewModel.dispatch(NewProjectIntent.SetBuildTool(it)) },
                                onBrowseLocation = onBrowseLocation,
                            )
                        }

                        state.currentStep == 1 && state.needsPackage -> {
                            Step2Content(
                                state = state,
                                onNext = { viewModel.dispatch(NewProjectIntent.NextStep) },
                                onPackageNameChange = { viewModel.dispatch(NewProjectIntent.SetPackageName(it)) },
                            )
                        }

                        else -> {
                            state.creationError?.let {
                                Text(
                                    it,
                                    color = LocalIntelliJColors.current.error,
                                    fontSize = 12.sp,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                                Spacer(Modifier.height(Spacing.md.dp))
                            }
                            Step3Content(
                                state = state,
                                onGitInitChange = { viewModel.dispatch(NewProjectIntent.SetGitInit(it)) },
                                onCreateReadmeChange = { viewModel.dispatch(NewProjectIntent.SetCreateReadme(it)) },
                                onLicenseChange = { viewModel.dispatch(NewProjectIntent.SetLicense(it)) },
                                onSdkVersionChange = { viewModel.dispatch(NewProjectIntent.SetSdkVersion(it)) },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(Spacing.lg.dp))
                }
            }
            HorizontalSplitter()
            Spacer(modifier = Modifier.height(Spacing.md.dp))

            // Action buttons
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                IntelliJButton(
                    text = "Cancel",
                    enabled = !state.isCreating,
                    onClick = { viewModel.dispatch(NewProjectIntent.Hide) },
                )

                if (state.currentStep > 0) {
                    IntelliJButton(
                        text = "Back",
                        enabled = !state.isCreating,
                        onClick = { viewModel.dispatch(NewProjectIntent.PreviousStep) },
                    )
                }

                if (state.currentStep < state.totalSteps - 1) {
                    IntelliJButton(
                        text = "Next",
                        onClick = { viewModel.dispatch(NewProjectIntent.NextStep) },
                        style = ButtonStyle.PRIMARY,
                        enabled = state.isCurrentStepValid,
                    )
                } else {
                    IntelliJButton(
                        text =
                            when {
                                state.isCreating -> "Creating…"
                                state.creationError != null -> "Retry"
                                else -> "Create"
                            },
                        onClick = { viewModel.dispatch(NewProjectIntent.Create) },
                        style = ButtonStyle.PRIMARY,
                        enabled = state.canCreate,
                    )
                }
            }
        }
    }
}

@Composable
private fun StepIndicator(state: NewProjectState) {
    val currentStep = state.currentStep
    val stepLabels =
        buildList {
            add("Project")
            if (state.needsPackage) {
                add(
                    when (state.language) {
                        ProjectLanguage.GO -> "Module"
                        ProjectLanguage.VALA, ProjectLanguage.DOTPROLOG -> "Namespace"
                        else -> "Package"
                    },
                )
            }
            add("Options")
        }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < Dimensions.wizardStepLabelsMinWidth.dp) {
            Text(
                "Step ${currentStep + 1} of ${state.totalSteps} · ${stepLabels[currentStep]}",
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 13.sp,
            )
            return@BoxWithConstraints
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            stepLabels.forEachIndexed { index, label ->
                val isActive = index == currentStep
                val isCompleted = index < currentStep

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(Dimensions.compactActionSize.dp)
                                .clip(RoundedCornerShape(Dimensions.compactActionSize.dp / 2))
                                .background(
                                    when {
                                        isActive -> LocalIntelliJColors.current.accent
                                        isCompleted -> LocalIntelliJColors.current.success
                                        else -> LocalIntelliJColors.current.buttonBackground
                                    },
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${index + 1}",
                            color =
                                if (isActive ||
                                    isCompleted
                                ) {
                                    LocalIntelliJColors.current.buttonPrimaryForeground
                                } else {
                                    LocalIntelliJColors.current.textPrimary
                                },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Spacer(modifier = Modifier.width(Spacing.sm.dp))

                    Text(
                        text = label,
                        color =
                            if (isActive) {
                                LocalIntelliJColors.current.textPrimary
                            } else {
                                LocalIntelliJColors.current.textSecondary
                            },
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun Step1Content(
    state: NewProjectState,
    onNext: () -> Unit,
    onProjectNameChange: (String) -> Unit,
    onProjectLocationChange: (String) -> Unit,
    onLanguageChange: (ProjectLanguage) -> Unit,
    onBuildToolChange: (BuildTool) -> Unit,
    onBrowseLocation: () -> Unit,
) {
    // Echo edits immediately while the view model processes validation on its intent queue.
    var name by remember { mutableStateOf(state.projectName) }
    val nameFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { nameFocus.requestFocus() }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        IntelliJTextField(
            value = name,
            onValueChange = {
                name = it
                onProjectNameChange(it)
            },
            label = "Project Name",
            inputModifier = Modifier.focusRequester(nameFocus).advanceOnEnter(onNext),
            placeholder = "my-project",
            error = state.nameError.takeIf { name.isNotEmpty() },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
        ) {
            IntelliJTextField(
                value = state.projectLocation,
                onValueChange = onProjectLocationChange,
                label = "Location",
                placeholder = "/path/to/projects",
                error = state.locationError,
                inputModifier = Modifier.advanceOnEnter(onNext),
                modifier = Modifier.weight(1f),
            )

            Spacer(modifier = Modifier.width(Spacing.sm.dp))

            Box(
                modifier =
                    Modifier
                        .height(Dimensions.inputHeight.dp)
                        .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                        .background(LocalIntelliJColors.current.buttonBackground)
                        .clickable(onClick = onBrowseLocation)
                        .padding(horizontal = Spacing.sm.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Folder,
                    contentDescription = "Browse",
                    tint = LocalIntelliJColors.current.textSecondary,
                    modifier = Modifier.size(Dimensions.iconLg.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            IntelliJDropdown(
                selectedItem = state.language,
                items = ProjectLanguage.entries.toList(),
                onItemSelected = onLanguageChange,
                label = "Language",
                itemToString = { it.displayName },
                modifier = Modifier.weight(1f),
            )

            IntelliJDropdown(
                selectedItem = state.buildTool,
                items = state.availableBuildTools,
                onItemSelected = onBuildToolChange,
                label = "Build Tool",
                itemToString = { it.displayName },
                modifier = Modifier.weight(1f),
            )
        }

        if (state.nameError == null && state.projectLocation.isNotBlank()) {
            ProjectSummary(state)
        } else {
            Text(
                state.selectedTemplate.description,
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun Step2Content(
    state: NewProjectState,
    onNext: () -> Unit,
    onPackageNameChange: (String) -> Unit,
) {
    var packageName by remember { mutableStateOf(state.packageName) }
    val packageFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { packageFocus.requestFocus() }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        val packageLabel =
            when (state.language) {
                ProjectLanguage.KOTLIN, ProjectLanguage.JAVA -> "Package Name"
                ProjectLanguage.RUST -> "Crate Name"
                ProjectLanguage.C, ProjectLanguage.CPP -> "Project Name"
                ProjectLanguage.VALA, ProjectLanguage.DOTPROLOG -> "Namespace"
                ProjectLanguage.GO -> "Module Path"
            }

        val packagePlaceholder =
            when (state.language) {
                ProjectLanguage.KOTLIN, ProjectLanguage.JAVA -> "com.example.myproject"
                ProjectLanguage.RUST -> "my_crate"
                ProjectLanguage.C, ProjectLanguage.CPP -> "myproject"
                ProjectLanguage.VALA, ProjectLanguage.DOTPROLOG -> "MyApp"
                ProjectLanguage.GO -> "example.com/myapp"
            }

        IntelliJTextField(
            value = packageName,
            onValueChange = {
                packageName = it
                onPackageNameChange(it)
            },
            inputModifier = Modifier.focusRequester(packageFocus).advanceOnEnter(onNext),
            label = packageLabel,
            placeholder = packagePlaceholder,
            error = state.packageError,
        )

        ProjectSummary(state)
    }
}

@Composable
private fun Step3Content(
    state: NewProjectState,
    onGitInitChange: (Boolean) -> Unit,
    onCreateReadmeChange: (Boolean) -> Unit,
    onLicenseChange: (License) -> Unit,
    onSdkVersionChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        ProjectSummary(state)
        val sdkLabel =
            when (state.language) {
                ProjectLanguage.KOTLIN -> "Kotlin Version"
                ProjectLanguage.JAVA -> "Java Version"
                ProjectLanguage.RUST -> "Rust Version"
                ProjectLanguage.C -> "C Standard"
                ProjectLanguage.CPP -> "C++ Standard"
                ProjectLanguage.VALA -> "Vala Version"
                ProjectLanguage.DOTPROLOG -> "Target Framework"
                ProjectLanguage.GO -> "Go Version"
            }

        IntelliJDropdown(
            selectedItem = state.sdkVersion.ifEmpty { state.availableSdkVersions.firstOrNull() ?: "" },
            items = state.availableSdkVersions,
            onItemSelected = onSdkVersionChange,
            label = sdkLabel,
            enabled = !state.isCreating,
        )

        IntelliJDropdown(
            selectedItem = state.license,
            items = License.entries.toList(),
            onItemSelected = onLicenseChange,
            label = "License",
            enabled = !state.isCreating,
            itemToString = { it.displayName },
        )

        Spacer(modifier = Modifier.height(Spacing.xs.dp))

        IntelliJCheckbox(
            checked = state.initGit,
            onCheckedChange = onGitInitChange,
            label = "Initialize Git repository",
            enabled = !state.isCreating,
        )

        IntelliJCheckbox(
            checked = state.createReadme,
            onCheckedChange = onCreateReadmeChange,
            label = "Create README.md",
            enabled = !state.isCreating,
        )
    }
}

private fun Modifier.advanceOnEnter(onNext: () -> Unit): Modifier =
    onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.NumPadEnter)) {
            onNext()
            true
        } else {
            false
        }
    }

@Composable
private fun ProjectSummary(state: NewProjectState) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        Text(
            state.selectedTemplate.name,
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(state.projectPath, color = LocalIntelliJColors.current.textSecondary, fontSize = 12.sp)
    }
}
