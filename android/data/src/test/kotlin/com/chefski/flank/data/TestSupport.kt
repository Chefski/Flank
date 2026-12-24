package com.chefski.flank.data

import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.api.VlrApiConfiguration
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient

inline fun <reified Value> decode(json: String): Value = FlankJson.decodeFromString(json)

fun fixture(name: String): String =
    checkNotNull(object {}.javaClass.getResource("/fixtures/$name.json")) { "No fixture $name" }.readText()

fun date(year: Int, month: Int, day: Int, zone: ZoneId = ZoneOffset.UTC, hour: Int = 0, minute: Int = 0): Instant =
    LocalDate.of(year, month, day).atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant()

/** A clock that only moves when told to. */
class TestClock(@Volatile var now: Instant, private val zone: ZoneId = ZoneOffset.UTC) : Clock() {
    override fun getZone(): ZoneId = zone
    override fun withZone(zone: ZoneId): Clock = TestClock(now, zone)
    override fun instant(): Instant = now

    fun advance(seconds: Long) {
        now += Duration.ofSeconds(seconds)
    }
}

/** A server that answers with [respond] and remembers what it was asked. */
class TestServer(private val respond: (RecordedRequest) -> MockResponse) : AutoCloseable {
    /** Paths with their queries, "/v3/matches?q=results". */
    val targets = CopyOnWriteArrayList<String>()

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                targets += request.target
                return respond(request)
            }
        }
        start()
    }

    val host: String get() = server.url("/").toString()

    val client = VlrApiClient(VlrApiConfiguration(host), OkHttpClient())

    override fun close() = server.close()
}

fun response(body: String = "", code: Int = 200, isStale: Boolean = false): MockResponse =
    MockResponse.Builder().code(code).body(body).apply { if (isStale) addHeader("X-Data-Stale", "1") }.build()
