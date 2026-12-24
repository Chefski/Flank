package com.chefski.flank.data.facts

import com.chefski.flank.data.model.V2ProfileMatch
import com.chefski.flank.data.model.V3Game
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3Vod
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.prefs.SpoilerState

/**
 * Whether the results on one page were asked for. Lasts for the visit, as there may be new ones
 * next time, or until spoiler-free mode is turned on again.
 */
data class PageReveal(private val session: Int? = null) {
    fun hidesResults(spoilers: SpoilerState): Boolean = spoilers.isOn && session != spoilers.session

    /** Whether any of [matches] still keeps its result to itself. */
    fun hidesAny(matches: List<V2ProfileMatch>, spoilers: SpoilerState): Boolean =
        hidesResults(spoilers) && matches.any { spoilers.hidesResult(it.numericId) }

    /** The page once its results have been asked for. */
    fun shown(spoilers: SpoilerState): PageReveal = PageReveal(spoilers.session)
}

/** Which of a match's videos can be listed without saying how long the series went. */
object SpoilerFreeVods {
    /**
     * The maps every series of this length has: a Bo3 always has two, and a third video would
     * say it was close. Without a known length only the first map is certain.
     */
    fun certainMaps(format: String?): Int {
        val bestOf = MatchBoard.bestOf(format)?.takeIf { it > 0 } ?: return 1
        // A Bo2 plays both maps; odd series end once one side has the majority.
        return if (bestOf % 2 == 0) bestOf else bestOf / 2 + 1
    }

    /**
     * The videos of maps that were certain to be played. A video that doesn't say which map it
     * shows is only safe on its own: next to others it could be the last map's.
     */
    fun safe(detail: V3MatchDetail): List<V3Vod> {
        if (!mayHideSome(detail.format)) return detail.vods
        val certain = certainMaps(detail.format)
        return detail.vods.filter { vod ->
            mapNumber(vod, detail.games)?.let { it <= certain } ?: (detail.vods.size == 1)
        }
    }

    /**
     * Whether to say that videos may be missing. Goes by the format alone: a note that only
     * showed up when something was left out would itself be the spoiler.
     */
    fun mayHideSome(format: String?): Boolean =
        MatchBoard.bestOf(format)?.let { certainMaps(format) < it } ?: true

    /**
     * VLR.GG mostly names a video after its map ("Lotus") instead of numbering it. The API sends
     * 0 for a map whose number it couldn't read.
     */
    private fun mapNumber(vod: V3Vod, games: List<V3Game>): Int? {
        val number = vod.mapNumber
            ?: games.firstOrNull { it.mapName.nilIfBlank().equals(vod.name.trim(), ignoreCase = true) }?.number
        return number?.takeIf { it > 0 }
    }
}
