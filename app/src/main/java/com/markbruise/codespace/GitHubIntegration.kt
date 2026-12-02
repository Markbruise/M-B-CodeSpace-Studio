package com.markbruise.codespace

import java.io.IOException

class GitHubIntegration(
    private val auth: GitHubAuthManager,
    private val api: GitHubApi,
    private val git: GitRepositoryManager,
) {
    fun connectedLogin(): String? = auth.connectedLogin()

    fun hasPrivateRepositoryScope(): Boolean = auth.hasPrivateRepositoryScope()

    fun beginDeviceAuthorization(includePrivateRepositories: Boolean): GitHubDeviceAuthorization =
        auth.beginDeviceAuthorization(includePrivateRepositories)

    fun pollDeviceAuthorization(flow: GitHubDeviceAuthorization): GitHubPollResult =
        auth.poll(flow)

    fun disconnect() = auth.disconnect()

    @Throws(IOException::class)
    fun listRepositories(page: Int = 1): GitHubRepositoryPage =
        api.listRepositories(auth.requireAccessToken(), page)

    @Throws(IOException::class)
    fun createRepository(name: String, isPrivate: Boolean, description: String): GitHubRepository =
        api.createRepository(auth.requireAccessToken(), name, isPrivate, description)

    @Throws(IOException::class)
    fun cloneRepository(repository: GitHubRepository, projectName: String) =
        git.cloneRepository(repository, projectName, auth.requireAccessToken())

    @Throws(IOException::class)
    fun setOrigin(repository: GitHubRepository) =
        git.setOrigin(repository.cloneUrl)

    @Throws(IOException::class)
    fun initializeLocalRepository() = git.initializeRepository()

    @Throws(IOException::class)
    fun repositoryStatus(): GitRepositoryStatus = git.status()

    @Throws(IOException::class)
    fun localBranches(): List<String> = git.localBranches()

    @Throws(IOException::class)
    fun checkoutBranch(name: String, create: Boolean = false) = git.checkoutBranch(name, create)

    @Throws(IOException::class)
    fun commit(message: String, authorName: String, authorEmail: String): String =
        git.commit(message, authorName, authorEmail)

    @Throws(IOException::class)
    fun history(limit: Int = 25): List<GitCommitSummary> = git.history(limit)

    @Throws(IOException::class)
    fun diff(): String = git.diff()

    @Throws(IOException::class)
    fun pull(): GitPullSummary = git.pull(auth.requireAccessToken())

    @Throws(IOException::class)
    fun push(): List<String> = git.push(auth.requireAccessToken())

    @Throws(IOException::class)
    fun markResolved(path: String) = git.markResolved(path)
}
