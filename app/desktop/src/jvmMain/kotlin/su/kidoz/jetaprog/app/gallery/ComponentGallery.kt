package su.kidoz.jetaprog.app.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.JumpHistory
import su.kidoz.jetaprog.app.JumpItem
import su.kidoz.jetaprog.app.JumpKind
import su.kidoz.jetaprog.app.JumpTarget
import su.kidoz.jetaprog.app.SavedLayout
import su.kidoz.jetaprog.app.SplitTool
import su.kidoz.jetaprog.app.ToolLeaf
import su.kidoz.jetaprog.app.ToolPair
import su.kidoz.jetaprog.app.WorkspaceRecovery
import su.kidoz.jetaprog.app.WorkspaceSplit
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.agent.WorkspaceChange
import su.kidoz.jetaprog.app.rankJumps
import su.kidoz.jetaprog.app.ui.WorkspaceLayoutDialog
import su.kidoz.jetaprog.app.ui.WorkspaceSplitLayout
import su.kidoz.jetaprog.app.ui.agent.ActivityDialog
import su.kidoz.jetaprog.app.ui.agent.AgentCheckoutSummary
import su.kidoz.jetaprog.app.ui.agent.AgentChecksSection
import su.kidoz.jetaprog.app.ui.agent.AgentReviewPanel
import su.kidoz.jetaprog.app.ui.agent.AgentSessionShortcutHints
import su.kidoz.jetaprog.app.ui.agent.AgentSessionTabs
import su.kidoz.jetaprog.app.ui.agent.AgentTaskDetails
import su.kidoz.jetaprog.app.ui.agent.AgentTaskSidebar
import su.kidoz.jetaprog.app.ui.agent.AgentTaskSidebarState
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceContext
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherActions
import su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherState
import su.kidoz.jetaprog.app.ui.agent.PlanStep
import su.kidoz.jetaprog.app.ui.agent.PlanStepStatus
import su.kidoz.jetaprog.app.ui.agent.ReviewScope
import su.kidoz.jetaprog.app.ui.agent.SessionActivity
import su.kidoz.jetaprog.app.ui.agent.SessionPickerDialog
import su.kidoz.jetaprog.app.ui.agent.WorkspaceReviewState
import su.kidoz.jetaprog.app.ui.components.ActivityBadge
import su.kidoz.jetaprog.app.ui.components.ActivityBar
import su.kidoz.jetaprog.app.ui.components.ActivityBarItem
import su.kidoz.jetaprog.app.ui.components.BuildStatus
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.FileIcon
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJStatusBar
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.JetaProgLogo
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowHeader
import su.kidoz.jetaprog.app.ui.components.ToolWindowPath
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.debug.BreakpointMark
import su.kidoz.jetaprog.app.ui.debug.BreakpointMarker
import su.kidoz.jetaprog.app.ui.navigation.WorkspaceMatches
import su.kidoz.jetaprog.app.ui.navigation.WorkspaceResultRow
import su.kidoz.jetaprog.app.ui.panels.Avatar
import su.kidoz.jetaprog.app.ui.panels.ProblemsContent
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.welcome.ProjectOpening
import su.kidoz.jetaprog.app.ui.welcome.ProjectOpeningPane
import su.kidoz.jetaprog.app.ui.welcome.ProjectOpeningStage
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.WorkspaceDiagnostic
import su.kidoz.jetaprog.editor.syntax.Diagnostic
import su.kidoz.jetaprog.project.state.PanelLayout

/** A named color for the palette swatch grid. */
private data class Swatch(
    val name: String,
    val color: Color,
)

