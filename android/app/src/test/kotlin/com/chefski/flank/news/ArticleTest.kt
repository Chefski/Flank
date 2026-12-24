package com.chefski.flank.news

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import com.chefski.flank.OpenFold
import com.chefski.flank.Phone
import com.chefski.flank.ScreenRule
import com.chefski.flank.apiAnswer
import com.chefski.flank.capture
import com.chefski.flank.data.facts.NativeArticleSection
import com.chefski.flank.data.facts.NativeArticleSectionKind
import com.chefski.flank.data.model.V3EntityMeta
import com.chefski.flank.data.model.V3NewsArticle
import com.chefski.flank.data.model.V3NewsSummary
import com.chefski.flank.data.model.V3Response
import com.chefski.flank.data.store.NewsArticleState
import com.chefski.flank.design.LocalBack
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class ArticleTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    private val article = apiAnswer<V3Response<V3NewsArticle, V3EntityMeta>>("news_article").data
    private val sections = NativeArticleSection.of(article.content)
    private val loaded = NewsArticleState.Loaded(article, sections)
    private val seed = V3NewsSummary(
        article.id, article.slug, article.title, article.description, "2026-12-23", authorHandle = "inkwell", url = article.url,
    )
    private val opened = mutableListOf<Page>()

    @Composable
    private fun Shown(state: NewsArticleState, seed: V3NewsSummary? = this.seed) =
        CompositionLocalProvider(LocalOpen provides { opened += it }, LocalBack provides {}) { Article(seed, state, onRetry = {}) }

    private fun ScreenRule.scrollTo(text: String) = onNode(hasScrollToIndexAction()).performScrollToNode(hasText(text, substring = true))

    @Test
    fun `a story from its headline on`() = screen.capture("article") { Shown(loaded) }

    @Test
    fun `lists, a quote and what follows the text`() = screen.capture(
        "article-middle",
        interact = {
            onNode(hasScrollToIndexAction()).performScrollToIndex(5)
            onNodeWithText("First round").assert(isHeading())
        },
    ) { Shown(loaded) }

    @Test
    fun `the end of a story`() = screen.capture(
        "article-end",
        isDark = false,
        interact = {
            scrollTo("Open on VLR.GG")
            onNodeWithText("Watch on YouTube").assertIsDisplayed()
            onNode(hasText("Lantern Cup")).performClick()
            assertEquals("event-9201", opened.single().id)
        },
    ) { Shown(loaded) }

    @Test
    fun `a story in the light`() = screen.capture("article-light", isDark = false) { Shown(loaded) }

    @Test
    fun `a story at the largest text size`() = screen.capture("article-large", fontScale = 2f) { Shown(loaded) }

    @Test
    fun `lists and quotes at the largest text size`() = screen.capture(
        "article-large-middle", fontScale = 2f, interact = { onNode(hasScrollToIndexAction()).performScrollToIndex(8) },
    ) { Shown(loaded) }

    @Test
    @Config(qualifiers = OpenFold)
    fun `a story across an open display keeps its lines short`() = screen.capture("article-wide") { Shown(loaded) }

    @Test
    fun `the headline is there while the text loads`() = screen.capture(
        "article-loading", interact = { onNodeWithText(article.title).assertIsDisplayed() },
    ) { Shown(NewsArticleState.Loading) }

    @Test
    fun `a story opened without its row in the list`() = screen.capture("article-loading-bare") {
        Shown(NewsArticleState.Loading, seed = null)
    }

    @Test
    fun `a story that can’t be loaded can still be read on VLR·GG`() = screen.capture(
        "article-failed",
        interact = {
            onNodeWithText("Try again").assertIsDisplayed()
            onNodeWithText("Open on VLR.GG").assertIsDisplayed()
        },
    ) { Shown(NewsArticleState.Failed("Check your connection and try again.", retryable = true)) }

    @Test
    fun `a story without text`() = screen.capture("article-empty") {
        Shown(NewsArticleState.Loaded(article.copy(content = article.content.copy(html = "", text = "", media = emptyList())), emptyList()))
    }

    @Test
    fun `links in the text open in the browser, and the story can be shared`() = screen.capture(
        "article-links",
        interact = {
            onNodeWithText("returns next month", substring = true).performFirstLinkClick()
            assertEquals("https://www.vlr.gg/event/9201/lantern-cup", shadowOf(activity).nextStartedActivity.dataString)
            onNodeWithContentDescription("Share article").performClick()
            val chooser = shadowOf(activity).nextStartedActivity
            val sent = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            assertEquals(article.url, sent?.getStringExtra(Intent.EXTRA_TEXT))
        },
    ) { Shown(loaded) }

    @Test
    fun `quotes, headings and nested lists are told apart`() {
        fun texts(isWanted: (NativeArticleSectionKind) -> Boolean) = sections.filter { isWanted(it.kind) }.map { it.text.text }
        assertEquals(listOf("First round", "In their own words"), texts { it == NativeArticleSectionKind.Heading })
        assertEquals(
            listOf(
                "“We practised on a boat for a week,” pebble said. “The internet was terrible, but we learned to talk to each other.”",
                "“I would not do it twice.”",
            ),
            texts { it == NativeArticleSectionKind.Quote },
        )
        assertEquals(2, texts { it is NativeArticleSectionKind.ListItem && it.depth == 2 }.size)
        assertFalse(sections.any { "Hidden card" in it.text.text })
    }

    @Test
    fun `an embed is named after where it plays`() {
        assertEquals("Watch on Twitch", embedTitle("https://player.twitch.tv/?video=1"))
        assertEquals("Watch on YouTube", embedTitle("//youtu.be/abc"))
        assertEquals("Open embedded media", embedTitle("https://nottwitch.tv.example.com/clip"))
    }
}
