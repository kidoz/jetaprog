package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.plugins.api.services.InlayHint
import su.kidoz.jetaprog.plugins.api.services.InlayHintKind
import su.kidoz.jetaprog.plugins.api.services.TextDocument

/** Positional signature metadata used for Python parameter inlay hints. */
internal data class PythonHintSignature(
    val parameters: List<String>,
    val returnType: String? = null,
)

/**
 * Pure, offline Python inlay hints for parameter names at call sites and inferred
 * literal or constructor types on simple variable assignments.
 */
internal object PythonInlayHints {
    private val assignmentRegex = Regex("""(?m)^[ \t]*([A-Za-z_]\w*)[ \t]*=(?![=>])""")
    private val intLiteralRegex = Regex("""^[+-]?\d[\d_]*(?![\w.])""")
    private val floatLiteralRegex = Regex("""^[+-]?(?:\d[\d_]*\.\d*|\d[\d_]*[eE][+-]?\d+)(?!\w)""")
    private val callHeadRegex = Regex("""^([A-Za-z_]\w*)\s*\(""")
    private val ignoredCallTargets =
        setOf(
            "print",
            "len",
            "str",
            "int",
            "bool",
            "float",
            "list",
            "dict",
            "set",
            "tuple",
            "type",
            "super",
            "isinstance",
            "issubclass",
            "getattr",
            "setattr",
            "hasattr",
            "delattr",
            "open",
            "repr",
            "id",
            "hash",
            "next",
            "iter",
            "range",
            "enumerate",
            "zip",
            "map",
            "filter",
            "min",
            "max",
            "sum",
            "abs",
            "round",
            "any",
            "all",
            "sorted",
            "reversed",
            "format",
            "vars",
            "dir",
            "callable",
            "input",
        )

    fun compute(
        document: TextDocument,
        externalSignatures: Map<String, PythonHintSignature> = emptyMap(),
        rangeStart: Int = 0,
        rangeEnd: Int = document.getText().length,
    ): List<InlayHint> {
        val text = document.getText()
        val index = PythonSourceIndex(text)
        val hints = LinkedHashMap<Triple<Int, Int, String>, InlayHint>()

        val functionParens = index.functions.mapTo(HashSet()) { it.openParen }
        for (call in index.calls) {
            if (call.openParen in functionParens || call.shortName in ignoredCallTargets) continue
            val calleeLineStart = text.lastIndexOf('\n', call.start - 1) + 1
            if (text.substring(calleeLineStart, call.start).trimStart().startsWith('@')) continue
            val sig = resolveSignature(call, index, externalSignatures) ?: continue
            var positionalIndex = 0
            for (arg in call.arguments) {
                if (arg.name != null || arg.isStarArgs) continue
                val paramName = sig.parameters.getOrNull(positionalIndex)
                positionalIndex++
                if (paramName == null || paramName.startsWith("_")) continue
                val valueTrimmed = arg.valueText.trim()
                if (valueTrimmed == paramName || valueTrimmed == paramName.removePrefix("_")) continue
                if (arg.valueStart < rangeStart || arg.valueStart > rangeEnd) continue
                val position = document.positionAt(arg.valueStart)
                val hint = InlayHint(position, paramName, InlayHintKind.PARAMETER, paddingRight = true)
                hints[Triple(position.line, position.column, hint.label)] = hint
            }
        }

        val callSpans =
            index.calls.map { it.openParen to it.closeParen } +
                index.functions.map { it.openParen to it.closeParen }
        for (match in assignmentRegex.findAll(index.mask)) {
            val anchorEq = match.range.first + match.value.lastIndexOf('=')
            if (callSpans.any { anchorEq in it.first..it.second }) continue
            val nameGroup = match.groups[1] ?: continue
            val name = nameGroup.value
            if (name == "__all__" || (name.length > 1 && name.all { it.isUpperCase() || it == '_' })) continue
            val nameEnd = nameGroup.range.last + 1
            if (nameEnd < rangeStart || nameEnd > rangeEnd) continue
            val rhsStart = (anchorEq + 1 until text.length).firstOrNull { !index.mask[it].isWhitespace() } ?: continue
            val lineEnd = text.indexOf('\n', rhsStart).let { if (it < 0) text.length else it }
            val rhs = text.substring(rhsStart, lineEnd).trim()
            if (rhs.isEmpty() || rhs.endsWith('\\') || rhs == "None") continue
            val inferred = inferType(rhs, rhsStart, index, externalSignatures) ?: continue
            val position = document.positionAt(nameEnd)
            val hint = InlayHint(position, ": $inferred", InlayHintKind.TYPE)
            hints[Triple(position.line, position.column, hint.label)] = hint
        }

        return hints.values.sortedWith(compareBy({ it.position.line }, { it.position.column }))
    }

