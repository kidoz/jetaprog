package su.kidoz.jetaprog.app.mcp

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.agent.requiresFileReview
import su.kidoz.jetaprog.app.build.java.buildLevelFor
import su.kidoz.jetaprog.app.build.java.validateAgentJava
import su.kidoz.jetaprog.app.inspection.FileInspection
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.DebugUiState
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.DockerBuildSettings
import su.kidoz.jetaprog.configuration.DockerComposeSettings
import su.kidoz.jetaprog.configuration.DockerRunSettings
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.SpringBootDevServerSettings
import su.kidoz.jetaprog.configuration.SpringBootSettings
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.TomcatRemoteSettings
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.prompts.Prompt
import su.kidoz.jetaprog.mcp.server.prompts.PromptArgument
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.resources.Resource
import su.kidoz.jetaprog.mcp.server.resources.ResourceContent
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolChoice
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.ContainedFileWalker
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.ScanExclusions
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathException
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.io.File

private val logger = KotlinLogging.logger {}

private suspend fun ProjectSession.javaMcpContext(
    path: String?,
    server: EmbeddedMcpServer,
): String? {
    val context = javaAgentContext(listOfNotNull(path)) ?: return null
    if (server.tools.get("validate_java") == null) return context
    return buildString {
        append(context)
        append("\nUse validate_java with the target path and full proposed content to check syntax and platform APIs. ")
        append("Set format to json and follow nextPage as page on the same draft.")
        if (server.tools.get("java_quick_fix") != null) {
            append(" Pass page, line and column to java_quick_fix.")
        }
        if (server.tools.get("java_quick_fix_batch") != null) {
            append(" Pass page and nonempty fixLocations as locations to java_quick_fix_batch.")
            append(" For another batch, use afterValidation.fixLocations only with the matching sourceSha256.")
        }
        append(" Match sourceSha256 and apply edits in order. Skip no_fix locations. Revalidate before writing.")
    }
}

/**
 * Registers the IDE's tools on the embedded MCP [server], exposing live workspace
 * context to external agents (a terminal `claude`/`codex`). Handlers read the
 * **current** [ProjectSession] each call via [currentSession], so they always
 * reflect the open project. When [compact] is enabled, clients can discover and invoke
 * secondary read-only queries through `inspect` and receive smaller preview pages.
 */
