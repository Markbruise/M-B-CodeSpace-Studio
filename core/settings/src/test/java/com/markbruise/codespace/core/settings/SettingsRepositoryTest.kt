package com.markbruise.codespace.core.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.markbruise.codespace.core.model.InvalidThemeModeException
import com.markbruise.codespace.core.model.ThemeMode
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun missingValueUsesSystemTheme() = runBlocking {
        val repository = newRepository()

        assertEquals(ThemeMode.SYSTEM, repository.themeMode.first())
    }

    @Test
    fun selectedThemeIsPersistedAndReadBack() = runBlocking {
        val repository = newRepository()

        repository.setThemeMode(ThemeMode.DARK)

        assertEquals(ThemeMode.DARK, repository.themeMode.first())
    }

    @Test
    fun unknownStoredThemeIsReported() {
        val file = temporaryFolder.newFile("settings.preferences_pb")
        val dataStore =
            PreferenceDataStoreFactory.create(
                produceFile = { file },
            )
        val repository =
            SettingsRepository(dataStore)
        runBlocking {
            dataStore.edit { preferences ->
                preferences[stringPreferencesKey("theme_mode")] = "sepia"
            }
        }

        assertThrows(InvalidThemeModeException::class.java) {
            runBlocking { repository.themeMode.first() }
        }
    }

    private fun newRepository(): SettingsRepository =
        SettingsRepository(
            PreferenceDataStoreFactory.create(
                produceFile = {
                    File(temporaryFolder.root, "settings-${System.nanoTime()}.preferences_pb")
                },
            ),
        )
}
