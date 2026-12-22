package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintFix
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit

internal data class FastApiRouteEntry(
    val method: String,
    val path: String,
    val routePath: String,
    val functionName: String,
    val receiver: String,
    val offset: Int,
    val line: Int,
    val pathParams: List<String>,
    val missingParams: List<String>,
)

internal data class MiddlewareParam(
    val name: String,
    val type: String?,
    val defaultText: String?,
    val doc: String,
)

internal data class MiddlewareSignature(
    val middlewareName: String,
    val params: List<MiddlewareParam>,
)

internal object FastApiSupport {
    val routeMethods =
        setOf("get", "post", "put", "patch", "delete", "options", "head", "trace", "websocket", "api_route")
    private val pathParamRegex = Regex("""\{([^{}:]+)(?::[^{}]+)?\}""")
    private val identifierRegex = Regex("[A-Za-z_]\\w*")
    private val identChainRegex = Regex("""[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*""")
    private val fastApiMarker = Regex("""FastAPI\(|APIRouter\(|(?:from|import)\s+fastapi\b""")
    private val dependsPrefix = Regex("""^(?:[A-Za-z_]\w*\.)*(?:Depends|Security)\s*\(""")

    fun isFastApiFile(text: String): Boolean = fastApiMarker.containsMatchIn(text)

    fun joinPaths(vararg parts: String): String {
        val clean = parts.filter { it.isNotBlank() && it != "/" }.map { it.trim('/') }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return "/"
        return "/" + clean.joinToString("/")
    }

    private fun assignedNameBefore(
        index: PythonSourceIndex,
        offset: Int,
    ): String? {
        val lineStart = (index.text.lastIndexOf('\n', (offset - 1).coerceAtLeast(0)) + 1).coerceAtLeast(0)
        val prefix = index.text.substring(lineStart, offset.coerceAtMost(index.text.length))
        return Regex("""([A-Za-z_]\w*)\s*=\s*$""").find(prefix)?.groupValues?.get(1)
    }

