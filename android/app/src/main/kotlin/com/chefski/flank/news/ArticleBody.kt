package com.chefski.flank.news

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.chefski.flank.R
import com.chefski.flank.data.api.imageUrl
import com.chefski.flank.data.facts.ArticleText
import com.chefski.flank.data.facts.NativeArticleBlock
import com.chefski.flank.data.facts.NativeArticleSection
import com.chefski.flank.data.facts.NativeArticleSectionKind
import com.chefski.flank.data.model.V3ContentMedia
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.design.BouncingDots
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankColors
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.Radius
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.medium
import com.chefski.flank.design.tabular
import com.chefski.flank.platform.openWebPage

// The text and pictures of a story.

// MARK: Text

/** Open lines for reading. In em, because the largest text sizes scale a number of sp less than the letters. */
private val ReadingStyle = Type.body.copy(lineHeight = 1.7.em, lineBreak = LineBreak.Paragraph)
private val HeadingStyle = Type.title3.bold.copy(lineHeight = 1.4.em, lineBreak = LineBreak.Heading)

/** One paragraph, heading, quote or list item, with its distance to what is above it. */
@Composable
internal fun ArticleSection(section: NativeArticleSection, previous: NativeArticleSection?, modifier: Modifier = Modifier) {
    val gap = gapAbove(section, previous)
    when (val kind = section.kind) {
        NativeArticleSectionKind.Paragraph -> LinkedText(section.text, ReadingStyle, modifier.padding(top = gap))
        NativeArticleSectionKind.Heading -> LinkedText(section.text, HeadingStyle, modifier.padding(top = gap), isHeading = true)
        NativeArticleSectionKind.Quote -> {
            // The line runs on between the paragraphs of one quote.
            val continues = previous?.kind == NativeArticleSectionKind.Quote
            val line = if (continues) modifier.quoteLine(continues).padding(top = gap) else modifier.padding(top = gap).quoteLine(continues)
            LinkedText(section.text, ReadingStyle, line.padding(start = 20.dp))
        }
        is NativeArticleSectionKind.ListItem -> ArticleListItem(kind, section.text, modifier.padding(top = gap))
    }
}

private fun gapAbove(section: NativeArticleSection, previous: NativeArticleSection?): Dp {
    val kind = section.kind
    return when {
        previous == null -> 24.dp
        kind == NativeArticleSectionKind.Heading -> 32.dp
        // Items belong together more than paragraphs do.
        kind is NativeArticleSectionKind.ListItem && kind.marker != null -> 12.dp
        else -> 20.dp
    }
}

@Composable
private fun Modifier.quoteLine(continues: Boolean): Modifier {
    val color = Flank.colors.inkFaint
    return drawBehind {
        val width = 3.dp.toPx()
        val left = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
        // Reaches over the round end of the one before, or a notch would show between them.
        val top = if (continues) -width else 0f
        drawRoundRect(color, Offset(left, top), Size(width, size.height - top), CornerRadius(width / 2))
    }
}

@Composable
private fun ArticleListItem(kind: NativeArticleSectionKind.ListItem, text: ArticleText, modifier: Modifier) {
    Row(modifier.padding(start = 24.dp * (kind.depth - 1)), Arrangement.spacedBy(10.dp)) {
        val marker = kind.marker
        Text(
            marker.orEmpty(),
            Modifier.widthIn(min = 14.dp).alignByBaseline().then(
                // A number is worth hearing, a bullet isn't.
                if (marker == null || marker == NativeArticleBlock.BULLET) Modifier.clearAndSetSemantics {} else Modifier,
            ),
            style = ReadingStyle.tabular,
            color = Flank.colors.inkSoft,
        )
        LinkedText(text, ReadingStyle, Modifier.weight(1f).alignByBaseline())
    }
}

/**
 * Text that can be selected, with its links in ink over a soft line: articles link every name,
 * and that many coloured words would be all anyone sees.
 */
@Composable
private fun LinkedText(text: ArticleText, style: TextStyle, modifier: Modifier, isHeading: Boolean = false) {
    val context = LocalContext.current
    val colors = Flank.colors
    val shown = remember(text, colors, context) { text.annotated(colors, context::openWebPage) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    SelectionContainer(modifier) {
        Text(
            shown,
            Modifier
                .fillMaxWidth()
                .drawBehind { layout?.let { for (link in text.links) underline(it, link, colors.inkFaint) } }
                .semantics { if (isHeading) heading() },
            style = style,
            color = colors.ink,
            onTextLayout = { layout = it },
        )
    }
}

private fun ArticleText.annotated(colors: FlankColors, onOpen: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    append(text)
    val styles = TextLinkStyles(
        focusedStyle = SpanStyle(background = colors.surfaceStrong),
        pressedStyle = SpanStyle(color = colors.inkSoft),
    )
    for (link in links) addLink(LinkAnnotation.Url(link.url, styles) { onOpen(link.url) }, link.start, link.end)
}

/** A text's own underline always has the colour of its letters, so this one is drawn. */
private fun DrawScope.underline(layout: TextLayoutResult, link: ArticleText.Link, color: Color) {
    val lastLine = layout.getLineForOffset(link.end - 1)
    for (line in layout.getLineForOffset(link.start)..lastLine) {
        val first = maxOf(link.start, layout.getLineStart(line))
        val last = minOf(link.end, layout.getLineEnd(line, visibleEnd = true)) - 1
        if (last < first) continue
        val from = layout.getBoundingBox(first)
        val to = layout.getBoundingBox(last)
        val y = layout.getLineBaseline(line) + 4.sp.toPx()
        drawLine(color, Offset(minOf(from.left, to.left), y), Offset(maxOf(from.right, to.right), y), 1.dp.toPx())
    }
}

// MARK: Pictures

/** The shape nearly every VLR.GG photo has, so the text rarely moves when one arrives. */
private const val PhotoShape = 860f / 450

/** As wide as the text, in its own proportions. */
@Composable
internal fun ArticleImage(picture: V3ContentMedia, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val url = imageUrl(picture.url)
    // Kept while the picture is scrolled away, or the text would jump on the way back up to it.
    var shape by rememberSaveable(url) { mutableFloatStateOf(PhotoShape) }
    var isLoading by remember(url) { mutableStateOf(true) }
    var hasFailed by remember(url) { mutableStateOf(false) }
    Box(
        modifier
            .aspectRatio(shape)
            .clip(RoundedCornerShape(Radius.medium))
            .then(if (isLoading || hasFailed) Modifier.background(Flank.colors.surface) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = remember(url) { ImageRequest.Builder(context).data(url).crossfade(true).build() },
            contentDescription = picture.alt.nilIfBlank() ?: "Article image",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            onSuccess = {
                val size = it.painter.intrinsicSize
                if (size.width > 0 && size.height > 0) shape = size.width / size.height
                isLoading = false
            },
            onError = {
                isLoading = false
                hasFailed = true
            },
        )
        if (isLoading) BouncingDots()
        if (hasFailed) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FlankIcon(R.drawable.ic_photo, size = 18.dp, color = Flank.colors.inkSoft)
                Text("Image unavailable", style = Type.footnote.medium, color = Flank.colors.inkSoft)
            }
        }
    }
}
