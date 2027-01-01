package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.build.java.JavaLevels
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.completion.TextEditData
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.lsp.protocol.LspCodeAction
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.Command
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.toCodeAction
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpLanguageEditsTest {
    private val root = Files.createTempDirectory("mcp-actions").toRealPath().toFile()
    private val file = root.resolve("main.cpp").apply { writeText("old\r\n") }
    private val uri = fileUri(file.path)
    private val session = mockk<ProjectSession>()
    private val settings = mockk<SettingsService>()
    private val registry = LanguageRegistry(mockk(), settings)
    private val files = JvmFileSystem()
    private val history = McpEditHistory(files, { session }, {})
    private var disabled = emptySet<String>()
    private val server = newProjectMcpServer(0) { it !in disabled }
    private var editor: String? = null
    private var review: () -> Boolean = { true }
    private val reviews = mutableListOf<String>()
    private val path = buildJsonObject { put("path", file.name) }
    private val range = TextRange(TextPosition(0, 0), TextPosition(0, 3))
    private val edits = listOf(TextEdit(range, "new"))
    private val change = WorkspaceEdit(mapOf(uri to edits))

    init {
        every { settings.getCurrentSettings() } returns AllSettings.DEFAULT
        every { session.projectPath } returns root.path
        every { session.languageRegistry } returns registry
        every { session.editorViewModel.state } returns MutableStateFlow(EditorState())
        every { session.editorViewModel.openDocumentContent(any()) } answers { editor }
        every { session.reindexFile(any()) } returns Unit
        coEvery { session.editorViewModel.commitReviewedFiles(any(), any()) } coAnswers {
            secondArg<suspend () -> Unit>().invoke()
        }
        registerIdeTools(server, files, { session }, editHistory = history, approve = { action, message ->
            assertEquals(McpSensitiveAction.REVIEW, action)
            reviews.add(message)
            review()
        })
    }

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    private fun ToolResult.data() = assertNotNull(assertIs<ToolResult.Success>(this).structuredContent)

    private suspend fun call(
        name: String,
        args: JsonObject = path,
    ) = server.tools.execute(name, args)

    private fun position(
        id: String? = null,
        column: Int = 1,
    ) = buildJsonObject {
        put("path", file.name)
        put("line", 1)
        put("column", column)
        if (id != null) put("actionId", id)
    }

    private suspend fun apply(
        name: String,
        preview: JsonObject,
    ) = call(
        name,
        buildJsonObject {
            put("action", "apply")
            put("previewId", preview.sourceString("previewId"))
        },
    )

    @Test
    fun discoverCallersRechecksNewFilesAndBindsApprovalToTheWorkspace() =
        runBlocking {
            coEvery { session.awaitJavaLevels() } returns JavaLevels(root.path)
            for (kotlin in listOf(false, true)) {
                val name = if (kotlin) "number" else "answer"
                val target = root.resolve(if (kotlin) "Demo.kt" else "Demo.java")
                val caller = root.resolve(if (kotlin) "Use.kt" else "Use.java")
                val declaration =
                    if (kotlin) {
                        "internal fun number(): Int { return 7 * 6 }"
                    } else {
                        "class Demo { static int answer() { return 7 * 6; } }"
                    }
                val use = if (kotlin) "fun use() = number()" else "class Use { int use() { return Demo.answer(); } }"
                target.writeText(declaration)
                caller.writeText(use)
                val args =
                    buildJsonObject {
                        put("path", target.name)
                        put("line", 1)
                        put("column", declaration.indexOf(name) + 1)
                        put("discoverCallers", true)
                    }
                disabled = setOf("search_text")
                assertIs<ToolResult.Error>(call("code_actions", args))
                disabled = emptySet()
                val action = selectedAction(args, "introduce_parameter")
                val preview = call("introduce_parameter", action).data()
                assertEquals(2, preview.getValue("files").jsonArray.size)
                val extra = root.resolve("Another." + target.extension)
                extra.writeText(use.replace("Use", "Another").replace("use", "again"))
                assertIs<ToolResult.Error>(apply("introduce_parameter", preview))
                assertEquals(declaration, target.readText())
                assertEquals(use, caller.readText())
                extra.delete()
                val fresh = call("introduce_parameter", action).data()
                assertEquals("applied", apply("introduce_parameter", fresh).data().sourceString("status"))
                assertContains(caller.readText(), "$name(7 * 6)")
                assertContains(target.readText(), "return value")
                assertEquals(
                    null,
                    history.undo(
                        history.history.value
                            .first()
                            .id,
                    ),
                )
                assertEquals(use, caller.readText())
                target.delete()
                caller.delete()
            }
        }

    private suspend fun selectedAction(
        args: JsonObject,
        tool: String,
    ): JsonObject {
        val actions = call("code_actions", args).data().getValue("actions").jsonArray
        val row = actions.single { it.jsonObject.sourceString("refactoring") == tool }.jsonObject
        return JsonObject(args + ("actionId" to row.getValue("actionId")))
    }

    @Test
    fun compileAndReviewInterfaceExtractionParameterizedHelpersAndStaticMoves() =
        runBlocking {
            coEvery { session.awaitJavaLevels() } returns JavaLevels(root.path)
            for (kotlin in listOf(false, true)) {
                val target = root.resolve(if (kotlin) "Demo.kt" else "Demo.java")
                val other = root.resolve(if (kotlin) "Other.kt" else "Other.java")

                suspend fun edit(
                    tool: String,
                    token: String,
                ) {
                    val args =
                        buildJsonObject {
                            put("path", target.name)
                            put("line", 1)
                            put("column", target.readText().indexOf(token) + 1)
                            if (tool == "move_symbol") {
                                put("destinationPath", other.name)
                                put("discoverCallers", true)
                            }
                        }
                    val input = selectedAction(args, tool)
                    val plan = call(tool, input).data()
                    assertEquals("applied", apply(tool, plan).data().sourceString("status"))
                }
                val expression = "-(n * 2) + 3"
                val method = if (kotlin) "fun scale(n: Int): Int" else "public int scale(int n)"
                val source = "class Demo { $method { return $expression; } }"
                target.writeText(source)
                edit("extract_method", expression)
                assertContains(target.readText(), "extractedMethod(n)")
                assertEquals(
                    null,
                    history.undo(
                        history.history.value
                            .first()
                            .id,
                    ),
                )
                edit("extract_interface", "scale")
                assertContains(target.readText(), "interface DemoContract")
                assertContains(target.readText(), if (kotlin) "override fun" else "implements DemoContract")
                assertEquals(
                    null,
                    history.undo(
                        history.history.value
                            .first()
                            .id,
                    ),
                )
                assertEquals(source, target.readText())
                val original =
                    if (kotlin) {
                        "internal fun count(): Int { return 3 }\nfun use() = count()"
                    } else {
                        "class Demo { static int count() { return 3; } int use() { return Demo.count(); } }"
                    }
                target.writeText(original)
                other.writeText(if (kotlin) "fun other() = 0" else "class Other {}")
                edit("move_symbol", "count")
                assertContains(other.readText(), "count()")
                assertContains(target.readText(), if (kotlin) "use() = count()" else "Other.count()")
                assertEquals(
                    null,
                    history.undo(
                        history.history.value
                            .first()
                            .id,
                    ),
                )
                assertEquals(original, target.readText())
                target.delete()
                other.delete()
            }
        }

    @Test
    fun completionIncludesImportsAndRevalidatesSourceAndResolution() =
        runBlocking {
            file.writeText("head\r\nol")
            var additional = TextEditData(TextRange(TextPosition.Zero, TextPosition.Zero), "import foo\r\n")
            registry.registerCompletionProvider("cpp", { _, _, _ ->
                CompletionList(
                    listOf(
                        CompletionItem(
                            "old",
                            insertText = "old(\$0)",
                            insertTextIsSnippet = true,
                            documentation = "description",
                            additionalTextEdits = listOf(additional),
                        ),
                    ),
                )
            })
            val args =
                buildJsonObject {
                    put("path", file.name)
                    put("line", 2)
                    put("column", 3)
                }
            val item =
                call("get_completions", args)
                    .data()
                    .getValue("items")
                    .jsonArray
                    .single()
                    .jsonObject
            val choice = JsonObject(args + ("completionId" to item.getValue("completionId")))
            val resolved = call("resolve_completion", choice).data()
            assertEquals("description", resolved.sourceString("documentation"))
            assertEquals(2, resolved.getValue("edits").jsonArray.size)
            val name = "apply_completion"
            for (provider in listOf("resolve_completion", "get_completions", "write_file", "read_file")) {
                disabled = setOf(provider)
                assertIs<ToolResult.Error>(call(name, choice))
            }
            disabled = emptySet()
            val preview = call(name, choice).data()
            review = {
                additional = additional.copy(newText = "import changed\r\n")
                true
            }
            assertIs<ToolResult.Error>(apply(name, preview))
            assertEquals("head\r\nol", file.readText())
            review = { true }
            val accepted = call(name, choice).data()
            assertEquals("applied", apply(name, accepted).data().sourceString("status"))
            assertEquals("import changed\r\nhead\r\nold()", file.readText())
            assertIs<ToolResult.Error>(call(name, choice))
            assertEquals(
                name,
                history.history.value
                    .single()
                    .tool,
            )
        }

    @Test
    fun batchUsesOneSourceAndHonorsReadOnlyPolicy() =
        runBlocking {
            var calls = 0
            registry.registerCompletionProvider("cpp", { _, _, _ ->
                calls++
                CompletionList(listOf(CompletionItem("hello")))
            })

            fun batch(vararg names: String) =
                buildJsonObject {
                    put("path", file.name)
                    putJsonArray("queries") {
                        for (name in names) {
                            addJsonObject {
                                put("tool", name)
                                put("arguments", JsonObject(position() - "path"))
                            }
                        }
                    }
                }
            val tool = "get_completions"
            for (blocked in listOf("write_file", "apply_completion", LANGUAGE_BATCH, RESTART, "inspect")) {
                assertIs<ToolResult.Error>(call(LANGUAGE_BATCH, batch(tool, blocked)))
            }
            assertIs<ToolResult.Error>(call(LANGUAGE_BATCH, batch(*Array(9) { tool })))
            disabled = setOf(tool)
            assertIs<ToolResult.Error>(call(LANGUAGE_BATCH, batch(tool)))
            assertEquals(0, calls)
            disabled = emptySet()
            val group = call(LANGUAGE_BATCH, batch(tool, tool)).data()
            assertEquals(2, calls)
            assertEquals(sourceSha256(file.readText()), group.sourceString("sourceSha256"))
            assertTrue(group.getValue("results").jsonArray.none { "sourceSha256" in it.jsonObject })
            assertTrue(group.toString().length < 2 * call(tool, position()).data().toString().length)
            assertTrue(reviews.isEmpty())
        }

    @Test
    fun deferredImportsRequireAUniqueProviderEditAndReview() =
        runBlocking {
            var resolved = 0
            registry.registerCodeActionProvider("cpp", { _, _, context ->
                assertEquals(listOf(CodeActionKind.SourceOrganizeImports), context.only)
                listOf(
                    CodeAction("Unrelated fix", CodeActionKind.QuickFix, edit = change),
                    CodeAction("Sort", CodeActionKind.SourceOrganizeImports, resolveEdit = {
                        resolved++
                        change
                    }),
                )
            })
            val plan = call("organize_imports").data()
            assertEquals("old\r\n", file.readText())
            assertTrue(reviews.isEmpty())
            assertIs<ToolResult.Error>(apply("apply_formatting", plan))
            assertEquals("applied", apply("organize_imports", plan).data().sourceString("status"))
            assertEquals("new\r\n", file.readText())
            assertEquals(
                "organize_imports",
                history.history.value
                    .single()
                    .tool,
            )
            assertEquals(plan.sourceString("diff"), reviews.single())
            assertEquals(3, resolved)
            assertIs<ToolResult.Error>(apply("organize_imports", plan))
            assertEquals(
                null,
                history.undo(
                    history.history.value
                        .single()
                        .id,
                ),
            )
            assertEquals("old\r\n", file.readText())
        }

    @Test
    fun providerKindsSurviveLocalizationAndNeverInferDeletionFromAQuickFix() {
        val kinds =
            mapOf(
                "refactor.extract.method" to "extract_method",
                "refactor.extract.function.local" to "extract_method",
                "refactor.extract.variable" to "extract_variable",
                "refactor.inline.variable" to "inline_variable",
                "refactor.rewrite.changeSignature" to "change_signature",
                "refactor.safeDelete" to "safe_delete",
            )
        for ((kind, name) in kinds) {
            assertEquals(name, LspCodeAction("Localized", kind).toCodeAction().refactoring())
        }
        val russian = LspCodeAction("Выделить метод…", "refactor.extract")
        assertEquals("extract_method", russian.toCodeAction().refactoring())
        assertEquals("inline_variable", LspCodeAction("内联变量", "refactor.inline").toCodeAction().refactoring())
        assertEquals(null, LspCodeAction("Safe delete", "quickfix").toCodeAction().refactoring())
        assertEquals(null, LspCodeAction("Delete symbol", "refactor").toCodeAction().refactoring())
    }

    @Test
    fun nativeJvmActionsPreviewReviewAndRestoreSavedFiles() =
        runBlocking {
            coEvery { session.awaitJavaLevels() } returns JavaLevels(root.path)
            for (kotlin in listOf(false, true)) {
                val target = root.resolve(if (kotlin) "Demo.kt" else "Demo.java")
                every { session.editorViewModel.openDocumentContent(target.path) } returns null
                val method = if (kotlin) "fun run(): Int" else "int run()"
                val local = if (kotlin) "val" else "final int"
                val helper = if (kotlin) "private fun answer(skip: Int): Int" else "private int answer(int skip)"

                suspend fun edit(
                    tool: String,
                    body: String,
                    selection: String,
                    expected: String,
                    extra: String = "",
                ) {
                    val text = "class Demo { $method { $body } $extra }"
                    target.writeText(text)
                    val args =
                        buildJsonObject {
                            put("path", target.name)
                            put("line", 1)
                            put("column", text.indexOf(selection) + 1)
                        }
                    val rows = call("code_actions", args).data().getValue("actions").jsonArray
                    val row = rows.single { it.jsonObject.sourceString("refactoring") == tool }.jsonObject
                    val input = JsonObject(args + ("actionId" to row.getValue("actionId")))
                    val plan = call(tool, input).data()
                    assertEquals(text, target.readText())
                    assertEquals("applied", apply(tool, plan).data().sourceString("status"))
                    assertContains(target.readText(), expected)
                    if (tool == "change_signature") assertFalse("skip" in target.readText())
                    assertEquals(
                        null,
                        history.undo(
                            history.history.value
                                .first()
                                .id,
                        ),
                    )
                    assertEquals(text, target.readText())
                }
                edit("inline_variable", "$local value = 42; return value;", "value", "return 42;")
                edit("safe_delete", "$local unused = 42; return 3;", "unused", "{ return 3; }")
                edit("extract_variable", "return 42;", "42", "return extractedValue;")
                edit("extract_method", "return 42;", "42", "return extractedMethod();")
                edit("change_signature", "return answer(5);", "skip", "return answer();", "$helper { return 42; }")
            }
            assertEquals(10, reviews.size)
        }

    @Test
    fun signatureChangeResolvesOverloadsAcrossSavedFilesAndRejectsStaleContext() =
        runBlocking {
            coEvery { session.awaitJavaLevels() } returns JavaLevels(root.path)
            for (kotlin in listOf(false, true)) {
                val target = root.resolve(if (kotlin) "Demo.kt" else "Demo.java")
                val caller = root.resolve(if (kotlin) "Use.kt" else "Use.java")
                val declaration =
                    if (kotlin) {
                        "internal fun answer(skip: Int): Int { return 6 * (5 + 2) }\nfun answer(s: String) = s"
                    } else {
                        "class Demo { static int answer(int skip) { return 6 * (5 + 2); } " +
                            "static String answer(String s) { return s; } }"
                    }
                val usage =
                    if (kotlin) {
                        """fun use() = answer(1 + 2).toString() + answer("ok")"""
                    } else {
                        """class Use { String use() { return Demo.answer(1 + 2) + Demo.answer("ok"); } }"""
                    }
                target.writeText(declaration)
                caller.writeText(usage)
                val args =
                    buildJsonObject {
                        put("path", target.name)
                        put("line", 1)
                        put("column", declaration.indexOf("skip") + 1)
                        putJsonArray("contextPaths") { add(JsonPrimitive(caller.name)) }
                    }
                disabled = setOf("read_file")
                assertIs<ToolResult.Error>(call("code_actions", args))
                disabled = emptySet()
                val choice =
                    call("code_actions", args)
                        .data()
                        .getValue("actions")
                        .jsonArray
                        .single()
                        .jsonObject
                val input = JsonObject(args + ("actionId" to choice.getValue("actionId")))
                val plan = call("change_signature", input).data()
                assertEquals(2, plan.getValue("files").jsonArray.size)
                caller.writeText("$usage ")
                assertIs<ToolResult.Error>(apply("change_signature", plan))
                assertEquals(declaration, target.readText())
                caller.writeText(usage)
                val fresh = call("change_signature", input).data()
                assertEquals("applied", apply("change_signature", fresh).data().sourceString("status"))
                assertEquals(usage.replace("answer(1 + 2)", "answer()"), caller.readText())
                assertFalse("skip" in target.readText())
                assertEquals(
                    null,
                    history.undo(
                        history.history.value
                            .first()
                            .id,
                    ),
                )
                assertEquals(declaration, target.readText())
                assertEquals(usage, caller.readText())
            }
        }

    @Test
    fun explicitContextCompilesProviderEditsAndBindsTheChosenMode() =
        runBlocking {
            coEvery { session.awaitJavaLevels() } returns JavaLevels(root.path)
            val target = root.resolve("Demo.java").apply { writeText("class Demo {}") }
            val replacement = WorkspaceEdit(mapOf(fileUri(target.path) to edits))
            registry.registerCodeActionProvider("java", { _, _, _ ->
                listOf(CodeAction("Extract method", CodeActionKind.ExtractMethod, resolveEdit = { replacement }))
            })
            val args =
                buildJsonObject {
                    put("path", target.name)
                    put("line", 1)
                    put("column", 1)
                    putJsonArray("contextPaths") {}
                }
            val action =
                call("code_actions", args)
                    .data()
                    .getValue("actions")
                    .jsonArray
                    .single()
                    .jsonObject
            val preview = JsonObject(args + ("actionId" to action.getValue("actionId")))
            val failure = call("extract_method", preview)
            assertContains(assertIs<ToolResult.Error>(failure).message, "compilation")
            assertIs<ToolResult.Error>(call("extract_method", JsonObject(preview - "contextPaths")))
            assertTrue(reviews.isEmpty())
        }

    @Test
    fun uncompilableNativeSignatureNeverReachesReview() =
        runBlocking {
            coEvery { session.awaitJavaLevels() } returns JavaLevels(root.path)
            val target = root.resolve("Demo.java")
            val source =
                "class Demo { private int hashCode(int unused) { return 5; } " +
                    "int use() { return hashCode(1); } }"
            target.writeText(source)
            val args =
                buildJsonObject {
                    put("path", target.name)
                    put("line", 1)
                    put("column", source.indexOf("unused") + 1)
                }
            val row =
                call("code_actions", args)
                    .data()
                    .getValue("actions")
                    .jsonArray
                    .single()
                    .jsonObject
            val result = call("change_signature", JsonObject(args + ("actionId" to row.getValue("actionId"))))
            assertContains(assertIs<ToolResult.Error>(result).message, "compilation")
            assertEquals(source, target.readText())
            assertTrue(reviews.isEmpty())
        }

    @Test
    fun nativeActionsRejectAmbiguousAndEffectfulCases() =
        runBlocking {
            val target = root.resolve("Demo.kt")
            every { session.editorViewModel.openDocumentContent(target.path) } returns null

            suspend fun checkUnavailable(
                text: String,
                at: String,
                excluded: String? = null,
            ) {
                target.writeText(text)
                val args =
                    buildJsonObject {
                        put("path", target.name)
                        put("line", 1)
                        put("column", text.indexOf(at) + 1)
                    }
                val rows = call("code_actions", args).data().getValue("actions").jsonArray
                if (excluded == null) {
                    assertTrue(rows.isEmpty(), rows.toString())
                } else {
                    val tools = rows.map { it.jsonObject.sourceString("refactoring") }
                    assertContains(tools, "extract_variable")
                    assertFalse(excluded in tools)
                }
            }
            checkUnavailable("fun f(): Int { val x = sideEffect(); return 2 }", "x")
            checkUnavailable("// fun f(): Int { val x = 1; return 2 }", "x")
            checkUnavailable("fun f(): Int { val x = 1; return x + x }", "x")
            checkUnavailable("class Demo { inline fun f(): Int { return 42 } }", "42", "extract_method")
            checkUnavailable(
                "class Demo { val count = 0; private fun getCount(skip: Int): Int { return 2 } " +
                    "fun f(): Int { return getCount(1) } }",
                "skip",
            )
            val prefix = "class Demo { private fun answer(skip: Int): Int { return 2 } "
            checkUnavailable(prefix + "fun f(): Int { return answer(next()) } }", "skip")
            checkUnavailable(prefix + "fun f(): Int { return answer(1) } fun answer(): Int = 0 }", "skip")
        }

    @Test
    fun namedRefactoringsRequireMatchingEditsReviewAndUndo() =
        runBlocking {
            val actions =
                mapOf(
                    "safe_delete" to CodeAction("Safe delete", CodeActionKind.Refactor, edit = change),
                    "extract_method" to
                        CodeAction("Extract into function", CodeActionKind.RefactorExtract, edit = change),
                    "extract_variable" to CodeAction("Extract variable", CodeActionKind.RefactorExtract, edit = change),
                    "inline_variable" to CodeAction("Inline variable", CodeActionKind.RefactorInline, edit = change),
                    "change_signature" to
                        CodeAction("Change signature…", CodeActionKind.RefactorRewrite, resolveEdit = { change }),
                )
            registry.registerCodeActionProvider("cpp", { _, _, _ ->
                actions.values.toList() +
                    listOf(
                        CodeAction("Inline method", CodeActionKind.RefactorInline, edit = change),
                        CodeAction(
                            "Safe delete symbol",
                            CodeActionKind.Refactor,
                            command = Command("Title", "server.run"),
                        ),
                        CodeAction("Extract method", CodeActionKind.QuickFix, edit = change),
                    )
            })
            val list = call("code_actions", position()).data().getValue("actions").jsonArray
            assertEquals(actions.keys, list.mapNotNull { it.jsonObject.sourceString("refactoring") }.toSet())
            assertTrue(list.takeLast(3).none { "refactoring" in it.jsonObject })
            for (name in actions.keys) {
                val row = list.single { it.jsonObject.sourceString("refactoring") == name }.jsonObject
                val args = position(assertNotNull(row.sourceString("actionId")))
                val other = actions.keys.first { it != name }
                assertIs<ToolResult.Error>(call(other, args))
                disabled = setOf("code_actions")
                assertIs<ToolResult.Error>(call(name, args))
                disabled = emptySet()
                val plan = call(name, args).data()
                assertEquals("old\r\n", file.readText())
                assertEquals("applied", apply(name, plan).data().sourceString("status"))
                assertEquals("new\r\n", file.readText())
                assertEquals(plan.sourceString("diff"), reviews.last())
                assertEquals(
                    null,
                    history.undo(
                        history.history.value
                            .first()
                            .id,
                    ),
                )
                assertEquals("old\r\n", file.readText())
            }
            assertEquals(actions.size, reviews.size)
        }

    @Test
    fun actionIdsBindSelectionAndSourceAndExcludeCommands() =
        runBlocking {
            val other = root.resolve("other.cpp").apply { writeText("old") }
            val both = WorkspaceEdit(mapOf(uri to edits, fileUri(other.path) to edits))
            registry.registerCodeActionProvider("cpp", { _, _, _ ->
                listOf(
                    CodeAction("Command", edit = change, command = Command("Title", "server.run")),
                    CodeAction("Fix both", edit = both),
                )
            })
            val actions = call("code_actions", position()).data().getValue("actions").jsonArray
            assertFalse("actionId" in actions.first().jsonObject)
            assertFalse("server.run" in actions.toString())
            val id = assertNotNull(actions.last().jsonObject.sourceString("actionId"))
            assertIs<ToolResult.Error>(call("apply_code_action", position(id, 2)))
            file.writeText("old changed")
            assertIs<ToolResult.Error>(call("apply_code_action", position(id)))
            file.writeText("old\r\n")
            val plan = call("apply_code_action", position(id)).data()
            assertEquals(2, plan.getValue("files").jsonArray.size)
            assertContains(plan.sourceString("diff").orEmpty(), "--- other.cpp")
            assertEquals("applied", apply("apply_code_action", plan).data().sourceString("status"))
            assertEquals("new\r\n", file.readText())
            assertEquals("new", other.readText())
        }

    @Test
    fun formatRechecksProviderSourceAndPolicyAcrossReview() =
        runBlocking {
            var result = edits
            registry.registerFormattingProvider("cpp", { _, _ -> result })
            val tool = "apply_formatting"
            for (name in listOf("read_file", "write_file", "format_document", tool)) {
                disabled = setOf(name)
                assertIs<ToolResult.Error>(call(tool))
            }
            disabled = emptySet()
            editor = "unsaved"
            assertIs<ToolResult.Error>(call(tool))
            editor = null
            val preview = call(tool).data()
            review = { false }
            assertIs<ToolResult.Error>(apply(tool, preview))
            review = {
                result = listOf(TextEdit(range, "other"))
                true
            }
            assertIs<ToolResult.Error>(apply(tool, call(tool).data()))
            review = {
                disabled = setOf("write_file")
                true
            }
            assertIs<ToolResult.Error>(apply(tool, call(tool).data()))
            disabled = emptySet()
            val stale = call(tool).data()
            file.writeText("alt\r\n")
            assertIs<ToolResult.Error>(apply(tool, stale))
            assertEquals(3, reviews.size)
            assertEquals("alt\r\n", file.readText())
            assertTrue(history.history.value.isEmpty())
        }

    @Test
    fun rejectsExternalVersionedOrAmbiguousImports() =
        runBlocking {
            var proposed = change.copy(versions = mapOf(uri to 2))
            registry.registerCodeActionProvider("cpp", { _, _, _ ->
                listOf(CodeAction("Sort", CodeActionKind.SourceOrganizeImports, edit = proposed))
            })
            assertIs<ToolResult.Error>(call("organize_imports"))
            proposed = WorkspaceEdit(mapOf(uri to edits, "file:///outside" to edits))
            val action =
                call("code_actions", position())
                    .data()
                    .getValue("actions")
                    .jsonArray
                    .single()
                    .jsonObject
            assertIs<ToolResult.Error>(
                call("apply_code_action", position(assertNotNull(action.sourceString("actionId")))),
            )
            assertIs<ToolResult.Error>(call("organize_imports"))
            proposed = change
            registry.registerCodeActionProvider("cpp", { _, _, _ ->
                listOf(CodeAction("Sort another way", CodeActionKind.SourceOrganizeImports, edit = change))
            })
            assertIs<ToolResult.Error>(call("organize_imports"))
            assertEquals("old\r\n", file.readText())
            assertTrue(reviews.isEmpty())
        }
}
