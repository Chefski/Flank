package com.chefski.flank.design

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.chefski.flank.data.facts.FlankDates
import com.chefski.flank.data.facts.inEnglish
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.delay

/** How the user reads dates and times. */
@Immutable
data class DateReading(val locale: Locale, val zone: ZoneId, val is24Hour: Boolean)

val LocalDateReading = compositionLocalOf { DateReading(Locale.getDefault().inEnglish, ZoneId.systemDefault(), true) }

/** The time, changing with every minute. Shared, so that a list of matches wakes up once. */
val LocalNow = staticCompositionLocalOf<State<Instant>> { mutableStateOf(Instant.now()) }

@Composable
@ReadOnlyComposable
private fun readsHow24() = DateFormat.is24HourFormat(LocalContext.current)

@Composable
fun rememberDateReading(): DateReading {
    // Read again whenever the app comes back, as both can be changed in the system's settings.
    val configuration = LocalConfiguration.current
    val locale = configuration.locales[0].inEnglish
    val is24Hour = readsHow24()
    val zone = LocalNow.current.value.let { ZoneId.systemDefault() }
    return remember(locale, is24Hour, zone) { DateReading(locale, zone, is24Hour) }
}

@Composable
fun rememberMinuteClock(): State<Instant> {
    val now = remember { mutableStateOf(Instant.now()) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now.value = Instant.now()
                delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
    }
    return now
}

/** "18:30" or "6:30 PM", as the user has it. */
fun DateReading.time(instant: Instant): String = FlankDates.time(instant, zone, locale, is24Hour)

/** "20 Dec 2026", in the user's own order. */
fun DateReading.day(date: LocalDate): String = FlankDates.shortFullDay(date, locale)
fun DateReading.day(instant: Instant): String = day(instant.atZone(zone).toLocalDate())
