package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJPalette
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.language.LanguageDefinitionRegistry

/** A compact language badge for display alongside a file name. */
@Composable
public fun FileIcon(
    fileName: String,
    modifier: Modifier = Modifier,
    isIgnored: Boolean = false,
) {
    val palette = LocalIntelliJColors.current
    val (typeColor, label) = fileBadgeFor(fileName, palette)
    val color = if (isIgnored) palette.treeForegroundIgnored else typeColor
    Box(
        modifier =
            modifier
                .size(Dimensions.iconMd.dp)
                .background(color, RoundedCornerShape(Dimensions.gitFileBadgeCornerRadius.dp))
                .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (color.luminance() > BLACK_WHITE_CROSSOVER) Color.Black else Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            fontSize = if (label.length > 2) 8.sp else MaterialTheme.typography.labelSmall.fontSize,
            maxLines = 1,
            softWrap = false,
        )
    }
}

// Relative luminance at which black and white have equal contrast against a solid fill.
private const val BLACK_WHITE_CROSSOVER = 0.179f

internal fun fileBadgeFor(
    fileName: String,
    palette: IntelliJPalette,
): Pair<Color, String> {
    val name = fileName.substringAfterLast('/').substringAfterLast('\\').lowercase()
    if (name.endsWith(".sln") || name.endsWith(".slnx")) return palette.fileIconGradle to "SL"
    if (name.endsWith(".gradle.kts") || name.endsWith(".gradle")) return palette.fileIconGradle to "Gr"
    return when (LanguageDefinitionRegistry.detect(name)) {
        LanguageId.GROOVY -> palette.info to "Gy"
        LanguageId.KOTLIN -> palette.iconKotlin to "K"
        LanguageId.JAVA -> palette.iconJava to "J"
        LanguageId.JAVASCRIPT -> palette.fileIconJavascript to "JS"
        LanguageId.TYPESCRIPT -> palette.fileIconTypescript to "TS"
        LanguageId.PYTHON -> palette.iconPython to "Py"
        LanguageId.C -> palette.iconCpp to "C"
        LanguageId.CPP -> palette.iconCpp to "C++"
        LanguageId.CSHARP -> palette.iconVala to "C#"
        LanguageId.RAZOR -> palette.fileIconMarkup to "Rz"
        LanguageId.VB -> palette.fileIconTypescript to "VB"
        LanguageId.FSHARP -> palette.info to "F#"
        LanguageId.SLNF -> palette.fileIconGradle to "SF"
        LanguageId.MSBUILD -> palette.fileIconGradle to "MS"
        LanguageId.PERL -> palette.info to "Pl"
        LanguageId.DOTPROLOG -> palette.iconRust to "PL"
        LanguageId.RUST -> palette.iconRust to "Rs"
        LanguageId.GO, LanguageId.GO_MOD, LanguageId.GO_WORK, LanguageId.GO_SUM -> palette.info to "Go"
        LanguageId.JUST -> palette.fileIconGradle to "J"
        LanguageId.VALA, LanguageId.VAPI -> palette.iconVala to "V"
        LanguageId.SQL -> palette.fileIconData to "SQL"
        LanguageId.POSTGRESQL -> palette.fileIconTypescript to "Pg"
        LanguageId.STARROCKS -> palette.iconJava to "SR"
        LanguageId.JSON -> palette.fileIconData to "{}"
        LanguageId.XML -> palette.fileIconMarkup to "X"
        LanguageId.HTML -> palette.fileIconMarkup to "<>"
        LanguageId.CSS -> palette.fileIconTypescript to "#"
        LanguageId.MARKDOWN -> palette.fileIconMarkdown to "Md"
        LanguageId.TERRAFORM, LanguageId.TERRAFORM_VARS -> palette.fileIconGradle to "TF"
        LanguageId.HCL -> palette.fileIconData to "H"
        LanguageId.YAML -> palette.fileIconMarkup to "Y"
        LanguageId.TOML -> palette.fileIconToml to "T"
        LanguageId.DOTENV -> palette.fileIconData to "E"
        LanguageId.DOCKERFILE -> palette.info to "D"
        LanguageId.MAKEFILE -> palette.fileIconGradle to "M"
        LanguageId.PKGBUILD -> palette.fileIconGradle to "PK"
        LanguageId.CMAKE -> palette.fileIconGradle to "CM"
        LanguageId.MESON -> palette.fileIconGradle to "Me"
        LanguageId.GITIGNORE -> palette.iconGit to "G"
        else -> otherFileBadge(name, palette)
    }
}

private fun otherFileBadge(
    name: String,
    palette: IntelliJPalette,
): Pair<Color, String> =
    when (name) {
        ".gitattributes", ".gitmodules" -> {
            palette.iconGit to "G"
        }

        ".editorconfig" -> {
            palette.fileIconData to "C"
        }

        ".env", ".env.local" -> {
            palette.fileIconData to "E"
        }

        else -> {
            when (name.substringAfterLast('.', "")) {
                "properties" -> palette.fileIconData to "P"
                "sh", "zsh", "bash" -> palette.success to "$"
                "txt" -> palette.textSecondary to "T"
                else -> palette.iconFile to (name.trimStart('.').firstOrNull()?.uppercase() ?: "?")
            }
        }
    }
