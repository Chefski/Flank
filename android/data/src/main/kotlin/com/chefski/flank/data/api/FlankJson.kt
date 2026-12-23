package com.chefski.flank.data.api

import kotlinx.serialization.json.Json

/**
 * Reads what the API sends, and what the app saved of it. An absent or `null` section takes
 * its property's default, so it doesn't make the whole answer unreadable.
 */
val FlankJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    explicitNulls = false
}
