package com.chefski.flank.data.prefs

import com.chefski.flank.data.model.HomeMatchList
import com.chefski.flank.data.model.RankingsRegion
import com.chefski.flank.data.nilIfBlank
import com.chefski.flank.data.reminders.MatchReminderLeadTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What someone picked in Settings. */
class AppPreferences(private val store: KeyValueStore) {
    private val _defaultTab = MutableStateFlow(
        HomeMatchList.entries.firstOrNull { it.rawValue == store.getString(DEFAULT_TAB) } ?: HomeMatchList.Upcoming,
    )
    private val _defaultRegion = MutableStateFlow(store.getString(DEFAULT_REGION) ?: RankingsRegion.DEFAULT_ID)
    private val _favoritesOnly = MutableStateFlow(store.getBoolean(FAVORITES_ONLY) ?: false)
    private val _remindersEnabled = MutableStateFlow(store.getBoolean(REMINDERS_ENABLED) ?: false)
    private val _reminderLeadTime = MutableStateFlow(
        store.getInt(REMINDER_LEAD_TIME)?.let(MatchReminderLeadTime::of) ?: MatchReminderLeadTime.Default,
    )
    private val _apiHostOverride = MutableStateFlow(store.getString(API_HOST).nilIfBlank())

    /** The list the Matches tab opens on. */
    val defaultTab: StateFlow<HomeMatchList> = _defaultTab.asStateFlow()

    /** The region Rankings shows first. */
    val defaultRegion: StateFlow<String> = _defaultRegion.asStateFlow()

    /** Whether the Matches tab only shows favourite teams. */
    val favoritesOnly: StateFlow<Boolean> = _favoritesOnly.asStateFlow()

    val remindersEnabled: StateFlow<Boolean> = _remindersEnabled.asStateFlow()
    val reminderLeadTime: StateFlow<MatchReminderLeadTime> = _reminderLeadTime.asStateFlow()

    /** Another server for debug builds to talk to; see `VlrApiConfiguration.current`. */
    val apiHostOverride: StateFlow<String?> = _apiHostOverride.asStateFlow()

    fun setDefaultTab(tab: HomeMatchList) {
        store.putString(DEFAULT_TAB, tab.rawValue)
        _defaultTab.value = tab
    }

    fun setDefaultRegion(region: String) {
        store.putString(DEFAULT_REGION, region)
        _defaultRegion.value = region
    }

    fun setFavoritesOnly(isOn: Boolean) {
        store.putBoolean(FAVORITES_ONLY, isOn)
        _favoritesOnly.value = isOn
    }

    fun setRemindersEnabled(isEnabled: Boolean) {
        store.putBoolean(REMINDERS_ENABLED, isEnabled)
        _remindersEnabled.value = isEnabled
    }

    fun setReminderLeadTime(leadTime: MatchReminderLeadTime) {
        store.putInt(REMINDER_LEAD_TIME, leadTime.minutes)
        _reminderLeadTime.value = leadTime
    }

    fun setApiHostOverride(host: String?) {
        val value = host.nilIfBlank()
        if (value == null) store.remove(API_HOST) else store.putString(API_HOST, value)
        _apiHostOverride.value = value
    }

    companion object {
        const val DEFAULT_TAB = "defaultTab"
        const val DEFAULT_REGION = "defaultRegion"
        const val FAVORITES_ONLY = "matchesFavoritesOnly"
        const val REMINDERS_ENABLED = "matchReminders.enabled"
        const val REMINDER_LEAD_TIME = "matchReminders.leadMinutes"
        const val API_HOST = "FLANKAPIHost"
    }
}
