package su.kidoz.jetaprog.plugins.java

import com.sun.source.tree.LiteralTree
import com.sun.source.tree.NewClassTree
import com.sun.source.tree.ParameterizedTypeTree
import com.sun.source.tree.Tree
import com.sun.source.tree.VariableTree
import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.editor.quickfix.QuickFix
import su.kidoz.jetaprog.editor.quickfix.TextReplacement

/** Only offer local edits that need neither classpath resolution nor guesses about inferred types. */
internal fun compatibleEdit(
    source: String,
    range: OffsetRange,
    node: Tree,
    parent: Tree?,
    feature: JavaFeature,
    start: (Tree) -> Int,
    end: (Tree) -> Int,
): QuickFix? {
    val replacement =
        when (feature) {
            JavaFeature.VAR -> {
                val literal = (node as VariableTree).initializer as? LiteralTree ?: return null
                val type = literal.primitiveType() ?: return null
                return QuickFix(
                    "Replace var with $type",
                    listOf(TextReplacement(range.startOffset, range.endOffset, type)),
                )
            }

            JavaFeature.DIAMOND, JavaFeature.ANONYMOUS_DIAMOND -> {
                val variable = parent as? VariableTree ?: return null
                val type = variable.type as? ParameterizedTypeTree ?: return null
                val creation = node as NewClassTree
                if (variable.initializer !== node || creation.enclosingExpression != null) return null
                if (type.type.toString() != (creation.identifier as ParameterizedTypeTree).type.toString()) return null
                if (source.substring(range.startOffset, range.endOffset) != "<>") return null
                val first = end(type.type)
                val last = end(type)
                if (first < start(variable) || first < 0 || last !in first + 1..range.startOffset) return null
                val arguments = source.substring(first, last)
                if (!plainArguments.matches(arguments)) return null
                return QuickFix(
                    "Replace diamond with $arguments",
                    listOf(TextReplacement(range.startOffset, range.endOffset, arguments)),
                )
            }

            JavaFeature.TEXT_BLOCKS -> {
                // javac can fold concatenated literals into a single tree. Never consume a comment or another literal.
                val last = end(node)
                if (source.indexOf("\"\"\"", range.endOffset) != last - 3) return null
                val value = (node as LiteralTree).value as? String ?: return null
                TextReplacement(range.startOffset, last, value.quotedLiteral())
            }

            else -> {
                return null
            }
        }
    return QuickFix("Convert text block to string literal", listOf(replacement))
}

private val plainArguments = Regex("""<[\w., $\[\]<>]+>""")

private fun LiteralTree.primitiveType(): String? =
    when (kind) {
        Tree.Kind.INT_LITERAL -> "int"
        Tree.Kind.LONG_LITERAL -> "long"
        Tree.Kind.FLOAT_LITERAL -> "float"
        Tree.Kind.DOUBLE_LITERAL -> "double"
        Tree.Kind.BOOLEAN_LITERAL -> "boolean"
        Tree.Kind.CHAR_LITERAL -> "char"
        else -> null
    }

private fun String.quotedLiteral(): String =
    buildString {
        append('"')
        for (c in this@quotedLiteral) {
            when (c) {
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\\', '"' -> append('\\').append(c)
                else -> if (c.isISOControl()) append('\\').append(c.code.toString(8).padStart(3, '0')) else append(c)
            }
        }
        append('"')
    }
