package com.markbruise.codespace

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GitHubAndAiIntegrationTest {
    @Test
    fun githubDeviceFlowAndRepositoryApiHandleAuthorizationAndErrors() {
        val transport = FakeTransport(
            JsonHttpResponse(
                200,
                """
                {"device_code":"test-device","user_code":"ABCD-EFGH",
                 "verification_uri":"https://github.com/login/device","expires_in":600,"interval":5}
                """.trimIndent(),
                emptyMap(),
            ),
            JsonHttpResponse(400, """{"error":"authorization_pending"}""", emptyMap()),
            JsonHttpResponse(200, """{"access_token":"test-token"}""", emptyMap()),
            JsonHttpResponse(200, """{"login":"octocat"}""", emptyMap()),
            JsonHttpResponse(
                200,
                """
                [{"id":42,"name":"demo","full_name":"octocat/demo","private":false,
                  "clone_url":"https://github.com/octocat/demo.git","default_branch":"main",
                  "size":12,"html_url":"https://github.com/octocat/demo"}]
                """.trimIndent(),
                mapOf("Link" to listOf("<https://api.github.com/user/repos?page=2>; rel=\"next\"")),
            ),
            JsonHttpResponse(401, """{"message":"Bad credentials"}""", emptyMap()),
            JsonHttpResponse(
                201,
                """
                {"id":43,"name":"new-project","full_name":"octocat/new-project","private":false,
                 "clone_url":"https://github.com/octocat/new-project.git","default_branch":"main",
                 "size":0,"html_url":"https://github.com/octocat/new-project"}
                """.trimIndent(),
                emptyMap(),
            ),
        )
        val api = GitHubApiClient(transport) { 100L }

        val flow = api.requestDeviceAuthorization("public-client-id", "public_repo")
        assertEquals(5, flow.intervalSeconds)
        assertTrue(transport.requests[0].body.orEmpty().contains("scope=public_repo"))
        assertEquals(
            "application/x-www-form-urlencoded",
            transport.requests[0].headers["Content-Type"],
        )
        assertEquals(GitHubTokenPoll.Pending, api.pollDeviceAuthorization(flow))
        assertEquals(
            GitHubTokenPoll.Authorized("test-token"),
            api.pollDeviceAuthorization(flow),
        )
        assertEquals("octocat", api.currentLogin("test-token"))
        val repositories = api.listRepositories("test-token", 1)
        assertEquals("octocat/demo", repositories.repositories.single().fullName)
        assertTrue(repositories.hasNextPage)
        assertEquals("Bearer test-token", transport.requests[4].headers["Authorization"])
        assertThrows(IOException::class.java) {
            api.currentLogin("expired")
        }
        assertThrows(IOException::class.java) {
            api.createRepository("test-token", "../unsafe", false, "")
        }
        val created = api.createRepository("test-token", "new-project", false, "Created from Studio")
        assertEquals("octocat/new-project", created.fullName)
        assertTrue(transport.requests.last().body.orEmpty().contains("\"auto_init\":false"))
        assertEquals("Bearer test-token", transport.requests.last().headers["Authorization"])
        assertEquals(7, transport.requests.size)
    }

    @Test
    fun aiProviderRequiresHttpsAndPropagatesProviderFailures() {
        val transport = FakeTransport(
            JsonHttpResponse(401, """{"error":"invalid_api_key"}""", emptyMap()),
            JsonHttpResponse(
                200,
                """{"choices":[{"message":{"content":"This function returns 42."}}]}""",
                emptyMap(),
            ),
        )
        val secrets = FakeSecretStore()
        val settings = FakeAiSettings()
        val service = AiAssistantService(settings, secrets, transport)

        service.configure(
            endpoint = "https://provider.example/v1/chat/completions",
            model = "example-model",
            apiKey = "user-supplied-key",
        )
        assertTrue(service.connectionDetails().isConfigured)
        val request = AiRequest(AiTask.EXPLAIN, "fun answer() = 42")

        val failure = assertThrows(IOException::class.java) { service.generate(request) }

        assertTrue(failure.message.orEmpty().contains("rejected its credential"))
        assertEquals("Bearer user-supplied-key", transport.requests.single().headers["Authorization"])
        assertTrue(transport.requests.single().body.orEmpty().contains("fun answer() = 42"))
        assertThrows(IOException::class.java) {
            service.configure("http://insecure.example/chat", "model", "key")
        }
        assertEquals("This function returns 42.", service.generate(request))
        service.disconnect()
        assertFalse(service.connectionDetails().isConfigured)
    }

    @Test
    fun geminiAndAnthropicAdaptersSendProviderSpecificRequests() {
        val transport = FakeTransport(
            JsonHttpResponse(
                200,
                """{"candidates":[{"content":{"parts":[{"text":"Gemini response"}]}}]}""",
                emptyMap(),
            ),
            JsonHttpResponse(
                200,
                """{"content":[{"type":"text","text":"Claude response"}]}""",
                emptyMap(),
            ),
        )
        val registry = AiProviderRegistry(transport)
        val request = AiRequest(AiTask.CHAT, "Explain this Kotlin expression")

        assertEquals(
            "Gemini response",
            registry.generate(
                AiProviderConfiguration(
                    AiAssistantService.GEMINI_ENDPOINT,
                    AiAssistantService.GEMINI_DEFAULT_MODEL,
                    AiProviderId.GEMINI,
                ),
                "gemini-user-key",
                request,
            ),
        )
        assertEquals(
            "Claude response",
            registry.generate(
                AiProviderConfiguration(
                    AiAssistantService.ANTHROPIC_ENDPOINT,
                    AiAssistantService.ANTHROPIC_DEFAULT_MODEL,
                    AiProviderId.ANTHROPIC,
                ),
                "anthropic-user-key",
                request,
            ),
        )

        assertEquals("gemini-user-key", transport.requests[0].headers["x-goog-api-key"])
        assertTrue(transport.requests[0].url.endsWith(":generateContent"))
        assertTrue(transport.requests[0].body.orEmpty().contains("\"systemInstruction\""))
        assertEquals("anthropic-user-key", transport.requests[1].headers["x-api-key"])
        assertEquals("2023-06-01", transport.requests[1].headers["anthropic-version"])
        assertTrue(transport.requests[1].body.orEmpty().contains("\"max_tokens\":1200"))
        assertFalse(
            registry.descriptors().first { it.id == AiProviderId.GITHUB_COPILOT }.available,
        )
        assertThrows(IOException::class.java) {
            registry.generate(
                AiProviderConfiguration(
                    "https://attacker.example/v1/messages",
                    "model",
                    AiProviderId.ANTHROPIC,
                ),
                "user-key",
                request,
            )
        }
    }

    @Test
    fun localGitCommitHistoryAndRecoveryExclusionWorkWithoutNetwork() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = (context.applicationContext as StudioApplication).projectStore
        val originalProject = store.activeProject()
        val projectName = "git-test-${UUID.randomUUID()}"
        val projectDirectory = File(context.filesDir, "projects/$projectName")
        try {
            store.createProject(projectName)
            store.initialize()
            val git = GitRepositoryManager(store)
            git.initializeRepository()
            assertFalse(".git" in store.listDirectories())
            assertThrows(IOException::class.java) { store.readFile(".git/config") }
            git.setOrigin("https://github.com/octocat/created.git")
            assertThrows(IOException::class.java) {
                git.setOrigin("https://github.com/octocat/other.git")
            }
            val firstCommit = git.commit("Add starter files", "CodeSpace Test", "test@example.invalid")
            assertTrue(firstCommit.isNotBlank())
            assertTrue(git.status().clean)

            store.saveRecovery("README.md", "private recovery content")
            assertTrue(git.status().clean)

            store.createFile("new-file.md")
            store.saveFile("new-file.md", "tracked content")
            assertTrue("new-file.md" in git.status().untracked)
            git.commit("Add a new file", "CodeSpace Test", "test@example.invalid")

            store.saveFile("new-file.md", "updated content")
            assertTrue(git.diff().contains("updated content"))
            git.commit("Update the new file", "CodeSpace Test", "test@example.invalid")
            assertTrue(git.status().clean)
            assertEquals(3, git.history().size)
            assertEquals("Update the new file", git.history().first().message)
            assertNotNull(git.diff())
        } finally {
            store.openProject(originalProject)
            assertTrue(
                "The isolated test project must be removed.",
                !projectDirectory.exists() || projectDirectory.deleteRecursively(),
            )
        }
    }

    @Test
    fun keystoreCredentialRoundTripAndDeletion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val secretStore = AndroidKeystoreSecretStore(context)
        val name = "test.${UUID.randomUUID().toString().replace("-", "")}"
        secretStore.put(name, "credential-value")

        assertEquals("credential-value", secretStore.get(name))
        secretStore.remove(name)
        assertEquals(null, secretStore.get(name))
    }

    private data class CapturedRequest(
        val method: String,
        val url: String,
        val headers: Map<String, String>,
        val body: String?,
    )

    private class FakeTransport(vararg responses: JsonHttpResponse) : JsonHttpTransport {
        private val queuedResponses = java.util.ArrayDeque(responses.toList())
        val requests = mutableListOf<CapturedRequest>()

        override fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String?,
        ): JsonHttpResponse {
            requests += CapturedRequest(method, url, headers, body)
            return queuedResponses.pollFirst()
                ?: throw IOException("No fake response was configured.")
        }
    }

    private class FakeSecretStore : SecretStore {
        private val values = mutableMapOf<String, String>()

        override fun get(name: String): String? = values[name]

        override fun put(name: String, value: String) {
            values[name] = value
        }

        override fun remove(name: String) {
            values.remove(name)
        }
    }

    private class FakeAiSettings : AiSettingsStore {
        private var value: AiProviderConfiguration? = null

        override fun configuration(): AiProviderConfiguration? = value
        override fun save(configuration: AiProviderConfiguration) {
            value = configuration
        }
        override fun clear() {
            value = null
        }
    }
}
