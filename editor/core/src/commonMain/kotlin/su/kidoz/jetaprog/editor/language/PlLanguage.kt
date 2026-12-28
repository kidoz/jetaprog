package su.kidoz.jetaprog.editor.language

import su.kidoz.jetaprog.editor.document.LanguageId

private const val SAMPLE_LENGTH = 8192
private val interpreter =
    Regex("""^#![ \t]*(?:\S*/)?(?:env[ \t]+(?:-S[ \t]+)?)?(perl[\d.]*|swipl|prolog|gprolog)(?:\s|$)""")
private val perlStatement =
    Regex(
        """^(?:(?:use|no|require|package)\s+[\w:][^;]*;|(?:my|our|local|state)\s+(?:\(\s*)?[$@%]\w+""" +
            """|sub\s+\w+\s*\{|(?:print|say|warn|die)\b.*;|[$@%]\w+\s*=)""",
    )
private val prologClause = Regex("""^(?::-|[a-z]\w*(?:\s*\(.*\))?\s*(?::-|-->|\.))""")

/** Prefer the interpreter, then the first recognizable statement. Preserve the historic .pl default. */
internal fun detectPlLanguage(content: String): LanguageId {
    val sample = content.take(SAMPLE_LENGTH).removePrefix("\uFEFF")
    interpreter.find(sample)?.let {
        return if (it.groupValues[1].startsWith("perl")) LanguageId.PERL else LanguageId.DOTPROLOG
    }
    var block = false
    for (raw in sample.lineSequence()) {
        var line = raw.trimStart()
        while (block || line.startsWith("/*")) {
            val end = line.indexOf("*/")
            block = end < 0
            if (block) break
            line = line.substring(end + 2).trimStart()
        }
        if (block || line.isEmpty() || line.startsWith('#')) continue
        if (prologClause.containsMatchIn(line)) return LanguageId.DOTPROLOG
        if (perlStatement.containsMatchIn(line)) return LanguageId.PERL
    }
    return LanguageId.DOTPROLOG
}
