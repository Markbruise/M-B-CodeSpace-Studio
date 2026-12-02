package com.markbruise.codespace.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.markbruise.codespace.core.model.InvalidThemeModeException
import com.markbruise.codespace.core.model.ThemeMode
import com.markbruise.codespace.core.settings.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface ThemeSettingsUiState {
    data object Loading : ThemeSettingsUiState

    data class Ready(
        val themeMode: ThemeMode,
        val isSaving: Boolean = false,
        val errorMessage: String? = null,
    ) : ThemeSettingsUiState

    data class Failed(val message: String) : ThemeSettingsUiState
}

class ThemeSettingsViewModel(private val repository: SettingsRepository) : ViewModel() {
    private val mutableUiState = MutableStateFlow<ThemeSettingsUiState>(ThemeSettingsUiState.Loading)
    val uiState: StateFlow<ThemeSettingsUiState> = mutableUiState.asStateFlow()

    private var observeJob: Job? = null

    init {
        observeSettings()
    }

    fun setThemeMode(themeMode: ThemeMode) {
        val currentState = mutableUiState.value as? ThemeSettingsUiState.Ready ?: return
        if (currentState.themeMode == themeMode || currentState.isSaving) return

        mutableUiState.value = currentState.copy(isSaving = true, errorMessage = null)
        viewModelScope.launch {
            try {
                repository.setThemeMode(themeMode)
                mutableUiState.value = ThemeSettingsUiState.Ready(themeMode)
            } catch (error: IOException) {
                mutableUiState.value =
                    currentState.copy(
                        isSaving = false,
                        errorMessage = "Could not save the appearance setting: ${error.message ?: "storage error"}",
                    )
            }
        }
    }

    fun retryLoading() {
        observeJob?.cancel()
        mutableUiState.value = ThemeSettingsUiState.Loading
        observeSettings()
    }

    private fun observeSettings() {
        observeJob =
            viewModelScope.launch {
                try {
                    repository.themeMode.collect { themeMode ->
                        mutableUiState.value = ThemeSettingsUiState.Ready(themeMode)
                    }
                } catch (error: IOException) {
                    mutableUiState.value =
                        ThemeSettingsUiState.Failed(
                            "Could not read the appearance setting: ${error.message ?: "storage error"}",
                        )
                } catch (error: InvalidThemeModeException) {
                    mutableUiState.value =
                        ThemeSettingsUiState.Failed(
                            "The saved appearance setting is invalid: ${error.message}",
                        )
                }
            }
    }

    class Factory(private val repository: SettingsRepository) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (!modelClass.isAssignableFrom(ThemeSettingsViewModel::class.java)) {
                throw IllegalArgumentException("Unsupported ViewModel class: ${modelClass.name}")
            }
            return modelClass.cast(ThemeSettingsViewModel(repository))
                ?: throw IllegalArgumentException("Could not create ViewModel class: ${modelClass.name}")
        }
    }
}
