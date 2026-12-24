package com.chefski.flank.widgets

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider as dayNight
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.chefski.flank.BuildConfig
import com.chefski.flank.MainActivity
import com.chefski.flank.data.facts.inEnglish
import com.chefski.flank.data.model.V3Image
import com.chefski.flank.data.model.WidgetMatch
import com.chefski.flank.data.model.WidgetMatchList
import com.chefski.flank.data.widget.MatchLink
import com.chefski.flank.data.widget.MatchWidgetEntry
import com.chefski.flank.data.widget.WidgetMatchStart
import com.chefski.flank.design.DarkColors
import com.chefski.flank.design.LightColors
import com.chefski.flank.graph
import com.chefski.flank.platform.loadLogo
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.dropWhile

/** The next match to start, with favourite teams first. */
class NextMatchWidget : MatchWidget(showsLive = false)

/** Scores of live matches, with favourite teams first. */
class LiveScoresWidget : MatchWidget(showsLive = true)

class NextMatchReceiver : MatchWidgetReceiver() {
    override val glanceAppWidget = NextMatchWidget()
}

class LiveScoresReceiver : MatchWidgetReceiver() {
    override val glanceAppWidget = LiveScoresWidget()
}

abstract class MatchWidgetReceiver : GlanceAppWidgetReceiver() {
    /** A new widget, a restart, or the system's own half-hourly round. */
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        WidgetUpdates.refreshNow(context)
    }
}

private val Small = DpSize(110.dp, 110.dp)
private val Wide = DpSize(250.dp, 110.dp)
private val Large = DpSize(250.dp, 250.dp)

abstract class MatchWidget(private val showsLive: Boolean) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(Small, Wide, Large))
    override val previewSizeMode = SizeMode.Responsive(setOf(if (showsLive) Wide else Small))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val edition = context.graph.widgets.edition
        val drawn = edition.value
        val first = content(context)
        provideContent {
            val content by produceState(first) {
                edition.dropWhile { it == drawn }.collect { value = content(context) }
            }
            MatchWidgetContent(content.entry, content.logos, content.hidesScores)
        }
    }

    private class Content(val entry: MatchWidgetEntry, val logos: Map<String, Bitmap>, val hidesScores: Boolean)

    private suspend fun content(context: Context): Content {
        val graph = context.graph
        val now = Instant.now()
        val favorites = graph.favorites.state.value.teams
        val entry = MatchWidgetEntry.of(
            now,
            live = if (showsLive) graph.widgets.store.snapshot(WidgetMatchList.Live) else null,
            upcoming = graph.widgets.store.upcoming(favorites, now),
            favorites,
            liveLimit = 5,
        )
        val logos = (entry.live + listOfNotNull(entry.next)).flatMap { it.teams }.mapNotNull { it.logo(isDark = false) }.distinct()
            .mapNotNull { url -> loadLogo(context, graph.images, url)?.let { url to it } }.toMap()
        return Content(entry, logos, graph.spoilers.state.value.isOn)
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { MatchWidgetContent(sampleEntry(showsLive), emptyMap(), hidesScores = false) }
    }
}

private fun sampleEntry(showsLive: Boolean): MatchWidgetEntry {
    val now = Instant.now()
    fun match(first: String, second: String, one: Int?, two: Int?) = WidgetMatch(
        id = 0,
        event = WidgetMatch.Event("Masters London", "Playoffs"),
        teams = listOf(WidgetMatch.Team(name = first, score = one, image = V3Image.Empty), WidgetMatch.Team(name = second, score = two, image = V3Image.Empty)),
    )
    return if (showsLive) {
        MatchWidgetEntry(now, live = listOf(match("Fnatic", "Sentinels", 1, 1), match("Paper Rex", "LOUD", 0, 1)), updatedAt = now)
    } else {
        MatchWidgetEntry(now, next = match("Fnatic", "Sentinels", null, null), nextStart = WidgetMatchStart.Exact(now + Duration.ofHours(2)), updatedAt = now)
    }
}

// MARK: Content

private object Ink {
    val main = dayNight(LightColors.ink, DarkColors.ink)
    val soft = dayNight(LightColors.inkSoft, DarkColors.inkSoft)
    val live = dayNight(LightColors.live, DarkColors.live)
    val canvas = dayNight(LightColors.canvas, DarkColors.canvas)
    /** White in dark mode too: these are the logos for light surfaces. */
    val plate = dayNight(LightColors.surface, LightColors.canvas)
    val onPlate = dayNight(LightColors.inkSoft, LightColors.inkSoft)
}

private fun text(size: Int, weight: FontWeight = FontWeight.Normal, color: ColorProvider = Ink.main, align: TextAlign = TextAlign.Start) =
    TextStyle(color, size.sp, weight, textAlign = align)

