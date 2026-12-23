package com.chefski.flank.profile

import com.chefski.flank.apiAnswer
import com.chefski.flank.data.model.V2PlayerProfile
import com.chefski.flank.data.model.V2ProfileCollection
import com.chefski.flank.data.model.V2ProfileMatch
import com.chefski.flank.data.model.V2TeamFixture
import com.chefski.flank.data.model.V2TeamGroupedRoster
import com.chefski.flank.data.model.V2TeamMapStat
import com.chefski.flank.data.model.V2TeamProfile
import com.chefski.flank.data.model.V2TeamRosterMember
import com.chefski.flank.data.model.V2TeamTransaction
import com.chefski.flank.data.model.V3EventRef
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.store.ProfileState
import com.chefski.flank.data.store.TeamMapStatsRange
import com.chefski.flank.data.store.TeamScheduleState
import com.chefski.flank.data.store.TeamSectionState
import com.chefski.flank.data.store.TeamSectionsState
import java.time.Instant
import kotlinx.serialization.Serializable

@Serializable
internal class V2Body<Value>(val data: V2ProfileCollection<Value>)

private inline fun <reified Value> segments(name: String): List<Value> = apiAnswer<V2Body<Value>>(name).data.segments

/** Saved answers for FUT Esports and TenZ, as the screens get them. */
internal object ProfileAnswers {
    val team get() = ProfileState.Loaded(segments<V2TeamProfile>("team").first(), segments<V2ProfileMatch>("team_matches"), null, null)
    val player get() = ProfileState.Loaded(segments<V2PlayerProfile>("player").first(), segments<V2ProfileMatch>("player_matches"), null, null)

    val sections get() = TeamSectionsState(
        schedule = TeamSectionState.Loaded(segments<V2TeamFixture>("team_schedule")),
        roster = TeamSectionState.Loaded(segments<V2TeamGroupedRoster>("team_roster").first()),
        transactions = TeamSectionState.Loaded(segments<V2TeamTransaction>("team_transactions")),
        mapStats = mapOf(TeamMapStatsRange.AllTime to TeamSectionState.Loaded(segments<V2TeamMapStat>("team_stats"))),
    )

    /** What the match pages add to the schedule. The match of 21 December is over. */
    val schedule get() = TeamScheduleState(
        details = listOf(
            detail(802310, V3MatchStatus.Scheduled, "2026-12-27T16:00:00Z", "TESFED Turkish Cup 2026", "Grand Final", "Eternal Fire"),
            detail(801909, V3MatchStatus.Scheduled, "2027-01-16T16:00:00Z", "VCT 2027: EMEA Kickoff", "Upper Round 2", "TBD"),
            detail(802309, V3MatchStatus.Completed, "2026-12-21T14:30:00Z", "TESFED Turkish Cup 2026", "Upper Final", "BBL Esports"),
        ).associateBy { "${it.id}" },
    )

    fun detail(id: Int, status: V3MatchStatus, startsAt: String, event: String, series: String, opponent: String) = V3MatchDetail(
        id = id,
        url = "https://www.vlr.gg/$id",
        status = status,
        startsAt = Instant.parse(startsAt),
        event = V3EventRef(name = event, series = series),
        teams = listOf(V3TeamRef(name = "FUT Esports"), V3TeamRef(name = opponent)),
    )

    /** A roster in every group the API has, long enough to be lazy. */
    val fullRoster: V2TeamGroupedRoster
        get() {
            val roster = segments<V2TeamGroupedRoster>("team_roster").first()
            val someone = V2TeamRosterMember(alias = "someone", realName = "Some One", country = "tr")
            return roster.copy(
                active = roster.active + someone.copy(alias = "cap", isCaptain = true) + someone.copy(alias = "spare", role = "substitute"),
                benched = listOf(someone.copy(alias = "bench", dateJoined = "2025/02/01")),
                former = List(6) { someone.copy(alias = "former $it", dateJoined = "2023/01/0${it + 1}", dateLeft = "2024/11/12") },
            )
        }
}
