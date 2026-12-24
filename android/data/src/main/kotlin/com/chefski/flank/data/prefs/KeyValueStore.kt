package com.chefski.flank.data.prefs

import android.content.SharedPreferences
import androidx.core.content.edit
import com.chefski.flank.data.api.FlankJson
import java.util.concurrent.ConcurrentHashMap

/** Small values kept between launches. A value of another type than asked for reads as null. */
interface KeyValueStore {
    fun getString(key: String): String?
    fun getBoolean(key: String): Boolean?
    fun getInt(key: String): Int?
    fun putString(key: String, value: String)
    fun putBoolean(key: String, value: Boolean)
    fun putInt(key: String, value: Int)
    fun remove(key: String)
}

internal inline fun <reified Value> KeyValueStore.getList(key: String): List<Value> = try {
    getString(key)?.let { FlankJson.decodeFromString<List<Value>>(it) }.orEmpty()
} catch (_: IllegalArgumentException) {
    emptyList()
}

internal inline fun <reified Value> KeyValueStore.putList(key: String, values: List<Value>) =
    putString(key, FlankJson.encodeToString(values))

class SharedPreferencesStore(private val preferences: SharedPreferences) : KeyValueStore {
    override fun getString(key: String): String? = read(key) { getString(key, null) }
    override fun getBoolean(key: String): Boolean? = read(key) { getBoolean(key, false) }
    override fun getInt(key: String): Int? = read(key) { getInt(key, 0) }

    override fun putString(key: String, value: String) = preferences.edit { putString(key, value) }
    override fun putBoolean(key: String, value: Boolean) = preferences.edit { putBoolean(key, value) }
    override fun putInt(key: String, value: Int) = preferences.edit { putInt(key, value) }
    override fun remove(key: String) = preferences.edit { remove(key) }

    private fun <Value> read(key: String, value: SharedPreferences.() -> Value): Value? = try {
        if (preferences.contains(key)) preferences.value() else null
    } catch (_: ClassCastException) {
        null
    }
}

/** Forgets everything with the process; for tests and previews. */
class InMemoryKeyValueStore : KeyValueStore {
    private val values = ConcurrentHashMap<String, Any>()

    override fun getString(key: String): String? = values[key] as? String
    override fun getBoolean(key: String): Boolean? = values[key] as? Boolean
    override fun getInt(key: String): Int? = values[key] as? Int

    override fun putString(key: String, value: String) = values.set(key, value)
    override fun putBoolean(key: String, value: Boolean) = values.set(key, value)
    override fun putInt(key: String, value: Int) = values.set(key, value)

    override fun remove(key: String) {
        values.remove(key)
    }
}
