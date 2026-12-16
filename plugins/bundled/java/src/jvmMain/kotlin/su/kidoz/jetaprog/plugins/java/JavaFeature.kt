package su.kidoz.jetaprog.plugins.java

/** Selected Java syntax milestones shared by the editor and settings. */
public enum class JavaFeature(
    /** Name displayed in language settings and inspections. */
    public val title: String,
    /** First release where this syntax was permanent. */
    public val since: Int,
    private val previews: IntRange = IntRange.EMPTY,
) {
    DIAMOND("Diamond operator", 7),
    RESOURCES("Try-with-resources", 7),
    LAMBDAS("Lambdas and method references", 8),
    MODULES("Java modules", 9),
    ANONYMOUS_DIAMOND("Diamond with anonymous classes", 9),
    EXISTING_RESOURCE("Existing variables in try-with-resources", 9),
    VAR("Local variable type inference", 10),
    LAMBDA_VAR("var in lambda parameters", 11),
    SWITCH("Switch expressions and rules", 14, 12..13),
    YIELD("Yield statements", 14, 13..13),
    TEXT_BLOCKS("Text blocks", 15, 13..14),
    RECORDS("Records", 16, 14..15),
    INSTANCEOF("Pattern matching for instanceof", 16, 14..15),
    SEALED("Sealed classes", 17, 15..16),
    RECORD_PATTERNS("Record patterns", 21, 19..20),
    PATTERN_SWITCH("Pattern matching for switch", 21, 17..20),
    WHEN("Guarded switch labels with when", 21, 19..20),
    UNNAMED("Unnamed variables and patterns", 22, 21..21),
    MODULE_IMPORTS("Module imports", 25, 23..24),
    ;

    /** Preview syntax is only available in releases that previewed this feature. */
    public fun available(
        version: Int,
        preview: Boolean,
    ): Boolean = version >= since || (preview && version in previews)
}
