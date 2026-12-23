package com.chefski.flank.data.api

import com.chefski.flank.data.BuildConfig
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class VlrApiConfiguration(
    val host: String,
    val v2Path: String = "v2",
    val v3Path: String = "v3",
    val timeout: Duration = 20.seconds,
) {
    /**
     * @param path Segments; one may hold several, as in "match/1/logs".
     * @throws VlrApiException.InvalidUrl when [host] isn't a web address.
     */
    fun url(
        versionPath: String,
        path: List<String>,
        query: List<Pair<String, String>> = emptyList(),
    ): HttpUrl {
        val base = host.toHttpUrlOrNull() ?: throw VlrApiException.InvalidUrl
        val builder = base.newBuilder().encodedPath("/").query(null)
        (base.pathSegments + versionPath + path)
            .flatMap { it.split('/') }
            .filter { it.isNotEmpty() }
            .forEach(builder::addPathSegment)
        query.forEach { (name, value) -> builder.addQueryParameter(name, value) }
        return builder.build()
    }

    companion object {
        const val PRODUCTION_HOST = "https://flank-vlr-api.vercel.app"

        val production = VlrApiConfiguration(PRODUCTION_HOST)

        /**
         * The API the app talks to. Debug builds can point at a local server, e.g.
         * `http://10.0.2.2:8000` from an emulator.
         */
        fun current(hostOverride: String?, isDebug: Boolean = BuildConfig.DEBUG): VlrApiConfiguration =
            if (isDebug && !hostOverride.isNullOrBlank()) VlrApiConfiguration(hostOverride.trim()) else production
    }
}
