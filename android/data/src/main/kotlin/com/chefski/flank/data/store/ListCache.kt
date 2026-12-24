package com.chefski.flank.data.store

import com.chefski.flank.data.api.FlankJson
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer

/**
 * Offline copies of list screens (matches, news, rankings, stats), stored as JSON files.
 *
 * Put [directory] in the app's cache directory. The system may empty that under storage
 * pressure, which is fine here: losing the cache only means the next launch shows a spinner
 * instead of saved content.
 *
 * @param onSave Gets each encoded list and its key as it is saved, off the main thread. Not
 *   called for an answer the API only repeated, as that isn't news.
 */
class ListCache(
    private val directory: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onSave: ((json: String, key: String) -> Unit)? = null,
) {
    suspend inline fun <reified Value : Any> load(key: String): Value? = load(serializer<Value>(), key)

    suspend inline fun <reified Value : Any> save(value: Value, key: String, isStale: Boolean = false) =
        save(serializer<Value>(), value, key, isStale)

    /** Null when nothing was saved, or by a version whose lists looked different. */
    suspend fun <Value : Any> load(serializer: KSerializer<Value>, key: String): Value? = withContext(dispatcher) {
        readJson(file(key), serializer)
    }

    /** Finishes even when its caller is cancelled: what is on screen should also be saved. */
    suspend fun <Value : Any> save(serializer: KSerializer<Value>, value: Value, key: String, isStale: Boolean) {
        withContext(NonCancellable + dispatcher) {
            val json = FlankJson.encodeToString(serializer, value)
            writeText(file(key), json)
            if (!isStale) onSave?.invoke(json, key)
        }
    }

    private fun file(key: String) = File(directory, "$key.json")

    companion object {
        fun matchesKey(query: String) = "v3.matches.$query"
        fun eventsKey(query: String) = "v3.events.$query"
        fun rankingsKey(region: String) = "cachedRankings.$region"
    }
}

internal fun <Value : Any> readJson(file: File, serializer: KSerializer<Value>): Value? = try {
    FlankJson.decodeFromString(serializer, file.readText())
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

/** Replaces [file] in one go, so nobody ever reads half of it. Returns whether that worked. */
internal fun writeText(file: File, text: String): Boolean = try {
    val directory = file.absoluteFile.parentFile
    directory?.mkdirs()
    val temporary = File.createTempFile("save", null, directory)
    try {
        temporary.writeText(text)
        Files.move(
            temporary.toPath(),
            file.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    } finally {
        temporary.delete()
    }
    true
} catch (_: IOException) {
    // A missing offline copy only costs a spinner on the next launch.
    false
}
