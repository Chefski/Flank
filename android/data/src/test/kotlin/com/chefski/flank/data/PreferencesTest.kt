package com.chefski.flank.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.chefski.flank.data.api.VlrApiConfiguration
import com.chefski.flank.data.api.isOnline
import com.chefski.flank.data.model.HomeMatchList
import com.chefski.flank.data.prefs.AppPreferences
import com.chefski.flank.data.prefs.FavoriteTeamsStore
import com.chefski.flank.data.prefs.InMemoryKeyValueStore
import com.chefski.flank.data.prefs.KeyValueStore
import com.chefski.flank.data.prefs.RecentSearchesStore
import com.chefski.flank.data.prefs.SharedPreferencesStore
import com.chefski.flank.data.reminders.MatchReminderLeadTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
class PreferencesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val stores = listOf<KeyValueStore>(
        SharedPreferencesStore(context.getSharedPreferences("test", Context.MODE_PRIVATE)),
        InMemoryKeyValueStore(),
    )

    @Test
    fun valuesKeepTheirTypes() = stores.forEach { store ->
        assertNull(store.getString("key"))
        assertNull(store.getBoolean("key"))
        assertNull("Missing isn't zero", store.getInt("key"))
        store.putInt("key", 0)
        assertEquals(0, store.getInt("key"))
        assertNull("Another type doesn't crash", store.getString("key"))
        store.putString("key", "text")
        assertEquals("text", store.getString("key"))
        assertNull(store.getBoolean("key"))
        store.putBoolean("key", false)
        assertEquals(false, store.getBoolean("key"))
        store.remove("key")
        assertNull(store.getBoolean("key"))
    }

    @Test
    fun settingsStartWithTheirDefaultsAndLast() = stores.forEach { store ->
        val fresh = AppPreferences(store)
        assertEquals(HomeMatchList.Upcoming, fresh.defaultTab.value)
        assertEquals("na", fresh.defaultRegion.value)
        assertFalse(fresh.favoritesOnly.value)
        assertFalse(fresh.remindersEnabled.value)
        assertEquals(MatchReminderLeadTime.FifteenMinutes, fresh.reminderLeadTime.value)
        assertNull(fresh.apiHostOverride.value)

        fresh.setDefaultTab(HomeMatchList.Results)
        fresh.setDefaultRegion("eu")
        fresh.setFavoritesOnly(true)
        fresh.setRemindersEnabled(true)
        fresh.setReminderLeadTime(MatchReminderLeadTime.AtStart)
        fresh.setApiHostOverride(" http://10.0.2.2:8000 ")
        assertEquals(HomeMatchList.Results, fresh.defaultTab.value)

        val relaunched = AppPreferences(store)
        assertEquals(HomeMatchList.Results, relaunched.defaultTab.value)
        assertEquals("eu", relaunched.defaultRegion.value)
        assertTrue(relaunched.favoritesOnly.value)
        assertTrue(relaunched.remindersEnabled.value)
        assertEquals(MatchReminderLeadTime.AtStart, relaunched.reminderLeadTime.value)
        assertEquals("http://10.0.2.2:8000", VlrApiConfiguration.current(relaunched.apiHostOverride.value, isDebug = true).host)

        relaunched.setApiHostOverride(" ")
        assertNull(AppPreferences(store).apiHostOverride.value)
    }

    @Test
    fun unreadableValuesAreLikeMissingOnes() = stores.forEach { store ->
        store.putString(AppPreferences.DEFAULT_TAB, "Bracket")
        store.putInt(AppPreferences.REMINDER_LEAD_TIME, 7)
        store.putString(FavoriteTeamsStore.KEY, "{")
        store.putString(RecentSearchesStore.KEY, "7")
        assertEquals(HomeMatchList.Upcoming, AppPreferences(store).defaultTab.value)
        assertEquals(MatchReminderLeadTime.FifteenMinutes, AppPreferences(store).reminderLeadTime.value)
        assertTrue(RecentSearchesStore(store).load().isEmpty())
        assertTrue(FavoriteTeamsStore(store).state.value.teams.isEmpty())
    }

    @Test
    fun knowsWhetherThereIsANetwork() {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, capabilities)
        assertFalse("Connected to something that leads nowhere", isOnline(context))
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        assertTrue(isOnline(context))
        shadowOf(manager).setActiveNetworkInfo(null)
        assertFalse(isOnline(context))
    }
}
