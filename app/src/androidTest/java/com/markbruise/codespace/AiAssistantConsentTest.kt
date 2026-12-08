package com.markbruise.codespace

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class AiAssistantConsentTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun freeModelCanBeSelectedConfiguredAndUsedForRequests() {
        val transport = CapturingTransport()
        val service = AiAssistantService(FakeSettings(), FakeSecrets(), transport)
        composeRule.setContent {
            MaterialTheme {
                AiAssistantPanel(service)
            }
        }

        composeRule.onNodeWithText("FreeModel").performScrollTo().performClick()
        composeRule.onNodeWithText("API key").performScrollTo().performTextInput("free-model-test-key")
        composeRule.onNodeWithText("Save provider").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Provider configured:", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Paste code, error text, or your request")
            .performScrollTo().performTextInput("Say hello")
        composeRule.onNodeWithText("Review and send").performScrollTo().performClick()
        composeRule.onNodeWithText("Send to provider").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { transport.requestCount.get() == 1 }

        assertEquals(AiAssistantService.FREEMODEL_ENDPOINT, transport.lastUrl.get())
        assertTrue(transport.lastBody.get().orEmpty().contains("deepseek-v4.1-flash"))
        assertTrue(transport.lastHeaders.get().orEmpty().containsKey("Authorization"))
    }

    @Test
    fun requestIsNotSentUntilExactContentIsConfirmed() {
        val transport = CapturingTransport()
        val service = AiAssistantService(FakeSettings(), FakeSecrets(), transport)
        composeRule.setContent {
            MaterialTheme {
                AiAssistantPanel(service)
            }
        }

        composeRule.onNodeWithText("API key").performTextInput("user-key")
        composeRule.onNodeWithText("Save provider").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("Provider configured:", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Paste code, error text, or your request")
            .performScrollTo().performTextInput("Explain this function")
        composeRule.onNodeWithText("Review and send").performScrollTo().performClick()

        composeRule.onNodeWithText("Exact messages to be sent:").assertIsDisplayed()
        composeRule.onNodeWithText("Explain this function", substring = true).assertIsDisplayed()
        assertEquals(0, transport.requestCount)

        composeRule.onNodeWithText("Cancel").performClick()
        assertEquals(0, transport.requestCount)
        composeRule.onNodeWithText("Review and send").performScrollTo().performClick()
        composeRule.onNodeWithText("Send to provider").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { transport.requestCount.get() == 1 }
        assertTrue(transport.lastBody.get().orEmpty().contains("Explain this function"))
    }

    private class CapturingTransport : JsonHttpTransport {
        val requestCount = AtomicInteger()
        val lastBody = AtomicReference<String?>()
        val lastUrl = AtomicReference<String?>()
        val lastHeaders = AtomicReference<Map<String, String>?>()

        override fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String?,
        ): JsonHttpResponse {
            requestCount.incrementAndGet()
            lastBody.set(body)
            lastUrl.set(url)
            lastHeaders.set(headers)
            return JsonHttpResponse(
                200,
                """{"choices":[{"message":{"content":"Reviewed."}}]}""",
                emptyMap(),
            )
        }
    }

    private class FakeSecrets : SecretStore {
        private val values = mutableMapOf<String, String>()

        override fun get(name: String): String? = values[name]
        override fun put(name: String, value: String) {
            values[name] = value
        }
        override fun remove(name: String) {
            values.remove(name)
        }
    }

    private class FakeSettings : AiSettingsStore {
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
