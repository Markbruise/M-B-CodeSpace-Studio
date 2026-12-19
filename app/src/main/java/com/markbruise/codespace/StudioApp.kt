package com.markbruise.codespace

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.markbruise.codespace.core.designsystem.StudioTheme
import com.markbruise.codespace.core.model.ThemeMode
import com.markbruise.codespace.core.settings.SettingsRepository
import com.markbruise.codespace.feature.settings.SettingsUnavailableScreen
import com.markbruise.codespace.feature.settings.ThemeSettingsScreen
import com.markbruise.codespace.feature.settings.ThemeSettingsUiState
import com.markbruise.codespace.feature.settings.ThemeSettingsViewModel

private const val HOME_ROUTE = "home"
private const val PROJECTS_ROUTE = "projects"
private const val NEW_PROJECT_ROUTE = "new-project"
private const val AI_STUDIO_ROUTE = "ai-studio"
private const val SOURCE_CONTROL_ROUTE = "source-control"
private const val SETTINGS_ROUTE = "settings"
private const val EXTENSIONS_ROUTE = "extensions"
private const val DEVELOPMENT_ROUTE = "development"
private const val BUILD_DEPLOY_ROUTE = "build-deploy"

@Composable
fun StudioApp(
    settingsRepository: SettingsRepository,
    projectStore: StudioProjectStore,
    gitHubIntegration: GitHubIntegration? = null,
    aiAssistantService: AiAssistantService? = null,
    extensionManager: ExtensionManager,
    updateCenterRepository: UpdateCenterRepository,
    startupUpdateManifest: RemoteUpdateManifest? = null,
    startupUpdateCheckSucceeded: Boolean = false,
) {
    val settingsViewModel: ThemeSettingsViewModel =
        viewModel(factory = ThemeSettingsViewModel.Factory(settingsRepository))
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val activeTheme =
        (settingsState as? ThemeSettingsUiState.Ready)?.themeMode ?: ThemeMode.SYSTEM

    StudioTheme(themeMode = activeTheme) {
        when (val state = settingsState) {
            ThemeSettingsUiState.Loading -> Text("Loading local settings")
            is ThemeSettingsUiState.Failed -> {
                SettingsUnavailableScreen(
                    message = state.message,
                    onRetry = settingsViewModel::retryLoading,
                )
            }
            is ThemeSettingsUiState.Ready -> {
                StudioNavigation(
                    settingsState = state,
                    projectStore = projectStore,
                    gitHubIntegration = gitHubIntegration,
                    aiAssistantService = aiAssistantService,
                    extensionManager = extensionManager,
                    updateCenterRepository = updateCenterRepository,
                    startupUpdateManifest = startupUpdateManifest,
                    startupUpdateCheckSucceeded = startupUpdateCheckSucceeded,
                    onThemeModeSelected = settingsViewModel::setThemeMode,
                    onRetrySettings = settingsViewModel::retryLoading,
                )
            }
        }
    }
}

