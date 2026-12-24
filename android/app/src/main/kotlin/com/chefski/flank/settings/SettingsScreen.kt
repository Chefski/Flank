package com.chefski.flank.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chefski.flank.BuildConfig
import com.chefski.flank.LocalGraph
import com.chefski.flank.R
import com.chefski.flank.data.model.FavoriteTeam
import com.chefski.flank.data.model.HomeMatchList
import com.chefski.flank.data.model.RankingsRegion
import com.chefski.flank.data.reminders.MatchReminderLeadTime
import com.chefski.flank.design.CircleIconButton
import com.chefski.flank.design.DetailScreen
import com.chefski.flank.design.EmptyState
import com.chefski.flank.design.Flank
import com.chefski.flank.design.Illustration
import com.chefski.flank.design.ListRow
import com.chefski.flank.design.LocalReduceMotion
import com.chefski.flank.design.LogoMark
import com.chefski.flank.design.Motion
import com.chefski.flank.design.Notice
import com.chefski.flank.design.OptionRow
import com.chefski.flank.design.Press
import com.chefski.flank.design.SectionTitle
import com.chefski.flank.design.SmallPillButton
import com.chefski.flank.design.Space
import com.chefski.flank.design.SurfaceCard
import com.chefski.flank.design.SwitchRow
import com.chefski.flank.design.Tray
import com.chefski.flank.design.Type
import com.chefski.flank.design.ValueRow
import com.chefski.flank.design.bold
import com.chefski.flank.design.gutter
import com.chefski.flank.design.medium
import com.chefski.flank.design.pressable
import com.chefski.flank.nav.LocalOpen
import com.chefski.flank.nav.Page
import com.chefski.flank.platform.openExactAlarmSettings
import com.chefski.flank.platform.openNotificationSettings
import com.chefski.flank.platform.openWebPage

private const val Email = "patryk@chef.ski"
private const val Terms = "https://chef.ski/flank-terms-conditions"
private const val Privacy = "https://chef.ski/flank-privacy-policy"

/** Everything someone can set: teams first, as they shape the rest. */
@Composable
fun SettingsScreen() {
    DetailScreen("Settings") {
        item {
            Text(
                "Settings", Modifier.gutter().padding(top = 4.dp, bottom = 12.dp).semantics { heading() },
                style = Type.largeTitle.bold,
            )
        }
        item {
            Column(Modifier.gutter(), verticalArrangement = Arrangement.spacedBy(Space.section)) {
                FavoriteTeams()
                Column {
                    SectionTitle("Preferences", Modifier.padding(bottom = 4.dp))
                    ReminderSettings()
                    SpoilerSettings()
                    DefaultSettings()
                }
                AppLinks()
            }
        }
    }
}

// MARK: Favourites

/** The teams someone follows, each leading to its page, with a star to let go of it. */
@Composable
private fun FavoriteTeams() {
    val store = LocalGraph.current.favorites
    val favorites by store.state.collectAsStateWithLifecycle()
    // Teams stay listed after their star is tapped off, until Settings is opened again. The row
    // doesn't vanish under the finger, and a slip is undone with another tap.
    var listed by remember { mutableStateOf(favorites.teams) }
    LaunchedEffect(favorites) {
        val fresh = favorites.teams.associateBy(FavoriteTeam::id)
        val known = listed.mapTo(HashSet(), FavoriteTeam::id)
        listed = listed.map { fresh[it.id] ?: it } + favorites.teams.filter { it.id !in known }
    }
    val open = LocalOpen.current
    Column {
        SectionTitle("Favourite teams", Modifier.padding(bottom = 4.dp))
        if (listed.isEmpty()) {
            EmptyState(
                Illustration.Star, "No favourites yet",
                message = "Open a team from Search, Rankings or a match, then tap its star.",
            )
        }
        for (team in listed) {
            val isFavorite = favorites.isFavorite(team.id)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ListRow(
                    team.name,
                    Modifier
                        .weight(1f)
                        .pressable(Press.Row, label = "Open the team") { open(Page.Team(team.id, team.name, team.logo)) }
                        .alpha(if (isFavorite) 1f else 0.6f),
                    leading = { LogoMark(team.logo, team.name, 44.dp) },
                )
                FavoriteTeamButton(team.id, team.name, team.logo)
            }
        }
        Text(
            "Saved on this device, and in its Google backup when that is on.",
            Modifier.padding(top = 8.dp),
            style = Type.footnote,
            color = Flank.colors.inkSoft,
        )
    }
}

