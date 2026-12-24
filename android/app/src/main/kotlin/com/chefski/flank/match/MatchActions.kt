package com.chefski.flank.match

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chefski.flank.LocalGraph
import com.chefski.flank.R
import com.chefski.flank.data.facts.SpoilerFreeVods
import com.chefski.flank.data.facts.StreamProvider
import com.chefski.flank.data.facts.description
import com.chefski.flank.data.model.V3MatchDetail
import com.chefski.flank.data.model.V3MatchStatus
import com.chefski.flank.data.model.V3Stream
import com.chefski.flank.data.model.V3Vod
import com.chefski.flank.design.Flank
import com.chefski.flank.design.FlankIcon
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.LocalDateReading
import com.chefski.flank.design.LocalNow
import com.chefski.flank.design.Notice
import com.chefski.flank.design.PillButton
import com.chefski.flank.design.Press
import com.chefski.flank.design.Tray
import com.chefski.flank.design.TraySteps
import com.chefski.flank.design.Type
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.platform.addToCalendar
import com.chefski.flank.platform.openNotificationSettings
import com.chefski.flank.platform.openOutside

/**
 * The one or two things worth doing about a match now, right under its card: watch it, follow
 * its score in a notification, or put it in the calendar.
 *
 * @param isStale Whether [detail] is a saved copy, which is no start for following a score.
 */
@Composable
internal fun MatchActions(detail: V3MatchDetail, isStale: Boolean) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val now = LocalNow.current.value
    val followed by graph.follows.followed.collectAsStateWithLifecycle()
    val isFollowing = detail.id in followed
    val canFollow = !isStale && graph.follows.canFollow(detail, now)
    val startsAt = detail.startsAt
    // Only worth adding before the match starts. Following takes its place in the last hour,
    // when a calendar has little to add.
    val showsCalendar = detail.status != V3MatchStatus.Live && detail.status != V3MatchStatus.Completed && !canFollow &&
        startsAt != null && startsAt > now
    val hasVideos = detail.streams.isNotEmpty() || detail.vods.isNotEmpty()
    if (!showsCalendar && !hasVideos && !isFollowing && !canFollow) return

    var isWatching by remember { mutableStateOf(false) }
    var isRefused by remember { mutableStateOf(false) }
    val askToNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isAllowed ->
        if (isAllowed) graph.follows.follow(detail) else isRefused = true
    }

    val actions: List<@Composable (Modifier) -> Unit> = buildList {
        if (showsCalendar) add { PillButton("Add to calendar", it) { context.addToCalendar(detail, startsAt) } }
        if (hasVideos) {
            val title = if (detail.status == V3MatchStatus.Completed && detail.vods.isNotEmpty()) "Watch VODs" else "Watch"
            add { PillButton(title, it, isQuiet = detail.status != V3MatchStatus.Live) { isWatching = true } }
        }
        if (isFollowing || canFollow) add {
            PillButton(if (isFollowing) "Following" else "Follow live", it, isQuiet = true) {
                when {
                    isFollowing -> graph.follows.unfollow(detail.id)
                    graph.follows.isAllowed() -> graph.follows.follow(detail)
                    Build.VERSION.SDK_INT >= 33 -> askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else -> isRefused = true
                }
            }
        }
    }
    if (Flank.isLargeText) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { for (action in actions) action(Modifier) }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (action in actions) action(Modifier.weight(1f)) }
    }

    Tray(isRefused, "Notifications are off", { isRefused = false }) {
        Text(
            "Following a match keeps its score in a notification. Allow notifications for Flank to see it.",
            Modifier.padding(bottom = 20.dp),
            style = Type.callout,
            color = Flank.colors.inkSoft,
        )
        PillButton("Open settings") {
            isRefused = false
            context.openNotificationSettings()
        }
    }

    val spoilers by graph.spoilers.state.collectAsStateWithLifecycle()
    Tray(isWatching, "Watch", { isWatching = false }) {
        val isHidden = spoilers.hidesResult(detail.id, detail.status)
        WatchList(
            detail.streams,
            if (isHidden) SpoilerFreeVods.safe(detail) else detail.vods,
            mayHideVods = isHidden && detail.vods.isNotEmpty() && SpoilerFreeVods.mayHideSome(detail.format),
        )
    }
}

// MARK: Watch

/**
 * Videos and streams. A big event has dozens of streams, so past a handful they sit behind one
 * row per site.
 *
 * @param mayHideVods Videos of later maps are left out, as they would say how long the series went.
 */
@Composable
private fun WatchList(streams: List<V3Stream>, vods: List<V3Vod>, mayHideVods: Boolean) {
    val groups = remember(streams) { StreamProvider.groups(streams) }
    var opened by remember { mutableStateOf<StreamProvider?>(null) }
    TraySteps(
        step = opened,
        title = { it.title },
        onBack = { opened = null },
        root = {
            if (vods.isNotEmpty()) {
                if (streams.isNotEmpty()) WatchHeading("Videos")
                for (vod in vods) VideoRow(vod.url, vod.name, vod.description, vod.platform)
            }
            if (mayHideVods) {
                Notice("Later maps are listed once you show the result.", Modifier.padding(vertical = 10.dp), icon = R.drawable.ic_hidden)
            }
            if (streams.isNotEmpty() && (vods.isNotEmpty() || mayHideVods)) WatchHeading("Streams", Modifier.padding(top = 12.dp))
            if (streams.size <= 6 || groups.size == 1) {
                for (stream in groups.flatMap { it.second }) StreamRow(stream)
            } else {
                for ((provider, group) in groups) {
                    ListRow(
                        provider.title,
                        Modifier.pressable(Press.Row) { opened = provider },
                        leading = { ProviderIcon(provider) },
                        trailing = { Text("${group.size}", color = Flank.colors.inkSoft) },
                    )
                }
            }
        },
    ) { provider -> for (stream in groups.firstOrNull { it.first == provider }?.second.orEmpty()) StreamRow(stream) }
}

@Composable
private fun WatchHeading(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier.padding(vertical = 4.dp).semantics { heading() }, style = Type.subheadline.medium, color = Flank.colors.inkSoft)
}

@Composable
private fun StreamRow(stream: V3Stream) {
    VideoRow(stream.url, stream.name, stream.description(LocalDateReading.current.locale), stream.platform)
}

@Composable
private fun VideoRow(url: String, title: String, subtitle: String?, platform: String?) {
    val context = LocalContext.current
    ListRow(
        title,
        Modifier.fillMaxWidth().pressable(Press.Row, label = "Open outside Flank") { context.openOutside(url) },
        subtitle = subtitle,
        leading = { ProviderIcon(StreamProvider.of(platform)) },
    )
}

@Composable
private fun ProviderIcon(provider: StreamProvider) {
    val logo = when (provider) {
        StreamProvider.Twitch -> R.drawable.logo_twitch
        StreamProvider.YouTube -> R.drawable.logo_youtube
        StreamProvider.Other -> null
    }
    Box(Modifier.size(44.dp).background(Flank.controlFill, CircleShape).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        if (logo != null) {
            Image(painterResource(logo), null, Modifier.size(24.dp))
        } else {
            FlankIcon(R.drawable.ic_play, color = Flank.colors.inkSoft)
        }
    }
}

