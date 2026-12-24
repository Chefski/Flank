package com.chefski.flank.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.widget.Toast
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.ui.graphics.toArgb
import androidx.core.net.toUri
import com.chefski.flank.data.api.pageUrl
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.design.DarkColors
import com.chefski.flank.design.LightColors
import java.time.Duration
import java.time.Instant

/** Opens a page, such as one on VLR.GG, in a browser tab on top of the app. */
fun Context.openWebPage(url: String) {
    val address = pageUrl(url) ?: return
    val dark = CustomTabColorSchemeParams.Builder().setToolbarColor(DarkColors.canvas.toArgb()).build()
    val light = CustomTabColorSchemeParams.Builder().setToolbarColor(LightColors.canvas.toArgb()).build()
    val tab = CustomTabsIntent.Builder()
        .setColorScheme(CustomTabsIntent.COLOR_SCHEME_SYSTEM)
        .setColorSchemeParams(CustomTabsIntent.COLOR_SCHEME_DARK, dark)
        .setColorSchemeParams(CustomTabsIntent.COLOR_SCHEME_LIGHT, light)
        .setShowTitle(true)
        .build()
    start { tab.launchUrl(this, address.toUri()) }
}

/** Opens a stream or video in whatever app the user has for it. */
fun Context.openOutside(url: String) {
    val address = pageUrl(url) ?: return
    start { startActivity(Intent(Intent.ACTION_VIEW, address.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun Context.share(title: String, url: String) {
    val address = pageUrl(url) ?: return
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, title)
        .putExtra(Intent.EXTRA_TEXT, address)
    start { startActivity(Intent.createChooser(send, null)) }
}

/** Opens the calendar app on a new event with the match filled in. The user saves it there. */
fun Context.addToCalendar(match: V3MatchDetail, startsAt: Instant) {
    val teams = match.teams.map { it.name }
    val insert = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, if (teams.size == 2) "${teams[0]} vs ${teams[1]}" else match.event.name)
        .putExtra(CalendarContract.Events.DESCRIPTION, listOfNotNull(match.event.name, pageUrl(match.url)).joinToString("\n"))
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startsAt.toEpochMilli())
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startsAt.plus(Duration.ofHours(2)).toEpochMilli())
    start { startActivity(insert) }
}

private inline fun Context.start(open: () -> Unit) {
    try {
        open()
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No app on this device can open that.", Toast.LENGTH_SHORT).show()
    }
}