    private fun routerPrefixes(index: PythonSourceIndex): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (call in index.calls) {
            if (call.shortName != "APIRouter") continue
            val varName = assignedNameBefore(index, call.start) ?: continue
            val prefix =
                call.arguments
                    .firstOrNull { it.name == "prefix" }
                    ?.stringLiteral
                    ?.value
                    .orEmpty()
            map[varName] = prefix
        }
        return map
    }

    private fun includeMounts(index: PythonSourceIndex): Map<String, List<String>> {
        val mounts = mutableMapOf<String, MutableList<String>>()
        for (call in index.calls) {
            if (call.shortName != "include_router") continue
            val routerVar =
                call.arguments
                    .firstOrNull { it.name == null && !it.isStarArgs }
                    ?.valueText
                    ?.trim() ?: continue
            val prefix =
                call.arguments
                    .firstOrNull { it.name == "prefix" }
                    ?.stringLiteral
                    ?.value
                    .orEmpty()
            mounts.getOrPut(routerVar) { mutableListOf() }.add(prefix)
        }
        return mounts
    }

    fun routesInFile(text: String): List<FastApiRouteEntry> {
        if (!isFastApiFile(text)) return emptyList()
        val index = PythonSourceIndex(text)
        val prefixes = routerPrefixes(index)
        val mounts = includeMounts(index)
        val entries = mutableListOf<FastApiRouteEntry>()
        for (fn in index.functions) {
            val routeDecs = fn.decorators.filter { it.shortName in routeMethods }
            if (routeDecs.isEmpty()) continue
            for (dec in routeDecs) {
                val pathArg =
                    dec.arguments.firstOrNull { it.name == "path" && it.stringLiteral != null }
                        ?: dec.arguments.firstOrNull { it.name == null && !it.isStarArgs && it.stringLiteral != null }
                val routePath = pathArg?.stringLiteral?.value ?: continue
                if (!routePath.startsWith("/") && routePath.isNotEmpty()) continue
                val methods =
                    if (dec.shortName == "api_route") {
                        val methodsArg =
                            dec.arguments
                                .firstOrNull { it.name == "methods" }
                                ?.valueText
                                .orEmpty()
                        Regex("""["']([A-Za-z]+)["']""")
                            .findAll(methodsArg)
                            .map { it.groupValues[1].uppercase() }
                            .toList()
                            .ifEmpty { listOf("GET") }
                    } else {
                        listOf(if (dec.shortName == "websocket") "WEBSOCKET" else dec.shortName.uppercase())
                    }
                val routerPrefix = prefixes[dec.receiverName].orEmpty()
                val mountPrefixes = mounts[dec.receiverName]?.distinct().orEmpty()
                val basePaths =
                    if (mountPrefixes.isEmpty()) {
                        listOf(joinPaths(routerPrefix, routePath))
                    } else {
                        mountPrefixes.map { mount -> joinPaths(mount, routerPrefix, routePath) }
                    }
                val pathParams =
                    pathParamRegex
                        .findAll(routePath)
                        .map { it.groupValues[1] }
                        .distinct()
                        .toList()
                val missing = pathParams.filter { it !in fn.parameterNames }
                val line = text.take(dec.start).count { it == '\n' }
                for (method in methods) {
                    for (fullPath in basePaths) {
                        entries.add(
                            FastApiRouteEntry(
                                method = method,
                                path = fullPath,
                                routePath = routePath,
                                functionName = fn.name,
                                receiver = dec.receiverName,
                                offset = dec.start,
                                line = line,
                                pathParams = pathParams,
                                missingParams = missing,
                            ),
                        )
                    }
                }
            }
        }
        return entries.sortedWith(compareBy({ it.path }, { it.method }, { it.line }))
    }

    fun missingParamInsertion(
        fn: PythonFunction,
        paramName: String,
    ): Pair<Int, String> {
        val params = fn.parameters
        if (params.isEmpty()) return (fn.openParen + 1) to "$paramName: str"
        val lastNonDefault = params.lastOrNull { !it.hasDefault && !it.isStarArgs }
        return if (lastNonDefault != null) {
            lastNonDefault.end to ", $paramName: str"
        } else {
            (fn.openParen + 1) to "$paramName: str, "
        }
    }

    fun routeParamCodeActions(
        document: TextDocument,
        selStart: Int,
        selEnd: Int,
        index: PythonSourceIndex,
    ): List<CodeAction> {
        if (!isFastApiFile(index.text)) return emptyList()
        val actions = mutableListOf<CodeAction>()
        for (fn in index.functions) {
            val routeDecs = fn.decorators.filter { it.shortName in routeMethods }
            for (dec in routeDecs) {
                val touches =
                    (selStart <= dec.end && selEnd >= dec.start) ||
                        (selStart <= fn.closeParen && selEnd >= fn.openParen)
                if (!touches) continue
                val pathArg =
                    dec.arguments.firstOrNull { it.name == "path" && it.stringLiteral != null }
                        ?: dec.arguments.firstOrNull { it.name == null && it.stringLiteral != null }
                val routePath = pathArg?.stringLiteral?.value ?: continue
                val pathParams =
                    pathParamRegex
                        .findAll(routePath)
                        .map { it.groupValues[1] }
                        .distinct()
                        .toList()
                for (name in pathParams.filter { it !in fn.parameterNames && identifierRegex.matches(it) }) {
                    val (insertAt, insertText) = missingParamInsertion(fn, name)
                    val pos = document.positionAt(insertAt)
                    actions.add(
                        CodeAction(
                            title = "Add route parameter '$name: str' to '${fn.name}'",
                            kind = CodeActionKind.QuickFix,
                            edit =
                                WorkspaceEdit(
                                    mapOf(document.uri.value to listOf(TextEdit(TextRange(pos, pos), insertText))),
                                ),
                            isPreferred = true,
                        ),
                    )
                }
            }
        }
        return actions
    }

    fun dependsCodeActions(
        document: TextDocument,
        selStart: Int,
        selEnd: Int,
        index: PythonSourceIndex,
    ): List<CodeAction> {
        val actions = mutableListOf<CodeAction>()
        for (fn in index.functions) {
            if (selEnd < fn.openParen || selStart > fn.closeParen) continue
            for (p in fn.parameters) {
                if (selStart > p.end || selEnd < p.start) continue
                if (p.typeColon != null || p.name != null || p.isStarArgs || !p.hasDefault) continue
                val paramName = p.parameterName ?: continue
                val valueTrim = p.valueText.trimStart()
                if (!dependsPrefix.containsMatchIn(valueTrim)) continue
                val dependsCall =
                    index.calls
                        .filter {
                            it.start >= p.valueStart && it.closeParen <= p.valueEnd &&
                                it.shortName in setOf("Depends", "Security")
                        }.minByOrNull { it.start } ?: continue
                val depExpr =
                    dependsCall.arguments
                        .firstOrNull { it.name == null && !it.isStarArgs }
                        ?.valueText
                        ?.trim()
                        ?: continue
                if (!identChainRegex.matches(depExpr)) continue
                val targetName = depExpr.substringAfterLast('.')
                val targetFn = index.functions.filter { it.name == targetName }.singleOrNull() ?: continue
                val returnType = targetFn.returnType?.takeIf { it.isNotBlank() && it != "None" } ?: continue
                val eqPos = (p.start until p.valueStart).firstOrNull { index.text[it] == '=' } ?: continue
                val range = TextRange(document.positionAt(p.start), document.positionAt(eqPos))
                val uri = document.uri.value
                actions.add(
                    CodeAction(
                        title = "Add type annotation '$paramName: $returnType' from ${targetFn.name}",
                        kind = CodeActionKind.QuickFix,
                        edit = WorkspaceEdit(mapOf(uri to listOf(TextEdit(range, "$paramName: $returnType ")))),
                        isPreferred = true,
                    ),
                )
            }
        }
        return actions
    }

    fun knownMiddleware(): Map<String, List<MiddlewareParam>> =
        mapOf(
            "StructguruMiddleware" to
                listOf(
                    MiddlewareParam(
                        "request_id_header",
                        "str",
                        "\"x-request-id\"",
                        "Header read for an incoming request ID and echoed on the response.",
                    ),
                    MiddlewareParam("logger_name", "str", "\"structguru.asgi\"", "Logger name used by the middleware."),
                    MiddlewareParam("log_request", "bool", "True", "Log a summary line when each request completes."),
                    MiddlewareParam(
                        "extract_headers",
                        "Sequence[str] | None",
                        "None",
                        "Additional headers bound to log context; credential headers are redacted.",
                    ),
                ),
            "CORSMiddleware" to
                listOf(
                    MiddlewareParam(
                        "allow_origins",
                        "Collection[str]",
                        "()",
                        "Origins allowed to make cross-origin requests.",
                    ),
                    MiddlewareParam(
                        "allow_methods",
                        "Collection[str]",
                        "(\"GET\",)",
                        "HTTP methods allowed for cross-origin requests.",
                    ),
                    MiddlewareParam(
                        "allow_headers",
                        "Collection[str]",
                        "()",
                        "Request headers allowed for cross-origin requests.",
                    ),
                    MiddlewareParam(
                        "allow_credentials",
                        "bool",
                        "False",
                        "Allow cookies/credentials in cross-origin requests.",
                    ),
                    MiddlewareParam("allow_origin_regex", "str | None", "None", "Regex matching allowed origins."),
                    MiddlewareParam("allow_private_network", "bool", "False", "Allow requests from private networks."),
                    MiddlewareParam(
                        "expose_headers",
                        "Collection[str]",
                        "()",
                        "Response headers exposed to the browser.",
                    ),
                    MiddlewareParam("max_age", "int", "600", "Preflight cache duration in seconds."),
                ),
            "TrustedHostMiddleware" to
                listOf(
                    MiddlewareParam(
                        "allowed_hosts",
                        "Sequence[str] | None",
                        "None",
                        "Allowed Host header values (supports '*.example.com' wildcards).",
                    ),
                    MiddlewareParam("www_redirect", "bool", "True", "Redirect www-prefixed host to non-www domain."),
                ),
            "GZipMiddleware" to
                listOf(
                    MiddlewareParam("minimum_size", "int", "500", "Minimum response size in bytes to compress."),
                    MiddlewareParam("compresslevel", "int", "9", "Gzip compression level (1-9)."),
                    MiddlewareParam("thread_minimum_size", "int", "131072", "Minimum size for threaded compression."),
                    MiddlewareParam(
                        "exclude_content_types",
                        "tuple[str, ...]",
                        "None",
                        "Content types excluded from compression.",
                    ),
                ),
            "HTTPSRedirectMiddleware" to emptyList(),
        )

    fun resolveMiddlewareClassName(
        text: String,
        classExpr: String,
    ): String {
        val trimmed = classExpr.trim()
        for (m in Regex("""from\s+[\w.]+\s+import\s+([A-Za-z_]\w*)\s+as\s+([A-Za-z_]\w*)""").findAll(text)) {
            if (m.groupValues[2] == trimmed) return m.groupValues[1]
        }
        return trimmed.substringAfterLast('.')
    }

    fun middlewareSignature(
        index: PythonSourceIndex,
        classExpr: String,
    ): MiddlewareSignature? {
        val resolved = resolveMiddlewareClassName(index.text, classExpr)
        knownMiddleware()[resolved]?.let { return MiddlewareSignature(resolved, it) }
        val cls = index.classes.firstOrNull { it.name == classExpr.trim() } ?: return null
        val init =
            index.functions.firstOrNull { it.name == "__init__" && it.start >= cls.bodyStart && it.start < cls.bodyEnd }
                ?: return null
        if (init.parameters.any { it.valueText.trim().startsWith("**") }) return null
        val params =
            init.parameters
                .dropWhile { it.parameterName == "self" || it.parameterName == "app" }
                .mapNotNull { p ->
                    val name = p.parameterName ?: return@mapNotNull null
                    if (name == "*" || name == "/") return@mapNotNull null
                    val typeText =
                        if (p.typeColon != null) {
                            val endOfType = (p.typeColon until p.end).firstOrNull { index.text[it] == '=' } ?: p.end
                            index.text
                                .substring(p.typeColon + 1, endOfType)
                                .trim()
                                .ifBlank { null }
                        } else {
                            null
                        }
                    MiddlewareParam(
                        name,
                        typeText,
                        if (p.hasDefault) p.valueText else null,
                        "Parameter of `${cls.name}.__init__`.",
                    )
                }
        return MiddlewareSignature(resolved, params)
    }

    fun isMiddlewareCallForCursor(
        index: PythonSourceIndex,
        offset: Int,
    ): Pair<PythonCall, PythonCallArg>? {
        val call = index.enclosingCall(offset) { it.shortName == "add_middleware" } ?: return null
        val classArg =
            call.arguments.firstOrNull { it.name == "middleware_class" }
                ?: call.arguments.firstOrNull { it.name == null && !it.isStarArgs }
                ?: return null
        return call to classArg
    }

    fun middlewareCompletion(
        document: TextDocument,
        position: TextPosition,
    ): CompletionList? {
        val text = document.getText()
        if (".add_middleware(" !in text) return null
        val offset = document.offsetAt(position).coerceIn(0, text.length)
        val index = PythonSourceIndex(text)
        val (call, classArg) = isMiddlewareCallForCursor(index, offset) ?: return null
        if (offset in classArg.start..classArg.end) return null
        val signature = middlewareSignature(index, classArg.valueText) ?: return null
        val already = call.arguments.mapNotNull { it.name }.toSet()
        val items =
            signature.params
                .filter { it.name !in already }
                .map { p ->
                    CompletionItem(
                        label = p.name,
                        kind = CompletionItemKind.Property,
                        detail =
                            listOfNotNull(
                                p.type,
                                p.defaultText?.let { "= $it" },
                            ).joinToString(" ").ifBlank { null },
                        documentation = p.doc,
                        insertText = "${p.name}=",
                        priority = 10,
                    )
                }
        return if (items.isEmpty()) null else CompletionList(items)
    }

    fun middlewareHover(
        document: TextDocument,
        position: TextPosition,
    ): Hover? {
        val text = document.getText()
        if (".add_middleware(" !in text) return null
        val offset = document.offsetAt(position).coerceIn(0, text.length)
        val index = PythonSourceIndex(text)
        val (call, classArg) = isMiddlewareCallForCursor(index, offset) ?: return null
        val signature = middlewareSignature(index, classArg.valueText) ?: return null
        val arg =
            call.arguments.firstOrNull { arg ->
                val eq = (arg.start until arg.valueStart).firstOrNull { text[it] == '=' }
                arg.name != null && eq != null && offset in arg.start until eq
            } ?: return null
        val param = signature.params.firstOrNull { it.name == arg.name } ?: return null
        val doc =
            buildString {
                append("**${param.name}**")
                if (param.type != null) append("`: ").append(param.type).append('`')
                if (param.defaultText != null) append(" — default `").append(param.defaultText).append('`')
                append("\n\n").append(param.doc)
                append("\n\nPassed to `app.add_middleware(${classArg.valueText.trim()}, …)`.")
            }
        val eqPos = (arg.start until arg.valueStart).firstOrNull { text[it] == '=' } ?: return null
        return Hover(
            contents = listOf(MarkedString.Markdown(doc)),
            range = TextRange(document.positionAt(arg.start), document.positionAt(eqPos)),
        )
    }

    fun middlewareUnknownKwargRanges(index: PythonSourceIndex): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        for (call in index.calls) {
            if (call.shortName != "add_middleware") continue
            val classArg =
                call.arguments.firstOrNull { it.name == "middleware_class" }
                    ?: call.arguments.firstOrNull { it.name == null && !it.isStarArgs }
                    ?: continue
            val signature = middlewareSignature(index, classArg.valueText) ?: continue
            val valid = signature.params.map { it.name }.toSet()
            for (arg in call.arguments) {
                if (arg.name != null && arg.name !in valid) out.add(arg.start to (arg.name.length + arg.start))
            }
        }
        return out
    }
}

