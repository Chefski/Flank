package com.chefski.flank.profile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.chefski.flank.AppGraph
import com.chefski.flank.LocalGraph
import com.chefski.flank.Phone
import com.chefski.flank.ScreenRule
import com.chefski.flank.capture
import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.nav.Page
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = Phone)
class ProfileLoadingTest {
    @get:Rule val screen = createAndroidComposeRule<ComponentActivity>()

    /** Answers with what is saved in `resources/api`, and remembers what it was asked. */
    private val server = SavedAnswers { path ->
        when {
            "/schedule" in path -> "team_schedule"
            "/stats" in path -> "team_stats"
            "/roster" in path -> "team_roster"
            "/transactions" in path -> "team_transactions"
            "/search" in path -> "search"
            "/player" in path -> if ("q=matches" in path) "player_matches" else "player"
            "/team" in path -> if ("q=matches" in path) "team_matches" else "team"
            else -> null
        }
    }

    private val graph by lazy {
        val host = "http://127.0.0.1:${server.port}"
        // Its client takes the address now, before `capture` saves one that leads nowhere.
        AppGraph(RuntimeEnvironment.getApplication())
            .apply { values.putString("FLANKAPIHost", host) }
            .also { check(it.api.configuration.host == host) }
    }

    @After fun stop() = server.close()

    @Composable
    private fun Connected(content: @Composable () -> Unit) = CompositionLocalProvider(LocalGraph provides graph, content = content)

    private fun ScreenRule.waitFor(text: String) = waitUntil(10_000) { onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `each section of a team loads once, when it is first opened`() {
        screen.capture(
            "team-connected",
            interact = {
                waitFor("Rank 24 · Türkiye")
                assertEquals(0, server.count("/stats"))
                onNodeWithText("Maps").performClick()
                waitFor("637 maps")
                onNodeWithText("Overview").performClick()
                onNodeWithText("Maps").performClick()
                waitForIdle()
            },
        ) { Connected { TeamScreen(Page.Team(1184, "FUT")) } }
        assertEquals(1, server.count("/stats"))
        assertEquals(0, server.count("/roster"))
    }

    @Test
    fun `a favourite takes on the name and logo of its page`() {
        graph.favorites.setFavorite(true, 1184, "FUT", "https://owcdn.net/img/old.png")
        screen.capture("team-favourite", interact = { waitFor("FUT Esports") }) { Connected { TeamScreen(Page.Team(1184, "FUT")) } }
        assertEquals(
            listOf(FavoriteTeam(1184, "FUT Esports", "https://owcdn.net/img/632be99c96c64.png")), graph.favorites.state.value.teams,
        )
    }

    @Test
    fun `a ranked team without an id opens once it is found`() = screen.capture(
        "team-ranked-found",
        interact = {
            // Looking at the screen is what lets the app go on. Only watching the server wouldn't.
            // The saved profile is another team's, which the app turns down; the matches show.
            waitFor("Recent matches")
            assertEquals(1, server.count("id=8326&q=profile"))
        },
    ) { Connected { RankedTeamScreen(Page.RankedTeam("M3 Champions", logo = null, country = null, rank = null)) } }

    @Test
    fun `a ranked team that search doesn't know says so`() = screen.capture(
        "team-ranked", interact = { waitFor("Team not found") },
    ) { Connected { RankedTeamScreen(Page.RankedTeam("Nobody", logo = null, country = null, rank = null)) } }

    @Test
    fun `a player loads`() = screen.capture("player-connected", interact = { waitFor("T1 · Canada") }) {
        Connected { PlayerScreen(Page.Player(9, "TenZ")) }
    }
}

private class SavedAnswers(private val name: (path: String) -> String?) : AutoCloseable {
    private val socket = ServerSocket(0)
    private val paths = CopyOnWriteArrayList<String>()
    val port: Int get() = socket.localPort

    init {
        thread(isDaemon = true) {
            try {
                while (true) {
                    val client = socket.accept()
                    // One that sends nothing for a while must not keep the others waiting.
                    thread(isDaemon = true) { runCatching { answer(client) } }
                }
            } catch (_: SocketException) {
                // The test is over.
            }
        }
    }

    fun count(part: String) = paths.count { part in it }

    private fun answer(client: Socket) = client.use {
        val lines = it.getInputStream().bufferedReader()
        val path = lines.readLine().orEmpty().split(' ').getOrElse(1) { "" }
        // The rest says nothing of interest, but has to be read before answering.
        lines.lineSequence().takeWhile(String::isNotEmpty).count()
        paths += path
        val body = name(path)?.let { file -> javaClass.getResource("/api/$file.json")?.readBytes() }
        val status = if (body == null) "404 Not Found" else "200 OK"
        val head = "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${body?.size ?: 0}\r\nConnection: close\r\n\r\n"
        it.getOutputStream().run {
            write(head.toByteArray())
            if (body != null) write(body)
            flush()
        }
    }

    override fun close() = socket.close()
}
