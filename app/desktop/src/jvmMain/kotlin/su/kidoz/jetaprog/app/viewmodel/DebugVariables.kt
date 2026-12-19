package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.app.ui.debug.VarKind
import su.kidoz.jetaprog.app.ui.debug.VarView
import su.kidoz.jetaprog.dap.protocol.DapVariable
import su.kidoz.jetaprog.dap.protocol.EvaluateResponseBody

/** A separate expansion cache per expression, even when the adapter reuses a reference. */
internal fun EvaluateResponseBody.variableTree(expression: String): DebugVariables? {
    if (variablesReference <= 0) return null
    val root = DapVariable(expression, result, type, variablesReference = variablesReference)
    return DebugVariables(listOf(root))
}

/** Child references are valid only for this frame at this stop. */
internal class DebugVariables private constructor(
    private val rootRows: List<VarView>,
) {
    constructor(roots: Collection<DapVariable>) : this(convert(roots, 0))

    /** Start a separate tree with the cached variable as its collapsed root. */
    constructor(variable: VarView, expression: String) : this(
        listOf(
            variable.copy(
                name = expression,
                depth = 0,
                expanded = false,
                loading = false,
                failure = null,
            ),
        ),
    )

    private val expanded = mutableSetOf<Int>()
    private val loading = mutableSetOf<Int>()
    private val failures = mutableMapOf<Int, String>()
    private val children = mutableMapOf<Int, List<DapVariable>>()
    private val levels = mutableMapOf<Pair<Int, Int>, List<VarView>>()

    /** Share the current result with a new watch without copying expansion state or pending requests. */
    fun collapsedCopy(): DebugVariables = DebugVariables(rootRows)

    /** True when a request is needed. A second click while loading cancels expansion. */
    fun toggle(reference: Int): Boolean {
        if (reference <= 0 || expanded.remove(reference)) return false
        expanded.add(reference)
        failures.remove(reference)
        return reference !in children && loading.add(reference)
    }

    fun complete(
        reference: Int,
        result: Result<List<DapVariable>>,
    ) {
        loading.remove(reference)
        result.onSuccess { children[reference] = it }.onFailure {
            if (expanded.remove(reference)) failures[reference] = it.message ?: "Could not load children"
        }
    }

    fun rows(): List<VarView> {
        if (expanded.isEmpty() && failures.isEmpty()) return rootRows
        return buildList { appendRows(rootRows, mutableSetOf()) }
    }

    private fun MutableList<VarView>.appendRows(
        rows: List<VarView>,
        path: MutableSet<Int>,
    ) {
        var start = 0
        for (i in rows.indices) {
            val row = rows[i]
            val ref = row.reference
            if (ref <= 0 || (ref !in expanded && ref !in failures)) continue
            addAll(rows.subList(start, i))
            start = i + 1
            if (!path.add(ref)) {
                add(row.copy(expandable = false))
                continue
            }
            add(row.copy(expanded = ref in expanded, loading = ref in loading, failure = failures[ref]))
            children[ref]?.let { vars ->
                val depth = row.depth + 1
                val nested = levels.getOrPut(ref to depth) { convert(vars, depth) }
                appendRows(nested, path)
            }
            path.remove(ref)
        }
        if (start < rows.size) addAll(if (start == 0) rows else rows.subList(start, rows.size))
    }

    private companion object {
        fun convert(
            vars: Collection<DapVariable>,
            depth: Int,
        ): List<VarView> =
            vars.map { v ->
                VarView(
                    v.variablesReference,
                    v.name,
                    v.value,
                    depth,
                    v.variablesReference > 0,
                    false,
                    kindOf(v),
                    evaluateName = v.evaluateName?.trim()?.takeIf { it.isNotEmpty() },
                )
            }

        fun kindOf(v: DapVariable): VarKind {
            if (v.variablesReference > 0) {
                val isArray =
                    v.value.startsWith("[") || v.type?.endsWith("[]") == true ||
                        v.type?.contains("Array") == true || v.type?.contains("List") == true
                return if (isArray) VarKind.ARRAY else VarKind.OBJECT
            }
            return when {
                v.value.startsWith("\"") -> VarKind.STRING
                v.value.toDoubleOrNull() != null -> VarKind.NUMBER
                else -> VarKind.PRIMITIVE
            }
        }
    }
}
