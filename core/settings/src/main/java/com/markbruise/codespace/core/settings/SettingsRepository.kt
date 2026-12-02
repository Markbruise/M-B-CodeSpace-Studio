package com.markbruise.codespace.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.markbruise.codespace.core.model.ThemeMode
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class SettingsRepository internal constructor(private val dataStore: DataStore<Preferences>) {
    val themeMode: Flow<ThemeMode> =
        dataStore.data.map { preferences ->
            ThemeMode.fromPreferenceValue(preferences[THEME_MODE])
        }

    suspend fun setThemeMode(themeMode: ThemeMode) {
        dataStore.edit { preferences ->
            preferences[THEME_MODE] = themeMode.preferenceValue
        }
    }

    companion object {
        private val THEME_MODE = stringPreferencesKey("theme_mode")

        fun create(file: File): SettingsRepository =
            SettingsRepository(
                PreferenceDataStoreFactory.create(
                    produceFile = { file },
                ),
            )
    }
}
