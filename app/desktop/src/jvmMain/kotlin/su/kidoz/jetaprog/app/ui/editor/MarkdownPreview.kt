package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.LocalReferenceLinkHandler
import com.mikepenz.markdown.compose.components.MarkdownComponentModel
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownBulletList
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.compose.elements.MarkdownOrderedList
import com.mikepenz.markdown.compose.elements.listDepth
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.MarkdownAnnotator
import com.mikepenz.markdown.model.ReferenceLinkHandlerImpl
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownPadding
import com.mikepenz.markdown.model.rememberMarkdownState
import com.mikepenz.markdown.utils.EntityConverter
import com.mikepenz.markdown.utils.resolveImageAlt
import com.mikepenz.markdown.utils.resolveImageLink
import kotlinx.coroutines.launch
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.ast.getTextInNode
import su.kidoz.jetaprog.app.ui.ProjectUriHandler
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Live GitHub-flavored Markdown preview. Only explicit link clicks can leave the project. */
@Composable
public fun MarkdownPreview(
    content: String,
    modifier: Modifier = Modifier,
) {
    val handler = LocalUriHandler.current
    val safe = remember(handler) { handler as? ProjectUriHandler ?: ProjectUriHandler(handler) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val state by rememberMarkdownState(
        content = remember(content) { content.replace("\r\n", "\n").replace('\r', '\n') },
        retainState = true,
        referenceLinkHandler = remember(content) { ReferenceLinkHandlerImpl() },
    ).state.collectAsState()
    val headings = remember(state) { mutableMapOf<String, Int>() }
    val links =
        remember(safe, state, scroll) {
            object : UriHandler {
                override fun openUri(uri: String) {
                    if (uri.startsWith('#')) {
                        headings[uri.drop(1)]?.let { scope.launch { scroll.scrollTo(it) } }
                    } else {
                        safe.openUri(uri)
                    }
                }
            }
        }

    val colors = LocalIntelliJColors.current
    val body = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary, fontSize = 14.sp, lineHeight = 22.sp)
    CompositionLocalProvider(LocalUriHandler provides links) {
        SelectionContainer {
            Markdown(
                state = state,
                modifier =
                    modifier
                        .fillMaxSize()
                        .background(colors.background)
                        .verticalScroll(scroll)
                        .padding(Spacing.lg.dp),
                colors =
                    markdownColor(
                        text = colors.textPrimary,
                        codeBackground = colors.codeBlockBackground,
                        inlineCodeBackground = colors.surfaceContainer,
                        dividerColor = colors.border,
                        tableBackground = colors.surface,
                    ),
                typography =
                    markdownTypography(
                        text = body,
                        paragraph = body,
                        ordered = body.copy(color = colors.textSecondary),
                        bullet = body.copy(color = colors.textSecondary),
                        list = body,
                        table = body,
                        code = body.copy(fontFamily = JetaProgFonts.codeFont, fontSize = 13.sp),
                        quote = body.copy(color = colors.textSecondary, fontStyle = FontStyle.Italic),
                        textLink =
                            TextLinkStyles(
                                style = SpanStyle(color = colors.accent, textDecoration = TextDecoration.Underline),
                            ),
                    ),
                padding = markdownPadding(block = 4.dp, listIndent = 0.dp),
                annotator = previewAnnotator(),
                components =
                    markdownComponents(
                        heading1 = { PreviewHeading(it, 1, headings) },
                        heading2 = { PreviewHeading(it, 2, headings) },
                        heading3 = { PreviewHeading(it, 3, headings) },
                        heading4 = { PreviewHeading(it, 4, headings) },
                        heading5 = { PreviewHeading(it, 5, headings) },
                        heading6 = { PreviewHeading(it, 6, headings) },
                        setextHeading1 = { PreviewHeading(it, 1, headings) },
                        setextHeading2 = { PreviewHeading(it, 2, headings) },
                        paragraph = { PreviewParagraph(it, safe) },
                        codeFence = { PreviewCodeFence(it) },
                        unorderedList = {
                            MarkdownBulletList(
                                it.content,
                                it.node,
                                depth = it.listDepth,
                                markerModifier = { Modifier.widthIn(min = 24.dp) },
                                listModifier = { Modifier.weight(1f) },
                            )
                        },
                        orderedList = {
                            MarkdownOrderedList(
                                it.content,
                                it.node,
                                depth = it.listDepth,
                                markerModifier = { Modifier.widthIn(min = 24.dp) },
                                listModifier = { Modifier.weight(1f) },
                            )
                        },
                        custom = { type, model ->
                            if (type == MarkdownElementTypes.HTML_BLOCK) {
                                val html =
                                    model.node
                                        .getTextInNode(model.content)
                                        .toString()
                                        .trim()
                                val image = htmlImage(html)
                                if (image != null) {
                                    PreviewImage(image, safe)
                                } else {
                                    Text(html, style = body)
                                }
                            }
                        },
                    ),
                error = { Text(content, modifier = it, style = body) },
            )
        }
    }
}

