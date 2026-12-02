package com.markbruise.codespace.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.markbruise.codespace.core.model.ThemeMode

@Composable
fun ThemeSettingsScreen(
    state: ThemeSettingsUiState,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onOpenUpdateCenter: () -> Unit = {},
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onClick = onBack) {
            Text("Back")
        }
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        TextButton(onClick = onOpenUpdateCenter) {
            Text("Update Center")
        }
        Text("Appearance", style = MaterialTheme.typography.titleMedium)

        when (state) {
            ThemeSettingsUiState.Loading -> {
                CircularProgressIndicator()
                Text("Loading appearance settings")
            }

            is ThemeSettingsUiState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onRetry) {
                    Text("Retry")
                }
            }

            is ThemeSettingsUiState.Ready -> {
                ThemeMode.entries.forEach { themeMode ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = state.themeMode == themeMode,
                                    enabled = !state.isSaving,
                                    role = Role.RadioButton,
                                    onClick = { onThemeModeSelected(themeMode) },
                                )
                                .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = state.themeMode == themeMode,
                            onClick = null,
                            enabled = !state.isSaving,
                        )
                        Text(themeMode.label, modifier = Modifier.padding(start = 8.dp))
                    }
                }

                if (state.isSaving) {
                    CircularProgressIndicator()
                    Text("Saving appearance setting")
                }

                state.errorMessage?.let { message ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(message, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
fun SettingsUnavailableScreen(
    message: String,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        Text("Settings unavailable", style = MaterialTheme.typography.headlineSmall)
        Text(message, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onRetry) {
            Text("Retry")
        }
    }
}
