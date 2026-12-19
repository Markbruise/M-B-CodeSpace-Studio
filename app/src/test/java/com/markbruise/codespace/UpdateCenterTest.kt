package com.markbruise.codespace

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCenterTest {
    @Test
    fun updateCheckIntervalRetriesAfterFailuresAndClockChanges() {
        val now = 10_000_000L
        val recentSuccess = UpdateCenterSnapshot(lastCheckedMillis = now - 60_000L)
        assertFalse(isUpdateCheckDue(recentSuccess, now))

        val recentFailure = recentSuccess.copy(errorMessage = "Network unavailable")
        assertTrue(isUpdateCheckDue(recentFailure, now))

        assertTrue(isUpdateCheckDue(UpdateCenterSnapshot(), now))
        assertTrue(isUpdateCheckDue(recentSuccess, recentSuccess.lastCheckedMillis - 1L))
        assertTrue(
            isUpdateCheckDue(
                recentSuccess,
                recentSuccess.lastCheckedMillis + UpdateCenterRepository.CHECK_INTERVAL_MILLIS,
            ),
        )
    }

    @Test
    fun manifestAcceptsOnlyFixedAssetNamesAndValidDigests() {
        val manifest = UpdateCenterRepository.parseManifest(
            """{"schemaVersion":1,"version":"2.3.4","apk":{"name":"app-release.apk","sha256":"$DIGEST"},"projectTemplates":{"name":"project-templates.json","sha256":"$DIGEST"},"aiProviderCatalog":{"name":"ai-provider-catalog.json","sha256":"$DIGEST"}}""",
        )

        assertEquals("2.3.4", manifest.version)
        assertEquals(
            "https://github.com/Markbruise/M-B-CodeSpace-Studio/releases/download/v2.3.4/app-release.apk",
            manifest.assetUrl(manifest.apk),
        )
        assertEquals("https://github.com/Markbruise/M-B-CodeSpace-Studio/releases/tag/v2.3.4", manifest.releaseNotesUrl)
        assertTrue(manifest.isNewerThan("2.3.3"))
        assertFalse(manifest.isNewerThan("2.3.4"))
        assertTrue(manifest.isNewerThan("2.3.3-testing"))
    }

    @Test
    fun manifestCarriesReleaseNotesAndEnforcesOnlyDeclaredMinimumVersion() {
        val manifest = UpdateCenterRepository.parseManifest(
            """{"schemaVersion":1,"version":"2.4.0","minimumSupportedVersion":"2.4.0","releaseNotes":"Fixed startup crash and improved editor stability.","apk":{"name":"app-release.apk","sha256":"$DIGEST"},"projectTemplates":{"name":"project-templates.json","sha256":"$DIGEST"},"aiProviderCatalog":{"name":"ai-provider-catalog.json","sha256":"$DIGEST"}}""",
        )

        assertEquals("Fixed startup crash and improved editor stability.", manifest.releaseNotes)
        assertTrue(manifest.isMandatoryFor("2.3.9"))
        assertFalse(manifest.isMandatoryFor("2.4.0"))
        assertFalse(manifest.isMandatoryFor("2.4.1"))
    }

    @Test
    fun manifestRejectsMinimumVersionNewerThanRelease() {
        assertThrows(IOException::class.java) {
            UpdateCenterRepository.parseManifest(
                """{"schemaVersion":1,"version":"2.4.0","minimumSupportedVersion":"2.5.0","apk":{"name":"app-release.apk","sha256":"$DIGEST"},"projectTemplates":{"name":"project-templates.json","sha256":"$DIGEST"},"aiProviderCatalog":{"name":"ai-provider-catalog.json","sha256":"$DIGEST"}}""",
            )
        }
    }

    @Test
    fun manifestRejectsArbitraryAssetNamesAndUnsupportedVersions() {
        assertThrows(IOException::class.java) {
            UpdateCenterRepository.parseManifest(
                """{"schemaVersion":1,"version":"2.3.4","apk":{"name":"payload.bin","sha256":"$DIGEST"},"projectTemplates":{"name":"project-templates.json","sha256":"$DIGEST"},"aiProviderCatalog":{"name":"ai-provider-catalog.json","sha256":"$DIGEST"}}""",
            )
        }
        assertThrows(IOException::class.java) {
            UpdateCenterRepository.parseManifest(
                """{"schemaVersion":1,"version":"2.3.4-beta","apk":{"name":"app-release.apk","sha256":"$DIGEST"},"projectTemplates":{"name":"project-templates.json","sha256":"$DIGEST"},"aiProviderCatalog":{"name":"ai-provider-catalog.json","sha256":"$DIGEST"}}""",
            )
        }
    }

    @Test
    fun templateCatalogAllowsBoundedRemoteDataAndRejectsTraversal() {
        val templates = UpdateCenterRepository.parseProjectTemplates(
            """{"schemaVersion":1,"templates":[{"id":"remote-web","title":"Remote Web","description":"Example","language":"Web","files":{"index.html":"<h1>Hi</h1>"}}]}""",
        )
        assertEquals("remote-web", templates.single().id)
        assertEquals("<h1>Hi</h1>", templates.single().files["index.html"])

        assertThrows(IOException::class.java) {
            UpdateCenterRepository.parseProjectTemplates(
                """{"schemaVersion":1,"templates":[{"id":"remote-bad","title":"Bad","description":"Unsafe path","language":"Web","files":{"../outside.txt":"data"}}]}""",
            )
        }
        assertThrows(IOException::class.java) {
            UpdateCenterRepository.parseProjectTemplates(
                """{"schemaVersion":1,"templates":[{"id":"android","title":"Replace built-in","description":"Not allowed","language":"Kotlin","files":{"Main.kt":"code"}}]}""",
            )
        }
    }

    @Test
    fun replacingRemoteTemplatesPreservesBuiltInProjectTemplates() {
        val registry = ProjectTemplateRegistry()
        val remote = ProjectTemplate(
            id = "remote-web",
            title = "Remote Web",
            description = "Remote example",
            language = "Web",
            files = mapOf("index.html" to "<h1>Hi</h1>"),
        )
        registry.replaceRemoteTemplates(listOf(remote))

        assertEquals(BuiltInProjectTemplates.all, registry.all().take(BuiltInProjectTemplates.all.size))
        assertEquals(remote, registry.find("remote-web"))
        assertThrows(IllegalArgumentException::class.java) {
            registry.replaceRemoteTemplates(listOf(remote, remote))
        }
    }

    @Test
    fun aiCatalogOnlyAcceptsKnownFirstPartyModelRecommendations() {
        val catalog = UpdateCenterRepository.parseAiProviderCatalog(
            """{"schemaVersion":1,"providers":[{"id":"OPENAI","recommendedModels":["gpt-4o-mini"]},{"id":"GEMINI","recommendedModels":["gemini-2.0-flash"]}]}""",
        )
        assertEquals(listOf("gpt-4o-mini"), catalog.recommendedModels[AiProviderId.OPENAI])

        assertThrows(IOException::class.java) {
            UpdateCenterRepository.parseAiProviderCatalog(
                """{"schemaVersion":1,"providers":[{"id":"CUSTOM","recommendedModels":["anything"]}]}""",
            )
        }
        assertThrows(IOException::class.java) {
            UpdateCenterRepository.parseAiProviderCatalog(
                """{"schemaVersion":1,"providers":[{"id":"OPENAI","recommendedModels":["model\nwith-control"]}]}""",
            )
        }
    }

    @Test
    fun checksumComparisonRejectsTamperedAssets() {
        val validDigest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertTrue(UpdateCenterRepository.verifySha256("abc".toByteArray(), validDigest))
        assertFalse(UpdateCenterRepository.verifySha256("tampered".toByteArray(), validDigest))
        assertFalse(UpdateCenterRepository.verifySha256("abc".toByteArray(), "not-a-digest"))
    }

    @Test
    fun applyingRecommendedAiModelPreservesSavedEndpointAndCredential() {
        val settings = MemoryAiSettingsStore(
            listOf(
                AiProviderConfiguration(
                    "https://api.openai.com/v1/chat/completions",
                    "old-model",
                    AiProviderId.OPENAI,
                ),
                AiProviderConfiguration(
                    AiAssistantService.GEMINI_ENDPOINT,
                    "old-gemini-model",
                    AiProviderId.GEMINI,
                ),
            ),
        )
        val secrets = MemorySecretStore().apply { put("ai.provider.api_key", "saved-key") }
        val service = AiAssistantService(settings, secrets)

        service.updateRecommendedModel(AiProviderId.GEMINI, "gemini-2.0-flash")

        assertEquals(AiProviderId.OPENAI, settings.configuration()?.providerId)
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            settings.configuration(AiProviderId.OPENAI)?.endpoint,
        )
        assertEquals("gemini-2.0-flash", settings.configuration(AiProviderId.GEMINI)?.model)
        assertEquals("saved-key", secrets.get("ai.provider.api_key"))
    }

    private class MemoryAiSettingsStore(initial: List<AiProviderConfiguration>) : AiSettingsStore {
        private val configurations = initial.associateBy { it.providerId }.toMutableMap()
        private var activeProvider = AiProviderId.OPENAI

        override fun configuration(): AiProviderConfiguration? = configurations[activeProvider]
        override fun configuration(providerId: AiProviderId): AiProviderConfiguration? = configurations[providerId]
        override fun save(configuration: AiProviderConfiguration) {
            configurations[configuration.providerId] = configuration
            activeProvider = configuration.providerId
        }

        override fun saveProviderConfiguration(
            configuration: AiProviderConfiguration,
            makeActive: Boolean,
        ) {
            configurations[configuration.providerId] = configuration
            if (makeActive) activeProvider = configuration.providerId
        }

        override fun clear(providerId: AiProviderId) {
            configurations.remove(providerId)
        }

        override fun clear() {
            configurations.clear()
        }
    }

    private class MemorySecretStore : SecretStore {
        private val secrets = mutableMapOf<String, String>()

        override fun get(name: String): String? = secrets[name]
        override fun put(name: String, value: String) {
            secrets[name] = value
        }

        override fun remove(name: String) {
            secrets.remove(name)
        }
    }

    private companion object {
        const val DIGEST = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
}
