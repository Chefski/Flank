package com.chefski.flank.news

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import com.chefski.flank.OpenFold
import com.chefski.flank.Phone
import com.chefski.flank.apiAnswer
import com.chefski.flank.capture
import com.chefski.flank.data.model.V3NewsSummary
import com.chefski.flank.data.model.V3PageMeta
import com.chefski.flank.data.model.V3Response
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.ListPaging
import com.chefski.flank.data.store.NewsState
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.Pane
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.LocalPageBeside
import com.chefski.flank.nav.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class NewsTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val stories = apiAnswer<V3Response<List<V3NewsSummary>, V3PageMeta>>("news").data
    private val firstPage = ListPaging(maximumPage = 500).beginRefresh().let {
        checkNotNull(it.paging.endRefresh().applyFirstPage(stories, it.refresh, emptyList(), keepingOlderPages = false, hasNext = true))
    }
    private val loaded = NewsState(stories, ListLoadState.Loaded, firstPage.paging)
    private val opened = mutableListOf<Page>()
    private val pagesAsked = mutableListOf<Boolean>()

    @Composable
    private fun Shown(state: NewsState) = CompositionLocalProvider(LocalOpen provides { opened += it }) {
        News(state, onRefresh = {}, onRetry = {}, onLoadMore = { pagesAsked += it })
    }

    @Test
    fun `the latest story leads and the others follow by day`() = screen.capture(
        "news-list",
        interact = {
            onNodeWithText("Yesterday").assertIsDisplayed()
            onNodeWithText(stories[1].title).performClick()
            assertEquals(listOf(Page.Article(stories[1].id)), opened)
        },
    ) { Shown(loaded) }

    @Test
    fun `news in the light at the largest text size`() = screen.capture("news-list-large", isDark = false, fontScale = 2f) { Shown(loaded) }

    @Test
    @Config(qualifiers = OpenFold)
    fun `the open story is marked in the list beside it`() = screen.capture("news-list-fold", isDark = false) {
        CompositionLocalProvider(
            LocalPane provides Pane(0.dp, 330.dp, isList = true), LocalPageBeside provides Page.Article(stories[1].id),
        ) { Box(Modifier.width(330.dp).fillMaxHeight()) { Shown(loaded) } }
    }

    @Test
    fun `older news load shortly before the end`() = screen.capture(
        "news-list-end",
        interact = {
            assertTrue(pagesAsked.isEmpty())
            onNode(hasScrollToIndexAction()).performScrollToIndex(28)
            waitForIdle()
            assertTrue(pagesAsked.isNotEmpty() && pagesAsked.all { it })
        },
    ) { Shown(loaded) }

    @Test
    fun `news that haven’t loaded`() = screen.capture("news-loading") { Shown(NewsState(loadState = ListLoadState.Loading)) }

    @Test
    fun `news that can’t be loaded offer another try`() = screen.capture(
        "news-failed", interact = { onNodeWithText("Try again").assertIsDisplayed() },
    ) { Shown(NewsState(loadState = ListLoadState.Failed("Check your connection and try again.", retryable = true))) }

    @Test
    fun `saved news say so and offer another try`() = screen.capture(
        "news-saved", interact = { onNodeWithText("Offline — showing saved news").assertIsDisplayed() },
    ) { Shown(loaded.copy(loadState = ListLoadState.ShowingSaved("No connection", isOffline = true))) }
}
