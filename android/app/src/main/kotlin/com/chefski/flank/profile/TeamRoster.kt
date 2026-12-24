package com.chefski.flank.profile

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.chefski.flank.data.facts.ProfilePicture
import com.chefski.flank.data.facts.RosterGroup
import com.chefski.flank.data.facts.TeamTransfer
import com.chefski.flank.data.facts.countryFlag
import com.chefski.flank.data.facts.countryName
import com.chefski.flank.data.facts.details
import com.chefski.flank.data.model.V2TeamGroupedRoster
import com.chefski.flank.data.model.V2TeamRosterMember
import com.chefski.flank.data.model.V2TeamTransaction
import com.chefski.flank.data.store.TeamSectionState
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.PersonMark
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.gutter

// Who is on the team, and who came and went.

// MARK: Roster

internal fun LazyListScope.teamRoster(state: TeamSectionState<V2TeamGroupedRoster?>, modifier: Modifier, onRetry: () -> Unit) {
    loadedSection(
        "roster", state, "Roster unavailable", modifier.padding(top = SectionTop), onRetry, skeleton = { SkeletonRows(showsTrailing = false) },
    ) { roster ->
        val groups = RosterGroup.of(roster)
        if (groups.isEmpty()) {
            part("no roster", modifier.gutter(), holdsPage = true) { EmptyState(Illustration.Magnifier, "No roster listed") }
        } else {
            sectionRows("roster", rosterRows(groups), modifier)
        }
    }
}

private fun rosterRows(groups: List<RosterGroup>): List<SectionRow> {
    val gaps = SectionGaps()
    return groups.flatMap { group ->
        val gap = gaps.next()
        val title = SectionRow(group.title, "title") { SectionTitle(group.title, Modifier.padding(top = gap, bottom = 4.dp)) }
        listOf(title) + group.members.mapIndexed { index, member ->
            SectionRow("${group.title} $index", "person") { MemberRow(member) }
        }
    }
}

/** Opens the member's page when they have one, staff included. */
@Composable
private fun MemberRow(member: V2TeamRosterMember) {
    val locale = LocalDateReading.current.locale
    ListRow(
        member.alias,
        Modifier.opensPlayer(member.numericId, member.alias),
        subtitle = member.details(locale),
        leading = { PersonMark(ProfilePicture.real(member.avatar), member.alias) },
        trailing = countryFlag(member.country)?.let { flag ->
            {
                val country = countryName(member.country, locale).orEmpty()
                Text(flag, Modifier.clearAndSetSemantics { contentDescription = country })
            }
        },
    )
}

// MARK: Transfers

private const val TransfersAtFirst = 25

internal fun LazyListScope.teamTransfers(
    state: TeamSectionState<List<V2TeamTransaction>>,
    expansion: Expansion,
    modifier: Modifier,
    onRetry: () -> Unit,
) {
    loadedSection(
        "transfers", state, "Transfers unavailable", modifier.padding(top = SectionTop), onRetry, skeleton = { SkeletonRows() },
    ) { transactions ->
        if (transactions.isEmpty()) {
            part("no transfers", modifier.gutter(), holdsPage = true) { EmptyState(Illustration.Magnifier, "No transfers yet") }
            return@loadedSection
        }
        val transfers = transactions.map(::TeamTransfer)
        val first = transferRows(transfers.take(TransfersAtFirst))
        if (transfers.size <= TransfersAtFirst) {
            sectionRows("transfers", first, modifier)
        } else {
            val all = transferRows(transfers)
            sectionRows("transfers", if (expansion.isOpen) all else first, modifier)
            expansionButton("transfers", expansion, transfers.size, all.size - first.size, modifier)
        }
    }
}

private fun transferRows(transfers: List<TeamTransfer>): List<SectionRow> {
    val gaps = SectionGaps()
    var order = 0
    return TeamTransfer.years(transfers).flatMap { year ->
        val gap = gaps.next()
        val heading = year.title?.let { title ->
            SectionRow("heading $order", "title") { SectionTitle(title, Modifier.padding(top = gap, bottom = 4.dp)) }
        }
        listOfNotNull(heading) + year.transfers.map { transfer -> SectionRow("${order++}", "person") { TransferRow(transfer) } }
    }
}

@Composable
private fun TransferRow(transfer: TeamTransfer) {
    val locale = LocalDateReading.current.locale
    val spoken = transfer.accessibilityLabel(locale)
    ListRow(
        transfer.playerName,
        Modifier.opensPlayer(transfer.playerId, transfer.playerName).clearAndSetSemantics { contentDescription = spoken },
        subtitle = transfer.details(locale),
        leading = { PersonMark(ProfilePicture.real(transfer.transaction.player?.avatar), transfer.playerName) },
        trailing = {
            Text(transfer.title, color = if (transfer.kind == TeamTransfer.Kind.Joined) Flank.colors.positive else Flank.colors.inkSoft)
        },
    )
}
