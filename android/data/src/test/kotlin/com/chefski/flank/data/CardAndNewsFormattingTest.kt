package com.chefski.flank.data

import com.chefski.flank.data.facts.AgentNames
import com.chefski.flank.data.facts.ArticleText
import com.chefski.flank.data.facts.EventNameFormatter
import com.chefski.flank.data.facts.FlankDates
import com.chefski.flank.data.facts.FlankNumbers
import com.chefski.flank.data.facts.MatchDay
import com.chefski.flank.data.facts.NativeArticleBlock
import com.chefski.flank.data.facts.NativeArticleSection
import com.chefski.flank.data.facts.NativeArticleSectionKind.Heading
import com.chefski.flank.data.facts.NativeArticleSectionKind.ListItem
import com.chefski.flank.data.facts.NativeArticleSectionKind.Paragraph
import com.chefski.flank.data.facts.NativeArticleSectionKind.Quote
import com.chefski.flank.data.facts.NewsDaySection
import com.chefski.flank.data.facts.countryName
import com.chefski.flank.data.facts.inEnglish
import com.chefski.flank.data.facts.regionFlag
import com.chefski.flank.data.facts.regionName
import com.chefski.flank.data.model.PlayerStats
import com.chefski.flank.data.model.V3ArticleContent
import com.chefski.flank.data.model.V3ContentLink
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3NewsSummary
import com.chefski.flank.data.store.NewsArticleState
import com.chefski.flank.data.store.NewsArticleStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CardAndNewsFormattingTest {
    private val utc = ZoneOffset.UTC
    private val locale = Locale.UK

    @Test
    fun cardNameDropsTopTierCircuitPrefixOnly() {
        assertEquals(
            "EMEA Kickoff - Europe Qualifier Playoffs",
            EventNameFormatter.cardName("VCT 2027: EMEA Kickoff - Europe Qualifier Playoffs"),
        )
        assertEquals("Americas League", EventNameFormatter.cardName("Champions Tour 2023: Americas League"))
        for (name in listOf(
            "VCL 26: EMEA Stage 3", "Challengers 2026: Spain Rising Split 2", "VCT 2027:", "SEN City Classic",
        )) {
            assertEquals(name, EventNameFormatter.cardName(name))
        }
    }

    @Test
    fun newsSectionsGroupConsecutiveDaysInFeedOrder() {
        val sections = NewsDaySection.group(
            listOf(news(1, "2026-11-28"), news(2, "2026-11-28"), news(3, "2026-11-27"), news(4, null)),
        )
        assertEquals(listOf(listOf(1, 2), listOf(3), listOf(4)), sections.ids)
        assertNull(sections[2].day)
    }

    @Test
    fun newsSectionsMergeOutOfOrderArticlesSoDaysStayUnique() {
        val sections = NewsDaySection.group(
            listOf(
                news(1, "2026-11-29"), news(2, "2026-11-28"), news(3, "2026-11-29"),
                news(4, null), news(5, "2026-11-28"), news(6, null),
            ),
        )
        assertEquals(listOf(listOf(1, 3), listOf(2, 5), listOf(4, 6)), sections.ids)
        assertEquals(sections.size, sections.map { it.day }.toSet().size)
    }

    @Test
    fun newsSectionTitlesAreRelativeToNow() {
        val now = date(2026, 11, 29, hour = 12)
        fun title(day: LocalDate?) = NewsDaySection(day, emptyList()).title(now, utc, locale)

        assertEquals("Earlier", title(null))
        assertEquals("Today", title(LocalDate.of(2026, 11, 29)))
        assertEquals("Yesterday", title(LocalDate.of(2026, 11, 28)))
        assertEquals("Wednesday", title(LocalDate.of(2026, 11, 25)))
        assertEquals("Sunday 22 November", title(LocalDate.of(2026, 11, 22)))
        assertEquals("1 October 2025", title(LocalDate.of(2025, 10, 1)))
    }

    /** Santiago's clocks go forward at midnight, so 6 September 2026 starts at 01:00. */
    @Test
    fun newsSectionTitlesAcrossMidnightClockChange() {
        val zone = ZoneId.of("America/Santiago")
        val section = NewsDaySection(news(1, "2026-09-06").publishedDay, emptyList())
        fun title(day: Int, hour: Int = 12, minute: Int = 0) =
            section.title(date(2026, 9, day, zone, hour, minute), zone, locale)

        assertEquals("Today", title(6))
        assertEquals("Yesterday", title(7))
        // Less than 24 hours after the 6th began.
        assertEquals("Yesterday", title(7, hour = 0, minute = 30))
        assertEquals("Sunday", title(8))
    }

    @Test
    fun newsRegionTreatsUnAsInternational() {
        assertNull(news(1, null, region = "un").regionFlag)
        assertNull(news(1, null, region = null).regionFlag)
        assertEquals("🇯🇵", news(1, null, region = "jp").regionFlag)
        assertEquals("Europe", news(1, null, region = "eu").regionName(locale))
        assertEquals("Japan", news(1, null, region = "jp").regionName(locale))
        assertNull(countryName("un", locale))
        assertEquals("AMER", countryName("amer", locale))
    }

    @Test
    fun matchDaysAreLocalAndUndatedOnesComeLast() {
        fun match(id: Int, startsAt: String?) = decode<V3Match>(
            """
            {"id": $id, "source": "upcoming", "url": "", "status": "scheduled",
             "starts_at": ${startsAt?.let { "\"$it\"" }}, "event": {"name": "Event"}}
            """,
        )
        val matches = listOf(match(1, "2026-12-22T23:30:00Z"), match(2, null), match(3, "2026-12-23T10:00:00Z"), match(4, "2026-12-22T10:00:00Z"))
        fun days(zone: ZoneId) = MatchDay.grouping(matches, zone).map { day -> day.date?.dayOfMonth to day.matches.map { it.id } }
        assertEquals(listOf(22 to listOf(1, 4), 23 to listOf(3), null to listOf(2)), days(utc))
        assertEquals(listOf(23 to listOf(1, 3), 22 to listOf(4), null to listOf(2)), days(ZoneId.of("Europe/Warsaw")))
    }

    @Test
    fun matchDayTitles() {
        val now = date(2026, 12, 23, hour = 12)
        fun title(date: LocalDate?) = MatchDay.title(date, now, utc, locale)
        assertEquals("Date to be decided", title(null))
        assertEquals("Today", title(LocalDate.of(2026, 12, 23)))
        assertEquals("Tomorrow", title(LocalDate.of(2026, 12, 24)))
        assertEquals("Yesterday", title(LocalDate.of(2026, 12, 22)))
        assertEquals("Sunday 27 December", title(LocalDate.of(2026, 12, 27)))
        // Whether there is a comma depends on the Android version.
        assertEquals("Friday 12 September 2025", title(LocalDate.of(2025, 9, 12)).replace(",", ""))
    }

    @Test
    fun everyRegionReadsEnglishItsOwnWay() {
        val day = LocalDate.of(2026, 12, 27)
        fun title(locale: Locale) = FlankDates.weekdayAndDay(day, locale.inEnglish).replace(",", "")
        assertEquals("Sunday 27 December", title(Locale.forLanguageTag("pl-PL")))
        assertEquals("Sunday 27 December", title(Locale.forLanguageTag("ar-EG")))
        assertEquals("Sunday December 27", title(Locale.forLanguageTag("es-US")))
        assertEquals("Canada", countryName("ca", Locale.forLanguageTag("de").inEnglish))
        assertEquals(Locale.UK, Locale.UK.inEnglish)
    }

    @Test
    fun datesAndNumbersFollowTheUsersSettings() {
        val instant = Instant.parse("2026-12-23T16:30:00Z")
        assertEquals("16:30", FlankDates.time(instant, utc, locale, is24Hour = true))
        assertEquals("4:30 PM", FlankDates.time(instant, utc, Locale.US, is24Hour = false).replace(' ', ' '))
        assertEquals("23. Dez.", FlankDates.shortDay(LocalDate.of(2026, 12, 23), Locale.GERMANY))
        // Fields and calendars that differ from country to country must at least not crash.
        for (tag in listOf("zh-TW", "th-TH-u-ca-buddhist", "ar-EG", "fa-IR", "am-ET", "ja-JP-u-ca-japanese")) {
            val other = Locale.forLanguageTag(tag)
            assertTrue(FlankDates.time(instant, utc, other, is24Hour = false).isNotBlank())
            assertTrue(FlankDates.weekdayAndFullDay(LocalDate.of(2026, 12, 23), other).isNotBlank())
            assertTrue(FlankDates.fullDayAndTime(instant, utc, other, is24Hour = true).isNotBlank())
        }
        assertEquals("$2.05M", FlankNumbers.shortMoney("$2,050,375", locale))
        assertEquals("€500", FlankNumbers.shortMoney("€500", locale))
        assertEquals("64%", FlankNumbers.percent(0.64, locale))
        assertEquals("KAY/O", AgentNames.displayName("kayo"))
        assertEquals("Jett", AgentNames.displayName("jett"))
    }

    // Articles

    private fun bullet(depth: Int = 1) = ListItem("•", depth)

    @Test
    fun articleBlocksKeepListsInOrder() {
        val blocks = NativeArticleBlock.blocks(
            """
            <h2><div>Roster</div></h2><p>The roster is now:</p>

            <ul>
            <li><i class="flag mod-vn"></i> Ngô "<a href="https://www.vlr.gg/player/1430">crazyguy</a>"</li>
            <li>Zhou <em>(Coach)</em></li>
            </ul>
            <ol start="3"><li>Third</li><li>Fourth</ol><p>End</p>
            """,
        )
        assertEquals(
            listOf(Heading, Paragraph, bullet(), bullet(), ListItem("3.", 1), ListItem("4.", 1), Paragraph),
            blocks.map { it.kind },
        )
        assertEquals("<p>Zhou <em>(Coach)</em></p>", blocks[3].html)
        assertEquals("<p>Fourth</p>", blocks[5].html)
    }

    @Test
    fun articleBlocksDoNotRepeatNestedText() {
        val blocks = NativeArticleBlock.blocks(
            """
            <blockquote><p>One</p><p>Two</p></blockquote>
            <ul><li><p>Outer</p><ol><li>Inner</li></ol>Tail</li><li>Next</li></ul>
            """,
        )
        assertEquals(
            listOf(
                NativeArticleBlock(Quote, "<p>One</p>"),
                NativeArticleBlock(Quote, "<p>Two</p>"),
                NativeArticleBlock(bullet(), "<p>Outer</p>"),
                NativeArticleBlock(ListItem("1.", 2), "<p>Inner</p>"),
                NativeArticleBlock(ListItem(null, 1), "<p>Tail</p>"),
                NativeArticleBlock(bullet(), "<p>Next</p>"),
            ),
            blocks,
        )
    }

    @Test
    fun articleBlocksKeepTextOutsideBlocksButNotHoverCards() {
        val blocks = NativeArticleBlock.blocks(
            """
            Intro <div>Roster update</div><ul><li>Alice</li></ul><div>Effective today</div>
            <div class="article-ref-card"><p>Card</p>Card</div><div><img src="a.png"></div>Outro
            """.trimIndent(),
        )
        assertEquals(listOf(Paragraph, Paragraph, bullet(), Paragraph, Paragraph), blocks.map { it.kind })
        assertEquals(
            listOf("<p>Intro </p>", "<p>Roster update</p>", "<p>Alice</p>", "<p>Effective today</p>", "<p>Outro</p>"),
            blocks.map { it.html },
        )
    }

    @Test
    fun articleBlocksSkipOnlyHiddenBlocks() {
        val blocks = NativeArticleBlock.blocks(
            """
            <div style="color: red; display:none">Old roster</div><div hidden=""><p>Draft</p></div>
            <div class="card article-ref-card">Card</div>
            <div class="article-ref-card-wrapper"><p>Alice</p></div><p class="was hidden once">Bob</p>
            """,
        )
        assertEquals(listOf("<p>Alice</p>", "<p>Bob</p>"), blocks.map { it.html })
    }

    @Test
    fun articleBlocksNumberItemsThatStartWithANestedList() {
        val blocks = NativeArticleBlock.blocks("<ol><li><ul><li>Inner</li></ul>Outer</li><li></li><li>Last</li></ol>")
        assertEquals(listOf(bullet(2), ListItem("1.", 1), ListItem("3.", 1)), blocks.map { it.kind })
    }

    @Test
    fun articleBlocksIgnoreAnAbsurdListStart() {
        val blocks = NativeArticleBlock.blocks("""<ol start="9223372036854775807"><li>One</li></ol>""")
        assertEquals(listOf(ListItem("1.", 1)), blocks.map { it.kind })
    }

    @Test
    fun articleSectionsShowListItemsWithLinks() {
        val sections = NativeArticleSection.of(
            V3ArticleContent(
                html = "<p><span class=\"article-ref\"><a href=\"/team/1\">GAM</a><span class=\"article-ref-card\">" +
                    "<span>Unranked</span></span></span>'s roster is now:</p><ul><li><i class=\"flag mod-vn\"></i> " +
                    "<span>Ngô\t\t\"<a href=\"https://www.vlr.gg/player/1430/crazyguy\">crazyguy</a>\"\n\t\tCông Anh</span> </li></ul>",
                text = "GAM's roster is now: Ngô \"crazyguy\" Công Anh",
            ),
        )
        assertEquals(listOf("GAM's roster is now:", "Ngô \"crazyguy\" Công Anh"), sections.map { it.text.text })
        assertEquals(bullet(), sections.last().kind)
        assertEquals(listOf(ArticleText.Link(0, 3, "https://www.vlr.gg/team/1")), sections.first().text.links)
        assertEquals(
            listOf(ArticleText.Link(5, 13, "https://www.vlr.gg/player/1430/crazyguy")),
            sections.last().text.links,
        )
    }

    @Test
    fun articleTextReadsLikeInABrowser() {
        fun text(html: String) = NativeArticleSection.of(V3ArticleContent(html = html)).single().text
        assertEquals("A & B – “C” é <3", text("A &amp; B &ndash; &ldquo;C&rdquo; &#233; &lt;3").text)
        assertEquals("One two, three", text("One<br>two<!-- <b>no</b> --> , <img alt=\"a > b\">three<script>x()</script>").text)
        val padded = text("Won by <a href='//x.com/a?b=1&amp;c=2'> Nova Esports </a>.")
        assertEquals("Won by Nova Esports.", padded.text)
        assertEquals(listOf(ArticleText.Link(7, 19, "https://x.com/a?b=1&c=2")), padded.links)
    }

    @Test
    fun articleWithoutHtmlFallsBackToItsTextWithLinks() {
        val section = NativeArticleSection.of(
            V3ArticleContent(
                html = "<div><img src=\"a.png\"></div>",
                text = "Alpha won.\n\nBeta lost.",
                links = listOf(V3ContentLink("Beta", "/team/2"), V3ContentLink("Gamma", "/team/3"), V3ContentLink(null, "/x")),
            ),
        ).single()
        assertEquals("Alpha won. Beta lost.", section.text.text)
        assertEquals(listOf(ArticleText.Link(11, 15, "https://www.vlr.gg/team/2")), section.text.links)
        assertTrue(NativeArticleSection.of(V3ArticleContent()).isEmpty())
    }

    @Test
    fun articleLoadsAgainAfterAFailure() = runBlocking {
        var isFailing = true
        TestServer {
            if (isFailing) response(code = 404) else response(
                """
                {"api_version": "3", "data": {"id": 5, "slug": "a", "url": "/5", "title": "Title", "author": {"name": "raezeri"},
                  "content": {"html": "<p>Text</p>", "text": "Text"}, "comments_url": ""}, "meta": {"id": 5}}
                """,
            )
        }.use { server ->
            val store = NewsArticleStore(5, server.client)
            store.load()
            assertEquals(NewsArticleState.Failed("The VLR API returned HTTP status 404.", retryable = false), store.state.value)
            isFailing = false
            store.load()
            store.load()
            assertEquals("Text", (store.state.value as NewsArticleState.Loaded).sections.single().text.text)
            assertEquals(2, server.targets.size)
        }
    }

    @Test
    fun statsCardLabelReadsEveryMetricShown() {
        val stats = PlayerStats(
            player = "berryx", org = "", roundsPlayed = "213", rating = "1.25", averageCombatScore = "280.9",
            killDeaths = "1.38", killAssistsSurvivedTraded = "69%", averageDamagePerRound = "178.0",
            killsPerRound = "0.99", assistsPerRound = "0.16", firstKillsPerRound = "0.18", firstDeathsPerRound = "0.19",
            headshotPercentage = "26%", clutchSuccessPercentage = "",
        )
        assertEquals(
            "berryx, rating 1.25, kill death ratio 1.38, average combat score 280.9, " +
                "average damage per round 178.0, headshots 26%, clutch success unavailable, kills per round 0.99",
            stats.accessibilitySummary,
        )
    }

    private val List<NewsDaySection>.ids get() = map { section -> section.articles.map { it.id } }

    private fun news(id: Int, date: String?, region: String? = "jp") = V3NewsSummary(
        id = id, slug = "article-$id", title = "Article $id", publishedDate = date, authorHandle = "author",
        regionCode = region, url = "https://www.vlr.gg/$id",
    )
}
