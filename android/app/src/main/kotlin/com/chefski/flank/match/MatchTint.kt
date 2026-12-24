package com.chefski.flank.match

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chefski.flank.R
import com.chefski.flank.data.facts.AgentNames
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.ScoreDigits
import com.chefski.flank.design.SplitBar
import com.chefski.flank.design.Type
import com.chefski.flank.design.bold
import com.chefski.flank.design.fixed

/**
 * The two team colours of the match page and the round replay: teal for the first team, orange
 * for the second, whoever is playing. Real team colours can clash or match, and these stay
 * apart with every kind of colour blindness. Both pass 4.5:1 as text on the canvas and under
 * `onInk`.
 */
object MatchTint {
    val first: Color @Composable @ReadOnlyComposable get() = if (Flank.colors.isDark) Color(0xFF3CC8DA) else Color(0xFF00798C)
    val second: Color @Composable @ReadOnlyComposable get() = if (Flank.colors.isDark) Color(0xFFFF9A4D) else Color(0xFFBF4700)

    @Composable
    @ReadOnlyComposable
    fun of(position: Int?): Color = when (position) {
        0 -> first
        1 -> second
        else -> Flank.colors.inkSoft
    }
}

/** The key to the two tints: a dot next to a team's name. */
@Composable
fun TintDot(position: Int?, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    Spacer(modifier.size(size).background(MatchTint.of(position), CircleShape))
}

/** One number per team around what is being counted, over a bar that shows the split. */
@Composable
fun VersusRow(label: String, first: Int?, second: Int?, firstName: String, secondName: String, modifier: Modifier = Modifier) {
    fun spoken(value: Int?) = value?.toString() ?: "unavailable"
    Column(
        modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = "$label: $firstName ${spoken(first)}, $secondName ${spoken(second)}"
        },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ScoreDigits(first, Type.headline)
            Text(label, Modifier.weight(1f), style = Type.callout, color = Flank.colors.inkSoft, textAlign = TextAlign.Center)
            ScoreDigits(second, Type.headline)
        }
        SplitBar((first ?: 0).toDouble(), (second ?: 0).toDouble(), MatchTint.first, MatchTint.second, height = 8.dp)
    }
}

// MARK: Agents

object Agents {
    /** The picture of an agent as vlr.gg writes them ("KAY/O"), or null when the app has none yet. */
    @DrawableRes
    fun picture(agent: String?): Int? = when (AgentNames.assetName(agent)) {
        "astra" -> R.drawable.agent_astra
        "breach" -> R.drawable.agent_breach
        "brimstone" -> R.drawable.agent_brimstone
        "chamber" -> R.drawable.agent_chamber
        "clove" -> R.drawable.agent_clove
        "cypher" -> R.drawable.agent_cypher
        "deadlock" -> R.drawable.agent_deadlock
        "fade" -> R.drawable.agent_fade
        "gekko" -> R.drawable.agent_gekko
        "harbor" -> R.drawable.agent_harbor
        "iso" -> R.drawable.agent_iso
        "jett" -> R.drawable.agent_jett
        "kayo" -> R.drawable.agent_kayo
        "killjoy" -> R.drawable.agent_killjoy
        "miks" -> R.drawable.agent_miks
        "neon" -> R.drawable.agent_neon
        "omen" -> R.drawable.agent_omen
        "phoenix" -> R.drawable.agent_phoenix
        "raze" -> R.drawable.agent_raze
        "reyna" -> R.drawable.agent_reyna
        "sage" -> R.drawable.agent_sage
        "skye" -> R.drawable.agent_skye
        "sova" -> R.drawable.agent_sova
        "tejo" -> R.drawable.agent_tejo
        "veto" -> R.drawable.agent_veto
        "viper" -> R.drawable.agent_viper
        "vyse" -> R.drawable.agent_vyse
        "waylay" -> R.drawable.agent_waylay
        "yoru" -> R.drawable.agent_yoru
        else -> null
    }
}

/** An agent's portrait on a soft circle, or their initial when the app has no picture yet. */
@Composable
fun AgentIcon(agent: String?, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    Box(
        modifier.size(size).clip(CircleShape).background(Flank.controlFill).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        val picture = Agents.picture(agent)
        val initial = agent?.trim()?.firstOrNull()
        when {
            picture != null -> Image(painterResource(picture), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            initial != null -> Text(initial.uppercase(), style = Type.title.bold.fixed(size * 0.42f), color = Flank.colors.inkSoft)
            else -> FlankIcon(R.drawable.ic_person, size = size * 0.5f, color = Flank.colors.inkFaint)
        }
    }
}

/** The agent a player was on, or the two they were on most, overlapping like [TeamPair]. */
@Composable
fun AgentPair(agents: List<String>, modifier: Modifier = Modifier) {
    if (agents.size > 1) {
        Overlap(44.dp, 30.dp, modifier, gap = 2.dp, first = { AgentIcon(agents[0], size = 30.dp) }, second = { AgentIcon(agents[1], size = 30.dp) })
    } else {
        AgentIcon(agents.firstOrNull(), modifier)
    }
}
