package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.DEFAULT_WALLPAPER_API
import com.example.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "shiguang_prefs")

class PreferencesManager(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACTIVE_API_URL = stringPreferencesKey("active_api_url")
    }

    val themeModeFlow: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        ThemeMode.fromStorage(prefs[Keys.THEME_MODE])
    }

    val activeApiUrlFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[Keys.ACTIVE_API_URL]?.takeIf { it.isNotBlank() } ?: DEFAULT_WALLPAPER_API
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.storageValue
        }
    }

    suspend fun setActiveApiUrl(url: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.ACTIVE_API_URL] = url.trim()
        }
    }
}
