package com.chefski.flank.data.facts

import com.chefski.flank.data.capitalizedWords
import com.chefski.flank.data.folded
import com.chefski.flank.data.model.V3Image
import com.chefski.flank.data.model.V3TeamRef
import com.chefski.flank.data.nilIfBlank
import java.util.Locale

/** Shorter event names for space-constrained rows. */
object EventNameFormatter {
    private val circuit = Regex("""^(VCT|Champions Tour)\s+(\d{4}|\d{2})\s*:\s*""", RegexOption.IGNORE_CASE)

    /**
     * Drops the "VCT 2027: " style circuit prefix that every top-tier event shares, so cards
     * show the part that tells events apart ("EMEA Kickoff - Europe Qualifier Playoffs").
     * Other circuits (Challengers, Game Changers) keep their prefix, which is what tells their
     * tier apart. Use the full name in accessibility labels.
     */
    fun cardName(name: String): String {
        val trimmed = name.trim()
        return trimmed.replaceFirst(circuit, "").nilIfBlank() ?: trimmed
    }
}

/** A flag as an emoji, or null for what isn't a country. */
fun countryFlag(code: String?): String? {
    // VLR.GG uses "un" for international or unknown, not the United Nations.
    if (code == null || code.length != 2 || code.equals("un", ignoreCase = true)) return null
    val letters = code.uppercase(Locale.ROOT)
    if (letters.any { it !in 'A'..'Z' }) return null
    return letters.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
}

/** "Canada" for "ca". Null for "un", which VLR.GG uses for unknown or international. */
fun countryName(code: String?, locale: Locale): String? {
    val region = code.nilIfBlank()?.uppercase(Locale.ROOT)?.takeIf { it != "UN" } ?: return null
    // Events also come with regions that aren't countries, such as "AMER".
    if (region.length != 2 || region.any { it !in 'A'..'Z' }) return region
    return Locale.Builder().setRegion(region).build().getDisplayCountry(locale).nilIfBlank() ?: region
}

/** VLR.GG tags international and unknown locations "un", which isn't a country to show a flag for. */
fun isInternationalRegion(code: String?): Boolean =
    code.nilIfBlank()?.lowercase(Locale.ROOT) in setOf("un", "int", "world")

/** The flag for an event's region code, or null for international and unknown regions. */
fun eventRegionFlag(code: String?): String? = if (isInternationalRegion(code)) null else countryFlag(code)

/** VLR.GG's dates with a range dash where lists print an em dash, "Dec 5—27". */
fun eventDates(text: String?): String? = text.nilIfBlank()?.replace('—', '–')

/** Whether a side of a match is still to be known. */
fun isUndecidedTeam(name: String?): Boolean = name.nilIfBlank()?.equals("TBD", ignoreCase = true) ?: true

/**
 * Team logos a screen already has, such as an event's team list, so match rows can show them
 * without asking the API for each match.
 */
class TeamLogoDirectory(teams: List<V3TeamRef> = emptyList()) {
    private val byId = HashMap<Int, V3Image>()
    private val byName = HashMap<String, V3Image>()

    init {
        for (team in teams) {
            if (team.image.preferred(isDark = false) == null) continue
            team.id?.let { byId.putIfAbsent(it, team.image) }
            key(team.name).takeIf { it.isNotEmpty() }?.let { byName.putIfAbsent(it, team.image) }
        }
    }

    val isEmpty: Boolean get() = byId.isEmpty() && byName.isEmpty()

    /** The logo for [team], matched by team ID first, then by name. */
    fun image(team: V3TeamRef?): V3Image? {
        if (team == null) return null
        return team.id?.let(byId::get) ?: byName[key(team.name)]
    }

    override fun equals(other: Any?): Boolean =
        other is TeamLogoDirectory && byId == other.byId && byName == other.byName

    override fun hashCode(): Int = 31 * byId.hashCode() + byName.hashCode()

    private fun key(name: String): String = name.trim().folded()
}

object AgentNames {
    /** What a picture of the agent is called: "KAY/O" and "kayo" both name the same one. */
    fun assetName(agent: String?): String? =
        agent?.lowercase(Locale.ROOT)?.filter { it.isLetter() }?.takeIf { it.isNotEmpty() }

    /** The API sends agents in lowercase. */
    fun displayName(agent: String): String =
        if (assetName(agent) == "kayo") "KAY/O" else agent.capitalizedWords()
}

/** Wide map artwork from valorant-api.com's media CDN, keyed by map name. */
object MapArtwork {
    private val ids = mapOf(
        "ascent" to "7eaecc1b-4337-bbf6-6ab9-04b8f06b3319",
        "split" to "d960549e-485c-e861-8d71-aa9d1aed12a2",
        "fracture" to "b529448b-4d60-346e-e89e-00a4c527a405",
        "bind" to "2c9d57ec-4431-9c5e-2939-8f9ef6dd5cba",
        "breeze" to "2fb9a4fd-47b8-4e7d-a969-74b4046ebd53",
        "abyss" to "224b0a95-48b9-f703-1bd8-67aca101a61f",
        "lotus" to "2fe4ed3a-450a-948b-6d6b-e89a78e680a9",
        "sunset" to "92584fbe-486a-b1b2-9faa-39b0f486b498",
        "pearl" to "fd267378-4d1d-484f-ff52-77821ed10dc2",
        "summit" to "756da597-416b-c0f2-f47b-afbdf28670bc",
        "icebox" to "e2ad5c54-4114-a870-9641-8ea21279579a",
        "corrode" to "1c18ab1f-420d-0d8b-71d0-77ad3c439115",
        "haven" to "2bee0dc9-4ffe-519b-1cbd-7fbe763a6047",
    )

    val names: Set<String> get() = ids.keys

    fun url(mapName: String?): String? = ids[mapName?.trim()?.lowercase(Locale.ROOT)]
        ?.let { "https://media.valorant-api.com/maps/$it/listviewicon.png" }
}
