package su.kidoz.jetaprog.lint.providers

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lint.config.LintConfiguration
import su.kidoz.jetaprog.lint.engine.DefaultLintEngine
import su.kidoz.jetaprog.lint.engine.LintInput
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.lint.provider.LintProviderRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PkgbuildLintProviderTest {
    private val engine = DefaultLintEngine()
    private val valid = "pkgname=demo\npkgver=1.2\npkgrel=1\narch=('any')\npackage() { :; }"

    init {
        LintProviderRegistry(engine).register(PkgbuildLintProvider())
    }

    private suspend fun lint(
        text: String,
        language: String = "pkgbuild",
    ) = engine.lint(LintInput("file:///src/PKGBUILD", language, text), LintConfiguration()).results

    @Test
    fun acceptsDynamicValuesMultilineArraysAndSplitPackages() =
        runTest {
            val text =
                """
                pkgname=('demo' demo-docs)
                pkgver=${'$'}{_version//-/.}
                pkgrel=1.2
                arch=('x86_64')
                source=("${'$'}pkgname::git+https://example.org/repo#tag=${'$'}pkgver"
                        'another file') # two sources
                sha256sums=('SKIP'
                            '${"a".repeat(64)}')
                source_x86_64=(patch)
                source_x86_64+=(extra)
                b2sums_x86_64=(SKIP SKIP)
                pkgver() { printf '%s' "${'$'}(git describe)"; }
                package_demo() {
                  depends=('foo')
                  install -D demo "${'$'}pkgdir/usr/bin/demo"
                }
                function package_demo-docs
                {
                  pkgdesc='Docs'
                }
                """.trimIndent()
            assertEquals(emptyList(), lint(text))
        }

    @Test
    fun ignoresCommentsStringsAndLocalAssignments() =
        runTest {
            val results = lint("# pkgname=demo\npkgdesc='package() { :; }'\nbuild() {\n  pkgver=2\n}")
            assertEquals(2, results.size)
            assertTrue(results.first().message.contains("pkgname, pkgver, pkgrel, arch"))
            assertTrue(results.last().message.contains("package()"))
            assertTrue(results.all { it.severity == LintSeverity.ERROR })
            assertTrue(lint("echo hello", "shell").isEmpty())
        }

    @Test
    fun reportsInvalidValuesAtTheirSourceLocations() =
        runTest {
            val text = "pkgname=.bad\r\npkgver='bad-version'\r\npkgrel=0\r\narch=any\r\npackage() { :; }"
            val results = lint(text)
            assertEquals(listOf(0, 1, 2, 3), results.map { it.range.start.line })
            assertEquals(TextPosition(1, 7), results[1].range.start)
            assertEquals(TextPosition(1, 20), results[1].range.end)
            assertTrue(results.last().message.contains("array"))
        }

    @Test
    fun requiresEachSplitPackageFunction() =
        runTest {
            val text = valid.replace("=demo", "=(demo demo-cli)").replace("package()", "package_demo()")
            assertTrue(lint(text).single().message.contains("package_demo-cli()"))
        }

    @Test
    fun matchesIntegrityArraysToTheirOwnArchitecture() =
        runTest {
            val text = "$valid\nsource=(one two)\nsha256sums=('oops')\nsource_x86_64=(three)"
            val messages = lint(text).map { it.message }
            assertTrue(messages.any { "one entry per source" in it })
            assertTrue(messages.any { "64 hexadecimal" in it })
            assertTrue(messages.any { "Missing checksum array for source_x86_64" in it })
            assertEquals(emptyList(), lint("$valid\nsource=(\"\${files[@]}\")\nmd5sums=(SKIP SKIP)"))
        }

    @Test
    fun diagnosesIncompleteDeclarationsWithoutCascadingMissingFields() =
        runTest {
            assertTrue(lint("arch=('any'").single().message.contains("')'"))
            val incomplete = valid.replace("arch=('any')", "arch=('any'")
            assertTrue(lint(incomplete).single().message.contains("')'"))
            assertTrue(lint("pkgver=bad version").single().message.contains("spaces"))
            assertTrue(lint("pkgdesc=\"unterminated").single().message.contains("Unterminated"))
            assertTrue(lint("package() {").single().message.contains("'}'"))
            assertTrue(lint("pkgver = 1").single().message.contains("whitespace"))
        }
}
