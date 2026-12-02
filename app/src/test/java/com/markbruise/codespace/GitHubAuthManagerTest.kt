package com.markbruise.codespace

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubAuthManagerTest {
    @Test
    fun authorizationUsesExplicitScopeAndPersistsOnlyAfterUserApproval() {
        val api = FakeGitHubApi()
        val credentials = FakeCredentials()
        val manager = GitHubAuthManager("public-client-id", api, credentials, nowElapsedRealtime = { 100L })

        val flow = manager.beginDeviceAuthorization(includePrivateRepositories = false)

        assertEquals("public_repo", api.requestedScope)
        assertNull(credentials.savedToken)
        api.pollResult = GitHubTokenPoll.Pending
        assertEquals(GitHubPollResult.Pending, manager.poll(flow))
        assertNull(credentials.savedToken)

        api.pollResult = GitHubTokenPoll.Authorized("access-token")
        assertEquals(GitHubPollResult.Authorized("octocat"), manager.poll(flow))
        assertEquals("access-token", credentials.savedToken)
        assertEquals("octocat", manager.connectedLogin())

        manager.disconnect()
        assertNull(credentials.savedToken)
        assertNull(manager.connectedLogin())
    }

    @Test
    fun privateRepositoryScopeIsRequestedOnlyWhenExplicitlySelected() {
        val api = FakeGitHubApi()
        val credentials = FakeCredentials()
        val manager = GitHubAuthManager(
            "public-client-id",
            api,
            credentials,
            nowElapsedRealtime = { 100L },
        )

        val flow = manager.beginDeviceAuthorization(includePrivateRepositories = true)
        api.pollResult = GitHubTokenPoll.Authorized("private-token")
        manager.poll(flow)

        assertEquals("repo", api.requestedScope)
        assertTrue(manager.hasPrivateRepositoryScope())
        manager.disconnect()
        assertFalse(manager.hasPrivateRepositoryScope())
    }

    @Test
    fun missingConfigurationExpiryAndProviderFailuresAreReported() {
        val api = FakeGitHubApi()
        val credentials = FakeCredentials()
        val missing = GitHubAuthManager("", api, credentials, nowElapsedRealtime = { 100L })
        assertThrows(IOException::class.java) {
            missing.beginDeviceAuthorization(includePrivateRepositories = false)
        }

        val manager = GitHubAuthManager(
            "public-client-id",
            api,
            credentials,
            nowElapsedRealtime = { 1_000L },
        )
        val flow = GitHubDeviceAuthorization(
            clientId = "public-client-id",
            deviceCode = "device-code",
            scope = "public_repo",
            userCode = "ABCD-EFGH",
            verificationUri = "https://github.com/login/device",
            expiresAtElapsedRealtime = 999L,
            intervalSeconds = 5,
        )
        assertEquals(GitHubPollResult.Expired, manager.poll(flow))
        assertFalse(api.pollCalled)

        api.requestError = IOException("offline")
        assertThrows(IOException::class.java) {
            GitHubAuthManager("public-client-id", api, credentials, nowElapsedRealtime = { 100L })
                .beginDeviceAuthorization(includePrivateRepositories = false)
        }
        assertTrue(credentials.savedToken == null)
    }

    private class FakeGitHubApi : GitHubApi {
        var requestedScope: String? = null
        var pollResult: GitHubTokenPoll = GitHubTokenPoll.Pending
        var pollCalled = false
        var requestError: IOException? = null

        override fun requestDeviceAuthorization(
            clientId: String,
            scope: String,
        ): GitHubDeviceAuthorization {
            requestError?.let { throw it }
            requestedScope = scope
            return GitHubDeviceAuthorization(
                clientId = clientId,
                deviceCode = "device-code",
                scope = scope,
                userCode = "ABCD-EFGH",
                verificationUri = "https://github.com/login/device",
                expiresAtElapsedRealtime = 10_000L,
                intervalSeconds = 5,
            )
        }

        override fun pollDeviceAuthorization(flow: GitHubDeviceAuthorization): GitHubTokenPoll {
            pollCalled = true
            return pollResult
        }

        override fun currentLogin(accessToken: String): String = "octocat"

        override fun listRepositories(accessToken: String, page: Int): GitHubRepositoryPage =
            GitHubRepositoryPage(emptyList(), hasNextPage = false)

        override fun createRepository(
            accessToken: String,
            name: String,
            isPrivate: Boolean,
            description: String,
        ): GitHubRepository = error("not used")
    }

    private class FakeCredentials : GitHubCredentialRepository {
        var savedToken: String? = null
        private var savedLogin: String? = null
        private var savedScope: String? = null

        override fun token(): String? = savedToken
        override fun login(): String? = savedLogin
        override fun scope(): String? = savedScope
        override fun save(token: String, login: String, scope: String) {
            savedToken = token
            savedLogin = login
            savedScope = scope
        }

        override fun clear() {
            savedToken = null
            savedLogin = null
            savedScope = null
        }
    }
}
