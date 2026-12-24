package com.chefski.flank.news

import androidx.collection.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.data.facts.NewsDaySection
import com.chefski.flank.data.facts.byline
import com.chefski.flank.data.model.V3NewsSummary
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.NewsState
import com.chefski.flank.data.store.NewsStore
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.OpenMark
import com.chefski.flank.design.PagingFooter
import com.chefski.flank.design.Press
import com.chefski.flank.design.Radius
import com.chefski.flank.design.SavedDataNotice
import com.chefski.flank.design.ScreenScaffold
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SkeletonCard
import com.chefski.flank.design.SkeletonGroup
import com.chefski.flank.design.SkeletonLine
import com.chefski.flank.design.SmallPillButton
import com.chefski.flank.design.Space
import com.chefski.flank.design.Type
import com.chefski.flank.design.appearIn
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.LocalPageBeside
import com.chefski.flank.nav.Page
import java.time.LocalDate
import kotlinx.coroutines.launch

/** The stories opened lately, by id, so that an article can start with the headline the list already had. */
class NewsSeeds {
    private val stories = LruCache<Int, V3NewsSummary>(50)
    fun put(story: V3NewsSummary) { stories.put(story.id, story) }
    operator fun get(articleId: Int): V3NewsSummary? = stories[articleId]
}

/** The same one everywhere: the default is made once and nobody provides another. */
val LocalNewsSeeds = staticCompositionLocalOf { NewsSeeds() }

/** The stories of the News tab, kept while other tabs and pages are showing. */
class NewsModel(graph: AppGraph) : ViewModel() {
    val store = NewsStore(graph.api, graph.cache)
}

/** The News tab: the latest story big, then headlines by day. */
@Composable
fun NewsScreen() {
    val graph = LocalGraph.current
    val model = viewModel { NewsModel(graph) }
    val state by model.store.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // Runs again on the way back from an article, so keep the pages loaded.
    LaunchedEffect(model) { model.store.fetch(keepingOlderPages = true) }
    News(
        state,
        onRefresh = { model.store.fetch() },
        onRetry = { scope.launch { model.store.fetch() } },
        onLoadMore = { automatic -> scope.launch { model.store.loadMore(automatic) } },
    )
}

@Composable
internal fun News(state: NewsState, onRefresh: suspend () -> Unit, onRetry: () -> Unit, onLoadMore: (automatic: Boolean) -> Unit) {
    val list = rememberLazyListState()
    // The list can't hold two rows with the same key, whatever the API sends.
    val stories = remember(state.articles) { state.articles.distinctBy(V3NewsSummary::id) }
    val lead = stories.firstOrNull()
    val days = remember(stories) { NewsDaySection.group(stories.drop(1)) }

    ScreenScaffold("News", state = list, onRefresh = onRefresh) {
        val loadState = state.loadState
        if (lead == null) {
            item(key = "none") {
                when (loadState) {
                    ListLoadState.Idle, ListLoadState.Loading -> NewsSkeleton(Modifier.gutter())
                    is ListLoadState.Failed ->
                        FailureState("News unavailable", loadState.message, loadState.retryable, Modifier.gutter(), onRetry)
                    else -> EmptyState(
                        Illustration.Newspaper, "No news yet", Modifier.gutter(), message = "New stories from VLR.GG will show up here.",
                    )
                }
            }
            return@ScreenScaffold
        }
        if (loadState is ListLoadState.ShowingSaved) {
            item(key = "saved") { SavedNews(loadState, onRetry, Modifier.animateItem().gutter().padding(vertical = 4.dp)) }
        }
        item(key = "lead") { LeadStory(lead, Modifier.gutter().padding(top = 6.dp).appearIn(0)) }
        newsDays(days)
        item(key = "footer") {
            PagingFooter(
                // Also covers a refresh, so the button appears (and loads) after it.
                isLoading = state.paging.isLoadingMore || (state.paging.isRefreshing && state.paging.canLoadMore),
                error = state.paging.error,
                canLoadMore = state.paging.canLoadMore,
                title = "Load older news",
                Modifier.gutter(),
                onLoad = onLoadMore,
            )
        }
    }
    LoadsMoreNearEnd(list, stories.size) { onLoadMore(true) }
}

