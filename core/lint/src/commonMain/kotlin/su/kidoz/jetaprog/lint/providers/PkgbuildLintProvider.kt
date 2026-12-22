package su.kidoz.jetaprog.lint.providers

import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.syntax.pkgbuild.PkgbuildFields
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.AbstractLintProvider

/** Offline inspections for Arch Linux build recipes. */
public class PkgbuildLintProvider :
    AbstractLintProvider(
        id = LanguageId.PKGBUILD.value,
        name = "Arch Linux PKGBUILD",
        languages = listOf(LanguageId.PKGBUILD.value),
    ) {
    init {
        registerRule(PkgbuildRule())
    }
}

private class PkgbuildRule :
    AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of(LanguageId.PKGBUILD.value, "validation"),
            name = "Invalid PKGBUILD",
            description = "Checks package metadata, packaging functions and source checksums.",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.ERROR,
            languages = listOf(LanguageId.PKGBUILD.value),
            documentationUrl = "https://man.archlinux.org/man/PKGBUILD.5.en",
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> =
        buildList {
            val report: (String, TextRange) -> Unit = { message, range ->
                add(createResult(message, range))
            }
            val recipe = PkgbuildParser(context.lines, report)
            recipe.parse()
            // An unfinished quote or array may hide the rest of the file.
            if (isEmpty()) PkgbuildChecks(recipe, report).validate(recipe.anchor)
        }
}

private val required = setOf("pkgname", "pkgver", "pkgrel", "arch")
private val packageName = Regex("[a-zA-Z0-9@_+][a-zA-Z0-9@_.+-]*")
private val release = Regex("""[1-9]\d*(\.[1-9]\d*)?""")
private val architecture = Regex("[a-zA-Z0-9_]+")
private val checksumLengths =
    mapOf(
        "md5sums" to 32,
        "sha1sums" to 40,
        "sha224sums" to 56,
        "sha256sums" to 64,
        "sha384sums" to 96,
        "sha512sums" to 128,
        "b2sums" to 128,
    )

private class PkgbuildChecks(
    recipe: PkgbuildParser,
    private val report: (String, TextRange) -> Unit,
) {
    private val fields = recipe.fields
    private val functions = recipe.functions

    fun validate(anchor: TextRange) {
        val missing = required - fields.keys
        if (missing.isNotEmpty()) report("Missing required PKGBUILD fields (${missing.joinToString()})", anchor)
        for (field in fields.values) {
            val name = field.name
            if (name != "pkgname" && field.array != PkgbuildFields.requiresArray(name)) {
                report(if (field.array) "$name must be a scalar" else "$name must be an array", field.range)
                continue
            }
            if (name in required && (field.values.isEmpty() || field.values.any { it.literal == "" })) {
                report("$name must not be empty", field.range)
                continue
            }
            for (value in field.values) {
                val literal = value.literal ?: continue
                val error = literalError(name, literal)
                if (error != null) report(error, value.range)
            }
            if (PkgbuildFields.base(name) == "source") checkSources(field)
        }
        checkFunctions(fields["pkgname"], anchor)
    }

    private fun literalError(
        name: String,
        value: String,
    ): String? {
        val base = PkgbuildFields.base(name)
        val length = checksumLengths[base]
        return when {
            (name == "pkgname" || name == "pkgbase") && !packageName.matches(value) -> {
                "Invalid $name '$value'"
            }

            name == "pkgver" && value.any { it.isWhitespace() || it in ":-/" } -> {
                "pkgver cannot contain whitespace, colons, hyphens or slashes"
            }

            name == "pkgrel" && !release.matches(value) -> {
                "pkgrel must be a positive integer or subrelease such as 1.2"
            }

            name == "epoch" && value.toUIntOrNull() == null -> {
                "epoch must be a non-negative integer"
            }

            name == "arch" && !architecture.matches(value) -> {
                "Invalid architecture '$value'"
            }

            value == "SKIP" -> {
                null
            }

            base == "cksums" && value.toUIntOrNull() == null -> {
                "$name expects a CRC checksum or SKIP"
            }

            length != null && (value.length != length || value.any { it.digitToIntOrNull(16) == null }) -> {
                "$name expects $length hexadecimal characters or SKIP"
            }

            else -> {
                null
            }
        }
    }

    private fun checkFunctions(
        names: RecipeField?,
        anchor: TextRange,
    ) {
        val values = names?.values.orEmpty()
        if (values.size <= 1 && "package" in functions) return
        if (values.isEmpty() || values.any { it.literal == null }) {
            if (functions.none { it.startsWith("package_") }) report("Missing package() function", anchor)
            return
        }
        for (value in values) {
            val name = value.literal ?: continue
            if (!packageName.matches(name) || "package_$name" in functions) continue
            val expected = if (values.size == 1) "package" else "package_$name"
            report("Missing $expected() function", value.range)
        }
    }

    private fun checkSources(source: RecipeField) {
        if (source.values.isEmpty()) return
        val suffix = source.name.removePrefix("source")
        val sums = (checksumLengths.keys + "cksums").mapNotNull { fields[it + suffix] }
        if (sums.isEmpty()) report("Missing checksum array for ${source.name}", source.range)
        if (source.values.any { it.mayExpand }) return
        for (sum in sums) {
            if (sum.array && sum.values.none { it.mayExpand } && sum.values.size != source.values.size) {
                report("${sum.name} must have one entry per ${source.name} item (${source.values.size})", sum.range)
            }
        }
    }
}