@Composable
private fun paletteSwatches(): List<Swatch> {
    val palette = LocalIntelliJColors.current
    return listOf(
        Swatch("background", palette.background),
        Swatch("backgroundDarker", palette.backgroundDarker),
        Swatch("surface", palette.surface),
        Swatch("surfaceElevated", palette.surfaceElevated),
        Swatch("surfaceHover", palette.surfaceHover),
        Swatch("accent", palette.accent),
        Swatch("accentSubtle", palette.accentSubtle),
        Swatch("treeSelectionBackground", palette.treeSelectionBackground),
        Swatch("success", palette.success),
        Swatch("warning", palette.warning),
        Swatch("error", palette.error),
        Swatch("info", palette.info),
        Swatch("iconKotlin", palette.iconKotlin),
        Swatch("iconFolder", palette.iconFolder),
        Swatch("editorCurrentLine", palette.editorCurrentLine),
        Swatch("editorSelectionActive", palette.editorSelectionActive),
    )
}

private val SPACING_STEPS: List<Pair<String, Int>> =
    listOf(
        "xxs" to Spacing.xxs,
        "xs" to Spacing.xs,
        "sm" to Spacing.sm,
        "md" to Spacing.md,
        "lg" to Spacing.lg,
        "xl" to Spacing.xl,
        "xxl" to Spacing.xxl,
    )

/**
 * A "Storybook"-style visual catalog of JetaProg's reusable composables and design tokens.
 *
 * Run [main] in `GalleryMain.kt` to browse it. Use it (and the screenshots) as the shared
 * visual index referenced by `DESIGN_CONTRACT.md`.
 */
