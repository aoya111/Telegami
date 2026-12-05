package com.aoya.telegami.service

import android.content.SharedPreferences
import com.aoya.telegami.util.logd
import com.aoya.telegami.util.logi
import com.aoya.telegami.util.logw
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

object Config {
    private var featPref: SharedPreferences? = null
    private val featureCache = ConcurrentHashMap<String, Boolean>()
    private val listeners = CopyOnWriteArrayList<(String?) -> Unit>()

    // Remote prefs are written by the module UI in another process; refresh the
    // cache instead of keeping the snapshot taken at process start.
    private val listener =
        SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == null) {
                reload(prefs)
            } else {
                runCatching {
                    when (val value = prefs.all[key]) {
                        is Boolean -> featureCache[key] = value
                        null -> featureCache.remove(key)
                    }
                }
            }
            listeners.forEach { listener -> runCatching { listener(key) } }
        }

    fun addListener(listener: (String?) -> Unit) {
        listeners.add(listener)
    }

    fun init(preferences: SharedPreferences) {
        featPref?.let { runCatching { it.unregisterOnSharedPreferenceChangeListener(listener) } }
        featPref = preferences
        reload(preferences)
        runCatching { preferences.registerOnSharedPreferenceChangeListener(listener) }
            .onFailure { logw("Feature flag listener unavailable: ${it.message}") }
        logi("Loaded ${featureCache.size} remote feature flags")
    }

    fun isFeatureEnabled(featureKey: String): Boolean {
        val enabled =
            featureCache[featureKey]
                ?: runCatching { featPref?.getBoolean(featureKey, false) }.getOrNull()
                ?: false
        logd("Read remote feature $featureKey: $enabled")
        return enabled
    }

    fun getFeatureValue(
        featureKey: String,
        defaultValue: Int = 0,
    ): Int {
        val value = featPref?.getInt(featureKey, defaultValue) ?: defaultValue
        logd("Read remote feature value $featureKey: $value")
        return value
    }

    private fun reload(preferences: SharedPreferences) {
        featureCache.clear()
        runCatching {
            preferences.all.forEach { (key, value) ->
                if (value is Boolean) featureCache[key] = value
            }
        }
    }
}
