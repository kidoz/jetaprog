package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.gallery.FileIconSamples
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJColors
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

@OptIn(ExperimentalTestApi::class)
class FileIconUiTest {
    @Test
    fun builtInAssociationsHaveLanguageBadges() {
        for (definition in LanguageDefinitionRegistry.all()) {
            val names = definition.filenames + definition.extensions.map { "sample.$it" }
            for (name in names) {
                val (color, _) = fileBadgeFor(name, IntelliJColors)
                assertNotEquals(IntelliJColors.iconFile, color, name)
            }
        }
    }

    @Test
    fun compoundNamesAliasesAndDotfilesResolveConsistently() {
        val samples =
            mapOf(
                "src\\COMPONENT.CTS" to "TS",
                "module.ixx" to "C++",
                "Demo.sln" to "SL",
                "Demo.SLNX" to "SL",
                "Demo.slnf" to "SF",
                "src/App.csproj" to "MS",
                "Directory.Build.props" to "MS",
                "launcher.pyw" to "Py",
                "db/query.Postgres.SQL" to "Pg",
                "query.sr.sql" to "SR",
                "query.sql" to "SQL",
                "build.gradle.kts" to "Gr",
                "settings.gradle" to "Gr",
                "example.groovy" to "Gy",
                "pod.yaml" to "Y",
                "main.tf" to "TF",
                "dev.auto.tfvars" to "TF",
                ".terraform.lock.hcl" to "H",
                "Dockerfile" to "D",
                "ci/test.Dockerfile" to "D",
                "GNUmakefile" to "M",
                "PKGBUILD" to "PK",
                "script.kts" to "K",
                "pkg/go.mod" to "Go",
                ".gitignore" to "G",
                ".editorconfig" to "C",
                ".customrc" to "C",
            )
        samples.forEach { (name, label) -> assertEquals(label, fileBadgeFor(name, IntelliJColors).second, name) }
    }

    @Test
    fun darkBadges() = renderBadges(dark = true)

    @Test
    fun lightBadges() = renderBadges(dark = false)

    private fun renderBadges(dark: Boolean) =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    Box(
                        Modifier
                            .testTag("samples")
                            .width(Dimensions.popupSearchWidth.dp)
                            .background(LocalIntelliJColors.current.background)
                            .padding(Spacing.md.dp),
                    ) {
                        FileIconSamples()
                    }
                }
            }
            onNodeWithText("lib.hpp").assertIsDisplayed()
            onNodeWithText("main.tf").assertIsDisplayed()
            onNodeWithText("config.hcl").assertIsDisplayed()
            onNodeWithTag("samples").saveUiArtifacts("file-icons-${if (dark) "dark" else "light"}")
        }
}
