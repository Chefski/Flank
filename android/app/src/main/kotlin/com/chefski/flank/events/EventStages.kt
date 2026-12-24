package com.chefski.flank.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chefski.flank.data.facts.EventBracketBlock
import com.chefski.flank.data.facts.EventStanding
import com.chefski.flank.data.facts.EventStandings
import com.chefski.flank.data.model.V3EventDetail
import com.chefski.flank.data.model.V3EventGroupTeamState
import com.chefski.flank.data.model.V3EventStage
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.store.EventDetailState
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.FailureState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.HiddenResults
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.InfoList
import com.chefski.flank.design.InfoRow
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LocalTray
import com.chefski.flank.design.OptionRow
import com.chefski.flank.design.PillButton
import com.chefski.flank.design.Press
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SelectButton
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.Space
import com.chefski.flank.design.SwitchCourse
import com.chefski.flank.design.Type
import com.chefski.flank.design.appearIn
import com.chefski.flank.design.gutter
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.design.rememberSwitchCourse
import com.chefski.flank.design.semibold
import com.chefski.flank.design.tabular
import com.chefski.flank.match.MatchSide
import com.chefski.flank.match.TeamMark
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page

// Groups, season tables and brackets of one stage.

/** The stage on screen, and how far it has loaded. */
internal data class ShownStage(
    val slug: String?,
    /** Whether it is the one the event's details came with. */
    val isDefault: Boolean,
    val stage: V3EventStage?,
    /** The event as it is in this stage. */
    val detail: V3EventDetail?,
    val state: ListLoadState,
)

/** @param picked The slug of the stage that was asked for, if any was. */
internal fun shownStage(state: EventDetailState, picked: String?): ShownStage {
    val slug = picked ?: state.defaultStageSlug
    val isDefault = slug == state.defaultStageSlug
    return ShownStage(
        slug,
        isDefault,
        stage = state.detail?.stages?.firstOrNull { it.slug != null && it.slug == slug },
        detail = if (isDefault) state.detail else state.stageDetails[slug],
        state = if (isDefault) state.detailState else state.stageStates[slug] ?: ListLoadState.Idle,
    )
}

/** A stage's tables and brackets, with the round each bracket shows. */
internal class StageBoard(val tables: List<EventStandings>, val brackets: List<ShownBracket>)

@Composable
internal fun rememberStageBoard(shown: ShownStage): StageBoard {
    val detail = shown.detail
    val tables = remember(detail) { detail?.let(EventStandings::tables).orEmpty() }
    val blocks = remember(detail) { EventBracketBlock.blocks(detail?.brackets.orEmpty()) }
    // By stage and bracket: another stage's brackets start on rounds of their own.
    var picked by rememberSaveable { mutableStateOf(emptyMap<String, Int>()) }
    val isWide = showsTwoRounds()
    val brackets = blocks.map { block ->
        val id = "${shown.slug} ${block.id}"
        key(id) {
            // A refresh can bring a shorter bracket.
            val round = (picked[id] ?: block.currentRound).coerceAtMost(block.roundTitles.lastIndex)
            val pair = if (isWide) block.pairFrom(round) else null
            // Goes by what is on screen: the last two rounds are the same pair.
            val course = rememberSwitchCourse(pair?.first ?: round, block.roundTitles.indices.toList())
            ShownBracket(block, round, pair, course) { picked = picked + (id to it) }
        }
    }
    return StageBoard(tables, brackets)
}

// MARK: Choosing a stage

/** Which stage the section is about, and when it is played. */
@Composable
internal fun StageButton(stage: V3EventStage?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        SelectButton(stage?.name ?: "Choose a stage", "Stage", onClick = onClick)
        stage?.dateText.nilIfBlank()?.let {
            Text(it, style = Type.subheadline.medium, color = Flank.colors.inkSoft)
        }
    }
}

@Composable
internal fun StageOptions(stages: List<V3EventStage>, current: String?, onChoose: (String) -> Unit) {
    for (stage in stages) {
        // One without a slug can't be asked for.
        val slug = stage.slug ?: continue
        OptionRow(stage.name, slug == current, subtitle = stage.dateText.nilIfBlank()) { onChoose(slug) }
    }
}

// MARK: Content