@Composable
private fun previewAnnotator(): MarkdownAnnotator {
    val colors = LocalIntelliJColors.current
    return markdownAnnotator { source, node ->
        when (node.type) {
            // A soft line break already supplied the space before the continuation.
            MarkdownTokenTypes.WHITE_SPACE -> {
                source.getOrNull(node.startOffset - 1) == '\n'
            }

            MarkdownElementTypes.IMAGE -> {
                // Preserve the enclosing link without contacting the image host.
                withStyle(SpanStyle(background = colors.surfaceContainer, fontWeight = FontWeight.Medium)) {
                    append(node.resolveImageAlt(source) ?: "Image")
                }
                true
            }

            MarkdownTokenTypes.TEXT -> {
                val value = node.getTextInNode(source)
                if ('&' !in value || node.parent?.type == MarkdownElementTypes.CODE_SPAN) {
                    false
                } else {
                    append(EntityConverter.replaceEntities(value, processEntities = true, processEscapes = true))
                    true
                }
            }

            else -> {
                false
            }
        }
    }
}

@Composable
private fun PreviewCodeFence(model: MarkdownComponentModel) {
    val colors = LocalIntelliJColors.current
    MarkdownCodeFence(model.content, model.node) { code, language, style ->
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.terminalBackground, RoundedCornerShape(6.dp))
                .padding(Spacing.md.dp),
        ) {
            if (!language.isNullOrBlank()) {
                Text(language, color = colors.textMuted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 4.dp))
            }
            Text(
                code,
                style = style,
                color = colors.terminalForeground,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
private fun MarkdownComponentModel.annotated(child: ASTNode = node): AnnotatedString {
    val settings = annotatorSettings(linkInteractionListener = null)
    return buildAnnotatedString { buildMarkdownAnnotatedString(content, child, settings) }
}

private val headingPunctuation = Regex("""[^\p{L}\p{M}\p{N}_ -]""")

@Composable
private fun PreviewHeading(
    model: MarkdownComponentModel,
    level: Int,
    headings: MutableMap<String, Int>,
) {
    val child =
        model.node.findChildOfType(MarkdownTokenTypes.ATX_CONTENT)
            ?: model.node.findChildOfType(MarkdownTokenTypes.SETEXT_CONTENT) ?: return
    val text = model.annotated(child)
    val slug =
        text.text
            .trim()
            .lowercase()
            .replace(headingPunctuation, "")
            .replace(' ', '-')
    val size = listOf(28, 24, 20, 18, 16, 14)[level - 1]
    val style =
        model.typography.text.copy(
            fontSize = size.sp,
            lineHeight = (size + 8).sp,
            fontWeight = if (level <= 2) FontWeight.Bold else FontWeight.SemiBold,
        )
    Box(
        Modifier
            .onPlaced { headings[slug] = it.positionInParent().y.toInt() }
            .semantics { heading() }
            .padding(bottom = Spacing.xs.dp),
    ) {
        PreviewText(text, style)
    }
}

@Composable
private fun PreviewParagraph(
    model: MarkdownComponentModel,
    handler: ProjectUriHandler,
) {
    val node = model.node.children.singleOrNull()
    if (node?.type == MarkdownElementTypes.IMAGE) {
        val source = node.resolveImageLink(model.content, LocalReferenceLinkHandler.current)
        if (source != null) {
            PreviewImage(PreviewImageSpec(source, node.resolveImageAlt(model.content) ?: "Image"), handler)
            return
        }
    }
    PreviewText(model.annotated(), model.typography.paragraph)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PreviewText(
    text: AnnotatedString,
    style: TextStyle,
) {
    val targets = text.getLinkAnnotations(0, text.length).mapNotNull { (it.item as? LinkAnnotation.Url)?.url }
    if (targets.isEmpty()) {
        Text(text, style = style)
    } else {
        TooltipArea(
            tooltip = {
                Text(
                    targets.joinToString("\n"),
                    color = LocalIntelliJColors.current.textPrimary,
                    modifier = Modifier.popupChrome().padding(Spacing.sm.dp),
                )
            },
        ) { Text(text, style = style) }
    }
}
