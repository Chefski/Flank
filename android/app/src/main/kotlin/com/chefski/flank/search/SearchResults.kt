package com.chefski.flank.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chefski.flank.R
import com.chefski.flank.data.facts.FlankDates
import com.chefski.flank.data.facts.MatchDay
import com.chefski.flank.data.facts.MatchFacts
import com.chefski.flank.data.model.SearchCategory
import com.chefski.flank.data.model.SearchEntity
import com.chefski.flank.data.model.SearchEventKind
import com.chefski.flank.data.model.SearchSection
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.store.ListLoadState
import com.chefski.flank.data.store.SearchState
import com.chefski.flank.design.DateReading
import com.chefski.flank.design.EventMark
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.ListRowMetrics
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.Notice
import com.chefski.flank.design.OpenMark
import com.chefski.flank.design.PersonMark
import com.chefski.flank.design.Press
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SkeletonRows
import com.chefski.flank.design.SmallPillButton
import com.chefski.flank.design.Space
import com.chefski.flank.design.Type
import com.chefski.flank.design.gutter
import com.chefski.flank.design.pressable
import com.chefski.flank.match.MatchRow
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.LocalPageBeside
import com.chefski.flank.nav.Page
import com.chefski.flank.platform.openWebPage
import java.time.Duration
import java.time.Instant

/** Rows shown of a section before "Show all". */
private const val CollapsedRows = 5

/** Above the first thing below the search field, and above every section after it. */
internal val FirstGap = 14.dp

/**
 * Hits grouped by kind, each group cut short until asked for more.
 *
 * @param isStale Whether the rows answer an earlier query than the one in the field.
 * @param strength How strongly the rows show, which is less while they are stale.
 * @param onRecord Called when a hit opens outside the app; pages record the search themselves.
 */
internal fun LazyListScope.searchResults(
    state: SearchState,
    isStale: Boolean,
    strength: () -> Float,
    expanded: Set<SearchCategory>,
    onExpand: (SearchCategory) -> Unit,
    onRecord: () -> Unit,
    onRetry: () -> Unit,
) {
    val loadState = state.loadState
    // Matches come from the device and are here first; the rest goes above them.
    val hasLead = !isStale && (loadState == ListLoadState.Loading || loadState is ListLoadState.Failed)
    if (hasLead) {
        item(key = "rest") {
            val modifier = Modifier.makingWay(this).gutter().padding(top = FirstGap)
            if (loadState is ListLoadState.Failed) {
                UnavailableNotice(loadState, onRetry, modifier)
            } else {
                SkeletonRows(3, showsTrailing = false, modifier = modifier)
            }
        }
    }
    state.sections.forEachIndexed { index, section ->
        val gap = if (index == 0 && !hasLead) FirstGap else Space.section
        searchSection(section, gap, section.category in expanded, Modifier.graphicsLayer { alpha = strength() }, onExpand, onRecord)
    }
}

private fun LazyListScope.searchSection(
    section: SearchSection,
    gap: Dp,
    isExpanded: Boolean,
    look: Modifier,
    onExpand: (SearchCategory) -> Unit,
    onRecord: () -> Unit,
) {
    val category = section.category
    val limit = if (isExpanded) Int.MAX_VALUE else CollapsedRows
    item(key = "title $category", contentType = "title") {
        SectionTitle(category.title, Modifier.makingWay(this).then(look).gutter().padding(top = gap))
    }
    when (val rows = section.rows) {
        is SearchSection.Rows.Entities -> for (entity in rows.entities.take(limit)) {
            item(key = entity.id, contentType = "entity") {
                EntityRow(entity, Modifier.makingWay(this).then(look).gutter().padding(top = 4.dp), onRecord)
            }
        }
        is SearchSection.Rows.Matches -> for (match in rows.matches.take(limit)) {
            item(key = "match ${match.id}", contentType = "match") {
                MatchRow(match, Modifier.makingWay(this).then(look).gutter().padding(top = 4.dp), note = rememberNote(match))
            }
        }
    }
    if (section.count > CollapsedRows || category == SearchCategory.Matches) {
        item(key = "end $category", contentType = "end") {
            SectionEnd(section, isExpanded, Modifier.makingWay(this).then(look).gutter().padding(top = 8.dp)) { onExpand(category) }
        }
    }
}