internal class FastApiRouteParamsRule :
    AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of("python", "fastapi-route-params"),
            name = "FastAPI route path parameters",
            description = "Checks route {param} placeholders against handler parameters and Path() usage",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.WARNING,
            hasFix = true,
            languages = listOf("python"),
        ),
    ) {
    private val pathParamRegex = Regex("""\{([^{}:]+)(?::[^{}]+)?\}""")
    private val identifierRegex = Regex("[A-Za-z_]\\w*")

    override suspend fun check(context: LintContext): List<LintResult> {
        val text = context.content
        if (!FastApiSupport.isFastApiFile(text)) return emptyList()
        val index = PythonSourceIndex(text)
        val results = mutableListOf<LintResult>()
        for (fn in index.functions) {
            val routeDecs = fn.decorators.filter { it.shortName in FastApiSupport.routeMethods }
            for (dec in routeDecs) {
                val pathArg =
                    dec.arguments.firstOrNull { it.name == "path" && it.stringLiteral != null }
                        ?: dec.arguments.firstOrNull { it.name == null && it.stringLiteral != null }
                val literal = pathArg?.stringLiteral ?: continue
                val routePath = literal.value ?: continue
                val pathParams = pathParamRegex.findAll(routePath).map { it.groupValues[1] }.toList()
                val invalid = pathParams.filterNot { identifierRegex.matches(it) }.distinct()
                for (name in invalid) {
                    val (s, e) = FastApiSupport.pathParamRangeFor(text, literal, name)
                    results.add(
                        createResult(
                            "Path parameter '$name' is not a valid Python identifier",
                            context.rangeFromOffsets(s, e),
                        ),
                    )
                }
                val missing = pathParams.filter { identifierRegex.matches(it) && it !in fn.parameterNames }.distinct()
                for (name in missing) {
                    val (s, e) = FastApiSupport.pathParamRangeFor(text, literal, name)
                    val (insertAt, insertText) = FastApiSupport.missingParamInsertion(fn, name)
                    results.add(
                        createResult(
                            "Route path `$routePath` declares `{$name}` but handler '${fn.name}' has no parameter `$name`",
                            context.rangeFromOffsets(s, e),
                            data =
                                mapOf(
                                    "insertAt" to insertAt.toString(),
                                    "insertText" to insertText,
                                    "paramName" to name,
                                ),
                        ),
                    )
                }
                for (p in fn.parameters) {
                    val name = p.parameterName ?: continue
                    if (name == "self" || name == "*") continue
                    val segment = text.substring(p.start, p.end)
                    if ("Path(" in segment && name !in pathParams && p.end <= fn.closeParen) {
                        results.add(
                            createResult(
                                "Parameter '$name' uses Path(...) but `{$name}` is not in route path `$routePath`",
                                context.rangeFromOffsets(p.start, p.start + name.length),
                            ),
                        )
                    }
                }
            }
        }
        return results
    }

    override suspend fun fix(
        context: LintContext,
        result: LintResult,
    ): LintFix? {
        val at = result.data["insertAt"]?.toIntOrNull() ?: return null
        val insert = result.data["insertText"] ?: return null
        return LintFix.Insert(
            description = "Add route parameter to handler signature",
            uri = context.uri,
            position = context.offsetToPosition(at),
            text = insert,
        )
    }
}

