package com.markbruise.codespace

import android.app.Application
import com.markbruise.codespace.core.settings.SettingsRepository
import java.io.File
import java.io.IOException

class StudioApplication : Application() {
    lateinit var performanceProfile: DevicePerformanceProfile
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var projectStore: StudioProjectStore
        private set
    lateinit var gitHubIntegration: GitHubIntegration
        private set
    lateinit var aiAssistantService: AiAssistantService
        private set
    lateinit var extensionManager: ExtensionManager
        private set
    lateinit var updateCenterRepository: UpdateCenterRepository
        private set

    override fun onCreate() {
        super.onCreate()
        performanceProfile = DevicePerformanceProfile.detect(this)
        projectStore = StudioProjectStore(this)
        val gitHubApi = GitHubApiClient()
        val secretStore = AndroidKeystoreSecretStore(this)
        val credentials = AndroidGitHubCredentialRepository(this, secretStore)
        val gitHubAuth =
            GitHubAuthManager(BuildConfig.GITHUB_CLIENT_ID, gitHubApi, credentials)
        gitHubIntegration =
            GitHubIntegration(gitHubAuth, gitHubApi, GitRepositoryManager(projectStore))
        aiAssistantService =
            AiAssistantService(AndroidAiSettingsStore(this), secretStore)
        extensionManager = ExtensionManager(File(filesDir, "extensions"))
        updateCenterRepository =
            UpdateCenterRepository(
                storageDirectory = File(filesDir, "update-center"),
                downloadDirectory = File(cacheDir, "update-center"),
                extensionManager = extensionManager,
                projectStore = projectStore,
            )
        try {
            projectStore.replaceRemoteProjectTemplates(updateCenterRepository.installedProjectTemplates())
        } catch (error: IOException) {
            android.util.Log.e("CodeSpaceUpdates", "Could not load the saved project-template catalog.", error)
        }
        settingsRepository =
            SettingsRepository.create(
                File(filesDir, "settings.preferences_pb"),
            )
    }
}
