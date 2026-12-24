package com.chefski.flank.data.api

import com.chefski.flank.data.model.MatchReplay
import com.chefski.flank.data.model.MatchReplayEnvelope
import com.chefski.flank.data.model.PlayerStats
import com.chefski.flank.data.model.Rankings
import com.chefski.flank.data.model.RankingsDataModel
import com.chefski.flank.data.model.StatsDataModel
import com.chefski.flank.data.model.V2PlayerProfile
import com.chefski.flank.data.model.V2ProfileCollection
import com.chefski.flank.data.model.V2ProfileMatch
import com.chefski.flank.data.model.V2SearchPayload
import com.chefski.flank.data.model.V2SearchResults
import com.chefski.flank.data.model.V2TeamFixture
import com.chefski.flank.data.model.V2TeamGroupedRoster
import com.chefski.flank.data.model.V2TeamMapStat
import com.chefski.flank.data.model.V2TeamProfile
import com.chefski.flank.data.model.V2TeamTransaction
import com.chefski.flank.data.model.V3EntityMeta
import com.chefski.flank.data.model.V3EventDetail
import com.chefski.flank.data.model.V3EventListQuery
import com.chefski.flank.data.model.V3EventPlayerStats
import com.chefski.flank.data.model.V3EventStatsData
import com.chefski.flank.data.model.V3EventSummary
import com.chefski.flank.data.model.V3Match
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchListMeta
import com.chefski.flank.data.model.V3MatchQuery
import com.chefski.flank.data.model.V3NewsArticle
import com.chefski.flank.data.model.V3NewsSummary
import com.chefski.flank.data.model.V3PageMeta
import com.chefski.flank.data.model.V3Response
import com.chefski.flank.data.model.WidgetMatch
import com.chefski.flank.data.model.WidgetMatchList
import com.chefski.flank.data.model.WidgetMatchResponse
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** An answer, and whether it is news. */
data class ApiAnswer<out Value>(
    val value: Value,
    /**
     * While VLR.GG is down the API repeats its last good answer for up to six hours. Its
     * age is unknown, so it mustn't count as an update.
     */
    val isStale: Boolean = false,
)

/** One page of news. */
data class NewsPage(val articles: List<V3NewsSummary>, val meta: V3PageMeta)

/**
 * The Flank API. Every function throws a [VlrApiException] when it fails, and cancelling its
 * caller cancels the request.
 *
 * @param http Shared with the rest of the app, so connections and the disk cache are too.
 * @param isOnline Tells "you're offline" apart from "the server can't be reached", which
 *   look the same from here. Without it, a host that can't be found counts as offline.
 */
