package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit
import java.io.File

internal val refactorings =
    mapOf(
        "extract_method" to "Preview a provider's extract method or function action.",
        "extract_variable" to "Preview a provider's extract variable action.",
        "inline_variable" to "Preview a provider's inline variable action.",
        "change_signature" to "Preview a signature change proposed by the provider.",
        "extract_interface" to "Extract an interface for a class method.",
        "move_symbol" to "Move a declaration to an existing file.",
        "introduce_parameter" to "Replace an expression with a new parameter.",
        "safe_delete" to "Preview an explicit safe delete proposed by the provider.",
    )

// Prefer a specific type. For broad kinds accept only explicit, unambiguous labels.
internal fun CodeAction.refactoring(): String? {
    val label =
        title
            .trim()
            .lowercase()
            .removeSuffix("...")
            .removeSuffix("…")
            .trim()
    return when (kind) {
        CodeActionKind.ExtractMethod -> {
            "extract_method"
        }

        CodeActionKind.ExtractVariable -> {
            "extract_variable"
        }

        CodeActionKind.InlineVariable -> {
            "inline_variable"
        }

        CodeActionKind.ChangeSignature -> {
            "change_signature"
        }

        CodeActionKind.ExtractInterface -> {
            "extract_interface"
        }

        CodeActionKind.MoveSymbol -> {
            "move_symbol"
        }

        CodeActionKind.IntroduceParameter -> {
            "introduce_parameter"
        }

        CodeActionKind.SafeDelete -> {
            "safe_delete"
        }

        CodeActionKind.RefactorExtract -> {
            when (label) {
                "extract method", "extract into method", "extract function", "extract into function",
                "выделить метод", "извлечь метод", "выделить функцию", "methode extrahieren", "extraer método",
                "extraire la méthode", "提取方法", "メソッドの抽出",
                -> "extract_method"

                "extract variable", "extract into variable", "extract local variable", "introduce variable",
                "выделить переменную", "извлечь переменную", "ввести переменную", "variable extrahieren",
                "extraer variable", "extraire la variable", "提取变量", "変数の抽出",
                -> "extract_variable"

                else -> null
            }
        }

        CodeActionKind.RefactorInline -> {
            when (label) {
                "inline variable", "inline local variable", "встроить переменную", "variable einbetten",
                "insertar variable en línea", "内联变量", "変数のインライン化",
                -> "inline_variable"

                else -> null
            }
        }

        CodeActionKind.RefactorRewrite, CodeActionKind.Refactor -> {
            when (label) {
                "change signature", "change method signature", "change function signature", "изменить сигнатуру",
                "signatur ändern", "cambiar firma", "modifier la signature", "更改签名", "シグネチャーの変更",
                -> "change_signature"

                "safe delete", "safe delete symbol", "безопасное удаление", "безопасно удалить", "sicher löschen",
                "eliminación segura", "suppression sécurisée", "安全删除", "安全な削除",
                -> "safe_delete"

                else -> null
            }
        }

        else -> {
            null
        }
    }
}

internal val languageEdits =
    mapOf(
        "apply_completion" to "Preview a completionId at its original path and position with any import edits.",
        "apply_code_action" to "Preview a suggested actionId at the original path and range on saved files.",
        "organize_imports" to "Preview the language provider's organize-imports edit for a saved file.",
        "apply_formatting" to "Preview formatting for a saved file using the project settings.",
    ) + refactorings

internal fun languageEditSchema(name: String): JsonObject =
    objectSchema(
        "path" to "Project file for preview",
        "expectedSha256" to "Optional disk sourceSha256 for preview",
        "action" to "preview (default) or apply",
        "previewId" to "Single-use preview ID for apply",
        required = emptyList(),
    ) {
        if (name == "apply_completion") {
            putJsonObject("completionId") { put("type", "string") }
            positiveField("line")
            positiveField("column")
        }
        if (name == "apply_code_action" || name in refactorings) {
            contextField(describe = false)
            putJsonObject("actionId") {
                put("type", "string")
                put("description", "Repeat discovery arguments.")
            }
            listOf("line", "column", "endLine", "endColumn").forEach { positiveField(it) }
        }
    }

// The hybrid provider deduplicates titles. Re-query the same selection instead of accepting edits from the caller.
internal fun CodeAction.reviewId(
    document: TextDocument,
    range: TextRange,
    hash: String,
): String? {
    if (command != null || (edit == null && resolveEdit == null)) return null
    return sourceSha256("${document.uri.value}\u0000$hash\u0000$range\u0000$kind\u0000$title")
}

