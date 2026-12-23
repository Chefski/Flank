package com.chefski.flank.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Press
import com.chefski.flank.design.SwitchCourse
import com.chefski.flank.design.Type
import com.chefski.flank.design.holdsPage
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.design.slidesIn
import com.chefski.flank.match.MatchSide
import com.chefski.flank.match.TeamMark
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page

// Small pieces the event screens have in common.

/**
 * A quiet word at the end of a `SectionTitle` that does or opens something. The heading doesn't
 * grow for it: what can be pressed takes a full finger, however small it is drawn.
 */
@Composable
internal fun SectionAction(title: String, onClick: () -> Unit) {
    Text(
        title,
        Modifier.pressable(Press.Pill, onClick = onClick),
        style = Type.subheadline.semibold,
        color = Flank.colors.inkSoft,
    )
}

/** Opens the team's page when VLR.GG has one, and leaves the rest alone. */
@Composable
internal fun Modifier.opensTeam(team: V3TeamRef?, kind: Press = Press.Row): Modifier {
    val id = team?.id ?: return this
    val open = LocalOpen.current
    val logo = team.image.preferred(Flank.colors.isDark)
    return pressable(kind, label = "Open the team") { open(Page.Team(id, team.name, logo)) }
}

/** One long word can only wrap by breaking apart, so it stays on a line and shrinks instead. */
internal fun nameLines(name: String): Int = if (' ' in name) 2 else 1

internal fun nameSize(name: String, style: TextStyle, smallest: TextUnit): TextAutoSize? =
    if (' ' in name) null else TextAutoSize.StepBased(smallest, style.fontSize)

/** A team as a round mark with its name underneath, for grids. */
@Composable
internal fun TeamToken(team: V3TeamRef, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TeamMark(MatchSide(team, matchId = null, position = 0), 60.dp)
        Text(
            team.name,
            style = Type.footnote.semibold,
            color = Flank.colors.ink,
            textAlign = TextAlign.Center,
            maxLines = nameLines(team.name),
            overflow = TextOverflow.Ellipsis,
            autoSize = nameSize(team.name, Type.footnote, smallest = 9.5.sp),
        )
    }
}

// MARK: Sections of the page

/** What a section of the event page is made of, from top to bottom. */
internal class SectionPieces {
    class Piece(val key: String, val type: String, val content: @Composable (Modifier) -> Unit)

    val all = mutableListOf<Piece>()

    /**
     * @param key Tells it apart from the rest of the section.
     * @param type Pieces of one type look alike, so that the list can reuse them.
     */
    fun piece(key: String, type: String = key, content: @Composable (Modifier) -> Unit) {
        all += Piece(key, type, content)
    }
}

/** Between the tabs and what they switch. */
internal val SectionTop = 16.dp

/** More pieces than this fill a page by themselves. */
private const val ShortSection = 20

/**
 * Puts a section in the page's list. A long one is lazy. A short one is a single item that
 * stretches to the height of the page, so that the tabs stay where they are when it takes the
 * place of a longer one.
 *
 * @param longest How many pieces it can have, for a section that changes its length in place and
 *   must not turn from one kind into the other.
 */
internal fun LazyListScope.section(
    name: String,
    course: SwitchCourse,
    longest: Int = 0,
    top: Dp = SectionTop,
    pieces: SectionPieces.() -> Unit,
) {
    val all = SectionPieces().apply(pieces).all
    if (maxOf(all.size, longest) <= ShortSection) {
        item(key = name, contentType = "section") {
            Column(Modifier.fillMaxWidth().slidesIn(course).padding(top = top).holdsPage()) {
                for (piece in all) key(piece.key) { piece.content(Modifier) }
            }
        }
        return
    }
    all.forEachIndexed { index, piece ->
        item(key = "$name ${piece.key}", contentType = piece.type) {
            piece.content(
                Modifier
                    // Only moves. Coming and going belongs to the whole section.
                    .animateItem(fadeInSpec = null, placementSpec = Motion.move(), fadeOutSpec = null)
                    .slidesIn(course)
                    .padding(top = if (index == 0) top else 0.dp),
            )
        }
    }
}
