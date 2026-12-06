package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "b2b_collector_settings")

class AppPreferences(private val context: Context) {

    private object Keys {
        val MAX_URLS = intPreferencesKey("max_urls")
        val CONCURRENCY = intPreferencesKey("concurrency")
        val TIMEOUT_SEC = intPreferencesKey("timeout_sec")
        val RETRY_ATTEMPTS = intPreferencesKey("retry_attempts")
        val DELAY_MS = intPreferencesKey("delay_ms")
        val AUTO_VALIDATE_EMAIL = booleanPreferencesKey("auto_validate_email")
        val AUTO_REMOVE_DUPLICATES = booleanPreferencesKey("auto_remove_duplicates")
        val STRICT_DUPLICATES = booleanPreferencesKey("strict_duplicates")
        val RESPECT_ROBOTS_TXT = booleanPreferencesKey("respect_robots_txt")
        val DEFAULT_EXPORT_FMT = stringPreferencesKey("default_export_fmt")
        val THEME_MODE = stringPreferencesKey("theme_mode")
    }

    private fun readFrom(prefs: Preferences): EngineSettings = EngineSettings(
        maxUrls = (prefs[Keys.MAX_URLS] ?: 500).coerceIn(10, 500),
        concurrency = (prefs[Keys.CONCURRENCY] ?: 3).coerceIn(1, 6),
        timeoutSec = (prefs[Keys.TIMEOUT_SEC] ?: 15).coerceIn(5, 45),
        retryAttempts = (prefs[Keys.RETRY_ATTEMPTS] ?: 1).coerceIn(0, 3),
        delayMs = (prefs[Keys.DELAY_MS] ?: 300).coerceIn(0, 3000),
        autoValidateEmail = prefs[Keys.AUTO_VALIDATE_EMAIL] ?: true,
        autoRemoveDuplicates = prefs[Keys.AUTO_REMOVE_DUPLICATES] ?: false,
        strictDuplicateDetection = prefs[Keys.STRICT_DUPLICATES] ?: true,
        respectRobotsTxt = prefs[Keys.RESPECT_ROBOTS_TXT] ?: true,
        defaultExportFormat = prefs[Keys.DEFAULT_EXPORT_FMT] ?: "XLSX",
        themeMode = ThemeMode.fromKey(prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.key)
    )

    val settingsFlow: Flow<EngineSettings> = context.dataStore.data.map(::readFrom)

    suspend fun getSnapshot(): EngineSettings = settingsFlow.first()

    suspend fun updateSettings(transform: (EngineSettings) -> EngineSettings) {
        context.dataStore.edit { prefs ->
            val next = transform(readFrom(prefs))
            prefs[Keys.MAX_URLS] = next.maxUrls.coerceIn(10, 500)
            prefs[Keys.CONCURRENCY] = next.concurrency.coerceIn(1, 6)
            prefs[Keys.TIMEOUT_SEC] = next.timeoutSec.coerceIn(5, 45)
            prefs[Keys.RETRY_ATTEMPTS] = next.retryAttempts.coerceIn(0, 3)
            prefs[Keys.DELAY_MS] = next.delayMs.coerceIn(0, 3000)
            prefs[Keys.AUTO_VALIDATE_EMAIL] = next.autoValidateEmail
            prefs[Keys.AUTO_REMOVE_DUPLICATES] = next.autoRemoveDuplicates
            prefs[Keys.STRICT_DUPLICATES] = next.strictDuplicateDetection
            prefs[Keys.RESPECT_ROBOTS_TXT] = next.respectRobotsTxt
            prefs[Keys.DEFAULT_EXPORT_FMT] = next.defaultExportFormat
            prefs[Keys.THEME_MODE] = next.themeMode.key
        }
    }
}