class VlrApiClient(
    val configuration: VlrApiConfiguration,
    http: OkHttpClient,
    private val isOnline: (() -> Boolean)? = null,
    private val decodingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    // The API often answers only once VLR.GG has, so every wait gets the whole time.
    private val http = configuration.timeout.inWholeMilliseconds.let { timeout ->
        http.newBuilder()
            .callTimeout(timeout, TimeUnit.MILLISECONDS)
            .connectTimeout(timeout, TimeUnit.MILLISECONDS)
            .readTimeout(timeout, TimeUnit.MILLISECONDS)
            .writeTimeout(timeout, TimeUnit.MILLISECONDS)
            .build()
    }

    // Matches

    /**
     * @param page Only [V3MatchQuery.Results] and [V3MatchQuery.UpcomingExtended] have pages
     *   after the first. One page per request: the API waits between the pages of a longer
     *   range.
     */
    suspend fun fetchMatchList(query: V3MatchQuery, page: Int = 1): ApiAnswer<List<V3Match>> {
        val parameters = buildList {
            add("q" to query.rawValue)
            if (page > 1) {
                add("from_page" to page.toString())
                add("to_page" to page.toString())
            }
        }
        val answer = v3<V3Response<List<V3Match>, V3MatchListMeta>>(listOf("matches"), parameters)
        return ApiAnswer(answer.value.data, answer.isStale)
    }

    /**
     * The match page. [light] skips the per-map performance and economy tabs, which costs the
     * API about one vlr.gg request instead of up to 11; use it when only the teams, logos,
     * status or start time are needed. Older servers ignore the flag and send the full detail.
     */
    suspend fun fetchMatchDetail(id: Int, light: Boolean = false): ApiAnswer<V3MatchDetail> {
        val parameters = if (light) listOf("light" to "true") else emptyList()
        val answer = v3<V3Response<V3MatchDetail, V3EntityMeta>>(listOf("matches", "$id"), parameters)
        val body = answer.value
        if (body.data.id != id || body.meta.id != id) throw VlrApiException.InvalidResponse
        return ApiAnswer(body.data, answer.isStale)
    }

    /** The replay of one map, or null when the API has none for it. */
    suspend fun fetchMatchReplay(matchId: Int, gameId: Int): MatchReplay? =
        v2<MatchReplayEnvelope>("match/$matchId/logs", listOf("game_id" to "$gameId")).segments.firstOrNull()

    /**
     * A match list with only what widgets show, straight from the server.
     *
     * Gives up early: the system allows a widget little time to refresh.
     */
    suspend fun fetchWidgetMatches(list: WidgetMatchList): ApiAnswer<List<WidgetMatch>> {
        val url = configuration.url(configuration.v3Path, listOf("matches"), listOf("q" to list.rawValue))
        val answer = get(url, serializer<WidgetMatchResponse>(), timeout = 8.seconds, skipsCache = true)
        return ApiAnswer(answer.value.data, answer.isStale)
    }

    // Events

    suspend fun fetchEvents(query: V3EventListQuery, page: Int = 1): List<V3EventSummary> {
        val body = v3<V3Response<List<V3EventSummary>, V3PageMeta>>(
            listOf("events"),
            listOf("q" to query.rawValue, "page" to "$page"),
        ).value
        if (body.meta.page != page) throw VlrApiException.InvalidResponse
        return body.data
    }

    /**
     * The event's overview. Without a [stage] slug VLR.GG picks the active stage, which comes
     * back as `activeStage`; groups, tables and brackets belong to that stage.
     */
    suspend fun fetchEventDetail(id: Int, stage: String? = null): V3EventDetail {
        val body = v3<V3Response<V3EventDetail, V3EntityMeta>>(
            listOf("events", "$id"),
            listOfNotNull(stage?.let { "stage" to it }),
        ).value
        if (body.data.id != id || body.meta.id != id) throw VlrApiException.InvalidResponse
        return body.data
    }

    suspend fun fetchEventMatches(id: Int): List<V3Match> {
        val body = v3<V3Response<List<V3Match>, V3MatchListMeta>>(listOf("events", "$id", "matches")).value
        if (body.meta.eventId != null && body.meta.eventId != id) throw VlrApiException.InvalidResponse
        return body.data
    }

    suspend fun fetchEventStats(id: Int): List<V3EventPlayerStats> {
        val body = v3<V3Response<V3EventStatsData, V3EntityMeta>>(listOf("events", "$id", "stats")).value
        if (body.meta.id != id) throw VlrApiException.InvalidResponse
        return body.data.players
    }

    // News

    suspend fun fetchNews(page: Int = 1): NewsPage {
        val body = v3<V3Response<List<V3NewsSummary>, V3PageMeta>>(listOf("news"), listOf("page" to "$page")).value
        if (body.meta.page != page) throw VlrApiException.InvalidResponse
        return NewsPage(body.data, body.meta)
    }

    suspend fun fetchNewsArticle(id: Int): V3NewsArticle {
        val body = v3<V3Response<V3NewsArticle, V3EntityMeta>>(listOf("news", "$id")).value
        if (body.data.id != id || body.meta.id != id) throw VlrApiException.InvalidResponse
        return body.data
    }

    // Rankings and stats

    suspend fun fetchRankings(region: String): List<Rankings> =
        v2<RankingsDataModel>("rankings", listOf("region" to region)).segments

    suspend fun fetchStats(region: String, timespan: String): List<PlayerStats> =
        v2<StatsDataModel>("stats", listOf("region" to region, "timespan" to timespan)).segments

    // Search

    /** VLR.GG search ignores case, so every spelling shares the API's cached answer. */
    suspend fun search(query: String): V2SearchResults =
        v2<V2SearchPayload>("search", listOf("q" to query.trim().lowercase())).segments.results

    // Teams

    suspend fun fetchTeamProfile(id: Int): V2TeamProfile? {
        val profile = segments<V2TeamProfile>("team", listOf("id" to "$id", "q" to "profile")).firstOrNull()
        if (profile != null && profile.id.toIntOrNull() != id) throw VlrApiException.InvalidResponse
        return profile
    }

    suspend fun fetchTeamMatches(id: Int): List<V2ProfileMatch> =
        segments("team", listOf("id" to "$id", "q" to "matches", "page" to "1"))

    suspend fun fetchTeamSchedule(id: Int): List<V2TeamFixture> = segments("team/$id/schedule")

    /** @param dateStart `yyyy-MM-dd`, or null for the whole history. */
    suspend fun fetchTeamMapStats(id: Int, dateStart: String? = null): List<V2TeamMapStat> =
        segments("team/$id/stats", listOfNotNull(dateStart?.let { "date_start" to it }))

    suspend fun fetchTeamRoster(id: Int): V2TeamGroupedRoster? =
        segments<V2TeamGroupedRoster>("team/$id/roster").firstOrNull()

    suspend fun fetchTeamTransactions(id: Int): List<V2TeamTransaction> = segments("team/$id/transactions")

    // Players

    suspend fun fetchPlayerProfile(id: Int): V2PlayerProfile? {
        val parameters = listOf("id" to "$id", "q" to "profile", "timespan" to "90d")
        val profile = segments<V2PlayerProfile>("player", parameters).firstOrNull()
        if (profile != null && profile.id.toIntOrNull() != id) throw VlrApiException.InvalidResponse
        return profile
    }

    suspend fun fetchPlayerMatches(id: Int): List<V2ProfileMatch> =
        segments("player", listOf("id" to "$id", "q" to "matches", "page" to "1"))

    // Requests

    private suspend inline fun <reified Body> v3(
        path: List<String>,
        query: List<Pair<String, String>> = emptyList(),
    ): ApiAnswer<Body> = get(configuration.url(configuration.v3Path, path, query), serializer<Body>())

    private suspend inline fun <reified Segment> segments(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
    ): List<Segment> = v2<V2ProfileCollection<Segment>>(path, query).segments

    private suspend inline fun <reified Data : Any> v2(
        path: String,
        query: List<Pair<String, String>> = emptyList(),
    ): Data {
        val url = configuration.url(configuration.v2Path, listOf(path), query)
        val body = get(url, serializer<V2Response<Data>>()).value
        if (body.status != "success") throw VlrApiException.RequestFailed(body.message)
        return body.data ?: throw VlrApiException.undecodable(isMissing = true)
    }

    private suspend fun <Body> get(
        url: HttpUrl,
        serializer: KSerializer<Body>,
        timeout: Duration? = null,
        skipsCache: Boolean = false,
    ): ApiAnswer<Body> {
        val request = Request.Builder().url(url).header("Accept", "application/json")
        if (skipsCache) request.cacheControl(CacheControl.FORCE_NETWORK)
        val call = http.newCall(request.build())
        if (timeout != null) call.timeout().timeout(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)

        val answer = try {
            call.await()
        } catch (error: IOException) {
            // A cancelled call fails with an ordinary error.
            currentCoroutineContext().ensureActive()
            throw VlrApiException.Transport(failure(error))
        }
        if (answer.statusCode !in 200..299) throw VlrApiException.HttpStatus(answer.statusCode)

        return withContext(decodingDispatcher) {
            try {
                ApiAnswer(FlankJson.decodeFromString(serializer, answer.body), answer.isStale)
            } catch (error: IllegalArgumentException) {
                // A SerializationException is one of these.
                throw VlrApiException.undecodable(error)
            }
        }
    }

    private fun failure(error: IOException): TransportFailure = when {
        isOnline?.invoke() == false -> TransportFailure.Offline
        error is UnknownHostException ->
            if (isOnline == null) TransportFailure.Offline else TransportFailure.HostUnreachable
        error is ConnectException || error is NoRouteToHostException -> TransportFailure.HostUnreachable
        error is InterruptedIOException -> TransportFailure.TimedOut
        error is SocketException -> TransportFailure.ConnectionLost
        else -> TransportFailure.Other
    }
}

@Serializable
private class V2Response<Data>(
    val status: String,
    // Left out when `status` says that the request failed.
    val data: Data? = null,
    val message: String? = null,
)

private class RawAnswer(val statusCode: Int, val isStale: Boolean, val body: String)

private const val STALE_HEADER = "X-Data-Stale"

/** Reads the whole answer on OkHttp's own thread. */
private suspend fun Call.await(): RawAnswer = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) {
            val answer = try {
                response.use { RawAnswer(it.code, it.header(STALE_HEADER) == "1", it.body.string()) }
            } catch (error: IOException) {
                continuation.resumeWithException(error)
                return
            }
            continuation.resume(answer)
        }
    })
}