public fun registerIdeTools(
    server: EmbeddedMcpServer,
    fileSystem: FileSystem,
    currentSession: () -> ProjectSession?,
    onDestructiveTool: (String) -> Unit = {},
    requireReview: (String) -> Boolean = { false },
    compact: () -> Boolean = { false },
    editHistory: McpEditHistory? = null,
    approve: suspend (McpSensitiveAction, String) -> Boolean = { _, _ -> false },
) {
    server.tools.instructions = { names ->
        val grouped =
            if ("inspect" in names) {
                (mcpInspection + mcpJava).filter { server.tools.get(it) != null }
            } else {
                emptyList()
            }
        agentInstructions(names + grouped)
    }
    server.resources.registerJavaSkill()
    server.tools.groupReadOnly(
        name = "inspect",
        members = (mcpInspection + mcpJava) - setOf("project_info", "read_file", "search_text"),
        enabled = compact,
        recommend = { currentSession()?.suggestInspections().orEmpty() },
    )
    val fileHistory = McpFileHistory()
    val diagnosticHistory = McpChangeHistory()
    val gitHistory = McpChangeHistory()
    val pathGuard = WorkspacePathGuard { currentSession()?.projectPath }

    fun resolve(path: String): String = pathGuard.resolve(path)

    suspend fun authorize(
        name: String,
        action: McpSensitiveAction,
        message: String,
    ): Boolean {
        val review = requireReview(name)
        val requested =
            when {
                !review || action == McpSensitiveAction.REVIEW_RUN -> action
                action == McpSensitiveAction.RUN -> McpSensitiveAction.REVIEW_RUN
                else -> McpSensitiveAction.REVIEW
            }
        if (!approve(requested, message)) return false
        currentCoroutineContext().ensureActive()
        return (review || !requireReview(name)) && server.tools.get(name) != null
    }

    server.tools.tasks =
        McpGradleTasks(
            currentSession,
            { server.tools.get("run_gradle_task") != null && server.tools.get("build_status") != null },
        ) { message -> authorize("run_gradle_task", McpSensitiveAction.RUN, message) }

    server.tools.register(
        Tool(
            name = "read_file",
            outputSchema = readOutputSchema,
            annotations = ToolAnnotations(readOnlyHint = true),
            description = "Read a text file from the open project. Paths may be relative to the project root.",
            inputSchema =
                objectSchema(
                    "path" to "File path to read",
                    "source" to "disk (default) or editor. Line bounds are one-based and inclusive.",
                    "since" to
                        (
                            "Omit line bounds and pageSize. Start with start, then reuse the final revision. " +
                                "Join continued text first. In order, replace deleteCount lines at one-based startLine with text."
                        ),
                    required = listOf("path"),
                ) {
                    positiveField("startLine")
                    positiveField("endLine")
                    sizedPageFields()
                },
        ) { args ->
            val session = currentSession() ?: return@Tool ToolResult.Error("No project is open.")
            val path = args.sourceString("path") ?: return@Tool missing("path")
            session.readMcpFile(fileSystem, resolve(path), args, compact(), fileHistory)
        },
    )

    server.tools.register(
        Tool(
            name = "validate_java",
            annotations = ToolAnnotations(readOnlyHint = true),
            outputSchema = javaOutputSchema(validation = true),
            description =
                "Check Java syntax and platform APIs against the file's build without writing. " +
                    "Set format to json and follow nextPage as page. Keep the same draft for fix previews.",
            followUps =
                mapOf(
                    "java_quick_fix" to "Use java_quick_fix at one location.",
                    "java_quick_fix_batch" to "Pass page and fixLocations as locations to java_quick_fix_batch.",
                ),
            inputSchema =
                objectSchema(
                    "path" to "Project-relative Java source file path",
                    "content" to "Full proposed Java source, including unchanged lines",
                    required = listOf("path", "content"),
                ) {
                    javaPageSchema()
                    putJsonObject("format") {
                        put("type", "string")
                        put("description", "Choose json for diagnostics, level, sourceSha256 and fixLocations.")
                        put("default", "text")
                        putJsonArray("enum") {
                            add("text")
                            add("json")
                        }
                    }
                },
        ) { args ->
            val session = currentSession() ?: return@Tool ToolResult.Error("No project is open.")
            val path = args.sourceString("path")?.takeIf { it.isNotBlank() } ?: return@Tool missing("path")
            val content = args.sourceString("content") ?: return@Tool missing("content")
            val format = if ("format" in args) args.sourceString("format") else "text"
            if (format != "text" && format != "json") return@Tool ToolResult.Error("Expected format text or json.")
            val resolved =
                try {
                    WorkspacePathGuard { session.projectPath }.resolve(path)
                } catch (error: WorkspacePathException) {
                    return@Tool ToolResult.Error(error.message ?: "Invalid project path")
                }
            if (languageOf(resolved) != "java") return@Tool ToolResult.Error("Expected a Java source file.")
            val level = session.awaitJavaLevels().buildLevelFor(resolved)
            val report =
                args.javaValidationPage(resolved, content, level) ?: return@Tool ToolResult.Error(JAVA_PAGE_ERROR)
            if (currentSession() !== session || session.awaitJavaLevels().buildLevelFor(resolved) != level) {
                return@Tool ToolResult.Error("The project or build level changed. Run validate_java again.")
            }
            val data = report.validationJson(content, level)
            structured(data, if (format == "json") data.toString() else report.summary)
        },
    )

    server.tools.register(javaQuickFixTool(currentSession = currentSession))
    server.tools.register(javaQuickFixTool(batch = true, currentSession = currentSession))

    server.tools.register(
        Tool(
            name = "write_file",
            annotations = ToolAnnotations(readOnlyHint = false, destructiveHint = true),
            description = "Supply content or edits for a project file. Edits require expectedSha256 from a disk read.",
            inputSchema =
                objectSchema(
                    "path" to "File path to write",
                    "content" to "Full new file contents",
                    "expectedSha256" to "Base sourceSha256 from read_file or 'missing' for create only.",
                    required = listOf("path"),
                ) { fileEditSchema() },
        ) { args ->
            val path = args.sourceString("path") ?: return@Tool missing("path")
            val patching = "edits" in args
            if (patching == ("content" in args)) {
                return@Tool ToolResult.Error("Supply exactly one of content or edits.")
            }
            val expected = args.sourceString("expectedSha256")
            if (patching && (expected == null || expected == "missing")) {
                return@Tool ToolResult.Error("Edits require expectedSha256 from an existing disk file.")
            }
            val session = currentSession() ?: return@Tool ToolResult.Error("No project is open.")
            val resolved = resolve(path)
            if (session.dirtyEditor(resolved)) return@Tool ToolResult.Error("File has unsaved edits.")
            val before = if (fileSystem.exists(resolved)) fileSystem.readText(resolved).getOrThrow() else null
            if (expected != null && expected != (before?.let(::sourceSha256) ?: "missing")) {
                return@Tool ToolResult.Error("Stale base. Read the file again.")
            }
            val patch = if (patching) args.filePatch(requireNotNull(before)) else null
            val content = patch?.content ?: args.sourceString("content") ?: return@Tool missing("content")
            val report =
                if (languageOf(resolved) == "java") {
                    validateAgentJava(resolved, content, session.awaitJavaLevels().buildLevelFor(resolved))
                } else {
                    null
                }
            val needsReview =
                (before != null && expected == null) || requireReview("write_file") ||
                    requiresFileReview(session.projectPath, resolved)
            val action = if (needsReview) McpSensitiveAction.REVIEW else McpSensitiveAction.EDIT
            val relative = File(resolved).relativeTo(File(session.projectPath).canonicalFile).invariantSeparatorsPath
            val title = "Write $relative"
            val diff = patch?.preview ?: writePreview(before, content)
            if (diff.length > MAX_WRITE_PREVIEW) {
                return@Tool ToolResult.Error("Diff too large to review. Send a smaller edit.")
            }
            val description = listOfNotNull(title, report?.warning, diff).joinToString("\n")
            if (!authorize("write_file", action, description)) return@Tool denied(title)

            fun canCommit(): Boolean =
                currentSession() === session && resolve(path) == resolved &&
                    !session.dirtyEditor(resolved) && server.tools.get("write_file") != null &&
                    (needsReview || !requireReview("write_file"))
            currentCoroutineContext().ensureActive()
            if (!canCommit()) {
                return@Tool ToolResult.Error("The write target or permission changed during approval.")
            }
            fileSystem.writeReviewedText(resolved, content, before, ::canCommit).fold(
                onSuccess = { written ->
                    if (!written) return@Tool ToolResult.Error("Target or permission changed. Read the file again.")
                    editHistory?.record(
                        "write_file",
                        listOf(ReviewedFileChange(resolved, before.orEmpty(), content, patch?.ranges.orEmpty())),
                        diff,
                        created = before == null,
                    )
                    // Writes arrive from an external agent; make them visible rather than silent.
                    logger.info { "MCP write_file (${content.length} chars)" }
                    onDestructiveTool("Agent wrote ${File(resolved).name}")
                    val summary =
                        listOfNotNull(
                            "Wrote ${content.length} chars to $path",
                            report?.summary,
                        ).joinToString("\n")
                    if (patch == null) {
                        text(summary)
                    } else {
                        val hash = sourceSha256(content)
                        structured(
                            buildJsonObject {
                                put("path", relative)
                                put("appliedEdits", patch.count)
                                put("sourceSha256", hash)
                            },
                            "$summary\nsourceSha256: $hash",
                        )
                    }
                },
                onFailure = { ToolResult.Error("Failed to write $path: ${it.message}") },
            )
        },
    )

    server.tools.register(
        Tool(
            name = "list_directory",
            annotations = ToolAnnotations(readOnlyHint = true),
            description = "List the entries of a directory in the open project.",
            inputSchema = objectSchema("path" to "Directory path to list", required = listOf("path")) { pageFields() },
        ) { args ->
            val path = args.string("path") ?: return@Tool missing("path")
            fileSystem.listDirectory(resolve(path)).fold(
                onSuccess = { entries ->
                    val page = McpPage("directory:" + resolve(path), args.sourceString("cursor"), compact())
                    entries.sortedBy { it.name }.forEach {
                        page.add((if (it.isDirectory) "[dir]  " else "[file] ") + it.name)
                    }
                    page.finish("Empty directory.")
                },
                onFailure = { ToolResult.Error("Failed to list $path: ${it.message}") },
            )
        },
    )

    server.tools.register(
        Tool(
            name = "project_info",
            annotations = ToolAnnotations(readOnlyHint = true),
            description = "Get the project name, path, branch and Java levels, optionally for a specific source file.",
            inputSchema = objectSchema("path" to "Optional project-relative Java file path", required = emptyList()),
        ) { args ->
            val session = currentSession() ?: return@Tool text("No project is open.")
            val path =
                try {
                    args.string("path")?.takeIf { it.isNotBlank() }?.let(::resolve)
                } catch (error: WorkspacePathException) {
                    return@Tool ToolResult.Error(error.message ?: "Invalid project path")
                }
            val branch = session.gitViewModel.state.value.branch ?: "(no branch)"
            val project = "name: ${File(session.projectPath).name}\npath: ${session.projectPath}\nbranch: $branch"
            val levels = session.javaMcpContext(path, server)
            text(listOfNotNull(project, levels).joinToString("\n"))
        },
    )

    server.tools.register(
        Tool(
            name = "git_status",
            annotations = ToolAnnotations(readOnlyHint = true),
            description = "Get the Git status of the open project: branch, staged and unstaged changes.",
            inputSchema = objectSchema(required = emptyList()) { changeFields() },
        ) { args ->
            val session = currentSession() ?: return@Tool text("No project is open.")
            val git = session.gitViewModel.state.value
            if ("since" in args) return@Tool gitHistory.query(session, args, compact(), git.changeRows())
            if ("cursor" in args) return@Tool ToolResult.Error("Repeat the original since value with cursor.")
            val staged = git.staged.joinToString("\n") { "  + ${it.type} ${it.path}" }.ifEmpty { "  (none)" }
            val unstaged = git.unstaged.joinToString("\n") { "  + ${it.type} ${it.path}" }.ifEmpty { "  (none)" }
            text(
                "branch: ${git.branch ?: "(detached)"}  ↑${git.ahead} ↓${git.behind}\nStaged:\n$staged\nUnstaged:\n$unstaged",
            )
        },
    )

    server.tools.register(
        Tool(
            name = "get_diagnostics",
            annotations = ToolAnnotations(readOnlyHint = true),
            description = "Get current errors and warnings across the open workspace.",
            inputSchema = objectSchema(required = emptyList()) { changeFields() },
        ) { args ->
            val session = currentSession() ?: return@Tool text("No project is open.")
            val diagnostics = session.editorViewModel.state.value.workspaceDiagnostics
            if ("since" in args) {
                return@Tool diagnosticHistory.query(
                    session,
                    args,
                    compact(),
                    diagnostics.asSequence().map { it.changeRow() },
                )
            }
            val page = McpPage("diagnostics:" + session.projectPath, args.sourceString("cursor"), compact())
            diagnostics.forEach { item ->
                val diagnostic = item.diagnostic
                val tag = if (diagnostic.severity == DiagnosticSeverity.ERROR) "ERROR" else "WARN"
                page.add(
                    "[$tag] ${item.uri.value.filePath()}:${diagnostic.range.start.line + 1}: ${diagnostic.message}",
                )
            }
            page.finish("No workspace problems.")
        },
    )

    server.tools.register(
        Tool(
            name = "run_inspection",
            annotations = ToolAnnotations(readOnlyHint = true),
            description =
                "Run code inspections on one project file and return each finding's severity, rule, file, and line.",
            inputSchema =
                objectSchema(
                    "path" to "Optional project-relative file. Defaults to the active editor file.",
                    required = emptyList(),
                ),
        ) { args ->
            val session = currentSession() ?: return@Tool text("No project is open.")
            val requested = args.string("path")
            val absolute =
                if (requested.isNullOrBlank()) {
                    editorFilePath(session) ?: return@Tool text("No file is open. Pass a path to inspect.")
                } else {
                    try {
                        resolve(requested)
                    } catch (error: WorkspacePathException) {
                        return@Tool ToolResult.Error(error.message ?: "Path is outside the open project")
                    }
                }
            val file = File(absolute)
            if (file.isDirectory) return@Tool ToolResult.Error("Pass a file to inspect.")
            if (!file.isFile) {
                return@Tool ToolResult.Error("Failed to read ${requested ?: absolute}: file not found")
            }
            val content =
                if (editorFilePath(session)?.let { samePath(it, absolute) } == true) {
                    session.editorViewModel.state.value.content
                } else {
                    fileSystem.readText(absolute).getOrElse { error ->
                        return@Tool ToolResult.Error("Failed to read ${requested ?: absolute}: ${error.message}")
                    }
                }
            val inspection = session.inspectFile(absolute, content, session.sourceLanguage(absolute, content))
            text(formatInspection(session.projectPath, absolute, inspection))
        },
    )

    server.tools.register(
        Tool(
            name = "debug",
            description =
                "Report the debugger, toggle a breakpoint, or step a running session. Does not launch a program.",
            inputSchema =
                objectSchema(
                    "action" to
                        "status, breakpoint, resume, pause, stop, step_over, step_into, or step_out. Defaults to status.",
                    "path" to "Project-relative file for a breakpoint. Defaults to the active editor file.",
                    "line" to "1-based line for a breakpoint.",
                    required = emptyList(),
                ),
        ) { args ->
            val session = currentSession() ?: return@Tool text("No project is open.")
            debugAction(session, args, ::resolve) { action, message ->
                authorize("debug", action, message) && currentSession() === session
            }
        },
    )

    server.tools.register(
        Tool(
            name = "run_configurations",
            choice = { args ->
                if (args.string("action") == "select" && "id" !in args) {
                    currentSession()
                        ?.configurationViewModel
                        ?.state
                        ?.value
                        ?.configurations
                        ?.take(MAX_RUN_CONFIGURATIONS)
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { choices ->
                            ToolChoice(
                                "id",
                                "Choose a run configuration to select.",
                                choices.associate {
                                    it.id.value to
                                        oneLine(it.name)
                                },
                            )
                        }
                } else {
                    null
                }
            },
            description =
                "List run configurations or select the active one. Does not start a program.",
            inputSchema =
                objectSchema(
                    "action" to "list or select. Defaults to list.",
                    "id" to "Configuration id to select.",
                    required = emptyList(),
                ),
        ) { args ->
            val session = currentSession() ?: return@Tool text("No project is open.")
            runConfigurationsAction(session, args) { message ->
                authorize("run_configurations", McpSensitiveAction.EDIT, message) && currentSession() === session
            }
        },
    )

    server.tools.register(
        Tool(
            name = "search_text",
            annotations = ToolAnnotations(readOnlyHint = true),
            description = "Search project files for literal text and return matching file names and lines.",
            inputSchema =
                objectSchema(
                    "query" to "Literal text to find",
                    "path" to "Optional project-relative directory (defaults to project root)",
                    required = listOf("query"),
                ) { sizedPageFields() },
        ) { args ->
            val query = args.string("query")?.takeIf { it.isNotEmpty() } ?: return@Tool missing("query")
            val session = currentSession() ?: return@Tool text("No project is open.")
            val projectRoot = File(session.projectPath)
            val searchRoot = resolve(args.string("path") ?: ".")
            val preview = args.previewPage(compact()) ?: return@Tool ToolResult.Error("Invalid pageSize.")
            val page = McpPage("search:$preview:$searchRoot", args.sourceString("cursor"), preview)
            page.revision(query)
            val searchContext = currentCoroutineContext()
            var skipped = 0
            ContainedFileWalker(fileSystem).walk(
                rootPath = searchRoot,
                onDirectory = { entry ->
                    !ScanExclusions.skipDirectory(projectRoot.path, entry, SEARCH_EXCLUDED_DIRECTORIES)
                },
            ) { entry ->
                searchContext.ensureActive()
                if (entry.size == 0L) return@walk true
                val content =
                    if (entry.size in 1..MAX_SEARCH_FILE_BYTES) {
                        fileSystem.readText(entry.path).getOrNull()
                    } else {
                        null
                    }
                if (content == null) {
                    skipped++
                } else {
                    val relative = projectRelativePath(projectRoot, entry.path)
                    page.revision(relative)
                    page.revision(content)
                    content.lineSequence().forEachIndexed { index, line ->
                        searchContext.ensureActive()
                        if (query in line) page.add("$relative:${index + 1}:$line")
                    }
                }
                true
            }
            page.finish("No matches.", skipped)
        },
    )

    server.tools.register(
        Tool(
            name = "search_symbol",
            annotations = ToolAnnotations(readOnlyHint = true),
            description = "Find symbols. Navigate with path, line and column. Verify hits without a column.",
            outputSchema = symbolOutputSchema,
            inputSchema =
                objectSchema(
                    "query" to "Symbol name or camel-case pattern",
                    required = listOf("query"),
                ) { pageFields() },
        ) { args ->
            val query = args.string("query") ?: return@Tool missing("query")
            val session = currentSession() ?: return@Tool ToolResult.Error("No project is open.")
            val result = session.symbolResults(query, args.sourceString("cursor"), compact(), fileSystem)
            if (currentSession() !== session) return@Tool ToolResult.Error("Project changed.")
            result
        },
    )

    server.tools.register(
        Tool(
            name = "run_gradle_task",
            description = "Start Gradle once. Supply a fresh operationId for recovery.",
            followUps = mapOf("build_status" to "Follow nextCall to check the build."),
            inputSchema =
                objectSchema(
                    "task" to "Gradle task path",
                    "operationId" to "One-hour key of 1–128 ASCII letters, digits, dots, underscores or hyphens.",
                    required = listOf("task"),
                ),
        ) { args ->
            server.tools.startBuild(
                args,
                currentSession,
                { message -> authorize("run_gradle_task", McpSensitiveAction.RUN, message) },
                onDestructiveTool,
            )
        },
    )

    server.tools.register(
        Tool(
            name = "build_status",
            outputSchema = buildOutputSchema,
            description = "Look up a build by runId or operationId. Retains 16 past runs until project close.",
            annotations = ToolAnnotations(readOnlyHint = true),
            inputSchema =
                objectSchema(
                    "runId" to "Build invocation ID",
                    "operationId" to "Client ID supplied at start",
                    required = emptyList(),
                ),
        ) { args ->
            val session = currentSession() ?: return@Tool ToolResult.Error("No project is open.")
            val history = session.gradle.history

            fun lookup(id: String) = history.lookup(session.currentBuild(), id)
            val operation = args.sourceString("operationId")
            val run = args.sourceString("runId")
            when {
                operation != null && "runId" !in args -> history.operations.lookup(operation, ::lookup)
                run != null && "operationId" !in args -> lookup(run)
                else -> ToolResult.Error("Supply exactly one of runId or operationId.")
            }
        },
    )
    navigationTools.forEach { (name, description) ->
        server.tools.register(navigationTool(name, description, currentSession, compact))
    }
    insightTools.forEach { (name, description) ->
        server.tools.register(insightTool(name, description, server.tools, currentSession).withDeadline())
    }
    server.tools.register(languageBatch(server.tools, currentSession, compact).withDeadline())
    server.tools.register(
        restartLanguageServer(
            currentSession,
            { server.tools.get("lsp_health") != null && server.tools.get(RESTART) != null },
        ) {
            authorize(RESTART, McpSensitiveAction.REVIEW_RUN, it)
        },
    )
    val calls = JvmCallIndex()
    languageTools.forEach { (name, description) ->
        server.tools
            .register(
                languageTool(name, description, fileSystem, currentSession, compact, server.tools, calls)
                    .withDeadline(),
            )
    }
    val batches =
        McpBatchEdits(
            fileSystem,
            currentSession,
            {
                server.tools.get("edit_files") != null &&
                    server.tools.get("read_file") != null &&
                    server.tools.get("write_file") != null
            },
            onDestructiveTool,
            editHistory,
        ) { message -> authorize("edit_files", McpSensitiveAction.REVIEW, message) }
    server.tools.register(batches.tool())
    languageEdits.forEach { (name, description) ->
        val providers =
            when (name) {
                "apply_formatting" -> listOf("format_document")
                "apply_completion" -> listOf("get_completions", "resolve_completion")
                else -> listOf("code_actions")
            }
        val edits =
            McpBatchEdits(
                fileSystem,
                currentSession,
                {
                    (providers + listOf(name, "read_file", "write_file")).all { server.tools.get(it) != null }
                },
                onDestructiveTool,
                editHistory,
            ) { message -> authorize(name, McpSensitiveAction.REVIEW, message) }
        server.tools.register(
            edits.tool(name, description, languageEditSchema(name)) { session, input ->
                input.checkDiscovery { server.tools.get(it) != null }
                val patch = session.languagePatch(name, input, fileSystem, calls)
                input.checkDiscovery { server.tools.get(it) != null }
                patch
            },
        )
    }
    server.tools.register(
        renameTool(
            fileSystem,
            currentSession,
            {
                server.tools.get("rename_symbol") != null &&
                    server.tools.get("write_file") != null
            },
            onDestructiveTool,
            editHistory,
        ) { message -> authorize("rename_symbol", McpSensitiveAction.REVIEW, message) },
    )

    server.resources.register(
        Resource(
            uri = "jetaprog://project/context",
            name = "JetaProg project context",
            description = "Live project, editor, Java language levels, diagnostics, build, and test context.",
            mimeType = "text/plain",
        ) {
            val session =
                currentSession()
                    ?: return@Resource ResourceContent.Text("No project is open.")
            val editor = session.editorViewModel.state.value
            val gradle = session.currentBuild()
            ResourceContent.Text(
                buildString {
                    appendLine("project: ${session.projectPath}")
                    appendLine("branch: ${session.gitViewModel.state.value.branch ?: "(detached)"}")
                    appendLine("open files: ${editor.tabs.joinToString { it.name }}")
                    val activeJava = editorFilePath(session)?.takeIf { languageOf(it) == "java" }
                    session.javaMcpContext(activeJava, server)?.let { appendLine(it) }
                    appendLine("problems: ${editor.workspaceDiagnostics.size}")
                    appendLine("build running: ${gradle.isRunning}")
                    gradle.lastBuildResult?.let { appendLine("last build succeeded: ${it.success}") }
                    gradle.testRun?.let {
                        appendLine(
                            "tests: ${it.passedCount} passed, ${it.failedCount} failed, " +
                                "${it.skippedCount} skipped",
                        )
                    }
                },
            )
        },
    )

    server.resources.register(
        Resource(
            uri = "jetaprog://editor/active",
            name = "Active editor document",
            description = "Unsaved content of the active editor document.",
            mimeType = "text/plain",
        ) {
            val state = currentSession()?.editorViewModel?.state?.value
            ResourceContent.Text(
                state
                    ?.activeDocumentUri
                    ?.takeIf {
                        pathGuard.isInsideWorkspace(it.value.filePath())
                    }?.let { "${it.value}\n\n${state.content}" }
                    ?: "No active document.",
            )
        },
    )

    server.resources.observe("jetaprog://editor/active") {
        currentSession()
            ?.editorViewModel
            ?.state
            ?.value
            ?.let { it.activeDocumentUri to it.content }
    }
    server.resources.observe("jetaprog://project/context") {
        currentSession()?.let { session ->
            val editor = session.editorViewModel.state.value
            val build = session.currentBuild()
            listOf(
                session.gitViewModel.state.value.branch,
                editor.activeDocumentUri,
                editor.tabs.map { it.name },
                editor.workspaceDiagnostics,
                build.runId,
                build.isRunning,
                build.lastBuildResult,
                build.testRun,
            )
        }
    }

    server.prompts.register(
        Prompt(
            name = "self_host",
            description = "Plan and implement a change in the JetaProg codebase using live IDE context.",
            arguments = listOf(PromptArgument("goal", "The JetaProg change to implement", required = true)),
        ) { args ->
            val goal = args.string("goal") ?: "Improve JetaProg"
            "Work on the open JetaProg project. Goal: $goal. " +
                "Inspect jetaprog://project/context first, preserve existing changes, run focused tests, and report verification."
        },
    )
}

