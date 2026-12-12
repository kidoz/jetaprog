package su.kidoz.jetaprog.plugins.just

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider

/**
 * Reports the problems `just` itself reports when it loads a justfile, before it is run.
 *
 * Each kind of problem is a rule of its own, as `just/unknown-dependency`, so that one can be
 * turned off without the others. [platform] is the system `just` runs on, which decides whether
 * an item with a conditional attribute, as `[linux]`, is defined.
 */
public class JustLintProvider(
    loader: JustProjectLoader,
    platform: JustPlatform = JustPlatform.UNKNOWN,
) : AbstractLintProvider(
        id = PROVIDER_ID,
        name = "just",
        languages = listOf(LanguageId.JUST.value),
    ) {
    /** The problems of the file checked last, shared by the rules, which are asked one after another. */
    private val analysis = JustLintAnalysis(loader, platform)

    init {
        for (kind in JustIssueKind.entries) registerRule(JustIssueRule(kind, analysis))
    }

    private companion object {
        const val PROVIDER_ID = "just"
    }
}

/** Reports one kind of problem, under its own id. */
public class JustIssueRule(
    private val kind: JustIssueKind,
    private val analysis: JustLintAnalysis,
) : AbstractLintRule(descriptorOf(kind)) {
    override suspend fun check(context: LintContext): List<LintResult> =
        analysis
            .issues(context.uri, context.content)
            .filter { it.kind == kind }
            .map { issue ->
                createResult(
                    message = issue.message,
                    range = context.rangeFromOffsets(issue.range.startOffset, issue.range.endOffset),
                )
            }
}

/** Everything `just` refuses to run a justfile for is an error. */
private fun descriptorOf(kind: JustIssueKind): LintRuleDescriptor =
    LintRuleDescriptor(
        id = LintRuleId.of(LanguageId.JUST.value, kind.name.lowercase().replace('_', '-')),
        name = kind.label,
        description = kind.description,
        category = LintCategory.CORRECTNESS,
        defaultSeverity = LintSeverity.ERROR,
        languages = listOf(LanguageId.JUST.value),
    )

/**
 * Finds the problems of a file once for all of its rules.
 *
 * The lint engine asks each rule in turn, and finding the problems of one file means reading
 * every justfile of its project, so the last file checked is kept.
 */
public class JustLintAnalysis(
    private val loader: JustProjectLoader,
    private val platform: JustPlatform = JustPlatform.UNKNOWN,
) {
    private val mutex = Mutex()
    private var last: Checked? = null

    /** The problems of the file at [uri] with the text [content]. */
    public suspend fun issues(
        uri: String,
        content: String,
    ): List<JustIssue> {
        last?.let { if (it.uri == uri && it.content == content) return it.issues }
        return mutex.withLock {
            // Another rule may have checked the same file while this one waited.
            last?.let { if (it.uri == uri && it.content == content) return it.issues }
            val issues = JustLinter.lint(loader, pathOf(uri), content, platform)
            last = Checked(uri, content, issues)
            issues
        }
    }

    private class Checked(
        val uri: String,
        val content: String,
        val issues: List<JustIssue>,
    )
}

/** The path in a document's URI, or null for a document that is no file, which is checked on its own. */
internal fun pathOf(uri: String): String? = uri.takeIf { it.startsWith("file://") }?.filePath()
