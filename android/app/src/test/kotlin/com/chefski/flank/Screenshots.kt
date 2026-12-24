package com.chefski.flank

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.test.FakeImageLoaderEngine
import coil3.test.default
import com.chefski.flank.data.api.FlankJson
import com.chefski.flank.design.DateReading
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankTheme
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.LocalPane
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.LocalWindowLayout
import com.chefski.flank.design.Pane
import com.chefski.flank.design.WindowLayout
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.robolectric.RuntimeEnvironment

typealias ScreenRule = AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

/** A phone in the shape of most. Pass to `@Config(qualifiers = …)`. */
const val Phone = "w412dp-h915dp-420dpi"
/** The inner display of a Pixel Fold. */
const val OpenFold = "w852dp-h883dp-390dpi"

/**
 * Draws a screen as the app would and saves a picture of it, trays included, to
 * `build/outputs/roborazzi/<name>.png`. Animations are off, so it is the settled state.
 *
 * @param now The time on the app's clock.
 * @param interact Runs once it is drawn, such as to tap something before the picture is taken.
 */
@OptIn(ExperimentalRoborazziApi::class)
fun ScreenRule.capture(
    name: String,
    isDark: Boolean = true,
    fontScale: Float = 1f,
    now: String = "2026-12-23T18:00:00Z",
    interact: ScreenRule.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    val app = RuntimeEnvironment.getApplication()
    val display = app.resources.configuration
    // Nothing in a test leaves this machine: pictures are plain squares, and the API can't be reached.
    SingletonImageLoader.setUnsafe(
        ImageLoader.Builder(app).components { add(FakeImageLoaderEngine.Builder().default(ColorImage(0xFF7A5CFF.toInt(), 200, 200)).build()) }.build(),
    )
    val graph = AppGraph(app).apply { values.putString("FLANKAPIHost", "http://127.0.0.1:9") }
    setContent {
        CompositionLocalProvider(
            LocalGraph provides graph,
            LocalDateReading provides DateReading(Locale.UK, ZoneId.of("Europe/London"), is24Hour = true),
            LocalNow provides remember { mutableStateOf(Instant.parse(now)) },
        ) { FlankTheme(isDark) {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotion provides true,
                LocalDensity provides Density(density.density, fontScale),
                LocalWindowLayout provides WindowLayout.of(display.screenWidthDp.dp, display.screenHeightDp.dp, null),
                LocalPane provides Pane(0.dp, display.screenWidthDp.dp, isList = false),
            ) {
                Box(Modifier.fillMaxSize().background(Flank.colors.canvas)) { content() }
            }
        } }
    }
    waitForIdle()
    interact()
    waitForIdle()
    captureScreenRoboImage("build/outputs/roborazzi/$name.png")
}

/** A saved answer of the API, from `src/test/resources/api/<name>.json`. */
inline fun <reified Value> apiAnswer(name: String): Value {
    val text = checkNotNull(object {}.javaClass.getResource("/api/$name.json")) { "No $name.json" }.readText()
    return FlankJson.decodeFromString(text)
}