internal fun objectSchema(
    vararg properties: Pair<String, String>,
    required: List<String>,
    additionalFields: JsonObjectBuilder.() -> Unit = {},
): JsonObject =
    buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            properties.forEach { (name, description) ->
                putJsonObject(name) {
                    put("type", "string")
                    put("description", description)
                }
            }
            additionalFields()
        }
        putJsonArray("required") { required.forEach { add(it) } }
    }

private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

private val DEBUG_CONTROL = setOf("resume", "pause", "stop", "step_over", "step_into", "step_out")

private suspend fun debugAction(
    session: ProjectSession,
    args: JsonObject,
    resolve: (String) -> String,
    approve: suspend (McpSensitiveAction, String) -> Boolean,
): ToolResult {
    val action = args.string("action")?.trim()?.takeIf { it.isNotEmpty() } ?: "status"
    if (action != "status" && action != "breakpoint" && action !in DEBUG_CONTROL) {
        return ToolResult.Error("Unknown debug action: $action")
    }
    if (action == "status") {
        return text(formatDebug(session.projectPath, session.currentDebug()))
    }
    if (action == "breakpoint") {
        val line = args.string("line")?.toIntOrNull()
        if (line == null || line < 1) return ToolResult.Error("Pass a 1-based line.")
        val requested = args.string("path")
        val absolute =
            if (requested.isNullOrBlank()) {
                editorFilePath(session) ?: return text("No file is open. Pass a path and a 1-based line.")
            } else {
                try {
                    resolve(requested)
                } catch (error: WorkspacePathException) {
                    return ToolResult.Error(error.message ?: "Path is outside the open project")
                }
            }
        val file = File(absolute)
        if (file.isDirectory) return ToolResult.Error("Pass a file for the breakpoint.")
        if (!file.isFile) return ToolResult.Error("Failed to read ${requested ?: absolute}: file not found")
        val description = "Toggle breakpoint in ${file.name}:$line"
        if (!approve(McpSensitiveAction.EDIT, description)) return denied(description)
        val stored = editorFilePath(session)?.takeIf { samePath(it, absolute) } ?: absolute
        val state = session.debugViewModel.perform(DebugIntent.ToggleBreakpoint(stored, line))
        return text("requested: breakpoint\n" + formatDebug(session.projectPath, state))
    }
    val current = session.currentDebug()
    if (!current.hasSession) {
        return text("No debug session is running.\n" + formatDebug(session.projectPath, current))
    }
    val description = "Debug $action"
    if (!approve(McpSensitiveAction.RUN, description)) return denied(description)
    val intent =
        when (action) {
            "resume" -> DebugIntent.Resume
            "pause" -> DebugIntent.Pause
            "stop" -> DebugIntent.Stop
            "step_over" -> DebugIntent.StepOver
            "step_into" -> DebugIntent.StepInto
            else -> DebugIntent.StepOut
        }
    val state = session.debugViewModel.perform(intent)
    return text("requested: $action\n" + formatDebug(session.projectPath, state))
}