    private fun resolveSignature(
        call: PythonCall,
        index: PythonSourceIndex,
        externalSignatures: Map<String, PythonHintSignature>,
    ): PythonHintSignature? {
        if ('.' !in call.callee) {
            val candidates = index.functions.filter { it.name == call.shortName }
            val fn =
                candidates
                    .lastOrNull { it.closeParen < call.start }
                    ?: candidates.firstOrNull()
            if (fn != null) return signatureFromFunction(fn, index.mask)
            localClassConstructors(index)[call.shortName]?.let { return it }
            return externalSignatures[call.callee] ?: externalSignatures[call.shortName]
        }
        return externalSignatures[call.callee]
    }

    private fun localClassConstructors(index: PythonSourceIndex): Map<String, PythonHintSignature> {
        val result = mutableMapOf<String, PythonHintSignature>()
        for (cls in index.classes) {
            val init =
                index.functions.firstOrNull {
                    it.name == "__init__" && it.start >= cls.bodyStart && it.start < cls.bodyEnd
                } ?: continue
            result[cls.name] = signatureFromFunction(init, index.mask)
        }
        return result
    }

    private fun signatureFromFunction(
        fn: PythonFunction,
        mask: String,
    ): PythonHintSignature {
        val positional = mutableListOf<String>()
        var keywordOnly = false
        for (param in fn.parameters) {
            val raw = mask.substring(param.start, param.end).trim()
            if (raw == "*") {
                keywordOnly = true
                continue
            }
            if (raw.startsWith('*')) {
                keywordOnly = true
                continue
            }
            if (raw == "/" || keywordOnly) continue
            val name = param.parameterName ?: continue
            if (name in setOf("self", "cls") && positional.isEmpty()) continue
            positional.add(name)
        }
        return PythonHintSignature(positional, fn.returnType?.trim()?.takeIf { it.isNotEmpty() })
    }

    private fun inferType(
        rhs: String,
        rhsStart: Int,
        index: PythonSourceIndex,
        externalSignatures: Map<String, PythonHintSignature>,
    ): String? {
        val stringToken = index.strings.firstOrNull { it.start == rhsStart }
        if (stringToken != null) {
            return when {
                stringToken.isFString -> "str"
                'b' in stringToken.prefix.lowercase() -> "bytes"
                else -> "str"
            }
        }
        val isTrue = rhs == "True" || rhs.startsWith("True ") || rhs.startsWith("True#")
        val isFalse = rhs == "False" || rhs.startsWith("False ") || rhs.startsWith("False#")
        if (isTrue || isFalse) {
            return "bool"
        }
        if (floatLiteralRegex.containsMatchIn(rhs)) return "float"
        if (intLiteralRegex.containsMatchIn(rhs)) return "int"
        when (rhs.first()) {
            '[' -> return "list"
            '{' -> return if (':' in rhs) "dict" else "set"
        }
        val head = callHeadRegex.find(rhs) ?: return null
        val called = head.groupValues[1]
        if (called.first().isUpperCase()) return called
        index.functions
            .firstOrNull { it.name == called }
            ?.returnType
            ?.let { return it.trim() }
        return externalSignatures[called]?.returnType?.trim()
    }
}
