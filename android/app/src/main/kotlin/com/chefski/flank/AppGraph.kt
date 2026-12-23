package com.chefski.flank

import android.app.Application
import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.svg.SvgDecoder
import com.chefski.flank.data.api.VlrApiClient
import com.chefski.flank.data.api.VlrApiConfiguration
import com.chefski.flank.data.api.isOnline
import com.chefski.flank.data.model.V3MatchQuery
import com.chefski.flank.data.prefs.AppPreferences
import com.chefski.flank.data.prefs.FavoriteTeamsStore
import com.chefski.flank.data.prefs.KeyValueStore
import com.chefski.flank.data.prefs.RecentSearchesStore
import com.chefski.flank.data.prefs.SharedPreferencesStore
import com.chefski.flank.data.prefs.SpoilerGuard
import com.chefski.flank.data.store.ListCache
import com.chefski.flank.data.store.MatchDetailRepository
import com.chefski.flank.data.store.MatchListStore
import com.chefski.flank.data.store.MatchRouter
import com.chefski.flank.data.store.RankedTeamDirectory
import com.chefski.flank.design.LogoLibrary
import com.chefski.flank.notify.MatchFollower
import com.chefski.flank.notify.MatchReminders
import com.chefski.flank.widgets.WidgetUpdates
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/** Everything the app shares, made once. Screens get it from [LocalGraph]. */
class AppGraph(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Goes along in the backup to a new phone; see `res/xml/backup_rules.xml`. */
    val values: KeyValueStore by lazy { SharedPreferencesStore(context.getSharedPreferences("flank", Context.MODE_PRIVATE)) }
    val preferences by lazy { AppPreferences(values) }
    val favorites by lazy { FavoriteTeamsStore(values) }
    val spoilers by lazy { SpoilerGuard(values) }
    val recentSearches by lazy { RecentSearchesStore(values) }

    private val http by lazy {
        OkHttpClient.Builder().cache(Cache(File(context.cacheDir, "api"), 20L * 1024 * 1024)).build()
    }
    val api by lazy {
        VlrApiClient(VlrApiConfiguration.current(preferences.apiHostOverride.value), http, isOnline = { isOnline(context) })
    }
    val cache by lazy { ListCache(File(context.cacheDir, "lists"), onSave = widgets::listSaved) }
    val matchDetails by lazy { MatchDetailRepository(api) }
    val rankedTeams by lazy { RankedTeamDirectory(api, values) }
    val router = MatchRouter()

    val reminders by lazy { MatchReminders(context, this) }
    val follows by lazy { MatchFollower(context, this) }
    val widgets by lazy { WidgetUpdates(context, this) }

    /** What goes on for as long as the app runs, whatever it was started for. */
    fun start() {
        reminders.start()
        follows.start()
        widgets.start()
        scope.launch { widgets.publishPreviews() }
    }

    /** VLR.GG's logos last between launches, and stay decoded while they are on screens. */
    val images by lazy {
        ImageLoader.Builder(context)
            .components {
                // Not the API's client: pictures have a cache of their own.
                add(OkHttpNetworkFetcherFactory(callFactory = { http.newBuilder().cache(null).build() }))
                add(SvgDecoder.Factory())
            }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
            .diskCache { DiskCache.Builder().directory(File(context.cacheDir, "images").toOkioPath()).maxSizeBytes(80L * 1024 * 1024).build() }
            .build()
    }
    val logos by lazy { LogoLibrary(context, images, scope) }

    fun matchList(query: V3MatchQuery) = MatchListStore(query, api, cache, onFetched = { matches ->
        if (query == V3MatchQuery.Upcoming) reminders.update(matches)
    })
}

val LocalGraph = staticCompositionLocalOf<AppGraph> { error("Provided by MainActivity") }

val Context.graph: AppGraph get() = (applicationContext as FlankApp).graph

class FlankApp : Application(), SingletonImageLoader.Factory {
    val graph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        graph.start()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = graph.images
}