internal fun formatDebug(
    projectPath: String,
    state: DebugUiState,
): String {
    val lines = mutableListOf("status: ${state.status}")
    state.stoppedAt?.let { stopped ->
        lines += "stopped: ${projectRelative(projectPath, stopped.path)}:${stopped.line}"
    }
    if (!state.hasSession) lines += "No debug session is running."
    if (state.frames.isNotEmpty()) {
        lines += "frames:"
        state.frames.take(MAX_DEBUG_LINES).forEach { frame ->
            val mark = if (frame.isCurrent) "*" else " "
            lines += "$mark ${frame.method} ${frame.location}"
        }
    }
    if (state.variableValues.isNotEmpty()) {
        lines += "variables:"
        state.variableValues.entries.take(MAX_DEBUG_LINES).forEach { (name, value) ->
            lines += "  $name = $value"
        }
    }
    if (state.breakpoints.isNotEmpty()) {
        lines += "breakpoints:"
        state.breakpoints.take(MAX_DEBUG_LINES).forEach { breakpoint ->
            val flag = if (breakpoint.enabled) "enabled" else "disabled"
            lines += "  ${projectRelative(projectPath, breakpoint.file)}:${breakpoint.line} $flag"
        }
    }
    return lines.joinToString("\n")
}

private fun projectRelative(
    projectPath: String,
    absolutePath: String,
): String {
    val root = File(projectPath)
    val file = File(absolutePath)
    return if (file.startsWith(root)) file.relativeTo(root).path else absolutePath
}

