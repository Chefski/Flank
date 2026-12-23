package com.chefski.flank.data

import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.WidgetMatch
import com.chefski.flank.data.model.WidgetMatchList
import com.chefski.flank.data.prefs.FavoriteTeamRecord
import com.chefski.flank.data.prefs.FavoriteTeamsStore
import com.chefski.flank.data.prefs.InMemoryKeyValueStore
import com.chefski.flank.data.store.ListCache
import com.chefski.flank.data.widget.MatchLink
import com.chefski.flank.data.widget.MatchWidgetEntry
import com.chefski.flank.data.widget.MatchWidgetPicker
import com.chefski.flank.data.widget.MatchWidgetTimeline
import com.chefski.flank.data.widget.WidgetMatchLoader
import com.chefski.flank.data.widget.WidgetMatchStart
import com.chefski.flank.data.widget.WidgetSnapshot
import com.chefski.flank.data.widget.WidgetStore
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MatchWidgetTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val now = Instant.ofEpochSecond(1_800_000_000)
    private val sentinels = FavoriteTeam(id = 2, name = "Sentinels", logo = null)

    // Next match

    @Test
    fun nextPrefersAFavouriteOverAnEarlierMatch() {
        val snapshot = snapshot(match(1, listOf(8, 9), startsIn = 1.0), match(2, listOf(2, 9), startsIn = 5.0))
        assertEquals(2, MatchWidgetPicker.next(snapshot, listOf(sentinels), now)?.id)
        assertEquals(1, MatchWidgetPicker.next(snapshot, emptyList(), now)?.id)
        assertNull(MatchWidgetPicker.next(null, emptyList(), now))
    }

    @Test
    fun nextFallsBackToAnyMatchWhenNoFavouriteIsListed() {
        val snapshot = snapshot(match(1, listOf(8, 9), startsIn = 1.0))
        assertEquals(1, MatchWidgetPicker.next(snapshot, listOf(sentinels), now)?.id)
    }

    @Test
    fun favouriteWithoutAnIdMatchesByName() {
        val named = match(1, listOf(8, 9), startsIn = 2.0).let {
            it.copy(teams = listOf(WidgetMatch.Team(name = " sentinels ")) + it.teams.drop(1))
        }
        val snapshot = snapshot(match(3, listOf(8, 9), startsIn = 1.0), named)
        assertEquals(1, MatchWidgetPicker.next(snapshot, listOf(sentinels), now)?.id)
    }

    @Test
    fun nextMovesOnAfterTheStartGrace() {
        val snapshot = snapshot(match(1, listOf(8, 9), startsIn = 1.0), match(2, listOf(8, 9), startsIn = 3.0))
        val start = now.plusSeconds(3600)
        assertEquals(1, MatchWidgetPicker.next(snapshot, emptyList(), start.plusSeconds(60))?.id)
        assertEquals(2, MatchWidgetPicker.next(snapshot, emptyList(), start.plusSeconds(16 * 60))?.id)
    }

    @Test
    fun nextSkipsMatchesThatAreNotScheduled() {
        val live = match(1, listOf(2, 9), startsIn = 1.0).copy(status = "live")
        val snapshot = snapshot(live, match(2, listOf(8, 9), startsIn = 2.0))
        assertEquals(2, MatchWidgetPicker.next(snapshot, listOf(sentinels), now)?.id)
    }

    // Missing start times

    @Test
    fun matchesWithoutAStartTimeUseTheCountdown() {
        assertEquals(WidgetMatchStart.About(now.plusSeconds(91 * 60)), start("1h 31m"))
        assertEquals(WidgetMatchStart.About(now.plusSeconds(31 * 60)), start("31m"))
        assertEquals(WidgetMatchStart.Roughly(now.plusSeconds(122 * 3600)), start("5d 2h"))
        assertEquals(WidgetMatchStart.Roughly(now.plusSeconds(30 * 86_400)), start("1mo"))
        for (unreadable in listOf("", "soon", "5x", "h", "LIVE")) {
            assertEquals(unreadable, WidgetMatchStart.Unknown, start(unreadable))
        }
    }

    @Test
    fun matchWithNoTimeAtAllIsStillShownForADay() {
        val snapshot = snapshot(match(1, listOf(2, 9), startsIn = 1.0).copy(startsAt = null))
        assertEquals(1, MatchWidgetPicker.next(snapshot, emptyList(), now.plusSeconds(3600))?.id)
        assertNull(MatchWidgetPicker.next(snapshot, emptyList(), now.plusSeconds(25 * 3600)))
        assertTrue(
            now.plusSeconds(24 * 3600) in MatchWidgetPicker.changeDates(null, snapshot, now, ZoneOffset.UTC),
        )
    }

    @Test
    fun countdownMatchGivesWayOnceItsEstimatedStartPassed() {
        val snapshot = snapshot(countdownMatch(1, "30m"), countdownMatch(2, "3h 0m"))
        assertEquals(2, MatchWidgetPicker.next(snapshot, emptyList(), now.plusSeconds(3600))?.id)
    }

    // Live

    @Test
    fun livePutsFavouritesFirstAndKeepsTheRestInOrder() {
        val snapshot = snapshot(match(1, listOf(8, 9)), match(2, listOf(7, 6)), match(3, listOf(5, 2)))
        assertEquals(listOf(3, 1, 2), MatchWidgetPicker.live(snapshot, listOf(sentinels), now).map { it.id })
    }

    @Test
    fun oldScoresAreNotShownAsLive() {
        val snapshot = snapshot(match(1, listOf(8, 9)))
        assertEquals(1, MatchWidgetPicker.live(snapshot, emptyList(), now.plusSeconds(3600)).size)
        assertTrue(MatchWidgetPicker.live(snapshot, emptyList(), now.plusSeconds(3 * 3600)).isEmpty())
        assertFalse("Not \"nothing live\"", MatchWidgetPicker.isCurrent(snapshot, now.plusSeconds(3 * 3600)))
    }

    @Test
    fun scoresExpireOnTimeHoweverManyMatchesStartFirst() {
        val expiry = now + MatchWidgetPicker.liveLifetime
        val many = WidgetSnapshot(now, (1..30).map { match(it, listOf(8, 9), startsIn = it / 10.0) })
        val playing = snapshot(match(99, listOf(8, 9)))

        assertEquals(
            "Starts hidden behind live scores need no entry",
            expiry,
            MatchWidgetPicker.changeDates(playing, many, now, ZoneOffset.UTC).first(),
        )
        assertTrue(expiry in MatchWidgetPicker.changeDates(snapshot(), many, now, ZoneOffset.UTC))
    }

    @Test
    fun timelineGoesFromLiveScoresToTheNextMatch() {
        val upcoming = snapshot(match(2, listOf(8, 9), startsIn = 4.0))
        val playing = snapshot(match(1, listOf(8, 9)))
        fun timeline(showsLive: Boolean) = MatchWidgetTimeline.of(
            showsLive, playing, upcoming, failed = false, favorites = emptyList(), liveLimit = 2, now = now, zone = ZoneOffset.UTC,
        )

        val live = timeline(showsLive = true)
        assertEquals(listOf(1), live.entries.first().live.map { it.id })
        assertEquals(now.plusSeconds(15 * 60), live.refreshAt)
        val expired = live.entries.first { it.date == now + MatchWidgetPicker.liveLifetime }
        assertEquals(2, expired.next?.id)
        assertFalse("The scores are too old to say so", expired.isNothingLive)

        val next = timeline(showsLive = false).entries.first()
        assertTrue(next.live.isEmpty())
        assertEquals(WidgetMatchStart.Exact(now.plusSeconds(4 * 3600)), next.nextStart)
        assertEquals("Updated 08:00", next.updatedText(ZoneOffset.UTC, Locale.UK, is24Hour = true))
        assertFalse(MatchWidgetEntry.of(now, null, null, emptyList(), 2).hasUpcomingList)
    }

    // Wording

    @Test
    fun tomorrowBecomesTodayAtMidnight() {
        val zone = ZoneId.of("Europe/Dublin")
        val evening = date(2026, 12, 22, zone, hour = 23, minute = 30)
        val midnight = date(2026, 12, 23, zone)
        val start = WidgetMatchStart.Exact(evening.plusSeconds(90 * 60))

        assertEquals("Tomorrow, 01:00", start.text(evening, zone, Locale.UK, is24Hour = true))
        assertEquals("Today, 01:00", start.text(midnight, zone, Locale.UK, is24Hour = true))
        assertTrue(midnight in MatchWidgetPicker.changeDates(null, null, evening, zone))
    }

    @Test
    fun countdownInDaysKeepsCountingDown() {
        val countdown = start("5d 2h")
        fun text(at: Instant) = countdown.text(at, ZoneOffset.UTC, Locale.UK, is24Hour = true)
        assertEquals("Starts in 5 days", text(now))
        assertEquals("Starts in 2 days", text(now.plusSeconds(3 * 86_400)))
        assertEquals("Starting now", text(now.plusSeconds(123 * 3600)))
        assertEquals("Starts in 2 weeks", start("2w 5d").text(now, ZoneOffset.UTC, Locale.UK, is24Hour = true))
        // 08:00 plus 1h 32m, which is as good as half past.
        assertEquals("Today, about 09:30", start("1h 32m").text(now, ZoneOffset.UTC, Locale.UK, is24Hour = true))
    }

    // Refreshing

    @Test
    fun refreshIsFrequentOnlyWhileSomethingIsLive() {
        val nothingLive = snapshot()
        val playing = snapshot(match(1, listOf(8, 9)))
        fun minutes(live: WidgetSnapshot, upcoming: WidgetSnapshot? = null, failed: Boolean = false) =
            Duration.between(now, MatchWidgetPicker.refreshDate(true, live, upcoming, failed, now)).toMinutes()

        assertEquals(15, minutes(playing))
        assertEquals(60, minutes(nothingLive))
        assertEquals(
            "Shortly after the next match should have started",
            35,
            minutes(nothingLive, snapshot(match(2, listOf(8, 9), startsIn = 0.5))),
        )
        assertEquals(
            "Never sooner than the refresh budget allows",
            15,
            minutes(nothingLive, snapshot(match(2, listOf(8, 9), startsIn = 0.05))),
        )
        assertEquals(30, minutes(playing, failed = true))
    }

    // Data

    @Test
    fun decodesApiListAndSkipsUnreadableMatches() = runBlocking {
        TestServer {
            response(
                """
                {"api_version": "3", "data": [
                  {"id": 5, "status": "scheduled", "status_text": "1h 31m", "starts_at": null,
                   "display": {"date": null, "time": null, "relative": "1h 31m"},
                   "event": {"name": "Cup", "stage": "Main Event"},
                   "teams": [{"id": 2, "name": "Sentinels", "score": null, "is_winner": false,
                              "image": {"url": "//owcdn.net/a.png", "light_url": null, "dark_url": "https://owcdn.net/d.png"}},
                             {"id": null, "name": "TBD"}]},
                  {"status": "scheduled"},
                  {"id": 6, "status": "live", "starts_at": "2026-12-22T10:00:00Z"}
                ], "meta": {}}
                """,
            )
        }.use { server ->
            val matches = server.client.fetchWidgetMatches(WidgetMatchList.Live).value
            assertEquals("/v3/matches?q=live_score", server.targets.single())
            assertEquals(listOf(5, 6), matches.map { it.id })
            assertEquals("https://owcdn.net/a.png", matches[0].firstTeam?.logo(isDark = false))
            assertEquals("https://owcdn.net/d.png", matches[0].firstTeam?.logo(isDark = true))
            assertEquals("TBD", matches[0].secondTeam?.displayName)
            assertNotNull(matches[1].startsAt)
        }
    }

    @Test
    fun readsTheListTheAppSaves() = runBlocking {
        val match = decode<V3Match>(
            """
            {"id": 7, "source": "upcoming", "url": "https://www.vlr.gg/7", "status": "scheduled",
             "starts_at": "2026-12-22T10:00:00Z", "display": {"relative": "2h 5m"},
             "event": {"name": "Cup"}, "teams": [{"id": 2, "name": "Sentinels"}]}
            """,
        )
        val store = WidgetStore(folder.root)
        val cache = ListCache(File(folder.root, "lists")) { json, key -> store.saveList(json, key, now) }
        cache.save(listOf(match), "v3.matches.upcoming")
        cache.save(listOf(match), "v3.matches.results")

        val snapshot = store.snapshot(WidgetMatchList.Upcoming)
        assertEquals(now, snapshot?.fetchedAt)
        val saved = snapshot?.matches?.single()
        assertEquals(7, saved?.id)
        assertEquals(match.startsAt, saved?.startsAt)
        assertEquals("2h 5m", saved?.display?.relative)
        assertEquals(2, saved?.firstTeam?.id)
        assertNull(store.snapshot(WidgetMatchList.Live))
    }

    /** During an outage the API repeats old scores; they mustn't get a new "Updated" time. */
    @Test
    fun listsTheApiRepeatsAreNotPassedToWidgets() = runBlocking {
        val passedOn = mutableListOf<String>()
        val cache = ListCache(folder.root) { _, key -> passedOn += key }

        cache.save(listOf(match(1, listOf(2, 9))), "fresh")
        cache.save(listOf(match(1, listOf(2, 9))), "stale", isStale = true)
        assertEquals(listOf("fresh"), passedOn)
        assertEquals("The app still shows it", listOf(1), cache.load<List<WidgetMatch>>("stale")?.map { it.id })
    }

    @Test
    fun storeKeepsTheNewestList() = runBlocking {
        val store = WidgetStore(folder.root)
        val first = snapshot(match(1, listOf(2, 9)))

        assertTrue(store.save(first, WidgetMatchList.Live))
        assertTrue(store.save(first.copy(fetchedAt = now.plusSeconds(30)), WidgetMatchList.Live))
        assertEquals(now.plusSeconds(30), store.snapshot(WidgetMatchList.Live)?.fetchedAt)
        assertFalse("Older than the saved list", store.save(WidgetSnapshot(now, emptyList()), WidgetMatchList.Live))
        assertEquals(listOf(1), store.snapshot(WidgetMatchList.Live)?.matches?.map { it.id })
        assertNull(store.snapshot(WidgetMatchList.Upcoming))
    }

    @Test
    fun widgetsShareRequestsAndFallBackOnSavedLists() = runBlocking {
        var code = 200
        var isStale = false
        TestServer { request ->
            val id = if ("upcoming_extended" in request.target) 2 else 8
            val body = """{"data": [{"id": $id, "status": "scheduled", "display": {"relative": "5h 1m"}, "teams": [{"id": $id}]}]}"""
            response(body, code, isStale)
        }.use { server ->
            val clock = TestClock(now)
            val store = WidgetStore(folder.root)
            val loader = WidgetMatchLoader(server.client, store, clock)

            val results = listOf(async { loader.load(WidgetMatchList.Upcoming) }, async { loader.load(WidgetMatchList.Upcoming) })
            assertEquals(listOf(8, 8), results.map { it.await().snapshot?.matches?.single()?.id })
            assertEquals(1, server.targets.size)

            assertEquals("Only the longer list has the favourite", 2, loader.loadUpcoming(listOf(sentinels)).snapshot?.matches?.single()?.id)
            assertEquals(2, server.targets.size)
            suspend fun drawn(vararg favorites: FavoriteTeam) = store.upcoming(favorites.toList(), now)?.matches?.single()?.id
            assertEquals("What is drawn comes from the same list", 2, drawn(sentinels))
            assertEquals(8, drawn())
            assertEquals(8, drawn(FavoriteTeam(99, "Nobody", null)))

            clock.advance(300)
            isStale = true
            assertTrue("A repeated answer isn't news", loader.load(WidgetMatchList.Upcoming).failed)
            isStale = false
            code = 503
            val failed = loader.loadUpcoming(listOf(sentinels))
            assertTrue(failed.failed)
            assertEquals(2, failed.snapshot?.matches?.single()?.id)
            assertEquals("The longer list isn't asked for after a failure", 4, server.targets.size)
        }
    }

    // Links

    @Test
    fun matchLinkRoundTripsAndRejectsOtherUrls() {
        assertEquals(712826, MatchLink.matchId(MatchLink.url(712826)))
        for (other in listOf(
            "flank://team/1", "flank://match", "flank://match/x", "flank://match/-1", "flank://match/1/2",
            "https://match/1", "flank://match/0", null,
        )) {
            assertNull(other, MatchLink.matchId(other))
        }
    }

    // Favourites

    @Test
    fun favouritesArePassedOnAtLaunchAndOnEveryChange() {
        val preferences = InMemoryKeyValueStore()
        FavoriteTeamsStore(preferences).setFavorite(true, 2, "Sentinels", null)

        var copied: String? = null
        fun copiedIds() = FavoriteTeamRecord.favorites(FavoriteTeamRecord.decode(copied)).map { it.id }
        val store = FavoriteTeamsStore(preferences) { copied = it }
        assertEquals(listOf(2), copiedIds())
        assertNotNull(preferences.getString(FavoriteTeamsStore.KEY))

        store.setFavorite(false, 2, "Sentinels", null)
        assertTrue("A removed team must not stay a favourite", copiedIds().isEmpty())
    }

    private fun match(id: Int, teams: List<Int>, startsIn: Double? = null) = WidgetMatch(
        id = id,
        status = if (startsIn == null) "live" else "scheduled",
        startsAt = startsIn?.let { now.plusSeconds((it * 3600).toLong()) },
        teams = teams.map { WidgetMatch.Team(id = it, name = "Team $it") },
    )

    private fun countdownMatch(id: Int, relative: String) =
        WidgetMatch(id = id, status = "scheduled", display = WidgetMatch.DisplayTime(relative))

    private fun start(relative: String) = WidgetMatchStart.of(countdownMatch(1, relative), now)

    private fun snapshot(vararg matches: WidgetMatch) = WidgetSnapshot(now, matches.toList())
}
