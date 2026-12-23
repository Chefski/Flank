package com.chefski.flank.profile

import com.chefski.flank.data.model.V2PlayerProfile
import com.chefski.flank.data.nilIfBlank

/** A team a player has left, and when they were there. */
internal data class PastTeam(val name: String, val details: String?, val logo: String?) {
    companion object {
        private const val Month = "(?:January|February|March|April|May|June|July|August|September|October|November|December) \\d{4}"

        /** The time at a team can be stuck to its name: "MIBRNovember 2024 – November 2026". */
        private val timeInName = Regex("(?:(?:joined|left) in )?$Month(?: – $Month)?$")

        /**
         * The API lists every team after the first here, so the ones a player joined and never
         * left, such as a national team, are passed over.
         */
        fun of(profile: V2PlayerProfile): List<PastTeam> = profile.pastTeams.mapNotNull { team ->
            val inName = timeInName.find(team.name)?.value
            val time = inName ?: team.dates.nilIfBlank()
            if (time?.startsWith("joined in") == true) return@mapNotNull null
            PastTeam(
                name = team.name.removeSuffix(inName.orEmpty()).trim(),
                details = listOfNotNull(team.tag.nilIfBlank(), time)
                    .joinToString(" · ") { it.replaceFirstChar(Char::uppercase) }
                    .nilIfBlank(),
                logo = team.logo,
            )
        }
    }
}