internal fun formatInspection(
    projectPath: String,
    absolutePath: String,
    inspection: FileInspection,
): String =
    when (inspection) {
        FileInspection.Disabled -> {
            "Inspections are disabled."
        }

        FileInspection.Excluded -> {
            "This path is excluded from inspections."
        }

        is FileInspection.Findings -> {
            if (inspection.results.isEmpty()) {
                "No problems."
            } else {
                val root = File(projectPath)
                val file = File(absolutePath)
                val shown = if (file.startsWith(root)) file.relativeTo(root).path else absolutePath
                inspection.results.take(MAX_INSPECTION_RESULTS).joinToString("\n") { result ->
                    val line = result.range.start.line + 1
                    "[${result.severity}] ${result.ruleId.value} $shown:$line: ${result.message}"
                }
            }
        }
    }

private fun ProjectSession.suggestInspections(): List<String> =
    buildList {
        val editor = editorViewModel.state.value
        if (editor.workspaceDiagnostics.isNotEmpty()) add("get_diagnostics")
        if (currentBuild().runId != null) add("build_status")
        val path = editorFilePath(this@suggestInspections)
        if (path == null) {
            add("list_directory")
        } else {
            val caret = editor.cursor
            val language = languageOf(path)
            val diagnostic =
                editor.workspaceDiagnostics.any {
                    it.uri == editor.activeDocumentUri &&
                        caret.position in it.diagnostic.range.start..it.diagnostic.range.end
                }
            if (diagnostic || caret.hasSelection) add("code_actions")
            if (diagnostic) add("get_file_diagnostics")
            if (language == "java") add("validate_java")
            if (caret.hasSelection && language in setOf("java", "kotlin")) add("prepare_rename")
            if (caret.position.line > 0 || caret.position.column > 0) {
                add("get_hover")
                add("document_highlights")
            }
            add("go_to_definition")
            add("find_references")
            add("lsp_status")
            add("get_hover")
            add("document_symbols")
        }
        add("search_symbol")
        add("git_status")
    }