@Composable
private fun StudioNavigation(
    settingsState: ThemeSettingsUiState.Ready,
    projectStore: StudioProjectStore,
    gitHubIntegration: GitHubIntegration?,
    aiAssistantService: AiAssistantService?,
    extensionManager: ExtensionManager,
    updateCenterRepository: UpdateCenterRepository,
    startupUpdateManifest: RemoteUpdateManifest?,
    startupUpdateCheckSucceeded: Boolean,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onRetrySettings: () -> Unit,
) {
    val navController = rememberNavController()
    var aiProjectPrompt by remember { mutableStateOf("") }
    var workspaceRefreshKey by remember { mutableIntStateOf(0) }
    var workspaceHasUnsavedChanges by remember { mutableStateOf(false) }
    var showUnsavedWarning by remember { mutableStateOf(false) }
    var showUpdateCenter by remember { mutableStateOf(false) }
    var showReleaseNotice by remember { mutableStateOf(false) }
    var forceUpdateCenter by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val releasePreferences = remember(context) {
        context.getSharedPreferences("release-notices", android.content.Context.MODE_PRIVATE)
    }
    val isMandatoryUpdate =
        startupUpdateCheckSucceeded &&
            !BuildConfig.DEBUG &&
            startupUpdateManifest?.isMandatoryFor(BuildConfig.VERSION_NAME) == true
    val hasNewerRelease = startupUpdateManifest?.isNewerThan(BuildConfig.VERSION_NAME) == true

    LaunchedEffect(startupUpdateManifest) {
        val release = startupUpdateManifest ?: return@LaunchedEffect
        val isRelevantRelease = hasNewerRelease || release.version == BuildConfig.VERSION_NAME
        val lastSeenVersion = releasePreferences.getString("last_seen_release_version", null)
        if (isRelevantRelease && lastSeenVersion != release.version) {
            showReleaseNotice = true
        }
    }

    fun dismissReleaseNotice() {
        startupUpdateManifest?.let { release ->
            releasePreferences.edit().putString("last_seen_release_version", release.version).apply()
        }
        showReleaseNotice = false
    }

    fun navigate(route: String) {
        if (workspaceHasUnsavedChanges &&
            route in setOf(
                PROJECTS_ROUTE,
                NEW_PROJECT_ROUTE,
                AI_STUDIO_ROUTE,
                SOURCE_CONTROL_ROUTE,
            )
        ) {
            showUnsavedWarning = true
            return
        }
        navController.navigate(route) { launchSingleTop = true }
    }
    fun navigateHome() {
        if (!navController.popBackStack(HOME_ROUTE, inclusive = false)) {
            navController.navigate(HOME_ROUTE) { launchSingleTop = true }
        }
    }
    fun returnToWorkspaceAfterProjectChange() {
        workspaceRefreshKey += 1
        navigateHome()
    }

    if (forceUpdateCenter) {
        UpdateCenterScreen(
            repository = updateCenterRepository,
            extensionManager = extensionManager,
            aiAssistantService = aiAssistantService,
            onBack = { },
        )
    } else {
    NavHost(navController = navController, startDestination = HOME_ROUTE) {
        composable(HOME_ROUTE) {
            WorkspaceScreen(
                store = projectStore,
                gitHubIntegration = gitHubIntegration,
                aiAssistantService = aiAssistantService,
                onOpenSettings = { navigate(SETTINGS_ROUTE) },
                onOpenExtensions = { navigate(EXTENSIONS_ROUTE) },
                onNavigateRoute = ::navigate,
                projectRefreshKey = workspaceRefreshKey,
                onUnsavedStateChanged = { workspaceHasUnsavedChanges = it },
            )
        }
        composable(PROJECTS_ROUTE) {
            StudioRouteFrame(PROJECTS_ROUTE, ::navigate) {
                StudioProjectsScreen(projectStore) { returnToWorkspaceAfterProjectChange() }
            }
        }
        composable(NEW_PROJECT_ROUTE) {
            StudioRouteFrame(NEW_PROJECT_ROUTE, ::navigate) {
                ProjectCreationScreen(
                    store = projectStore,
                    gitHubIntegration = gitHubIntegration,
                    onBack = { navController.popBackStack() },
                    onProjectReady = ::returnToWorkspaceAfterProjectChange,
                    onOpenAiStudio = { prompt ->
                        aiProjectPrompt = prompt
                        workspaceRefreshKey += 1
                        navigate(AI_STUDIO_ROUTE)
                    },
                )
            }
        }
        composable(AI_STUDIO_ROUTE) {
            StudioRouteFrame(AI_STUDIO_ROUTE, ::navigate) {
                AiStudioScreen(
                    service = aiAssistantService,
                    projectStore = projectStore,
                    onBack = { navController.popBackStack() },
                    initialPrompt = aiProjectPrompt,
                    onProjectFilesChanged = { workspaceRefreshKey += 1 },
                )
            }
        }
        composable(SOURCE_CONTROL_ROUTE) {
            StudioRouteFrame(SOURCE_CONTROL_ROUTE, ::navigate) {
                SourceControlScreen(gitHubIntegration, ::returnToWorkspaceAfterProjectChange)
            }
        }
        composable(SETTINGS_ROUTE) {
            StudioRouteFrame(SETTINGS_ROUTE, ::navigate) {
                if (showUpdateCenter) {
                    UpdateCenterScreen(
                        repository = updateCenterRepository,
                        extensionManager = extensionManager,
                        aiAssistantService = aiAssistantService,
                        onBack = { showUpdateCenter = false },
                    )
                } else {
                    ThemeSettingsScreen(
                        state = settingsState,
                        onThemeModeSelected = onThemeModeSelected,
                        onRetry = onRetrySettings,
                        onBack = { navController.popBackStack() },
                        onOpenUpdateCenter = { showUpdateCenter = true },
                    )
                }
            }
        }
        composable(EXTENSIONS_ROUTE) {
            StudioRouteFrame(EXTENSIONS_ROUTE, ::navigate) {
                ExtensionManagementScreen(
                    manager = extensionManager,
                    onBack = { navController.popBackStack() },
                )
            }
        }
        composable(DEVELOPMENT_ROUTE) {
            StudioRouteFrame(DEVELOPMENT_ROUTE, ::navigate) {
                StudioCapabilityScreen(DEVELOPMENT_ROUTE, ::navigateHome)
            }
        }
        composable(BUILD_DEPLOY_ROUTE) {
            StudioRouteFrame(BUILD_DEPLOY_ROUTE, ::navigate) {
                StudioCapabilityScreen(BUILD_DEPLOY_ROUTE, ::navigateHome)
            }
        }
    }
    }
    if (showReleaseNotice && startupUpdateManifest != null) {
        val release = startupUpdateManifest
        AlertDialog(
            onDismissRequest = {
                if (!isMandatoryUpdate) dismissReleaseNotice()
            },
            title = {
                Text(
                    when {
                        isMandatoryUpdate -> "Important update required"
                        hasNewerRelease -> "New M-B CodeSpace Studio version"
                        else -> "What's new in M-B CodeSpace Studio"
                    },
                )
            },
            text = {
                Column(
                    modifier = androidx.compose.ui.Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text("Version ${release.version}")
                    val notes = release.releaseNotes.ifBlank {
                        if (hasNewerRelease) {
                            "A newer Studio version is available. Open Update Center to download and install it."
                        } else {
                            "This release includes the latest Studio improvements and fixes."
                        }
                    }
                    Text(notes, modifier = androidx.compose.ui.Modifier.padding(top = 8.dp))
                    if (isMandatoryUpdate) {
                        Text(
                            "This version is no longer supported. Install the required update to continue using Studio.",
                            modifier = androidx.compose.ui.Modifier.padding(top = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (isMandatoryUpdate) {
                            showReleaseNotice = false
                            forceUpdateCenter = true
                        } else if (hasNewerRelease) {
                            dismissReleaseNotice()
                            showUpdateCenter = true
                            navController.navigate(SETTINGS_ROUTE) { launchSingleTop = true }
                        } else {
                            dismissReleaseNotice()
                        }
                    },
                ) {
                    Text(if (isMandatoryUpdate || hasNewerRelease) "Open Update Center" else "Got it")
                }
            },
            dismissButton = {
                if (!isMandatoryUpdate) {
                    TextButton(onClick = { dismissReleaseNotice() }) { Text("Later") }
                }
            },
        )
    }
    if (showUnsavedWarning) {
        AlertDialog(
            onDismissRequest = { showUnsavedWarning = false },
            title = { Text("Unsaved project changes") },
            text = {
                Text("Save or close unsaved files before opening AI Studio, opening or creating a project, or switching repositories.")
            },
            confirmButton = {
                TextButton(onClick = { showUnsavedWarning = false }) { Text("OK") }
            },
        )
    }
}
