@file:UseSerializers(InstantSerializer::class)

package com.chefski.flank.data.model

import com.chefski.flank.data.api.FallbackSerializer
import com.chefski.flank.data.api.InstantSerializer
import com.chefski.flank.data.api.LenientDoubleSerializer
import com.chefski.flank.data.api.LenientIntSerializer
import com.chefski.flank.data.api.LenientStringSerializer
import com.chefski.flank.data.api.LossyListSerializer
import com.chefski.flank.data.api.RawValued
import com.chefski.flank.data.api.RequiredIntSerializer
import com.chefski.flank.data.api.TextOrEmptySerializer
import com.chefski.flank.data.api.TolerantBooleanSerializer
import com.chefski.flank.data.api.TolerantSerializer
import com.chefski.flank.data.api.UnknownCaseSerializer
import com.chefski.flank.data.nilIfBlank
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.toKotlinDuration
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Which of the two teams something belongs to. The payload sends `"team1"`, `"team2"`, or
 * `""` when vlr.gg didn't say.
 */
@Serializable(with = ReplayTeamSlot.Serializer::class)
enum class ReplayTeamSlot(override val rawValue: String) : RawValued {
    Team1("team1"),
    Team2("team2"),
    Unknown("unknown"),
    ;

    /** 0 or 1, as in the match's teams. */
    val position: Int?
        get() = when (this) {
            Team1 -> 0
            Team2 -> 1
            Unknown -> null
        }

    companion object {
        /** Team numbers as the payload uses them on players and events (`1` or `2`). */
        fun of(number: Int?): ReplayTeamSlot = when (number) {
            1 -> Team1
            2 -> Team2
            else -> Unknown
        }
    }

    internal object Serializer : UnknownCaseSerializer<ReplayTeamSlot>(entries, Unknown)
}

@Serializable(with = ReplayEventKind.Serializer::class)
enum class ReplayEventKind(override val rawValue: String) : RawValued {
    Kill("kill"),
    Plant("plant"),
    Defuse("defuse"),
    Unknown("unknown"),
    ;

    internal object Serializer : UnknownCaseSerializer<ReplayEventKind>(entries, Unknown)
}

@Serializable(with = ReplayArmor.Serializer::class)
enum class ReplayArmor(override val rawValue: String, val displayName: String?) : RawValued {
    None("none", "No shield"),
    Light("light", "Light shield"),
    Heavy("heavy", "Heavy shield"),
    Regen("regen", "Regen shield"),
    Unknown("unknown", null),
    ;

    internal object Serializer : UnknownCaseSerializer<ReplayArmor>(entries, Unknown)
}

@Serializable
data class ReplayTeam(
    val name: String? = null,
    val tag: String? = null,
)

@Serializable
data class ReplayTeams(
    val team1: ReplayTeam? = null,
    val team2: ReplayTeam? = null,
) {
    operator fun get(slot: ReplayTeamSlot): ReplayTeam? = when (slot) {
        ReplayTeamSlot.Team1 -> team1
        ReplayTeamSlot.Team2 -> team2
        ReplayTeamSlot.Unknown -> null
    }
}

@Serializable
data class ReplayScore(
    val team1: Int? = null,
    val team2: Int? = null,
)

/** A point on vlr.gg's replay canvas (a 1024 × 1024 SVG viewBox). */
@Serializable
data class ReplayPoint(
    val x: Double? = null,
    val y: Double? = null,
)

/** Where one living player stood, and which way they faced, when an event happened. */
@Serializable(with = ReplayPositionSerializer::class)
data class ReplayPosition(
    val player: String = "",
    val team: Int? = null,
    val x: Double? = null,
    val y: Double? = null,
    /**
     * The direction the player faced, in degrees. Not health: older servers sent this value
     * as `hp`.
     */
    val facing: Double? = null,
) {
    val slot: ReplayTeamSlot get() = ReplayTeamSlot.of(team)
}

/** One player's buy for the round. */
@Serializable
data class ReplayBuy(
    @Serializable(with = TextOrEmptySerializer::class) val player: String = "",
    @Serializable(with = LenientIntSerializer::class) val team: Int? = null,
    @Serializable(with = LenientStringSerializer::class) val agent: String? = null,
    /** Credits left after the buy phase. */
    @Serializable(with = LenientIntSerializer::class) val credits: Int? = null,
    /** Credits spent in the buy phase. */
    @Serializable(with = LenientIntSerializer::class) val spent: Int? = null,
    @Serializable(with = LenientStringSerializer::class) val weapon: String? = null,
    val armor: ReplayArmor = ReplayArmor.Unknown,
) {
    val slot: ReplayTeamSlot get() = ReplayTeamSlot.of(team)
}

