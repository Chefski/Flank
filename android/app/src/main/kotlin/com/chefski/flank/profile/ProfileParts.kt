package com.chefski.flank.profile

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.chefski.flank.R
import com.chefski.flank.data.facts.PageReveal
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.InfoList
import com.chefski.flank.design.InfoRow
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Press
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SmallPillButton
import com.chefski.flank.design.Space
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.holdsPage
import com.chefski.flank.design.pressable
import com.chefski.flank.design.semibold
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page

// What team and player pages share: the top of the page, their sections and the facts at the end.

// MARK: Top of the page

/**
 * A big picture, a big name and one grey line.
 *
 * @param isLoading Keeps room for the grey line while it is still to come.
 */
@Composable
internal fun ProfileHero(name: String, line: String?, isLoading: Boolean, picture: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().gutter().padding(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        picture()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                name,
                Modifier.semantics { heading() },
                style = Type.largeTitle.bold.copy(lineHeight = 1.2.em),
                color = Flank.colors.ink,
                maxLines = if (' ' in name) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = NameSize,
            )
            if (line != null || isLoading) {
                val visibility by animateFloatAsState(if (line == null) 0f else 1f, Motion.settle(), label = "line")
                Text(
                    line ?: " ",
                    Modifier
                        .graphicsLayer { alpha = visibility }
                        .then(if (line == null) Modifier.clearAndSetSemantics {} else Modifier),
                    style = Type.callout,
                    color = Flank.colors.inkSoft,
                )
            }
        }
    }
}

/**
 * Keeps a name on one line for as long as it can. Only then does it wrap between words, and a
 * single long word, which would break in the middle, gets smaller still.
 */
private data object NameSize : TextAutoSize {
    private val large = Type.largeTitle.fontSize
    private val regular = Type.title.fontSize

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        fun fitsOneLine(size: TextUnit) =
            performLayout(constraints, text, size).let { it.lineCount == 1 && !it.hasVisualOverflow }
        if (fitsOneLine(large)) return large
        if (' ' in text.text) return regular
        return (regular.value.toInt() downTo 17).map { it.sp }.firstOrNull(::fitsOneLine) ?: 17.sp
    }
}

// MARK: Items

/** The room between the tabs and what is below them. */
internal val SectionTop = 18.dp

/** An item of a profile page. It makes way when the rows around it come and go. */
internal fun LazyListScope.part(
    key: String,
    modifier: Modifier = Modifier,
    contentType: Any? = null,
    holdsPage: Boolean = false,
    content: @Composable () -> Unit,
) {
    item(key, contentType) {
        val moving = Modifier.animateItem(Motion.settle(100), Motion.move(), Motion.leave()).then(modifier)
        Box(if (holdsPage) moving.holdsPage() else moving) { content() }
    }
}

/** A row or a heading for [sectionRows]. */
internal class SectionRow(val key: String, val contentType: String, val content: @Composable () -> Unit)

/**
 * A section below the tabs that is nothing but rows. When they don't fill a page they are one
 * item, which can keep the tabs in their place; otherwise they are lazy.
 */
internal fun LazyListScope.sectionRows(name: String, rows: List<SectionRow>, modifier: Modifier) {
    if (rows.size <= RowsOnPage) {
        part(name, modifier.gutter().padding(top = SectionTop), holdsPage = true) { Column { for (row in rows) row.content() } }
        return
    }
    rows.forEachIndexed { index, row ->
        val top = if (index == 0) SectionTop else 0.dp
        part("$name ${row.key}", modifier.gutter().padding(top = top), row.contentType, content = row.content)
    }
}

private const val RowsOnPage = 12

/** The room above each section of a page, whichever of them there are: [first], then the usual. */
internal class SectionGaps(first: Dp = 0.dp) {
    private var gap = first

    fun next(): Dp = gap.also { gap = Space.section }
}

// MARK: Sections

/** @param onShowResults Set while the section's results are hidden. */
@Composable
internal fun ResultsTitle(title: String, onShowResults: (() -> Unit)?) {
    SectionTitle(title) {
        if (onShowResults != null) {
            Text(
                "Show results",
                Modifier.overhang(top = 22.dp, bottom = 6.dp).pressable(onClick = onShowResults).padding(top = 22.dp, bottom = 6.dp),
                style = Type.subheadline.semibold,
                color = Flank.colors.inkSoft,
            )
        }
    }
}

/**
 * Lets something reach past its place, so that a finger gets enough of a word in a heading
 * without the heading growing to match. More above than below, where the first row begins.
 */
private fun Modifier.overhang(top: Dp, bottom: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height - top.roundToPx() - bottom.roundToPx()) { placeable.place(0, -top.roundToPx()) }
}

/** Stands in for a result while spoiler-free mode hides it. */
@Composable
internal fun HiddenResultMark() = FlankIcon(R.drawable.ic_hidden, color = Flank.colors.inkSoft, description = "Result hidden")

/** One grey sentence where a section has nothing to show. */
@Composable
internal fun NothingListed(text: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
        Text(text, style = Type.callout, color = Flank.colors.inkSoft)
    }
}

/** The plain facts that close a profile page. */
@Composable
internal fun ProfileFacts(facts: List<Pair<String, String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionTitle("About")
        InfoList { for ((label, value) in facts) InfoRow(label, value) }
    }
}

/** The facts that have a value. */
internal fun knownFacts(vararg facts: Pair<String, String?>): List<Pair<String, String>> =
    facts.mapNotNull { (label, value) -> value.nilIfBlank()?.let { label to it } }

/** Makes something a link to a player's page, when they have one. */
@Composable
internal fun Modifier.opensPlayer(playerId: Int?, name: String, press: Press = Press.Row): Modifier {
    if (playerId == null) return this
    val open = LocalOpen.current
    return pressable(press, label = "Open the player") { open(Page.Player(playerId, name)) }
}

// MARK: Results that were asked for

/** Which results of a profile are shown, for as long as the page is open. */
@Stable
internal class ProfileReveals {
    var matches by mutableStateOf(PageReveal())
    var events by mutableStateOf(PageReveal())
}

// MARK: Long lists that start out short

@Stable
internal class Expansion(private val list: LazyListState, isOpen: MutableState<Boolean>) {
    var isOpen by isOpen
        private set

    /** Keeps the button that was tapped under the finger while the rows above it go. */
    fun toggle(button: String, extraRows: Int) {
        if (isOpen) {
            list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == button }?.let {
                list.requestScrollToItem(it.index - extraRows, -it.offset)
            }
        }
        isOpen = !isOpen
    }
}

@Composable
internal fun rememberExpansion(list: LazyListState): Expansion {
    val isOpen = rememberSaveable { mutableStateOf(false) }
    return remember(list, isOpen) { Expansion(list, isOpen) }
}

/** The button below a list that has [total] entries, [extraRows] of them only when it is open. */
internal fun LazyListScope.expansionButton(name: String, expansion: Expansion, total: Int, extraRows: Int, modifier: Modifier) {
    val key = "$name more"
    part(key, modifier.gutter().padding(top = 2.dp)) {
        SmallPillButton(if (expansion.isOpen) "Show fewer" else "Show all $total") { expansion.toggle(key, extraRows) }
    }
}
