package com.markbruise.codespace.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ThemeModeTest {
    @Test
    fun missingPreferenceDefaultsToSystem() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromPreferenceValue(null))
    }

    @Test
    fun storedValuesMapToThemeModes() {
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromPreferenceValue("light"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromPreferenceValue("dark"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromPreferenceValue("system"))
    }

    @Test
    fun unknownPreferenceIsNotSilentlyAccepted() {
        assertThrows(InvalidThemeModeException::class.java) {
            ThemeMode.fromPreferenceValue("sepia")
        }
    }
}
