package com.chefski.flank.news

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.R
import com.chefski.flank.data.api.imageUrl
import com.chefski.flank.data.api.pageUrl
import com.chefski.flank.data.facts.NativeArticleSection
import com.chefski.flank.data.facts.articleByline
import com.chefski.flank.data.model.V3ContentMedia
import com.chefski.flank.data.model.V3EventRef
import com.chefski.flank.data.model.V3NewsArticle
import com.chefski.flank.data.model.V3NewsSummary
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.store.NewsArticleState
import com.chefski.flank.data.store.NewsArticleStore
import com.chefski.flank.design.CircleIconButton
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.EventMark
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.Motion
import com.chefski.flank.design.PillButton
import com.chefski.flank.design.Press
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SkeletonGroup
import com.chefski.flank.design.SkeletonLine
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page
import com.chefski.flank.platform.openOutside
import com.chefski.flank.platform.openWebPage
import com.chefski.flank.platform.share
import kotlinx.coroutines.launch

/** What the article page keeps while it is open, also while it is behind another page. */
class ArticleModel(articleId: Int, graph: AppGraph) : ViewModel() {
    val store = NewsArticleStore(articleId, graph.api)
}

/** One story to read in peace. */
@Composable
fun ArticleScreen(page: Page.Article) {
    val graph = LocalGraph.current
    val model = viewModel { ArticleModel(page.articleId, graph) }
    val state by model.store.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(model) { model.store.load() }
    Article(LocalNewsSeeds.current[page.articleId], state) { scope.launch { model.store.load() } }
}

/**
 * @param seed The story as the list had it. With it the headline is there from the start and only
 *   the text below has to load.
 */
@Composable
internal fun Article(seed: V3NewsSummary?, state: NewsArticleState, onRetry: () -> Unit) {
    val context = LocalContext.current
    val article = (state as? NewsArticleState.Loaded)?.article
    val summary = seed ?: article?.summary
    val title = article?.title ?: summary?.title
    val url = pageUrl(article?.url) ?: pageUrl(summary?.url)

    DetailScreen(
        title = title,
        trailing = {
            if (title != null && url != null) CircleIconButton(R.drawable.ic_share, "Share article") { context.share(title, url) }
        },
    ) {
        if (summary != null && title != null) {
            item(key = "title") {
                Text(
                    title,
                    Modifier.readingWidth().padding(top = 8.dp).semantics { heading() },
                    style = Type.title.bold.copy(lineBreak = LineBreak.Heading),
                    color = Flank.colors.ink,
                )
            }
            item(key = "about") { AboutArticle(summary, article) }
        } else if (state is NewsArticleState.Loading) {
            item(key = "title") { HeadlineSkeleton(Modifier.readingWidth().padding(top = 8.dp)) }
        }
        when (state) {
            NewsArticleState.Loading -> item(key = "loading") {
                ArticleSkeleton(Modifier.fadesIn(this).readingWidth().padding(top = Gap))
            }
            is NewsArticleState.Loaded -> articleContent(state.article, state.sections)
            is NewsArticleState.Failed -> item(key = "failure") {
                FailureState("Article unavailable", state.message, state.retryable, Modifier.readingWidth(), onRetry)
            }
        }
        if (state !is NewsArticleState.Loading && url != null) {
            item(key = "source") {
                PillButton("Open on VLR.GG", Modifier.fadesIn(this).readingWidth().padding(top = 32.dp), isQuiet = true) {
                    context.openWebPage(url)
                }
            }
        }
    }
}

/** Between the parts of the page. */
private val Gap = 24.dp

/** Wide enough for the text to breathe, narrow enough to find the next line. */
internal fun Modifier.readingWidth() = gutter().fillMaxWidth().wrapContentWidth().widthIn(max = 640.dp).fillMaxWidth()

/** Text and pictures fade in once they are there. They don't glide when a picture above gets its size. */
private fun Modifier.fadesIn(item: LazyItemScope): Modifier =
    with(item) { animateItem(fadeInSpec = Motion.settle(80), placementSpec = null, fadeOutSpec = Motion.leave()) }

/** An article opened without its row in the list, such as after the system ended the app. */
private val V3NewsArticle.summary: V3NewsSummary
    get() = V3NewsSummary(id = id, slug = slug, title = title, description = description, url = url)

/** What the story is about, who wrote it and when. */
@Composable
private fun AboutArticle(summary: V3NewsSummary, article: V3NewsArticle?) {
    val reading = LocalDateReading.current
    Column(Modifier.readingWidth()) {
        (article?.description ?: summary.description).nilIfBlank()?.let {
            Text(
                it,
                Modifier.padding(top = 12.dp),
                style = Type.body.medium.copy(lineHeight = 1.53.em, lineBreak = LineBreak.Paragraph),
                color = Flank.colors.inkSoft,
            )
        }
        articleByline(summary, article, reading.zone, reading.locale, reading.is24Hour)?.let {
            Text(it, Modifier.padding(top = 12.dp), style = Type.subheadline, color = Flank.colors.inkSoft)
        }
    }
}