@Composable
private fun UnavailableNotice(state: ListLoadState.Failed, onRetry: () -> Unit, modifier: Modifier) {
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Notice("Couldn’t search VLR.GG", detail = state.message)
        if (state.retryable) SmallPillButton("Try again", onClick = onRetry)
    }
}

/** The button for the rest of a section, and where its matches are from. */
@Composable
private fun SectionEnd(section: SearchSection, isExpanded: Boolean, modifier: Modifier, onExpand: () -> Unit) {
    val name = section.category.title.lowercase()
    Column(modifier, Arrangement.spacedBy(4.dp)) {
        if (section.count > CollapsedRows) {
            SmallPillButton(
                if (isExpanded) "Show fewer" else "Show all ${section.count}",
                Modifier.semantics { contentDescription = if (isExpanded) "Show fewer $name" else "Show all ${section.count} $name" },
                onClick = onExpand,
            )
        }
        if (section.category == SearchCategory.Matches) {
            Text("From matches loaded in the Matches tab.", style = Type.footnote, color = Flank.colors.inkSoft)
        }
    }
}

// MARK: Rows

/** Hits come from any day, and there are no day headings here to say which. */
@Composable
private fun rememberNote(match: V3Match): String? {
    val reading = LocalDateReading.current
    val now = LocalNow.current.value
    return remember(match, reading, now) { note(MatchFacts(match), now, reading) }
}

private fun note(facts: MatchFacts, now: Instant, reading: DateReading): String? {
    val startsAt = facts.startsAt
    if (startsAt == null || facts.status == V3MatchStatus.Live) return null
    val isNear = Duration.between(startsAt, now).abs() < Duration.ofHours(48)
    val day = if (isNear) {
        MatchDay.title(startsAt, now, reading.zone, reading.locale)
    } else {
        FlankDates.shortDay(startsAt.atZone(reading.zone).toLocalDate(), reading.locale)
    }
    return "$day · ${facts.eventLine(hidesName = false)}"
}

/** A team, player or event. A series has no page in the app and opens on VLR.GG. */
@Composable
private fun EntityRow(entity: SearchEntity, modifier: Modifier, onRecord: () -> Unit) {
    val open = LocalOpen.current
    val context = LocalContext.current
    val page = entity.page
    val url = entity.url
    val link = when {
        page != null -> Modifier.pressable(Press.Row, label = openLabel(entity.category)) { open(page) }
        url != null -> Modifier.pressable(Press.Row, label = "Open the series on VLR.GG") {
            onRecord()
            context.openWebPage(url)
        }
        else -> Modifier
    }
    Box(modifier) {
        OpenMark(page != null && LocalPageBeside.current?.id == page.id) {
            ListRow(
                entity.name,
                link.clearAndSetSemantics { contentDescription = entity.spoken },
                subtitle = entity.subtitle,
                leading = { EntityPicture(entity) },
                trailing = when {
                    entity.isInactive -> {
                        { Text("Inactive", style = Type.subheadline, color = Flank.colors.inkSoft) }
                    }
                    page == null -> {
                        { FlankIcon(R.drawable.ic_open, size = 18.dp, color = Flank.colors.inkSoft) }
                    }
                    else -> null
                },
            )
        }
    }
}

@Composable
private fun EntityPicture(entity: SearchEntity) = when (entity.category) {
    SearchCategory.Teams -> LogoMark(entity.image, entity.name, ListRowMetrics.visual)
    SearchCategory.Players -> PersonMark(entity.image, entity.name)
    SearchCategory.Events, SearchCategory.Matches -> EventMark(entity.image)
}

/** Null for what opens outside the app. */
internal val SearchEntity.page: Page?
    get() = when (category) {
        SearchCategory.Teams -> Page.Team(vlrId, name, image)
        SearchCategory.Players -> Page.Player(vlrId, name)
        SearchCategory.Events -> if (opensEventDetail) Page.Event(vlrId, name, image) else null
        SearchCategory.Matches -> null
    }

private val SearchEntity.spoken: String
    get() = listOfNotNull(
        name,
        if (eventKind == SearchEventKind.Series) "Series" else null,
        if (isInactive) "Inactive" else null,
        subtitle,
    ).joinToString(", ")

private fun openLabel(category: SearchCategory) = when (category) {
    SearchCategory.Teams -> "Open the team"
    SearchCategory.Players -> "Open the player"
    SearchCategory.Events -> "Open the event"
    SearchCategory.Matches -> "Open the match"
}
