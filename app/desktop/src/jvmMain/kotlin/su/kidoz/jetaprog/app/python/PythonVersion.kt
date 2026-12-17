package su.kidoz.jetaprog.app.python

private val numericConstraint = Regex("""(>=|>|<=|<|==|!=)\s*(\d+)\.(\d+)""")

/** Only warn on conclusive major/minor conflicts. The package manager handles full specifier semantics. */
internal fun versionWarning(
    version: String?,
    requirement: String?,
    request: String?,
): String? {
    val parsed = version?.split('.') ?: return null
    val major = parsed.firstOrNull()?.toIntOrNull() ?: return null
    val minor = parsed.getOrNull(1)?.toIntOrNull() ?: return null
    if (request?.matches(Regex("""\d+\.\d+""")) == true && request != "$major.$minor") {
        return "Python $version differs from .python-version ($request)."
    }
    if (requirement == null || '|' in requirement) return null
    for (part in requirement.split(',')) {
        val match = numericConstraint.matchEntire(part.trim()) ?: continue
        val requiredMajor = match.groupValues[2].toIntOrNull() ?: continue
        val requiredMinor = match.groupValues[3].toIntOrNull() ?: continue
        val order = if (major == requiredMajor) minor.compareTo(requiredMinor) else major.compareTo(requiredMajor)
        val conflict =
            when (match.groupValues[1]) {
                ">=", ">" -> order < 0
                "<=" -> order > 0
                "<" -> order >= 0
                "==" -> order != 0
                else -> false
            }
        if (conflict) return "Python $version does not satisfy $requirement."
    }
    return null
}