/** Asks for the next page a little before the end comes into sight. */
@Composable
private fun LoadsMoreNearEnd(list: LazyListState, count: Int, onLoad: () -> Unit) {
    val isNearEnd by remember(list) {
        derivedStateOf {
            val layout = list.layoutInfo
            (layout.visibleItemsInfo.lastOrNull()?.index ?: 0) >= layout.totalItemsCount - 10
        }
    }
    LaunchedEffect(isNearEnd, count) { if (isNearEnd && count > 0) onLoad() }
}

@Composable
private fun SavedNews(state: ListLoadState.ShowingSaved, onRetry: () -> Unit, modifier: Modifier) {
    Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        SavedDataNotice("news", state.message, state.isOffline, Modifier.weight(1f))
        SmallPillButton("Retry", onClick = onRetry)
    }
}

// MARK: Stories

private fun LazyListScope.newsDays(days: List<NewsDaySection>) {
    var order = 1
    for (day in days) {
        val first = order
        item(key = "day ${day.day}", contentType = "day") {
            SectionTitle(dayTitle(day.day), Modifier.animateItem().gutter().padding(top = 28.dp, bottom = 4.dp).appearIn(first))
        }
        for (story in day.articles) {
            val place = order++
            item(key = "story ${story.id}", contentType = "story") {
                StoryRow(story, Modifier.animateItem().gutter().appearIn(place))
            }
        }
    }
}

/** "Today", which becomes "Yesterday" if the app stays open past midnight. */
@Composable
private fun dayTitle(day: LocalDate?): String {
    val reading = LocalDateReading.current
    return NewsDaySection(day, emptyList()).title(LocalNow.current.value, reading.zone, reading.locale)
}

@Composable
private fun rememberOpenStory(story: V3NewsSummary): () -> Unit {
    val open = LocalOpen.current
    val seeds = LocalNewsSeeds.current
    return {
        seeds.put(story)
        open(Page.Article(story.id))
    }
}

/** The latest story, given the room to be the one thing people see first. */
@Composable
private fun LeadStory(story: V3NewsSummary, modifier: Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .pressable(label = "Open the article", onClick = rememberOpenStory(story))
            .background(Flank.colors.surface, RoundedCornerShape(Radius.large))
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(story.title, style = Type.title.bold, color = Flank.colors.ink)
        story.description.nilIfBlank()?.let {
            Text(it, style = Type.callout, color = Flank.colors.inkSoft, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        story.byline(LocalDateReading.current.locale, dayTitle(story.publishedDay))?.let {
            Text(it, Modifier.padding(top = 6.dp), style = Type.subheadline.semibold, color = Flank.colors.ink)
        }
    }
}

/** A story in the list: its headline and one grey line. The day is the section's heading. */
@Composable
private fun StoryRow(story: V3NewsSummary, modifier: Modifier) {
    Box(modifier) {
        OpenMark(LocalPageBeside.current?.id == Page.Article(story.id).id) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .pressable(Press.Row, label = "Open the article", onClick = rememberOpenStory(story))
                    .padding(vertical = Space.row)
                    .defaultMinSize(minHeight = 44.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                Text(story.title, style = ListRowMetrics.titleStyle, color = Flank.colors.ink)
                story.byline(LocalDateReading.current.locale)?.let {
                    Text(it, style = ListRowMetrics.subtitleStyle, color = Flank.colors.inkSoft)
                }
            }
        }
    }
}

// MARK: Loading

/** The news list before it has loaded. */
@Composable
private fun NewsSkeleton(modifier: Modifier) {
    val leadHeight = 250.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    SkeletonGroup(modifier) {
        Column {
            SkeletonCard(leadHeight, Modifier.padding(top = 6.dp))
            SkeletonLine(96.dp, Modifier.padding(top = 28.dp, bottom = 4.dp), Type.title3)
            repeat(4) { index ->
                Column(
                    Modifier.padding(vertical = Space.row).graphicsLayer { alpha = 1 - 0.18f * index },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SkeletonLine(Dp.Infinity, style = ListRowMetrics.titleStyle)
                    SkeletonLine(if (index % 2 == 0) 210.dp else 150.dp, style = ListRowMetrics.titleStyle)
                    SkeletonLine(120.dp, style = ListRowMetrics.subtitleStyle)
                }
            }
        }
    }
}
