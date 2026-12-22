package su.kidoz.jetaprog.editor.syntax.pkgbuild

/** Directives understood by makepkg, shared by highlighting and inspections. */
public object PkgbuildFields {
    private val scalars = setOf("pkgbase", "pkgver", "pkgrel", "epoch", "pkgdesc", "url", "install", "changelog")
    private val arrays = setOf("arch", "license", "groups", "backup", "noextract", "validpgpkeys")
    private val archArrays =
        setOf(
            "source",
            "depends",
            "makedepends",
            "checkdepends",
            "optdepends",
            "provides",
            "conflicts",
            "replaces",
            "options",
            "cksums",
            "md5sums",
            "sha1sums",
            "sha224sums",
            "sha256sums",
            "sha384sums",
            "sha512sums",
            "b2sums",
        )

    /** Strip only supported architecture suffixes, preserving custom variables like pkgname_old. */
    public fun base(name: String): String? =
        when (name) {
            "pkgname", in scalars, in arrays -> name
            else -> name.substringBefore('_').takeIf { it in archArrays && !name.endsWith('_') }
        }

    public fun requiresArray(name: String): Boolean = base(name) in archArrays || name in arrays
}
