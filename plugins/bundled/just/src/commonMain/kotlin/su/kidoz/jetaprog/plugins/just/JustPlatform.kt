package su.kidoz.jetaprog.plugins.just

/**
 * A system a conditional attribute, as `[linux]`, names.
 *
 * An item with such an attribute exists only on that system, so two recipes named alike may be
 * written for different systems without one redefining the other.
 */
public enum class JustPlatform(
    /** The attribute that enables an item on this system. */
    public val attribute: String,
    /** Whether this is a Unix system, on which `[unix]` enables an item. */
    public val unix: Boolean = false,
) {
    ANDROID("android"),
    DRAGONFLY("dragonfly", unix = true),
    FREEBSD("freebsd", unix = true),
    LINUX("linux", unix = true),
    MACOS("macos", unix = true),
    NETBSD("netbsd", unix = true),
    OPENBSD("openbsd", unix = true),
    WINDOWS("windows"),

    /** A system this plugin does not know, on which every conditional attribute is taken to hold. */
    UNKNOWN(""),
    ;

    /** Whether an item with the conditional attribute [name] is enabled on this system. */
    public fun enables(name: String): Boolean = this == UNKNOWN || name == attribute || (name == "unix" && unix)

    /** Whether every conditional attribute of [item] enables it on this system. */
    public fun enables(item: JustItem): Boolean =
        item.attributes.filter { it.name in JustAttributes.CONDITIONAL }.all { enables(it.name) }
}