// MARK: Content

private fun LazyListScope.articleContent(article: V3NewsArticle, sections: List<NativeArticleSection>) {
    val images = article.content.media.filter { it.type == "image" && imageUrl(it.url) != null }
    val embeds = article.content.media.filter { it.type == "embed" && pageUrl(it.url) != null }

    images.firstOrNull()?.let { picture ->
        item(key = "picture 0") { ArticleImage(picture, Modifier.fadesIn(this).readingWidth().padding(top = Gap)) }
    }
    if (article.content.hasReadableBody && sections.isNotEmpty()) {
        sections.forEachIndexed { index, section ->
            item(key = "text ${section.id}", contentType = section.kind::class) {
                ArticleSection(section, sections.getOrNull(index - 1), Modifier.fadesIn(this).readingWidth())
            }
        }
    } else {
        item(key = "no text") {
            EmptyState(
                Illustration.Newspaper, "No text to show", Modifier.readingWidth(), message = "Read this story on VLR.GG instead.",
            )
        }
    }
    images.drop(1).forEachIndexed { index, picture ->
        item(key = "picture ${index + 1}", contentType = "picture") {
            ArticleImage(picture, Modifier.fadesIn(this).readingWidth().padding(top = Gap))
        }
    }
    if (embeds.isNotEmpty()) {
        item(key = "media") { ArticleEmbeds(embeds, Modifier.fadesIn(this).readingWidth().padding(top = Gap)) }
    }
    article.event?.takeIf { it.name.isNotBlank() }?.let { event ->
        item(key = "event") { ArticleEvent(event, Modifier.fadesIn(this).readingWidth().padding(top = Gap)) }
    }
}

/** Clips and posts from the story. They play where they live. */
@Composable
private fun ArticleEmbeds(embeds: List<V3ContentMedia>, modifier: Modifier) {
    val context = LocalContext.current
    Column(modifier) {
        SectionTitle("Media", Modifier.padding(bottom = 4.dp))
        embeds.forEachIndexed { index, embed ->
            ListRow(
                embed.alt.nilIfBlank() ?: embedTitle(embed.url),
                Modifier.pressable(Press.Row, label = "Open outside the app") { context.openOutside(embed.url) },
                subtitle = if (embeds.size > 1) "${index + 1} of ${embeds.size}" else null,
                leading = {
                    Box(
                        Modifier.size(ListRowMetrics.visual).background(Flank.controlFill, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { FlankIcon(R.drawable.ic_play) }
                },
            )
        }
    }
}

internal fun embedTitle(url: String): String {
    val host = pageUrl(url)?.toUri()?.host.orEmpty().lowercase()
    return when {
        host.endsWith("twitch.tv") -> "Watch on Twitch"
        host.endsWith("youtube.com") || host.endsWith("youtu.be") -> "Watch on YouTube"
        else -> "Open embedded media"
    }
}

/** The event the story is about. */
@Composable
private fun ArticleEvent(event: V3EventRef, modifier: Modifier) {
    val context = LocalContext.current
    val open = LocalOpen.current
    val logo = event.image.preferred(Flank.colors.isDark)
    val id = event.id
    val url = pageUrl(event.url)
    Column(modifier) {
        SectionTitle("Event", Modifier.padding(bottom = 4.dp))
        ListRow(
            event.name,
            when {
                id != null -> Modifier.pressable(Press.Row, label = "Open the event") { open(Page.Event(id, event.name, logo)) }
                url != null -> Modifier.pressable(Press.Row, label = "Open the event on VLR.GG") { context.openWebPage(url) }
                else -> Modifier
            },
            leading = { EventMark(logo) },
        )
    }
}

// MARK: Loading

@Composable
private fun HeadlineSkeleton(modifier: Modifier) {
    SkeletonGroup(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                SkeletonLine(Dp.Infinity, style = Type.title)
                SkeletonLine(220.dp, style = Type.title)
            }
            SkeletonLine(180.dp, style = Type.subheadline)
        }
    }
}

@Composable
private fun ArticleSkeleton(modifier: Modifier) {
    SkeletonGroup(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
            repeat(3) { paragraph ->
                Column(
                    Modifier.graphicsLayer { alpha = 1 - 0.28f * paragraph },
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    repeat(4) { line -> SkeletonLine(if (line == 3) 180.dp else Dp.Infinity) }
                }
            }
        }
    }
}
