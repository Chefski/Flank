package com.chefski.flank.match

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.chefski.flank.R
import com.chefski.flank.data.facts.MapArtwork
import com.chefski.flank.data.facts.MatchBoard
import com.chefski.flank.data.model.V3Game
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.OptionRow
import com.chefski.flank.design.Radius
import com.chefski.flank.design.SelectButton
import com.chefski.flank.design.Tray

private val Grey = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** A map's artwork cropped to fill whatever space it is given. */
@Composable
fun MapPicture(mapName: String?, modifier: Modifier = Modifier, radius: Dp = Radius.small, isDimmed: Boolean = false) {
    Box(
        modifier.clip(RoundedCornerShape(radius)).background(Flank.controlFill).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        val url = MapArtwork.url(mapName)
        if (url == null) {
            FlankIcon(R.drawable.ic_map, color = Flank.colors.inkFaint)
        } else {
            AsyncImage(
                model = url,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alpha = if (isDimmed) 0.4f else 1f,
                colorFilter = if (isDimmed) Grey else null,
            )
        }
    }
}

/** The small picture at the start of a map's row. */
@Composable
fun MapThumb(mapName: String?, isDimmed: Boolean = false) =
    MapPicture(mapName, Modifier.size(60.dp, 44.dp), isDimmed = isDimmed)

/**
 * Which map a section is about: a small button that opens a tray of the match's maps.
 *
 * @param includesAll Offers every map together as the first choice, which is what null stands for.
 */
@Composable
fun MapPicker(
    board: MatchBoard,
    games: List<V3Game>,
    selection: Int?,
    modifier: Modifier = Modifier,
    includesAll: Boolean = true,
    onSelect: (Int?) -> Unit,
) {
    var isChoosing by remember { mutableStateOf(false) }
    val title = games.firstOrNull { it.id == selection }?.let(board::mapTitle) ?: "All maps"
    SelectButton(title, "Map", modifier) { isChoosing = true }
    Tray(isChoosing, "Choose a map", { isChoosing = false }) {
        fun choose(id: Int?) {
            onSelect(id)
            isChoosing = false
        }
        if (includesAll) {
            OptionRow("All maps", selection == null, leading = {
                Box(
                    Modifier.size(60.dp, 44.dp).background(Flank.controlFill, RoundedCornerShape(Radius.small)),
                    contentAlignment = Alignment.Center,
                ) { FlankIcon(R.drawable.ic_stack, color = Flank.colors.inkSoft) }
            }) { choose(null) }
        }
        for (game in games) {
            val first = game.score.team1
            val second = game.score.team2
            OptionRow(
                board.mapTitle(game),
                selection == game.id,
                subtitle = if (first != null && second != null) "$first–$second" else null,
                leading = { MapThumb(game.mapName) },
            ) { choose(game.id) }
        }
    }
}