@Composable
private fun MatchWidgetContent(entry: MatchWidgetEntry, logos: Map<String, Bitmap>, hidesScores: Boolean) {
    val size = LocalSize.current
    val isSmall = size.width < Wide.width
    val isLarge = size.height >= Large.height
    // The one match a tap opens. Bigger widgets link each live match separately.
    val only = if (entry.live.isEmpty()) entry.next else entry.live.first().takeIf { entry.live.size == 1 || isSmall }
    val next = entry.next
    GlanceTheme {
        Column(
            GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .background(Ink.canvas)
                .cornerRadius(android.R.dimen.system_app_widget_background_radius)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .clickable(opens(only)),
        ) {
            Header(entry)
            Column(GlanceModifier.defaultWeight().fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                when {
                    only != null && entry.live.isNotEmpty() -> {
                        Teams(only, logos, showsScore = !hidesScores)
                        EventLine(only)
                    }
                    entry.live.isNotEmpty() -> entry.live.take(if (isLarge) 5 else 2).forEachIndexed { index, match ->
                        if (index > 0) Spacer(GlanceModifier.height(if (isLarge) 12.dp else 8.dp))
                        LiveRow(match, logos, showsScore = !hidesScores, showsEvent = isLarge)
                    }
                    next != null -> {
                        Teams(next, logos, showsScore = false)
                        Spacer(GlanceModifier.height(4.dp))
                        Start(entry)
                        if (!isSmall) EventLine(next)
                    }
                    else -> Text(
                        if (entry.hasUpcomingList) "No matches scheduled" else "Couldn’t load matches. Open Flank to try again.",
                        style = text(13, color = Ink.soft),
                    )
                }
            }
            Updated(entry)
        }
    }
}

private fun opens(match: WidgetMatch?) = actionStartActivity(
    Intent(Intent.ACTION_VIEW).setClassName(PackageName, MainActivity::class.java.name).apply {
        if (match != null && match.id > 0) data = MatchLink.url(match.id).toUri()
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    },
)

private val PackageName = BuildConfig.APPLICATION_ID

@Composable
private fun Header(entry: MatchWidgetEntry) {
    if (entry.live.isEmpty()) {
        Text(if (entry.isNothingLive) "Nothing live · Next" else "Next match", style = text(12, FontWeight.Medium, Ink.soft), maxLines = 1)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(GlanceModifier.size(6.dp).cornerRadius(3.dp).background(Ink.live)) {}
        Spacer(GlanceModifier.width(5.dp))
        Text("Live", style = text(12, FontWeight.Medium, Ink.live), maxLines = 1)
    }
}

/** Both teams of the widget's only match, one under the other. */
@Composable
private fun Teams(match: WidgetMatch, logos: Map<String, Bitmap>, showsScore: Boolean) {
    Column(GlanceModifier.fillMaxWidth()) {
        listOf(match.firstTeam, match.secondTeam).forEachIndexed { index, team ->
            if (index > 0) Spacer(GlanceModifier.height(6.dp))
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TeamLogo(team, logos, 28.dp)
                Spacer(GlanceModifier.width(8.dp))
                Text(team?.displayName ?: "TBD", GlanceModifier.defaultWeight(), text(15, FontWeight.Bold), maxLines = 1)
                if (showsScore) Text(team?.score?.toString() ?: "–", style = text(20, FontWeight.Bold))
            }
        }
    }
}

/** One live match on a single line. */
@Composable
private fun LiveRow(match: WidgetMatch, logos: Map<String, Bitmap>, showsScore: Boolean, showsEvent: Boolean) {
    Column(GlanceModifier.fillMaxWidth().clickable(opens(match))) {
        if (showsEvent) EventLine(match)
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TeamLogo(match.firstTeam, logos, 26.dp)
            Spacer(GlanceModifier.width(6.dp))
            Text(match.firstTeam?.displayName ?: "TBD", GlanceModifier.defaultWeight(), text(13, FontWeight.Medium), maxLines = 1)
            Text(
                if (showsScore) "${match.firstTeam?.score ?: "–"} – ${match.secondTeam?.score ?: "–"}" else "vs",
                GlanceModifier.padding(horizontal = 6.dp),
                text(17, FontWeight.Bold),
            )
            Text(
                match.secondTeam?.displayName ?: "TBD", GlanceModifier.defaultWeight(),
                text(13, FontWeight.Medium, align = TextAlign.End), maxLines = 1,
            )
            Spacer(GlanceModifier.width(6.dp))
            TeamLogo(match.secondTeam, logos, 26.dp)
        }
    }
}

@Composable
private fun EventLine(match: WidgetMatch) {
    val name = match.event?.name.orEmpty()
    if (name.isEmpty()) return
    Text(listOfNotNull(name, match.event?.stage).joinToString(" · "), GlanceModifier.padding(top = 4.dp), text(12, color = Ink.soft), maxLines = 1)
}

@Composable
private fun Start(entry: MatchWidgetEntry) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0].inEnglish
    Text(entry.nextStart.text(entry.date, ZoneId.systemDefault(), locale, DateFormat.is24HourFormat(context)), style = text(14, FontWeight.Bold), maxLines = 1)
}

/** Always says how old the data is: the system decides when a widget refreshes. */
@Composable
private fun Updated(entry: MatchWidgetEntry) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0].inEnglish
    val updated = entry.updatedText(ZoneId.systemDefault(), locale, DateFormat.is24HourFormat(context)) ?: return
    Text(updated, style = text(11, color = Ink.soft), maxLines = 1)
}

@Composable
private fun TeamLogo(team: WidgetMatch.Team?, logos: Map<String, Bitmap>, size: Dp) {
    val logo = team?.logo(isDark = false)?.let(logos::get)
    Box(
        GlanceModifier.size(size).cornerRadius(size / 2).background(Ink.plate).semantics { contentDescription = "" },
        contentAlignment = Alignment.Center,
    ) {
        if (logo != null) {
            Image(ImageProvider(logo), null, GlanceModifier.size(size * 0.66f))
        } else {
            val initial = team?.displayName?.takeUnless { it == "TBD" }?.firstOrNull()?.uppercase() ?: "?"
            Text(initial, style = text((size.value * 0.42f).toInt(), FontWeight.Bold, Ink.onPlate))
        }
    }
}
