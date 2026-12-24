package com.chefski.flank.match

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.EventNameFormatter
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.facts.MatchMeeting
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.Press
import com.chefski.flank.design.ScorePair
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page

/** Earlier meetings: the tally first, then a row for each with the winner's logo. */
@Composable
internal fun MatchHistory(board: MatchBoard) {
    val meetings = remember(board) { MatchMeeting.of(board) }
    // Not where the two teams can't be told apart, as in a match whose opponent isn't known yet.
    val isComparable = MatchMeeting.areComparable(meetings)
    Column(Modifier.fillMaxWidth().gutter(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (isComparable) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                VersusRow(
                    "Past meetings won", meetings.count { it.winner == 0 }, meetings.count { it.winner == 1 }, board.name(0), board.name(1),
                )
                Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, Arrangement.spacedBy(20.dp)) {
                    Text(board.name(0), Modifier.weight(1f), style = Type.subheadline.semibold)
                    Text(board.name(1), Modifier.weight(1f), style = Type.subheadline.semibold, textAlign = TextAlign.End)
                }
            }
        } else {
            SectionTitle("Earlier results")
        }
        Column { for (meeting in meetings) MeetingRow(board, meeting, isComparable) }
    }
}

@Composable
private fun MeetingRow(board: MatchBoard, meeting: MatchMeeting, isComparable: Boolean) {
    val open = LocalOpen.current
    val match = meeting.match
    val date = meeting.date(LocalDateReading.current.locale)
    val score = meeting.score
    val row = Modifier.pressable(Press.Row, label = "Open the match") { open(Page.Match(match.id)) }.clearAndSetSemantics {
        contentDescription = listOfNotNull(
            match.teams.joinToString(" versus ") { it.name },
            "score ${match.score.team1 ?: "unavailable"} to ${match.score.team2 ?: "unavailable"}",
            match.eventName, match.eventSeries, date,
        ).filter(String::isNotBlank).joinToString(", ")
    }
    if (isComparable && score != null) {
        ListRow(
            EventNameFormatter.cardName(match.eventName?.takeIf(String::isNotBlank) ?: "Match"),
            row,
            subtitle = joined(date, match.eventSeries),
            leading = { TeamMark(meeting.winner?.let(board::team), 44.dp) },
            trailing = { ScorePair(score.first, score.second, Type.title3.bold, loser = meeting.winner?.let { 1 - it }) },
        )
    } else {
        ListRow(
            match.teams.joinToString(" vs ") { it.name },
            row,
            subtitle = joined(date, match.eventName, match.eventSeries),
            trailing = { ScorePair(match.score.team1, match.score.team2, Type.title3.bold) },
        )
    }
}

private fun joined(vararg parts: String?) = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")