/** A kill, spike plant or spike defuse. */
@Serializable
data class ReplayEvent(
    /** Round clock when it happened, e.g. `"1:04"`. */
    @SerialName("t")
    @Serializable(with = LenientStringSerializer::class)
    val time: String? = null,
    @SerialName("type") val kind: ReplayEventKind = ReplayEventKind.Unknown,
    /** The killer, planter or defuser. */
    @Serializable(with = LenientStringSerializer::class) val player: String? = null,
    @Serializable(with = LenientIntSerializer::class) val team: Int? = null,
    @Serializable(with = LenientStringSerializer::class) val victim: String? = null,
    @SerialName("victim_team")
    @Serializable(with = LenientIntSerializer::class)
    val victimTeam: Int? = null,
    /** Kill: where the victim died. Plant/defuse: where the spike is. */
    @SerialName("pos")
    @Serializable(with = TolerantPointSerializer::class)
    val position: ReplayPoint? = null,
    /** Kill: where the killer stood. */
    @SerialName("from")
    @Serializable(with = TolerantPointSerializer::class)
    val origin: ReplayPoint? = null,
    /** Living players at the moment of the event (the victim of a kill is not included). */
    @Serializable(with = ReplayPositionsSerializer::class)
    val positions: List<ReplayPosition> = emptyList(),
    /** Damage source of a kill (weapon or ability), e.g. `"Vandal"` or `"Spike"`. */
    @Serializable(with = LenientStringSerializer::class) val source: String? = null,
    /** Spike site of a plant or defuse. */
    @Serializable(with = LenientStringSerializer::class) val site: String? = null,
    /** Not sent by the API today; shown when present. */
    @Serializable(with = TolerantBooleanSerializer::class) val headshot: Boolean? = null,
) {
    val slot: ReplayTeamSlot get() = ReplayTeamSlot.of(team)
    val victimSlot: ReplayTeamSlot get() = ReplayTeamSlot.of(victimTeam)

    /**
     * vlr.gg records environment deaths with the victim as its own killer and names the
     * cause in `source` ("Spike", "Fall"). Only fall back to the self-kill rule when
     * `source` is missing.
     */
    val isSpikeKill: Boolean
        get() = kind == ReplayEventKind.Kill &&
            (source.equals("Spike", ignoreCase = true) ||
                (source.nilIfBlank() == null && player != null && player == victim))
}

@Serializable
data class ReplayRound(
    @SerialName("round")
    @Serializable(with = RequiredIntSerializer::class)
    val number: Int,
    /** Score after this round. */
    @Serializable(with = ReplayScoreSerializer::class)
    val score: ReplayScore = ReplayScore(),
    val winner: ReplayTeamSlot = ReplayTeamSlot.Unknown,
    @SerialName("attacking_side") val attackingSide: ReplayTeamSlot = ReplayTeamSlot.Unknown,
    /** E.g. `"Elimination"`, `"Spike defused"`, `"Time expired"`. */
    @SerialName("end_reason")
    @Serializable(with = LenientStringSerializer::class)
    val endReason: String? = null,
    @Serializable(with = ReplayBuysSerializer::class)
    val economy: List<ReplayBuy> = emptyList(),
    @Serializable(with = ReplayEventsSerializer::class)
    val events: List<ReplayEvent> = emptyList(),
) {
    /** Where the round sits in the match: regulation halves, then overtime. */
    enum class Phase(val displayName: String) {
        FirstHalf("First half"),
        SecondHalf("Second half"),
        Overtime("Overtime"),
    }

    val phase: Phase
        get() = when {
            number <= 12 -> Phase.FirstHalf
            number <= 24 -> Phase.SecondHalf
            else -> Phase.Overtime
        }

    fun buys(slot: ReplayTeamSlot): List<ReplayBuy> = economy.filter { it.slot == slot }

    /** The agent each player is on this round, from the buy table. */
    val agentsByPlayer: Map<String, String>
        get() = buildMap {
            for (buy in economy) {
                if (!buy.agent.isNullOrEmpty() && buy.player.isNotEmpty()) put(buy.player, buy.agent)
            }
        }
}