@Composable
public fun ComponentGallery(modifier: Modifier = Modifier) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(LocalIntelliJColors.current.background)
                .verticalScroll(rememberScrollState())
                .padding(Spacing.xl.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xl.dp),
    ) {
        Text(
            text = "JetaProg Component Gallery",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = JetaProgFonts.codeFont,
        )

        GallerySection("Brand · JetaProgLogo") {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp)) {
                JetaProgLogo(modifier = Modifier.size(Dimensions.iconMd.dp))
                JetaProgLogo()
                JetaProgLogo(modifier = Modifier.size(Dimensions.activityBarWidth.dp))
            }
        }

        GallerySection("Welcome · Opening a project") {
            ProjectOpeningSample()
        }

        GallerySection("Agent · Model and reasoning") { AgentConfigSpecimen() }

        GallerySection("Agent · Questions and review feedback") {
            AgentCommunicationSpecimen()
        }

        GallerySection("Agent · GitHub pull requests") { GitHubPullSpecimen() }
        GallerySection("Agent · Workspace automation") {
            Box(Modifier.width(Dimensions.popupUsagesWidth.dp).height(Dimensions.dialogSettingsHeight.dp)) {
                WorkspaceAutomationSpecimen()
            }
        }
        GallerySection("Agent · Usage and cost") { AgentUsageSpecimen() }

        GallerySection("Agent · Task panel and telemetry") {
            var activeCheckout by remember { mutableStateOf(su.kidoz.jetaprog.app.agent.AgentCheckout.MAIN) }
            Box(Modifier.size(width = Dimensions.popupCompletionWidth.dp, height = 520.dp)) {
                su.kidoz.jetaprog.app.ui.agent.AgentTaskPanel(
                    state =
                        AgentUiState(
                            connection = su.kidoz.jetaprog.app.ui.agent.AgentConnection.CONNECTED,
                            telemetry =
                                su.kidoz.jetaprog.app.ui.agent.AgentSessionTelemetry(
                                    contextUsed = 32_000,
                                    contextSize = 200_000,
                                    cost =
                                        su.kidoz.jetaprog.app.ui.agent
                                            .AgentCost(0.142, "USD"),
                                    noticeItems =
                                        listOf(
                                            su.kidoz.jetaprog.app.ui.agent.AgentNotice(
                                                "warning",
                                                "Rate limit approaching",
                                                "80% of hourly window used.",
                                            ),
                                        ),
                                ),
                        ),
                    checks = emptyList(),
                    dispatch = {},
                    workspaceSwitcher =
                        su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherState(
                            main =
                                su.kidoz.jetaprog.app.ui.agent.AgentCheckoutSummary(
                                    checkout = su.kidoz.jetaprog.app.agent.AgentCheckout.MAIN,
                                    label = "Main",
                                    branch = "main",
                                    active = activeCheckout == su.kidoz.jetaprog.app.agent.AgentCheckout.MAIN,
                                    status = su.kidoz.jetaprog.app.agent.AgentSessionStatus.IDLE,
                                    statusLabel = "Idle",
                                    title = "Refactor parser",
                                ),
                            worktree =
                                su.kidoz.jetaprog.app.ui.agent.AgentCheckoutSummary(
                                    checkout = su.kidoz.jetaprog.app.agent.AgentCheckout.WORKTREE,
                                    label = "Worktree",
                                    branch = "jetaprog/a1b2c3d4",
                                    active = activeCheckout == su.kidoz.jetaprog.app.agent.AgentCheckout.WORKTREE,
                                    status = su.kidoz.jetaprog.app.agent.AgentSessionStatus.REVIEW_READY,
                                    statusLabel = "Review ready",
                                    title = "Add diff annotations",
                                    pendingFiles = 2,
                                    bringableFiles = 2,
                                    bringablePaths = listOf("src/Reader.kt", "src/Parser.kt"),
                                ),
                        ),
                    workspaceSwitcherActions =
                        su.kidoz.jetaprog.app.ui.agent.AgentWorkspaceSwitcherActions(
                            onSelectCheckout = { activeCheckout = it },
                        ),
                )
            }
        }

        GallerySection("Agent · SSH conversation") { RemoteChatSpecimen() }
        GallerySection("Workspace · SSH merge") { RemoteMergeSpecimen() }
        GallerySection("Workspace · Pending sync") { PendingSyncSpecimen() }
        GallerySection("Workspace · Sync queue") { RemoteQueueSpecimen() }
        GallerySection("Workspace · Remote files") { RemoteExplorerSpecimen() }
        GallerySection("Workspace · Remote Git") { RemoteGitSpecimen() }
        GallerySection("Workspace · Git cherry-pick and revert") { RemoteReplaySpecimen() }
        GallerySection("Workspace · Git worktrees") { RemoteWorktreesSpecimen() }
        GallerySection("Workspace · Git merge and rebase") { RemoteIntegrationSpecimen() }
        GallerySection("Workspace · Git conflict") { RemoteConflictSpecimen() }
        GallerySection("Workspace · Git stashes") { RemoteStashSpecimen() }
        GallerySection("Workspace · Git commit") { RemoteGitCommitSpecimen() }
        GallerySection("Workspace · Git sync") { RemoteGitSyncSpecimen() }
        GallerySection("Workspace · Remote branches") { RemoteBranchesSpecimen() }
        GallerySection("Workspace · Remote history") { RemoteHistorySpecimen() }
        GallerySection("Workspace · Remote blame") { RemoteBlameSpecimen() }
        GallerySection("Workspace · Remote search") { RemoteSearchSpecimen() }
        GallerySection("Workspace · Remote replace") { RemoteSearchSpecimen(replacing = true) }
        GallerySection("Workspace · Remote editor") { RemoteEditSpecimen() }
        GallerySection("Workspace · Remote file changed") { RemoteEditSpecimen(changed = true) }
        GallerySection("Workspace · Remote file actions") { RemoteManagementSpecimen() }
        GallerySection("Workspace · SSH file review") { RemoteReviewSpecimen() }
        GallerySection("Workspace · Remote environment") { RemoteEnvironmentSpecimen() }
        GallerySection("Workspace · Remote dashboard") { RemoteDashboardSpecimen() }
        GallerySection("Workspace · Worktree agents") { WorktreeAgentsSpecimen() }
        GallerySection("Workspace · Parallel tasks") { ParallelTasksSpecimen() }
        GallerySection("Workspace · Task history") { TaskHistorySpecimen() }
        GallerySection("Workspace · Task comparison") { TaskComparisonSpecimen() }
        GallerySection("Workspace · Guided merge") { GuidedMergeSpecimen() }
        GallerySection("Workspace · Merge verification") { VerificationSpecimen() }
        GallerySection("Workspace · Integration history") { IntegrationHistorySpecimen() }
        GallerySection("Workspace · Integration pull request") { IntegrationPullSpecimen() }
        GallerySection("Workspace · Watching a pull request") { IntegrationPullSpecimen(watching = true) }
        GallerySection("Workspace · Remote workspaces") { RemoteWorkspaceSpecimen() }
        GallerySection("Workspace · Jump results") {
            WorkspaceResultsSpecimen()
        }

        GallerySection("Workspace · Split panes") {
            WorkspaceSplitSpecimen()
        }

        GallerySection("Agent · Task sidebar") { SessionTabsSpecimen(sidebar = true) }

        GallerySection("Agent · Session tabs") {
            SessionTabsSpecimen()
        }

        GallerySection("Agent · Sessions to see") {
            ActivityBadgeSpecimen()
        }

        GallerySection("Agent · Workspace and checks") {
            Column(Modifier.width(Dimensions.popupSearchWidth.dp)) {
                AgentWorkspaceContext("/projects/jetaprog-worktree")
                AgentTaskDetails(
                    AgentUiState(plan = listOf(PlanStep("Verify the task layout", PlanStepStatus.IN_PROGRESS))),
                    dispatch = {},
                )
                AgentChecksSection(emptyList(), "/projects/jetaprog-worktree")
            }
        }

        GallerySection("Agent · Resume conversation") {
            Column(Modifier.width(Dimensions.popupSearchWidth.dp)) {
                su.kidoz.jetaprog.app.ui.agent.AgentRestorationNotice(
                    su.kidoz.jetaprog.app.ui.agent.SessionRestoration.Pending,
                )
            }
        }

        GallerySection("Agent · Message context") {
            su.kidoz.jetaprog.app.ui.agent.AgentContextInspectorContent(
                AgentUiState(
                    workspacePath = "/projects/jetaprog-worktree",
                    composerInput = "Explain the parser",
                    composerAttachments =
                        listOf(
                            su.kidoz.jetaprog.app.ui.agent
                                .ComposerAttachment("Parser.kt", "src/Parser.kt"),
                        ),
                    instructionPreview =
                        su.kidoz.jetaprog.app.ui.agent.ProjectInstructionPreview(
                            text = "Use project conventions.",
                        ),
                ),
                dispatch = {},
            )
        }

        GallerySection("Agent · Parallel agents") { ParallelAgentsSpecimen() }

        GallerySection("Agent · Review workspace") { ReviewWorkspaceSpecimen() }

        GallerySection("Agent · Workspace review") {
            var galleryReview by remember {
                mutableStateOf(
                    AgentUiState(
                        workspacePath = "/projects/jetaprog",
                        reviewScope = ReviewScope.WORKSPACE,
                        reviewComments =
                            listOf(
                                su.kidoz.jetaprog.app.ui.agent.ReviewComment(
                                    id = "sample-note",
                                    path = "src/Reader.kt",
                                    lines = "11-12",
                                    text = "Guard empty input before advancing the cursor.",
                                    scope = ReviewScope.WORKSPACE,
                                ),
                            ),
                        workspaceReview =
                            WorkspaceReviewState(
                                files =
                                    listOf(
                                        WorkspaceChange("src/Reader.kt", ' ', 'M'),
                                        WorkspaceChange("generated.kt", '?', '?'),
                                    ),
                                revision = 0,
                                preExistingPaths = emptySet(),
                                previewPath = "src/Reader.kt",
                                preview =
                                    "Working-tree changes\n" +
                                        "@@ -10,3 +10,4 @@ fun readToken() {\n" +
                                        " val head = buffer.peek()\n" +
                                        "-return parse(head)\n" +
                                        "+if (head == null) return Token.EOF\n" +
                                        "+return parse(head)\n" +
                                        " }",
                            ),
                    ),
                )
            }
            Column(Modifier.width(Dimensions.popupSearchWidth.dp).height(460.dp)) {
                AgentReviewPanel(
                    state = galleryReview,
                    dispatch = { intent ->
                        when (intent) {
                            is su.kidoz.jetaprog.app.ui.agent.AgentIntent.AddReviewComment -> {
                                galleryReview =
                                    galleryReview.copy(
                                        reviewComments =
                                            galleryReview.reviewComments +
                                                su.kidoz.jetaprog.app.ui.agent.ReviewComment(
                                                    id = "gallery-${galleryReview.reviewComments.size + 1}",
                                                    path = intent.path,
                                                    lines = intent.lines,
                                                    text = intent.text,
                                                    scope = galleryReview.reviewScope,
                                                ),
                                    )
                            }

                            is su.kidoz.jetaprog.app.ui.agent.AgentIntent.ResolveNote -> {
                                galleryReview =
                                    galleryReview.copy(
                                        reviewComments =
                                            galleryReview.reviewComments.map {
                                                if (it.id == intent.id) it.copy(resolved = intent.resolved) else it
                                            },
                                    )
                            }

                            is su.kidoz.jetaprog.app.ui.agent.AgentIntent.RemoveReviewComment -> {
                                galleryReview =
                                    galleryReview.copy(
                                        reviewComments =
                                            galleryReview.reviewComments.filterNot { it.id == intent.id },
                                    )
                            }

                            else -> {
                                // Gallery ignores navigation intents; only comment edits change the specimen.
                            }
                        }
                    },
                    files = emptyList(),
                    checks = emptyList(),
                )
            }
        }

        GallerySection("Buttons · IntelliJButton") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
                IntelliJButton(text = "Primary", onClick = {}, style = ButtonStyle.PRIMARY)
                IntelliJButton(text = "Secondary", onClick = {}, style = ButtonStyle.SECONDARY)
                IntelliJButton(text = "Danger", onClick = {}, style = ButtonStyle.DANGER)
                IntelliJButton(text = "With icon", onClick = {}, style = ButtonStyle.PRIMARY, icon = Icons.Default.Add)
                IntelliJButton(text = "Disabled", onClick = {}, enabled = false)
                IntelliJButton(text = "Open", onClick = {}, icon = Icons.Default.FolderOpen)
            }
        }

        GallerySection("Inputs · IntelliJTextField") {
            var text by remember { mutableStateOf("") }
            var errored by remember { mutableStateOf("oops") }
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
                IntelliJTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = "Project name",
                    placeholder = "my-project",
                )
                IntelliJTextField(
                    value = errored,
                    onValueChange = { errored = it },
                    label = "With error",
                    error = "Required",
                )
                IntelliJTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = "Search files",
                    trailingContent = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search files",
                            tint = LocalIntelliJColors.current.textSecondary,
                            modifier = Modifier.size(Dimensions.iconMd.dp),
                        )
                    },
                )
            }
        }

        GallerySection("Tool windows · Header actions") {
            ToolWindowHeaderSample()
        }

        GallerySection("Editor · Breakpoint markers") {
            BreakpointMarkerSample()
        }
        GallerySection("Tool windows · Diagnostics") {
            DiagnosticListSample()
        }

        GallerySection("File icons · FileIcon") {
            FileIconSamples()
        }

        GallerySection("Popup chrome · popupChrome + PopupListRow") {
            var selected by remember { mutableStateOf(1) }
            Column(
                modifier = Modifier.width(Dimensions.popupCompletionWidth.dp).popupChrome(),
            ) {
                listOf("Open recent project", "Reload from disk", "Reveal in Finder").forEachIndexed { index, label ->
                    PopupListRow(selected = index == selected, onClick = { selected = index }) {
                        Text(text = label, color = LocalIntelliJColors.current.textPrimary, fontSize = 13.sp)
                    }
                }
            }
        }

        GallerySection("Author avatars · Avatar") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
                listOf("Aleksandr K.", "Marta V.", "you", "Jane Doe").forEach { Avatar(author = it, size = 24.dp) }
            }
        }

        GallerySection("Color palette · IntelliJColors") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
            ) {
                paletteSwatches().forEach { SwatchCard(it) }
            }
        }

        GallerySection("Spacing scale · Spacing") {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                SPACING_STEPS.forEach { (name, value) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
                    ) {
                        Text(
                            text = "$name ($value)",
                            color = LocalIntelliJColors.current.textSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.width(80.dp),
                        )
                        Box(
                            modifier =
                                Modifier
                                    .size(
                                        width = (value * 6).dp,
                                        height = 12.dp,
                                    ).background(LocalIntelliJColors.current.accent),
                        )
                    }
                }
            }
        }

        GallerySection("Status bar · IntelliJStatusBar") {
            IntelliJStatusBar(
                gitBranch = "feature/welcome-screen",
                isDirty = true,
                errorCount = 0,
                warningCount = 2,
                lineInfo = "24:38",
                indentInfo = "4 spaces",
                languageInfo = "Kotlin",
                buildStatus = BuildStatus(success = true),
            )
        }
    }
}