private fun editorFilePath(session: ProjectSession): String? {
    val uri =
        session.editorViewModel.state.value.activeDocumentUri
            ?.value ?: return null
    if (!uri.startsWith("file://")) return null
    return uri.filePath()
}

private fun samePath(
    left: String,
    right: String,
): Boolean = runCatching { File(left).canonicalPath == File(right).canonicalPath }.getOrDefault(left == right)

internal fun ProjectSession.sourceLanguage(
    path: String,
    content: String,
): String {
    if (!path.endsWith(".pl", true)) return languageOf(path)
    return languageRegistry.openDocuments.value[fileUri(path)]
        ?: LanguageDefinitionRegistry.detect(path, content)?.value
        ?: languageOf(path)
}

internal fun languageOf(path: String): String =
    LanguageDefinitionRegistry.detect(path)?.value
        ?: path.substringAfterLast('.', "").lowercase().ifEmpty { "plaintext" }

private suspend fun runConfigurationsAction(
    session: ProjectSession,
    args: JsonObject,
    approve: suspend (String) -> Boolean,
): ToolResult {
    val action = args.string("action")?.trim()?.takeIf { it.isNotEmpty() } ?: "list"
    val configurations = session.configurationViewModel
    if (action == "list") {
        return text(formatRunConfigurations(configurations.state.value))
    }
    if (action != "select") {
        return ToolResult.Error("Unknown run configuration action: $action")
    }
    val id =
        args.string("id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return ToolResult.Error("Pass a configuration id.")
    val current = configurations.state.value
    val selected =
        current.configurations.singleOrNull { it.id.value == id }
            ?: return ToolResult.Error("No run configuration has id $id.")
    val description = "Select run configuration ${oneLine(selected.name)}"
    if (!approve(description)) return denied(description)
    if (configurations.state.value != current) return ToolResult.Error("Run configurations changed during approval.")
    val state = configurations.perform(ConfigurationIntent.SelectConfiguration(ConfigurationId(id)))
    return text("requested: select\n" + formatRunConfigurations(state))
}

internal fun formatRunConfigurations(state: ConfigurationState): String {
    if (state.configurations.isEmpty()) return "No run configurations."
    val lines =
        mutableListOf(
            "active: ${state.activeConfigurationId?.value ?: "none"}",
            "running: ${state.runningConfigurationId?.value ?: "none"}",
        )
    state.error?.takeIf { it.isNotBlank() }?.let { lines += "error: ${oneLine(it)}" }
    state.configurations.take(MAX_RUN_CONFIGURATIONS).forEach { configuration ->
        lines += formatRunConfiguration(configuration, state)
    }
    return lines.joinToString("\n")
}

private fun formatRunConfiguration(
    configuration: RunConfiguration,
    state: ConfigurationState,
): String {
    val flags =
        buildList {
            if (configuration.id == state.activeConfigurationId) add("active")
            if (configuration.id == state.runningConfigurationId) add("running")
            if (configuration.isTemporary) add("temporary")
        }
    val target = oneLine(configurationTarget(configuration.settings)).ifBlank { configuration.type.displayName }
    val fields =
        listOf(
            oneLine(configuration.id.value),
            oneLine(configuration.name),
            configuration.type.displayName,
            target,
        )
    val flagsField = flags.joinToString(" ")
    return if (flagsField.isEmpty()) fields.joinToString("\t") else fields.joinToString("\t") + "\t" + flagsField
}

private fun configurationTarget(settings: ConfigurationSettings): String =
    when (settings) {
        is ConfigurationSettings.Gradle -> {
            settings.taskPath
        }

        is ConfigurationSettings.MesonBuild -> {
            settings.target ?: settings.buildDirectory
        }

        is ConfigurationSettings.CMakeBuild -> {
            settings.targets.takeIf { it.isNotEmpty() }?.joinToString(",") ?: settings.buildDirectory
        }

        is ConfigurationSettings.MesonRun -> {
            settings.executable
        }

        is ConfigurationSettings.Python -> {
            settings.module?.let { "-m $it" } ?: settings.scriptPath
        }

        is ConfigurationSettings.Poetry -> {
            settings.command.value
        }

        is ConfigurationSettings.Uv -> {
            settings.command.value
        }

        is ConfigurationSettings.CargoBuild -> {
            settings.packageName ?: settings.profile.value
        }

        is ConfigurationSettings.CargoRun -> {
            settings.bin ?: settings.example ?: settings.profile.value
        }

        is ConfigurationSettings.CargoTest -> {
            settings.testName ?: settings.integrationTest ?: settings.bin ?: settings.packageName ?: "test"
        }

        is ConfigurationSettings.CargoClippy -> {
            settings.packageName ?: "clippy"
        }

        is ConfigurationSettings.Go -> {
            "${settings.command.value} ${settings.packagePattern}"
        }

        is ConfigurationSettings.GoDebug -> {
            "${settings.mode.value} ${settings.program}"
        }

        is ConfigurationSettings.Node -> {
            "${settings.packageManager.executable} ${settings.script}"
        }

        is ConfigurationSettings.Java -> {
            settings.task.ifBlank { settings.mainClass ?: settings.command.name.lowercase() }
        }

        is ConfigurationSettings.DotNetBuild -> {
            settings.targetPath ?: settings.configuration.value
        }

        is ConfigurationSettings.DotNetRun -> {
            settings.projectPath ?: settings.launchProfile ?: settings.configuration.value
        }

        is ConfigurationSettings.DotNetTest -> {
            settings.filter ?: settings.targetPath ?: settings.configuration.value
        }

        is ConfigurationSettings.DotNetDebug -> {
            settings.programPath ?: settings.projectPath ?: settings.configuration.value
        }

        is ConfigurationSettings.Application -> {
            settings.executablePath
        }

        is ConfigurationSettings.ShellScript -> {
            if (settings.isFile) settings.script else "inline script"
        }

        is ConfigurationSettings.Compound -> {
            settings.configurationIds.joinToString(",") { it.value }.ifBlank { "compound" }
        }

        is TomcatLocalSettings -> {
            "localhost:${settings.httpPort}${settings.contextPath}"
        }

        is TomcatRemoteSettings -> {
            "${settings.host}:${settings.httpPort}${settings.contextPath}"
        }

        is SpringBootSettings -> {
            if (settings.useGradleTask) settings.gradleTask else settings.mainClass
        }

        is SpringBootDevServerSettings -> {
            configurationTarget(settings.baseSettings)
        }

        is DockerBuildSettings -> {
            settings.imageReference
        }

        is DockerRunSettings -> {
            settings.imageName
        }

        is DockerComposeSettings -> {
            buildString {
                append(settings.composeFile)
                append(' ')
                append(settings.operation.name.lowercase())
                if (settings.services.isNotEmpty()) {
                    append(' ')
                    append(settings.services.joinToString(","))
                }
            }
        }
    }

private fun oneLine(value: String): String =
    value
        .replace('\n', ' ')
        .replace('\r', ' ')
        .replace('\t', ' ')
        .trim()

private fun text(value: String): ToolResult = ToolResult.Success(listOf(ToolContent.Text(value)))

private fun missing(parameter: String): ToolResult = ToolResult.Error("Missing required parameter: $parameter")

private fun denied(description: String): ToolResult = ToolResult.Error("The user denied: $description")

private fun projectRelativePath(
    projectRoot: File,
    path: String,
): String {
    val root = projectRoot.canonicalFile
    val file = File(path).canonicalFile
    val inside = file == root || file.path.startsWith(root.path + File.separator)
    return if (inside) file.relativeTo(root).path else file.path
}

private val SEARCH_EXCLUDED_DIRECTORIES = setOf(".git", ".gradle", ".idea", ".jetaprog", "build", "node_modules")
private const val MAX_SEARCH_FILE_BYTES = 2L * 1024 * 1024
private const val MAX_INSPECTION_RESULTS = 200
private const val MAX_DEBUG_LINES = 200
private const val MAX_RUN_CONFIGURATIONS = 200