@Serializable
data class MatchReplay(
    @SerialName("match_id")
    @Serializable(with = LenientStringSerializer::class)
    val matchId: String? = null,
    @SerialName("game_id")
    @Serializable(with = LenientStringSerializer::class)
    val gameId: String? = null,
    /** Map slug, e.g. `"sunset"`. */
    @Serializable(with = LenientStringSerializer::class)
    val map: String? = null,
    @Serializable(with = ReplayTeamsSerializer::class)
    val teams: ReplayTeams = ReplayTeams(),
    /** In the order they were played. */
    @Serializable(with = ReplayRoundsSerializer::class)
    val rounds: List<ReplayRound> = emptyList(),
) {
    /**
     * The side length of the square the positions are drawn in, or null when the payload has
     * no usable positions.
     *
     * vlr.gg's replay coordinates are per-map pixels on a nominally 1024-unit canvas, but
     * some maps run past it (Abyss reaches x ≈ 1157), so the canvas grows to the largest
     * coordinate seen. Already-normalised (0...1) coordinates are accepted too.
     */
    val canvasSize: Double?
        get() {
            var largest = 0.0
            var hasPoint = false
            for (value in rounds.asSequence().flatMap { it.events }.flatMap { it.coordinates() }) {
                if (!value.isFinite() || value < 0) return null
                largest = max(largest, value)
                hasPoint = true
            }
            return when {
                !hasPoint -> null
                largest <= 1 -> 1.0
                else -> max(1024.0, ceil(largest))
            }
        }

    private fun ReplayEvent.coordinates(): List<Double> =
        listOfNotNull(position?.x, position?.y, origin?.x, origin?.y) +
            positions.flatMap { listOfNotNull(it.x, it.y) }
}

/** `data` of the logs endpoint: `{"status": 200, "segments": [replay]}`. */
@Serializable
data class MatchReplayEnvelope(
    val segments: List<MatchReplay> = emptyList(),
)

/** A replay saved for offline use, with what's needed to decide whether to refetch it. */
@Serializable
data class SavedMatchReplay(
    val replay: MatchReplay,
    val savedAt: Instant,
    /**
     * Whether the map had finished when this copy was saved; an in-progress copy misses
     * later rounds.
     */
    val isComplete: Boolean,
) {
    fun needsRefresh(mapInProgress: Boolean, now: Instant): Boolean =
        mapInProgress || !isComplete || java.time.Duration.between(savedAt, now).toKotlinDuration() >= maximumAge

    companion object {
        /**
         * A finished map's replay doesn't change, so a saved copy is used as is for an hour;
         * maps still being played always refresh.
         */
        val maximumAge: Duration = 1.hours
    }
}

internal object TolerantPointSerializer : TolerantSerializer<ReplayPoint>(ReplayPoint.serializer())
internal object ReplayScoreSerializer : FallbackSerializer<ReplayScore>(ReplayScore.serializer(), ReplayScore())
internal object ReplayTeamsSerializer : FallbackSerializer<ReplayTeams>(ReplayTeams.serializer(), ReplayTeams())
internal object ReplayPositionsSerializer : LossyListSerializer<ReplayPosition>(ReplayPosition.serializer())
internal object ReplayBuysSerializer : LossyListSerializer<ReplayBuy>(ReplayBuy.serializer())
internal object ReplayEventsSerializer : LossyListSerializer<ReplayEvent>(ReplayEvent.serializer())

internal object ReplayRoundsSerializer : LossyListSerializer<ReplayRound>(ReplayRound.serializer()) {
    override fun deserialize(decoder: Decoder): List<ReplayRound> =
        super.deserialize(decoder).distinctBy { it.number }.sortedBy { it.number }
}

internal object ReplayPositionSerializer : KSerializer<ReplayPosition> {
    @Serializable
    private class Payload(
        @Serializable(with = TextOrEmptySerializer::class) val player: String = "",
        @Serializable(with = LenientIntSerializer::class) val team: Int? = null,
        @Serializable(with = LenientDoubleSerializer::class) val x: Double? = null,
        @Serializable(with = LenientDoubleSerializer::class) val y: Double? = null,
        @Serializable(with = LenientDoubleSerializer::class) val facing: Double? = null,
        @Serializable(with = LenientDoubleSerializer::class) val hp: Double? = null,
    )

    override val descriptor: SerialDescriptor =
        SerialDescriptor("flank.ReplayPosition", Payload.serializer().descriptor)

    override fun deserialize(decoder: Decoder): ReplayPosition {
        val payload = decoder.decodeSerializableValue(Payload.serializer())
        return ReplayPosition(payload.player, payload.team, payload.x, payload.y, payload.facing ?: payload.hp)
    }

    override fun serialize(encoder: Encoder, value: ReplayPosition) = encoder.encodeSerializableValue(
        Payload.serializer(),
        Payload(value.player, value.team, value.x, value.y, value.facing),
    )
}