internal class MiddlewareKwargsRule :
    AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of("python", "middleware-kwargs"),
            name = "Middleware keyword arguments",
            description = "Checks add_middleware keyword arguments against the middleware __init__ signature",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.WARNING,
            languages = listOf("python"),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> {
        val text = context.content
        if (".add_middleware(" !in text) return emptyList()
        val index = PythonSourceIndex(text)
        val results = mutableListOf<LintResult>()
        for (call in index.calls) {
            if (call.shortName != "add_middleware") continue
            val classArg =
                call.arguments.firstOrNull { it.name == "middleware_class" }
                    ?: call.arguments.firstOrNull { it.name == null && !it.isStarArgs }
                    ?: continue
            val signature = FastApiSupport.middlewareSignature(index, classArg.valueText) ?: continue
            val valid = signature.params.map { it.name }.toSet()
            for (arg in call.arguments) {
                val kw = arg.name ?: continue
                if (kw in valid) continue
                results.add(
                    createResult(
                        "Unknown keyword argument '$kw' for ${signature.middlewareName} in add_middleware",
                        context.rangeFromOffsets(arg.start, arg.start + kw.length),
                    ),
                )
            }
        }
        return results
    }
}

internal fun FastApiSupport.pathParamRangeFor(
    text: String,
    literal: PythonStringToken,
    paramName: String,
): Pair<Int, Int> {
    val inner = text.substring(literal.contentStart, literal.contentEnd)
    val exact = literal.value != null && inner == literal.value
    val marker = "{$paramName"
    val idx = inner.indexOf(marker)
    return if (exact && idx >= 0) {
        (literal.contentStart + idx) to (literal.contentStart + idx + marker.length + 1)
    } else {
        literal.start to literal.end
    }
}