/** A round star that fills in when a team is followed. */
@Composable
fun FavoriteTeamButton(teamId: Int, name: String, logo: String?, modifier: Modifier = Modifier) {
    val store = LocalGraph.current.favorites
    val favorites by store.state.collectAsStateWithLifecycle()
    val isFavorite = favorites.isFavorite(teamId)
    CircleIconButton(
        if (isFavorite) R.drawable.ic_star_on else R.drawable.ic_star,
        if (isFavorite) "Remove $name from favourites" else "Add $name to favourites",
        modifier,
        isOn = isFavorite,
        tint = Flank.colors.brand,
    ) { store.toggle(teamId, name, logo) }
}

// MARK: Reminders

/** Notifications before favourite teams' matches. */
@Composable
private fun ReminderSettings() {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val reduceMotion = LocalReduceMotion.current
    val isEnabled by graph.preferences.remindersEnabled.collectAsStateWithLifecycle()
    val leadTime by graph.preferences.reminderLeadTime.collectAsStateWithLifecycle()
    var canNotify by remember { mutableStateOf(graph.reminders.canNotify) }
    var isExact by remember { mutableStateOf(graph.reminders.isExact) }
    var isChoosing by remember { mutableStateOf(false) }
    // Back from the system's settings, with notifications possibly allowed.
    LifecycleResumeEffect(Unit) {
        canNotify = graph.reminders.canNotify
        isExact = graph.reminders.isExact
        onPauseOrDispose {}
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = graph.reminders.canNotify }

    SwitchRow("Match reminders", isEnabled, subtitle = "Before your favourite teams play") { isOn ->
        graph.preferences.setRemindersEnabled(isOn)
        if (isOn && !canNotify && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    Reveals(isEnabled && !canNotify, reduceMotion) {
        SurfaceCard(Modifier.padding(vertical = 8.dp)) {
            Text("Notifications are off for Flank", style = Type.headline)
            Text("Allow them in Settings to get match reminders.", Modifier.padding(top = 2.dp), style = Type.subheadline, color = Flank.colors.inkSoft)
            SmallPillButton("Open settings", Modifier.padding(top = 4.dp), isQuiet = false) { context.openNotificationSettings() }
        }
    }
    Reveals(isEnabled && canNotify, reduceMotion) {
        Column {
            ValueRow("Remind me", leadTime.title) { isChoosing = true }
            if (!isExact) {
                Notice("Reminders can come a few minutes late.", icon = R.drawable.ic_info)
                SmallPillButton("Allow exact reminders") { context.openExactAlarmSettings() }
            }
        }
    }
    Tray(isChoosing, "Remind me", { isChoosing = false }) {
        for (choice in MatchReminderLeadTime.entries) {
            OptionRow(choice.title, choice == leadTime) {
                graph.preferences.setReminderLeadTime(choice)
                isChoosing = false
            }
        }
    }
}

// MARK: Spoilers

/** Hides results until they are asked for, in the app and its widgets. */
@Composable
private fun SpoilerSettings() {
    val spoilers = LocalGraph.current.spoilers
    val state by spoilers.state.collectAsStateWithLifecycle()
    SwitchRow("Spoiler-free", state.isOn, subtitle = "Hide results until you ask for them", onChange = spoilers::setOn)
    Reveals(state.isOn, LocalReduceMotion.current) {
        Notice(
            "News, rankings, stats and who plays next can still give results away.",
            Modifier.padding(bottom = 8.dp),
            icon = R.drawable.ic_info,
        )
    }
}

// MARK: Defaults

/** Where the app starts out. */
@Composable
private fun DefaultSettings() {
    val preferences = LocalGraph.current.preferences
    val tab by preferences.defaultTab.collectAsStateWithLifecycle()
    val region by preferences.defaultRegion.collectAsStateWithLifecycle()
    var isChoosingTab by remember { mutableStateOf(false) }
    var isChoosingRegion by remember { mutableStateOf(false) }
    ValueRow("Open Matches on", tab.title) { isChoosingTab = true }
    ValueRow("Default region", RankingsRegion.named(region).name, subtitle = "Shown first in Rankings") { isChoosingRegion = true }
    Tray(isChoosingTab, "Open Matches on", { isChoosingTab = false }) {
        for (choice in HomeMatchList.entries) {
            OptionRow(choice.title, choice == tab) {
                preferences.setDefaultTab(choice)
                isChoosingTab = false
            }
        }
    }
    Tray(isChoosingRegion, "Default region", { isChoosingRegion = false }) {
        for (choice in RankingsRegion.sortedByName) {
            OptionRow(choice.name, choice.id == region) {
                preferences.setDefaultRegion(choice.id)
                isChoosingRegion = false
            }
        }
    }
}

/** Something under a setting that comes and goes with it. */
@Composable
private fun Reveals(isShown: Boolean, reduceMotion: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(isShown, enter = Motion.makingWayIn(reduceMotion), exit = Motion.makingWayOut(reduceMotion)) { content() }
}

// MARK: The app

@Composable
private fun AppLinks() {
    val context = LocalContext.current
    var isShowingAbout by remember { mutableStateOf(false) }
    Column {
        LinkRow("About Flank") { isShowingAbout = true }
        LinkRow("Contact") {
            val details = "\n\n\n\n------------------\nApp version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
                "Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}"
            val mail = Intent(Intent.ACTION_SENDTO, "mailto:".toUri())
                .putExtra(Intent.EXTRA_EMAIL, arrayOf(Email))
                .putExtra(Intent.EXTRA_SUBJECT, "Contact from Flank app")
                .putExtra(Intent.EXTRA_TEXT, details)
            try {
                context.startActivity(mail)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "No mail app found. You can write to $Email.", Toast.LENGTH_LONG).show()
            }
        }
        LinkRow("Terms of Service") { context.openWebPage(Terms) }
        LinkRow("Privacy Policy") { context.openWebPage(Privacy) }
    }
    Tray(isShowingAbout, "About", { isShowingAbout = false }) { About() }
}

@Composable
private fun LinkRow(title: String, onClick: () -> Unit) = ListRow(title, Modifier.pressable(Press.Row, onClick = onClick))

/** Who made the app and where its data comes from. */
@Composable
private fun ColumnScope.About() {
    val context = LocalContext.current
    Column(Modifier.align(Alignment.CenterHorizontally).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        BouncyLogo()
        Text("Flank", Modifier.padding(top = 16.dp), style = Type.title.bold)
        Text(
            "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", Modifier.padding(top = 2.dp),
            style = Type.subheadline, color = Flank.colors.inkSoft,
        )
        Text(
            "Made with 🍀 by\nPatryk Radziszewski in 🇮🇪", Modifier.padding(vertical = 24.dp),
            style = Type.callout.medium, textAlign = TextAlign.Center,
        )
        Row(
            Modifier
                .fillMaxWidth()
                .pressable(label = "Open VLR.GG") { context.openWebPage("https://www.vlr.gg") }
                .background(Flank.controlFill, CircleShape)
                .padding(13.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(28.dp).background(Color.White, CircleShape).padding(3.dp)) { Image(painterResource(R.drawable.logo_vlr), null) }
            Text("Data provided by VLR.GG", style = Type.headline)
        }
    }
}

/** The app icon. It lands with a small bounce, and wobbles when poked. */
@Composable
private fun BouncyLogo() {
    val reduceMotion = LocalReduceMotion.current
    val haptics = LocalHapticFeedback.current
    val size = remember { Animatable(if (reduceMotion) 1f else 0.7f) }
    val tilt = remember { Animatable(0f) }
    var pokes by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { size.animateTo(1f, Motion.pop()) }
    LaunchedEffect(pokes) {
        if (pokes == 0 || reduceMotion) return@LaunchedEffect
        tilt.animateTo(-7f, Motion.bouncy(0.09f, 0f))
        tilt.animateTo(6f, Motion.bouncy(0.12f, 0f))
        tilt.animateTo(0f, Motion.bouncy(0.5f, 0.6f))
    }
    Image(
        painterResource(R.drawable.flank_logo),
        null,
        Modifier
            .graphicsLayer {
                scaleX = size.value
                scaleY = size.value
                rotationZ = tilt.value
            }
            .size(112.dp)
            .clip(RoundedCornerShape(30.dp))
            .pressable(interactionSource = remember { MutableInteractionSource() }) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                pokes++
            }
            .clearAndSetSemantics {},
    )
}
