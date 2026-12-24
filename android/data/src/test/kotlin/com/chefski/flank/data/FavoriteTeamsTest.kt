package com.chefski.flank.data

import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.FavoriteTeamMatcher
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.prefs.FavoriteTeamRecord
import com.chefski.flank.data.prefs.FavoriteTeamsStore
import com.chefski.flank.data.prefs.InMemoryKeyValueStore
import com.chefski.flank.data.reminders.MatchReminder
import com.chefski.flank.data.reminders.MatchReminderCandidate
import com.chefski.flank.data.reminders.MatchReminderCandidate.Team
import com.chefski.flank.data.reminders.MatchReminderLeadTime
import com.chefski.flank.data.reminders.MatchReminderPlanner
import com.chefski.flank.data.store.MatchRouter
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoriteTeamsTest {
    private val preferences = InMemoryKeyValueStore()
    private val clock = TestClock(Instant.ofEpochSecond(1_000_000))

    private fun makeStore() = FavoriteTeamsStore(preferences, clock)
    private val FavoriteTeamsStore.teams get() = state.value.teams

    @Test
    fun toggleAddsAndRemovesFavorite() {
        val store = makeStore()
        store.toggle(2, "Sentinels", null)
        assertTrue(store.isFavorite(2))
        assertEquals(listOf("Sentinels"), store.teams.map { it.name })

        clock.advance(1)
        store.toggle(2, "Sentinels", null)
        assertFalse(store.isFavorite(2))
        assertTrue(store.teams.isEmpty())
    }

    @Test
    fun favoritesPersistAcrossLaunchesSortedByName() {
        val store = makeStore()
        store.setFavorite(true, 1, "Team Liquid", "liquid.png")
        store.setFavorite(true, 2, "fnatic", null)

        val relaunched = makeStore()
        assertEquals(listOf("fnatic", "Team Liquid"), relaunched.teams.map { it.name })
        assertEquals("liquid.png", relaunched.teams.last().logo)
    }

    @Test
    fun refreshDetailsUpdatesOnlyFavorites() {
        val store = makeStore()
        store.setFavorite(true, 1, "Old Name", "old.png")
        store.refreshDetails(1, "New Name", null)
        store.refreshDetails(99, "Not Followed", null)

        assertEquals(listOf(FavoriteTeam(1, "New Name", "old.png")), store.teams)
        assertEquals(store.teams, makeStore().teams)
    }

    @Test
    fun mergeKeepsNewestRecordPerTeam() {
        val base = Instant.ofEpochSecond(1_000)
        val removedOnPhone = FavoriteTeamRecord(1, "A", null, isFavorite = false, updatedAt = base.plusSeconds(10))
        val staleOnPad = FavoriteTeamRecord(1, "A", null, isFavorite = true, updatedAt = base)
        val addedOnPad = FavoriteTeamRecord(2, "B", null, isFavorite = true, updatedAt = base.plusSeconds(5))

        val merged = FavoriteTeamRecord.merge(listOf(removedOnPhone), listOf(staleOnPad, addedOnPad), base.plusSeconds(20))

        assertEquals(listOf(removedOnPhone, addedOnPad), merged)
        assertEquals("Survives being saved", merged, FavoriteTeamRecord.decode(FlankJson.encodeToString(merged)))
    }

    @Test
    fun mergeDropsExpiredTombstones() {
        val base = Instant.ofEpochSecond(1_000)
        val tombstone = FavoriteTeamRecord(1, "A", null, isFavorite = false, updatedAt = base)
        fun merged(seconds: Long) = FavoriteTeamRecord.merge(
            listOf(tombstone), emptyList(), base.plusSeconds(seconds), tombstoneLifetime = Duration.ofSeconds(100),
        )
        assertEquals(listOf(tombstone), merged(50))
        assertEquals(emptyList<FavoriteTeamRecord>(), merged(150))
    }
}

class MatchReminderPlannerTest {
    private val now = Instant.ofEpochSecond(1_800_000_000)
    private val sentinels = FavoriteTeam(2, "Sentinels", null)

    private fun candidate(
        id: Int,
        startsIn: Long?,
        status: V3MatchStatus = V3MatchStatus.Scheduled,
        teams: List<Team> = listOf(Team(2, "Sentinels"), Team(1034, "NRG")),
    ) = MatchReminderCandidate(id, status, startsIn?.let { now.plusSeconds(it * 60) }, "VCT 2027: Americas Kickoff", teams)

    private fun plan(
        candidates: List<MatchReminderCandidate>,
        leadTime: MatchReminderLeadTime = MatchReminderLeadTime.FifteenMinutes,
        favorites: List<FavoriteTeam> = listOf(sentinels),
    ) = MatchReminderPlanner.plan(candidates, favorites, leadTime, now)

    @Test
    fun schedulesOnlyScheduledMatchesWithFavoriteAndStartTime() {
        val reminders = plan(
            listOf(
                candidate(1, startsIn = 120),
                candidate(2, startsIn = 120, status = V3MatchStatus.Live),
                candidate(3, startsIn = null),
                candidate(4, startsIn = 120, teams = listOf(Team(5, "FNATIC"), Team(6, "NAVI"))),
                candidate(1, startsIn = 120),
            ),
        )
        val reminder = reminders.single()
        assertEquals(1, reminder.matchId)
        assertEquals("match-1", reminder.identifier)
        assertEquals("Sentinels vs NRG starts in 15 min", reminder.title)
        assertEquals("VCT 2027: Americas Kickoff", reminder.body)
    }

