package com.chefski.flank.data

import com.chefski.flank.data.api.TransportFailure
import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.api.VlrApiConfiguration
import com.chefski.flank.data.api.VlrApiException
import com.chefski.flank.data.api.imageUrl
import com.chefski.flank.data.api.pageUrl
import com.chefski.flank.data.api.preferredLogo
import com.chefski.flank.data.model.V3MatchQuery
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VlrApiClientTest {
    private val emptyList = """{"api_version": "3", "data": [], "meta": {}}"""

    private suspend fun failure(client: VlrApiClient): VlrApiException? =
        runCatching { client.fetchMatchList(V3MatchQuery.Results) }.exceptionOrNull() as? VlrApiException

    private fun client(host: String, timeout: Long = 20_000, isOnline: (() -> Boolean)? = null) =
        VlrApiClient(VlrApiConfiguration(host, timeout = timeout.milliseconds), OkHttpClient(), isOnline)

    @Test
    fun urlsKeepTheHostsOwnPath() {
        val configuration = VlrApiConfiguration("http://10.0.2.2:8000/api/")
        assertEquals(
            "http://10.0.2.2:8000/api/v2/match/7/logs?game_id=9",
            configuration.url("v2", listOf("match/7/logs"), listOf("game_id" to "9")).toString(),
        )
        assertEquals("http://10.0.2.2:8000/api/v3/news", configuration.url("v3", listOf("news")).toString())
        val error = runCatching { VlrApiConfiguration("not a host").url("v3", listOf("news")) }.exceptionOrNull()
        assertEquals(VlrApiException.InvalidUrl, error)
    }

    @Test
    fun onlyDebugBuildsTalkToAnotherServer() {
        assertEquals("http://10.0.2.2:8000", VlrApiConfiguration.current(" http://10.0.2.2:8000 ", isDebug = true).host)
        assertEquals(VlrApiConfiguration.production, VlrApiConfiguration.current("http://10.0.2.2:8000", isDebug = false))
        assertEquals(VlrApiConfiguration.production, VlrApiConfiguration.current(" ", isDebug = true))
    }

    @Test
    fun repeatedAnswersAreMarkedStale() = runBlocking {
        var isStale = true
        TestServer { response(emptyList, isStale = isStale) }.use { server ->
            assertTrue(server.client.fetchMatchList(V3MatchQuery.Results).isStale)
            isStale = false
            assertFalse(server.client.fetchMatchList(V3MatchQuery.Results).isStale)
        }
    }

    @Test
    fun failedV2RequestsPassOnTheirMessage() = runBlocking {
        TestServer { response("""{"status": "error", "data": null, "message": "No such region"}""") }.use { server ->
            val error = runCatching { server.client.fetchRankings("xx") }.exceptionOrNull()
            assertEquals(VlrApiException.RequestFailed("No such region"), error)
        }
    }

    @Test
    fun transportFailuresSayWhatWentWrong() = runBlocking {
        val closedPort = ServerSocket(0).use { it.localPort }
        val refused = failure(client("http://127.0.0.1:$closedPort"))
        assertEquals(VlrApiException.Transport(TransportFailure.HostUnreachable), refused)
        assertEquals("Couldn’t reach the Flank data service. Try again in a moment.", refused?.message)
        assertEquals(false, refused?.isOffline)

        val offline = failure(client("http://127.0.0.1:$closedPort", isOnline = { false }))
        assertEquals("You’re offline. Check your connection and try again.", offline?.message)
        assertEquals(true, offline?.isOffline)
        assertEquals(true, offline?.isRetryable)

        TestServer {
            MockResponse.Builder().body(emptyList).headersDelay(5, TimeUnit.SECONDS).build()
        }.use { server ->
            val slow = failure(client(server.host, timeout = 200))
            assertEquals("The request timed out. Try again in a moment.", slow?.message)
        }
    }

    @Test
    fun statusMessages() {
        assertEquals("Too many requests. Wait a minute, then try again.", VlrApiException.HttpStatus(429).message)
        assertEquals(
            "The data service is having trouble right now (error 503). Try again shortly.",
            VlrApiException.HttpStatus(503).message,
        )
        assertEquals("The VLR API returned HTTP status 404.", VlrApiException.HttpStatus(404).message)
        assertTrue(VlrApiException.HttpStatus(408).isRetryable)
        assertFalse(VlrApiException.HttpStatus(404).isRetryable)
    }

    @Test
    fun cancellingTheCallerCancelsTheRequest() = runBlocking {
        TestServer {
            MockResponse.Builder().body(emptyList).headersDelay(10, TimeUnit.SECONDS).build()
        }.use { server ->
            val http = OkHttpClient()
            val client = VlrApiClient(VlrApiConfiguration(server.host), http)
            val request = launch { client.fetchMatchList(V3MatchQuery.Results) }
            withTimeout(5_000) { while (server.targets.isEmpty()) delay(5) }
            request.cancelAndJoin()
            withTimeout(2_000) { while (http.dispatcher.runningCallsCount() > 0) delay(5) }
        }
    }

    @Test
    fun vlrLinksBecomeFullUrls() {
        assertEquals("https://www.vlr.gg/team/1", pageUrl("/team/1"))
        assertEquals("https://www.vlr.gg/712826/a-vs-b", pageUrl(" 712826/a-vs-b "))
        assertEquals("https://owcdn.net/a.png", pageUrl("//owcdn.net/a.png"))
        assertEquals("https://x.com/a", pageUrl("https://x.com/a"))
        assertNull(pageUrl(" "))
        assertEquals("https://owcdn.net/a.png", imageUrl("//owcdn.net/a.png"))
        assertNull(imageUrl(null))
        assertEquals("d", preferredLogo("f", "l", "d", isDark = true))
        assertEquals("l", preferredLogo("f", "l", null, isDark = true))
        assertEquals("f", preferredLogo("f", " ", "d", isDark = false))
    }
}
