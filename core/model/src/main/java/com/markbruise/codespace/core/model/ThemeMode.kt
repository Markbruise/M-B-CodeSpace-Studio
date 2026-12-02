package com.markbruise.codespace.core.model

enum class ThemeMode(val preferenceValue: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
    ;

    companion object {
        fun fromPreferenceValue(value: String?): ThemeMode =
            entries.firstOrNull { it.preferenceValue == value }
                ?: if (value == null) {
                    SYSTEM
                } else {
                    throw InvalidThemeModeException(value)
                }
    }
}

class InvalidThemeModeException(value: String) :
    IllegalStateException("Unsupported saved theme preference: $value")