private const val MAIN_CHECKOUT_PATH = "/projects/jetaprog"

/** Tall enough for every item of the activity bar. */
private val ACTIVITY_BAR_SPECIMEN_HEIGHT = 480.dp

/**
 * The count the activity bar carries while agent sessions hold something the user has not
 * seen yet: in the warning color while one waits for the user, in the accent color otherwise.
 */
@Composable
private fun ActivityBadgeSpecimen() {
    var selected by remember { mutableStateOf<ActivityBarItem?>(ActivityBarItem.PROJECT) }
    Box(modifier = Modifier.size(Dimensions.activityBarWidth.dp, ACTIVITY_BAR_SPECIMEN_HEIGHT)) {
        ActivityBar(
            selectedItem = selected,
            onItemClick = { selected = it },
            // Two sessions wait for the user; another one merely finished.
            badges =
                mapOf(
                    ActivityBarItem.AGENT to ActivityBadge(count = 2, warning = true),
                    ActivityBarItem.VCS to ActivityBadge(count = 1),
                ),
        )
    }
}

/**
 * The session strip with every session in view, then too narrow for them: the dots carry
 * each session's state, and the dropdown takes what does not fit.
 */
@Composable
internal fun SessionTabsSpecimen(sidebar: Boolean = false) {
    var activity by remember { mutableStateOf(false) }
    var alerts by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var activePath by remember { mutableStateOf(MAIN_CHECKOUT_PATH) }
    val runningPath = "$MAIN_CHECKOUT_PATH-a1b2c3d4"
    val waitingPath = "$MAIN_CHECKOUT_PATH-b2c3d4e5"
    val sessions =
        listOf(
            AgentCheckoutSummary(
                checkout = AgentCheckout.MAIN,
                label = "Main",
                branch = "main",
                path = MAIN_CHECKOUT_PATH,
                active = activePath == MAIN_CHECKOUT_PATH,
                status = AgentSessionStatus.IDLE,
                statusLabel = "Idle",
            ),
            AgentCheckoutSummary(
                checkout = AgentCheckout.WORKTREE,
                label = "Worktree",
                branch = "jetaprog/a1b2c3d4",
                path = runningPath,
                taskName = "Check parser",
                active = activePath == runningPath,
                status = AgentSessionStatus.RUNNING,
                statusLabel = "Running",
                isRunning = true,
            ),
            AgentCheckoutSummary(
                checkout = AgentCheckout.WORKTREE,
                label = "Worktree",
                branch = "jetaprog/b2c3d4e5",
                path = waitingPath,
                title = "Review workspace changes",
                active = activePath == waitingPath,
                status = AgentSessionStatus.WAITING_APPROVAL,
                statusLabel = "Waiting for approval",
            ),
        )
    val switcher =
        AgentWorkspaceSwitcherState(
            main = sessions.first(),
            worktrees = sessions.drop(1),
        )
    val actions =
        AgentWorkspaceSwitcherActions(
            onFindSession = { finding = true },
            onActivity = { activity = true },
            onSelectCheckout = { activePath = MAIN_CHECKOUT_PATH },
            onSelectWorktree = { activePath = it },
            onCycleSession = { forward ->
                val paths = sessions.map { it.path }
                activePath = paths[Math.floorMod(paths.indexOf(activePath) + if (forward) 1 else -1, paths.size)]
            },
            sessionShortcuts = AgentSessionShortcutHints("Ctrl+Tab", "Ctrl+Shift+Tab"),
        )
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        if (sidebar) {
            var visible by remember { mutableStateOf(true) }
            val tasks = remember { AgentTaskSidebarState { path, _ -> activePath = path } }
            if (visible) {
                AgentTaskSidebar(
                    tasks,
                    switcher,
                    actions,
                    Modifier.size(Dimensions.projectPanelWidth.dp, Dimensions.popupSearchHeight.dp),
                    temporary = false,
                    close = { visible = false },
                )
            } else {
                IntelliJButton("Show tasks", { visible = true })
            }
        } else {
            AgentSessionTabs(switcher = switcher, actions = actions)
        }
        if (activity) {
            val rows = sessions.map { SessionActivity(it) }
            ActivityDialog(rows, alerts, { alerts = it }, { activity = false }) { row, _ ->
                activePath = row.summary.path
                activity = false
            }
        }
        if (finding) {
            SessionPickerDialog(sessions, { finding = false }) {
                activePath = it.path
                finding = false
            }
        }
        if (!sidebar) {
            Box(modifier = Modifier.width(Dimensions.dialogSettingsNavWidth.dp)) {
                AgentSessionTabs(switcher = switcher, actions = actions)
            }
        }
    }
}

