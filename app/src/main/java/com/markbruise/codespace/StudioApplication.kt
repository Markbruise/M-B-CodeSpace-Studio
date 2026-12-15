package com.markbruise.codespace

import android.app.Application
import android.os.Process
import com.markbruise.codespace.core.settings.SettingsRepository
import java.io.File
import java.io.IOException

class StudioApplication : Application() {
    private companion object {
        const val UID_PER_USER_RANGE = 100_000
        const val ISOLATED_UID_START = 99_000
        const val ISOLATED_UID_END = 99_999
    }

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
    lateinit var executionEngine: SecureExecutionEngine
        private set

    override fun onCreate() {
        super.onCreate()

        // Android isolated services share the package's Application class but run
        // under a temporary UID with no access to the app's private data/keystore.
        // Keep their process startup minimal; the isolated service must not
        // initialize the main app's repositories, credentials, or execution engine.
        val appId = Process.myUid() % UID_PER_USER_RANGE
        if (appId in ISOLATED_UID_START..ISOLATED_UID_END) {
            return
        }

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
        executionEngine = SecureExecutionEngine(this)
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
