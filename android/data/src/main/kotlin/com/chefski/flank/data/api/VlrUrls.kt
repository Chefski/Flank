package com.chefski.flank.data.api

import okhttp3.HttpUrl.Companion.toHttpUrl

/** Where to go when something has no page of its own. */
const val VLR_WEBSITE_URL = "https://www.vlr.gg"

private val website = VLR_WEBSITE_URL.toHttpUrl()
private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

/** The full URL of a page VLR.GG links to, which can be `//host/…`, `/team/1` or absolute. */
fun pageUrl(value: String?): String? {
    val url = value?.trim().orEmpty()
    return when {
        url.isEmpty() -> null
        url.startsWith("//") -> "https:$url"
        scheme.containsMatchIn(url) -> url
        else -> website.resolve(url)?.toString()
    }
}

fun imageUrl(value: String?): String? {
    val url = value?.trim().orEmpty()
    return when {
        url.isEmpty() -> null
        url.startsWith("//") -> "https:$url"
        else -> url
    }
}

/** The variant of a logo to show on a dark or light background, as the API sent it. */
fun preferredLogo(fallback: String?, light: String?, dark: String?, isDark: Boolean): String? {
    val candidates = if (isDark) listOf(dark, light, fallback) else listOf(light, fallback, dark)
    return candidates.firstOrNull { imageUrl(it) != null }
}