    @Test
    fun noFavoritesSchedulesNothing() {
        assertTrue(plan(listOf(candidate(1, startsIn = 120)), favorites = emptyList()).isEmpty())
    }

    @Test
    fun fireDateSubtractsLeadTimeAndSkipsPastReminders() {
        val candidates = listOf(candidate(1, startsIn = 90), candidate(2, startsIn = 30))

        val oneHour = plan(candidates, MatchReminderLeadTime.OneHour)
        assertEquals(listOf(1), oneHour.map { it.matchId })
        assertEquals(now.plusSeconds(30 * 60), oneHour.first().fireDate)
        assertEquals("Sentinels vs NRG starts in 1 hour", oneHour.first().title)

        val atStart = plan(candidates, MatchReminderLeadTime.AtStart)
        assertEquals(listOf(2, 1), atStart.map { it.matchId })
        assertEquals(now.plusSeconds(30 * 60), atStart.first().fireDate)
        assertEquals("Sentinels vs NRG starts now", atStart.first().title)
    }

    @Test
    fun ordersNearestFirstAndCapsAtLimit() {
        val reminders = plan((80 downTo 1).map { candidate(it, startsIn = it * 60L) })
        assertEquals((1..MatchReminderPlanner.PENDING_LIMIT).toList(), reminders.map { it.matchId })
    }

    @Test
    fun teamWithoutIdMatchesFavoriteByName() {
        val reminders = plan(
            listOf(
                candidate(7, startsIn = 120, teams = listOf(Team(null, " sentinels "), Team(null, ""))),
                candidate(8, startsIn = 120, teams = listOf(Team(99, "Sentinels"), Team(5, "FNATIC"))),
            ),
        )
        assertEquals(listOf(7), reminders.map { it.matchId })
        assertEquals("sentinels vs TBD starts in 15 min", reminders.first().title)
    }

    @Test
    fun favoriteMatcherUsesTheNameOnlyWithoutAnId() {
        val matcher = FavoriteTeamMatcher(listOf(sentinels, FavoriteTeam(3, "", null)))
        assertTrue(matcher.matches(2, "SEN"))
        assertTrue(matcher.matches(null, " sentinels "))
        assertFalse(matcher.matches(99, "Sentinels"))
        assertFalse("A blank name identifies no team", matcher.matches(null, ""))
    }

    @Test
    fun reminderRoundTripsThroughWhatSchedulesIt() {
        val reminder = plan(listOf(candidate(802312, 120, teams = listOf(Team(2, "Sentinels"), Team(null, "TBD"))))).single()
        assertEquals(reminder, decode<MatchReminder>(FlankJson.encodeToString(reminder)))
    }

    @Test
    fun lateReminderSaysHowLongIsLeft() {
        fun title(leadTime: MatchReminderLeadTime, late: Long) =
            plan(listOf(candidate(1, 120, teams = listOf(Team(2, "Sentinels"), Team(9, "NRG")))), leadTime = leadTime)
                .single().title(Duration.ofMinutes(late))
        assertEquals("Sentinels vs NRG starts in 15 min", title(MatchReminderLeadTime.FifteenMinutes, late = 1))
        assertEquals("Sentinels vs NRG starts in 9 min", title(MatchReminderLeadTime.FifteenMinutes, late = 6))
        assertEquals("Sentinels vs NRG has started", title(MatchReminderLeadTime.FifteenMinutes, late = 15))
        assertEquals("Sentinels vs NRG starts in 20 min", title(MatchReminderLeadTime.OneHour, late = 40))
        assertEquals("Sentinels vs NRG has started", title(MatchReminderLeadTime.AtStart, late = 5))
    }

    @Test
    fun onlyWhatChangedIsRescheduled() {
        val pending = plan(listOf(candidate(1, 120), candidate(2, 180), candidate(3, 240)))
        val moved = plan(listOf(candidate(1, 120), candidate(2, 200)))
        val changes = MatchReminderPlanner.changes(pending, moved)
        assertEquals(listOf(2, 3), changes.cancelled.map { it.matchId })
        assertEquals(listOf(2), changes.added.map { it.matchId })
    }

    @Test
    fun withoutAnUpcomingListOnlyUnfollowedTeamsLoseTheirReminders() {
        val pending = plan(listOf(candidate(1, 120), candidate(2, 180, teams = listOf(Team(2, "Sentinels"), Team(5, "FNATIC")))))
        fun unfollowed(vararg teams: FavoriteTeam) =
            MatchReminderPlanner.unfollowed(pending, teams.toList()).map { it.matchId }
        assertEquals(listOf(1), unfollowed(FavoriteTeam(5, "FNATIC", null)))
        assertEquals(listOf(1, 2), unfollowed())
    }

    @Test
    fun routerKeepsTheLatestMatchUntilTaken() {
        val router = MatchRouter()
        router.open(1)
        router.open(2)

        val first = router.take()
        assertEquals(2, first?.matchId)
        assertNull(router.take())

        router.open(2)
        val second = router.take()
        assertEquals(2, second?.matchId)
        assertNotEquals("Asking for the same match again must navigate again", first, second)
    }
}