internal suspend fun ProjectSession.languagePatch(
    name: String,
    args: JsonObject,
    files: FileSystem,
    calls: JvmCallIndex,
): JsonArray {
    val guard = WorkspacePathGuard { projectPath }
    val requested = args.sourceString("path") ?: error("Supply a project file for preview.")
    val path = guard.resolve(requested)
    val source = savedSource(files, path, MAX_BATCH_BYTES.toLong())
    val hash = sourceSha256(source)
    require("expectedSha256" !in args || args.sourceString("expectedSha256") == hash) { "Stale source. Read it again." }
    val language = languageRegistry.openDocuments.value[fileUri(path)] ?: sourceLanguage(path, source)
    val document = SnapshotTextDocument.of(path, LanguageId(language), source)
    return languageRegistry.querySnapshot(document) {
        var sources = emptyMap<String, String>()
        val edit =
            when (name) {
                "apply_completion" -> {
                    val edits = languageRegistry.completionEdits(document, args, hash).second
                    WorkspaceEdit(mapOf(document.uri.value to edits))
                }

                "apply_formatting" -> {
                    WorkspaceEdit(mapOf(document.uri.value to formattingChanges(document, path)))
                }

                "organize_imports" -> {
                    resolveImports(document)
                }

                "apply_code_action", in refactorings -> {
                    val choices = reviewableActions(document, args.actionRange(source), hash, args, files, calls)
                    sources = choices.sources
                    choices.resolveAction(document, args, name)
                }

                else -> {
                    error("Unknown language edit.")
                }
            }
        require(guard.resolve(requested) == path) { "Source path changed. Preview again." }
        require(edit.changes.size in 1..MAX_BATCH_FILES && edit.changes.values.sumOf { it.size } <= MAX_BATCH_EDITS) {
            "Empty or oversized language edit."
        }
        for ((uri, version) in edit.versions) {
            require(uri in edit.changes && languageRegistry.snapshotVersionMatches(uri, version)) {
                "Stale or unverifiable workspace edit version."
            }
        }
        var remaining = MAX_BATCH_BYTES.toLong()
        var includesSource = false
        val requests =
            edit.changes.toSortedMap().map { (uri, edits) ->
                require(uri.startsWith("file://")) { "Only project file edits are supported." }
                val target = guard.resolve(uri.filePath())
                val before =
                    if (target == path) {
                        includesSource = true
                        source
                    } else {
                        savedSource(files, target, remaining)
                    }
                require(uri !in sources || before == sources[uri]) { "Context changed during analysis." }
                remaining -= before.encodeToByteArray().size
                require(remaining >= 0) { "Language edit exceeds 4 MiB." }
                val after = before.formatted(edits)
                require(before != after) { "No changes. Check the selection and available language support." }
                val lines = lineChanges(before, after)
                val patch =
                    buildJsonObject {
                        put("path", File(target).relativeTo(File(projectPath).canonicalFile).invariantSeparatorsPath)
                        put("expectedSha256", sourceSha256(before))
                        put("edits", JsonArray(lines.map { it.json() }))
                    }
                require(patch.filePatch(before).content == after) { "Cannot represent this language edit exactly." }
                patch
            }
        require(includesSource) { "Language edit omitted the selected source." }
        JsonArray(requests)
    } ?: error("The document or language server changed. Preview again.")
}

internal suspend fun ProjectSession.savedSource(
    files: FileSystem,
    path: String,
    remaining: Long,
): String {
    val file = File(path)
    require(file.isFile && file.length() <= remaining) { "Expected a saved project file within the review limit." }
    val text = files.readText(path).getOrThrow()
    require('\u0000' !in text && matchesEditor(path, text)) { "Save or reload affected text files before preview." }
    return text
}

private suspend fun ReviewableActions.resolveAction(
    document: TextDocument,
    args: JsonObject,
    name: String,
): WorkspaceEdit {
    val id = args.sourceString("actionId") ?: error("Choose an actionId from code_actions.")
    val range = args.actionRange(document.getText())
    val selected = actions.singleOrNull { it.reviewId(document, range, hash) == id }
    require(name == "apply_code_action" || selected?.refactoring() == name) {
        "No matching provider edit for this selection. Query code_actions again."
    }
    return selected?.textEdit() ?: error("Unavailable or stale action. Query code_actions again.")
}

private suspend fun ProjectSession.resolveImports(document: TextDocument): WorkspaceEdit {
    val range = TextRange(TextPosition(0, 0), document.positionAt(document.getText().length))
    val kind = CodeActionKind.SourceOrganizeImports
    val actions =
        languageRegistry
            .provideCodeActions(document, range, CodeActionContext(emptyList(), only = listOf(kind)))
            .filter { it.kind == kind && it.command == null && (it.edit != null || it.resolveEdit != null) }
    val selected = actions.singleOrNull() ?: actions.singleOrNull { it.isPreferred }
    val edit =
        selected?.textEdit() ?: error("No unique organize-imports edit. Check code_actions and language support.")
    require(edit.changes.keys == setOf(document.uri.value)) { "Organizing imports must only change the selected file." }
    return edit
}

private suspend fun CodeAction.textEdit(): WorkspaceEdit? = edit ?: resolveEdit?.invoke()