internal fun LazyListScope.stageContent(
    shown: ShownStage,
    board: StageBoard,
    course: SwitchCourse,
    hidesResults: Boolean,
    onShowResults: () -> Unit,
    onStanding: (EventStanding) -> Unit,
    onRetry: () -> Unit,
) {
    val name = "stage ${shown.slug}"
    val detail = shown.detail
    val state = shown.state
    if (detail == null || !detail.hasStageContent || hidesResults) {
        section("$name none", course) {
            piece("none") { modifier ->
                when {
                    detail == null && state is ListLoadState.Failed ->
                        FailureState("Stage unavailable", state.message, state.retryable, modifier.gutter(), onRetry)
                    detail == null -> SkeletonRows(5, modifier = modifier.gutter())
                    !detail.hasStageContent -> EmptyState(
                        Illustration.Trophy,
                        "No standings or bracket yet",
                        modifier.gutter(),
                        message = "VLR.GG hasn’t published groups or a bracket for this stage.",
                    )
                    else -> HiddenResults(
                        "No spoilers", "Standings and brackets show who won and who is out.", "Show results", modifier, onShowResults,
                    )
                }
            }
        }
        return
    }
    section(name, course, longest = board.tables.sumOf { it.rows.size + 1 } + board.brackets.sumOf { it.mostPieces }) {
        board.tables.forEachIndexed { index, table -> standings(table, index, name, onStanding) }
        for (bracket in board.brackets) bracket(bracket, name)
    }
}

/** The room above a part of the stage: none for the first. */
internal fun SectionPieces.partGap(): Dp = if (all.isEmpty()) 0.dp else Space.section

/** Teams from first to last with one number each. A tap shows a team's other numbers. */
private fun SectionPieces.standings(table: EventStandings, number: Int, list: String, onOpen: (EventStanding) -> Unit) {
    val gap = partGap()
    val first = all.size
    piece("table $number", "title") { modifier ->
        SectionTitle(table.title, modifier.gutter().padding(top = gap, bottom = 6.dp).appearIn(first, list), value = table.valueTitle)
    }
    table.rows.forEachIndexed { index, row ->
        piece("table $number row $index", "standing") { modifier ->
            StandingRow(row, modifier.gutter().appearIn(first + index + 1, list)) { onOpen(row) }
        }
    }
}

@Composable
private fun StandingRow(row: EventStanding, modifier: Modifier, onClick: () -> Unit) {
    val colors = Flank.colors
    val isOut = row.state == V3EventGroupTeamState.Eliminated
    val color = if (isOut) colors.inkSoft else colors.ink
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Row(
        modifier
            .fillMaxWidth()
            .pressable(Press.Row, label = "Show all numbers", onClick = onClick)
            .clearAndSetSemantics { contentDescription = row.accessibilityLabel }
            .padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.rank != null) {
            Text(
                row.rank.orEmpty(),
                Modifier.widthIn(min = 20.dp * scale),
                style = Type.body.semibold.tabular,
                color = if (row.state == V3EventGroupTeamState.Advanced) colors.positive else colors.inkSoft,
                maxLines = 1,
            )
        }
        TeamMark(
            // A plain table only has names; the event's own team list knows the logos.
            MatchSide(row.team ?: V3TeamRef(name = row.name), matchId = null, position = 0),
            (36.dp * scale).coerceAtMost(52.dp),
            Modifier.alpha(if (isOut) 0.5f else 1f),
        )
        Text(
            row.name,
            Modifier.weight(1f),
            style = ListRowMetrics.titleStyle,
            color = color,
            maxLines = nameLines(row.name),
            overflow = TextOverflow.Ellipsis,
            autoSize = nameSize(row.name, ListRowMetrics.titleStyle, smallest = 11.sp),
        )
        Text(row.value, style = Type.body.semibold.tabular, color = color, maxLines = 1, softWrap = false)
    }
}

/** The tray behind a standings row. */
@Composable
internal fun StandingFacts(standing: EventStanding) {
    val tray = LocalTray.current
    val open = LocalOpen.current
    val isDark = Flank.colors.isDark
    val team = standing.team
    val teamId = team?.id
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        InfoList { for (fact in standing.facts) InfoRow(fact.label, fact.value) }
        if (teamId != null) {
            PillButton("Open team") {
                tray?.dismiss()
                open(Page.Team(teamId, team.name, team.image.preferred(isDark)))
            }
        }
    }
}