@Composable
private fun GallerySection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        Text(
            text = title.uppercase(),
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 11.sp,
            letterSpacing = 2.sp,
            fontFamily = JetaProgFonts.codeFont,
        )
        content()
    }
}

@Composable
private fun SwatchCard(swatch: Swatch) {
    Column(
        modifier =
            Modifier
                .width(150.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(LocalIntelliJColors.current.surface),
    ) {
        Box(modifier = Modifier.fillMaxWidth().size(height = 48.dp, width = 150.dp).background(swatch.color))
        Text(
            text = swatch.name,
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 11.sp,
            fontFamily = JetaProgFonts.codeFont,
            modifier = Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        )
    }
}

@Composable
internal fun FileIconSamples() {
    val names =
        listOf(
            "Main.kt",
            "App.java",
            "lib.rs",
            "main.go",
            "stub.pyi",
            "view.jsx",
            "app.mts",
            "io.h",
            "lib.hpp",
            "App.cs",
            "window.vala",
            "rules.pl",
            "build.gradle.kts",
            "query.sql",
            "query.postgres.sql",
            "query.sr.sql",
            "go.mod",
            "CMakeLists.txt",
            "data.json",
            "pod.yaml",
            "main.tf",
            "dev.tfvars",
            "config.hcl",
            ".gitignore",
            "README",
        )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        names.forEach { name ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                FileIcon(fileName = name)
                Text(text = name, color = LocalIntelliJColors.current.textSecondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
internal fun ToolWindowHeaderSample() {
    Column(Modifier.width(Dimensions.projectPanelWidth.dp)) {
        ToolWindowHeader("Project") {
            ToolWindowButton(Icons.Default.Refresh, {}, "Refresh")
            ToolWindowButton(Icons.Default.UnfoldLess, {}, "Collapse all folders", enabled = false)
        }
        ToolWindowPath(
            path = "src/Session.kt",
            parent = "src",
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 12.sp,
            modifier = Modifier.padding(Spacing.sm.dp),
        )
    }
}

@Composable
internal fun DiagnosticListSample() {
    val diagnostics =
        remember {
            DiagnosticSeverity.entries.mapIndexed { index, severity ->
                val start = TextPosition(index, 0)
                val message =
                    when (severity) {
                        DiagnosticSeverity.ERROR -> "Unresolved reference 'session'"
                        DiagnosticSeverity.WARNING -> "Parameter 'item' is never used"
                        DiagnosticSeverity.INFORMATION -> "Declaration can be simplified"
                        DiagnosticSeverity.HINT -> "Consider a named argument"
                    }
                WorkspaceDiagnostic(
                    DocumentUri.fromPath("/project/src/Session.kt"),
                    Diagnostic(TextRange(start, start), message, severity, "Kotlin"),
                )
            }
        }
    ProblemsContent(
        diagnostics,
        modifier = Modifier.size(Dimensions.toolWindowMaxWidth.dp, Dimensions.toolWindowDefaultBottomHeight.dp),
    )
}

@Composable
internal fun ProjectOpeningSample() {
    Box(Modifier.size(Dimensions.dialogNewProjectWidth.dp, Dimensions.welcomeActionMenuHeight.dp)) {
        ProjectOpeningPane(
            attempt = ProjectOpening(MAIN_CHECKOUT_PATH, stage = ProjectOpeningStage.RESTORING_WORKSPACE),
            accentIndex = 0,
            onIntent = {},
        )
    }
}

@Composable
internal fun BreakpointMarkerSample() {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
        BreakpointMark.entries.forEach { mark ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                BreakpointMarker(mark, conditional = mark == BreakpointMark.VERIFIED)
                Text(if (mark == BreakpointMark.VERIFIED) "Verified with condition" else mark.label)
            }
        }
    }
}

/** Interactive split and presets without opening a project or starting a tool. */
@Composable
internal fun WorkspaceSplitSpecimen() {
    var state by remember {
        val group = ToolPair(ToolLeaf(SplitTool.BROWSER), ToolLeaf(SplitTool.DIFF), below = true)
        mutableStateOf(WorkspaceRecovery(split = WorkspaceSplit().withPanes(group)))
    }
    var dialog by remember { mutableStateOf(false) }
    val colors = LocalIntelliJColors.current
    Box(Modifier.fillMaxWidth().height(Dimensions.popupSearchHeight.dp)) {
        WorkspaceSplitLayout(
            state.split,
            Modifier.fillMaxSize(),
            change = { state = state.copy(split = it) },
            configure = { dialog = true },
            secondary = { Text(it.label, color = colors.textPrimary) },
        ) {
            Text("Editor", color = colors.textPrimary)
            IntelliJButton("Workspace Layouts…", onClick = { dialog = true })
        }
        if (dialog) {
            WorkspaceLayoutDialog(
                state,
                apply = {
                    state = state.copy(split = it)
                    dialog = false
                },
                save = { state = state.saveLayout(SavedLayout(it, state.split, PanelLayout(), true)) },
                restore = {
                    state = state.copy(split = it.split)
                    dialog = false
                },
                remove = { state = state.copy(layouts = state.layouts - it) },
                dismiss = { dialog = false },
            )
        }
    }
}

/** The live search row with local sample data and working pins. */
@Composable
internal fun WorkspaceResultsSpecimen() {
    val items =
        remember {
            listOf(
                JumpItem(JumpTarget("Client", JumpKind.AGENT), "Review parser", "main", "Needs you", attention = true),
                JumpItem(JumpTarget("Client", JumpKind.TERMINAL), "Dev server", status = "Running", active = true),
                JumpItem(JumpTarget("Services", JumpKind.FILE), "TaskRunner.kt", "src/tasks", "Open"),
            )
        }
    var history by remember { mutableStateOf(JumpHistory().toggle(items.first().target)) }
    var selected by remember { mutableStateOf(items.first().target) }
    val matches =
        WorkspaceMatches(
            rows = rankJumps(items, "", history),
            history = history,
            toggle = { history = history.toggle(it) },
            select = {
                selected = it
                history = history.visit(it)
            },
        )
    Column(Modifier.fillMaxWidth()) {
        matches.rows.forEach { WorkspaceResultRow(it, matches, it.target == selected) }
    }
}
