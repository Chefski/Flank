package com.chefski.flank

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chefski.flank.data.widget.MatchLink
import com.chefski.flank.design.FlankTheme
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalLogos
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.rememberDateReading
import com.chefski.flank.design.rememberMinuteClock
import com.chefski.flank.match.LocalMatchSeeds
import com.chefski.flank.match.MatchSeeds
import com.chefski.flank.nav.FlankShell
import com.chefski.flank.nav.Navigator
import com.chefski.flank.nav.Page
import com.chefski.flank.nav.rememberNavigator

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Before anything asks the API; see "Android" in the README.
        if (BuildConfig.DEBUG) intent.getStringExtra("FLANKAPIHost")?.let(graph.preferences::setApiHostOverride)
        // Once: turning the phone or coming back later starts from the same intent.
        if (savedInstanceState == null) follow(intent)
        setContent { FlankAppContent(graph) { navigator -> FlankShell(navigator, this) } }
    }

    override fun onStart() {
        super.onStart()
        graph.follows.resume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    /** Opens what a widget, a notification or a link asks for. */
    private fun follow(intent: Intent) {
        MatchLink.matchId(intent.dataString)?.let(graph.router::open)
    }
}

/** The app around its screens: colours, dates, pictures and where it is. */
@Composable
fun FlankAppContent(graph: AppGraph, shell: @Composable (Navigator) -> Unit) {
    val now = rememberMinuteClock()
    CompositionLocalProvider(
        LocalGraph provides graph,
        LocalLogos provides graph.logos,
        LocalNow provides now,
        LocalMatchSeeds provides remember { MatchSeeds() },
    ) {
        CompositionLocalProvider(LocalDateReading provides rememberDateReading()) {
            FlankTheme {
                val navigator = rememberNavigator()
                val route by graph.router.pending.collectAsStateWithLifecycle()
                LaunchedEffect(route) { graph.router.take()?.let { navigator.openFromOutside(Page.Match(it.matchId)) } }
                shell(navigator)
            }
        }
    }
}
