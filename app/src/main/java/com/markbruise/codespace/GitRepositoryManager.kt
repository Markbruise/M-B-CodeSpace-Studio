package com.markbruise.codespace

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.Date
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.errors.GitAPIException
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.CredentialsProvider
import org.eclipse.jgit.transport.PushResult
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider

data class GitRepositoryStatus(
    val branch: String?,
    val staged: List<String>,
    val modified: List<String>,
    val untracked: List<String>,
    val missing: List<String>,
    val conflicts: List<String>,
    val clean: Boolean,
)

data class GitCommitSummary(
    val id: String,
    val shortId: String,
    val author: String,
    val committedAt: Date,
    val message: String,
)

data class GitPullSummary(
    val successful: Boolean,
    val conflicts: List<String>,
    val message: String,
)

class GitRepositoryManager(private val store: StudioProjectStore) {
    @Throws(IOException::class)
    fun initializeRepository() {
        val directory = store.activeProjectDirectory()
        val gitDirectory = File(directory, ".git")
        if (!gitDirectory.exists()) {
            try {
                Git.init().setDirectory(directory).call().close()
            } catch (error: GitAPIException) {
                throw IOException("Could not initialize Git for this project: ${safeGitMessage(error)}", error)
            }
        }
        withRepository { git ->
            if (git.repository.isBare) throw IOException("Bare Git repositories are not supported.")
            git.repository.config.getString("remote", "origin", "url")?.let(::validateGitHubRemote)
            rejectSymlinks(directory)
            protectRepository(git)
        }
    }

    @Throws(IOException::class)
    fun setOrigin(remote: String) = withRepository { git ->
        validateGitHubRemote(remote)
        val existing = git.repository.config.getString("remote", "origin", "url")
        if (existing != null && existing != remote) {
            throw IOException("This project already has a different origin; replacing it is not supported.")
        }
        git.repository.config.setString("remote", "origin", "url", remote)
        git.repository.config.save()
    }

    @Throws(IOException::class)
    fun cloneRepository(
        repository: GitHubRepository,
        projectName: String,
        accessToken: String,
    ) {
        validateGitHubRemote(repository.cloneUrl)
        if (repository.sizeKilobytes > MAX_REPOSITORY_SIZE_KILOBYTES) {
            throw IOException("This repository is larger than the mobile clone limit (100 MiB).")
        }
        val (staging, destination) = store.createGitCloneStaging(projectName)
        try {
            val command = Git.cloneRepository()
                .setURI(repository.cloneUrl)
                .setDirectory(staging)
                .setBare(false)
                .setCloneAllBranches(false)
                .setDepth(1)
                .setTimeout(NETWORK_TIMEOUT_SECONDS)
                .setCredentialsProvider(credentials(accessToken))
            repository.defaultBranch?.let {
                validateBranchName(it)
                command.setBranch(it)
            }
            command.call().use { git ->
                validateGitHubRemote(git.repository.config.getString("remote", "origin", "url"))
                protectRepository(git)
                rejectSymlinks(staging)
                if (directorySize(staging) > MAX_CLONE_DISK_BYTES) {
                    throw IOException("The cloned repository exceeds the 128 MiB local project limit.")
                }
            }
            store.finishGitClone(projectName, staging, destination)
        } catch (error: IOException) {
            cleanupFailedClone(staging, error)
            throw error
        } catch (error: GitAPIException) {
            cleanupFailedClone(staging, error)
            throw IOException("Could not clone ${repository.fullName}: ${safeGitMessage(error)}", error)
        } catch (error: IllegalArgumentException) {
            cleanupFailedClone(staging, error)
            throw IOException("Could not clone ${repository.fullName}: ${safeGitMessage(error)}", error)
        }
    }

    @Throws(IOException::class)
    fun status(): GitRepositoryStatus = withRepository { git ->
        val status = git.status().call()
        val branch = git.repository.branch
        GitRepositoryStatus(
            branch = branch,
            staged = (status.added + status.changed + status.removed).sorted(),
            modified = (status.modified + status.missing).sorted(),
            untracked = status.untracked.sorted(),
            missing = status.missing.sorted(),
            conflicts = status.conflicting.sorted(),
            clean = status.isClean,
        )
    }

    @Throws(IOException::class)
    fun localBranches(): List<String> = withRepository { git ->
        git.branchList().call()
            .map { it.name.removePrefix("refs/heads/") }
            .sorted()
    }

    @Throws(IOException::class)
    fun checkoutBranch(name: String, create: Boolean = false) = withRepository { git ->
        validateBranchName(name)
        git.checkout()
            .setName(name)
            .setCreateBranch(create)
            .call()
        Unit
    }

    @Throws(IOException::class)
    fun commit(message: String, authorName: String, authorEmail: String): String {
        if (message.isBlank() || message.length > MAX_COMMIT_MESSAGE_LENGTH) {
            throw IOException("Commit messages must contain 1 to 500 characters.")
        }
        if (authorName.isBlank() || authorEmail.isBlank() ||
            authorName.length > MAX_IDENTITY_LENGTH || authorEmail.length > MAX_IDENTITY_LENGTH
        ) {
            throw IOException("Set a valid Git author name and email before committing.")
        }
        return withRepository { git ->
            val status = git.status().call()
            val projectPaths = store.listFiles() +
                status.added + status.changed + status.removed + status.modified +
                status.missing + status.untracked
            val stageablePaths = projectPaths
                .filterNot { it == ".recovery" || it.startsWith(".recovery/") }
                .distinct()
            if (stageablePaths.isNotEmpty()) {
                val add = git.add()
                stageablePaths.forEach(add::addFilepattern)
                add.call()
            }
            val identity = PersonIdent(authorName, authorEmail)
            git.commit()
                .setMessage(message.trim())
                .setAuthor(identity)
                .setCommitter(identity)
                .call()
                .name
        }
    }

    @Throws(IOException::class)
    fun history(limit: Int = DEFAULT_HISTORY_LIMIT): List<GitCommitSummary> {
        if (limit !in 1..MAX_HISTORY_LIMIT) {
            throw IOException("History page size must be between 1 and $MAX_HISTORY_LIMIT.")
        }
        return withRepository { git ->
            if (git.repository.resolve("HEAD") == null) return@withRepository emptyList()
            git.log().setMaxCount(limit).call().map(::summarizeCommit)
        }
    }

    @Throws(IOException::class)
    fun diff(): String = withRepository { git ->
        val stagedEntries = git.diff().setCached(true).call()
        val unstagedEntries = git.diff().setCached(false).call()
        if (stagedEntries.size + unstagedEntries.size > MAX_DIFF_ENTRIES) {
            throw IOException("The diff is too large to display in one view.")
        }
        val output = LimitedOutputStream(MAX_DIFF_BYTES)
        DiffFormatter(output).use { formatter ->
            formatter.setRepository(git.repository)
            formatter.setDetectRenames(true)
            stagedEntries.forEach(formatter::format)
            unstagedEntries.forEach(formatter::format)
        }
        output.toString(Charsets.UTF_8.name())
    }

    @Throws(IOException::class)
    fun pull(accessToken: String): GitPullSummary = withRepository { git ->
        val current = git.status().call()
        if (!current.isClean) {
            throw IOException("Save, commit, or resolve local changes before pulling.")
        }
        ensureOrigin(git)
        val result = git.pull()
            .setCredentialsProvider(credentials(accessToken))
            .setTimeout(NETWORK_TIMEOUT_SECONDS)
            .call()
        val conflicts = result.mergeResult?.conflicts?.keys?.sorted().orEmpty()
        GitPullSummary(
            successful = result.isSuccessful,
            conflicts = conflicts,
            message = result.mergeResult?.mergeStatus?.name ?: "FETCHED",
        )
    }

    @Throws(IOException::class)
    fun push(accessToken: String): List<String> = withRepository { git ->
        ensureOrigin(git)
        val results = git.push()
            .setPushAll()
            .setCredentialsProvider(credentials(accessToken))
            .setTimeout(NETWORK_TIMEOUT_SECONDS)
            .call()
            .toList()
        val updates = results.flatMap(PushResult::getRemoteUpdates)
        val rejected = updates.filter {
            it.status != RemoteRefUpdate.Status.OK &&
                it.status != RemoteRefUpdate.Status.UP_TO_DATE
        }
        if (rejected.isNotEmpty()) {
            val details = rejected.joinToString { "${it.remoteName}: ${it.status}" }
            throw IOException("GitHub rejected the push: $details. Pull or resolve conflicts, then retry.")
        }
        updates.map { "${it.remoteName}: ${it.status}" }
    }

    @Throws(IOException::class)
    fun markResolved(path: String) = withRepository { git ->
        val cleanPath = validateProjectPath(path)
        val status = git.status().call()
        if (cleanPath !in status.conflicting) {
            throw IOException("$cleanPath is not a conflicted file.")
        }
        git.add().addFilepattern(cleanPath).call()
        Unit
    }

    private fun <T> withRepository(action: (Git) -> T): T {
        val directory = store.activeProjectDirectory()
        val git = try {
            val repository = FileRepositoryBuilder()
                .setGitDir(File(directory, ".git"))
                .setWorkTree(directory)
                .findGitDir()
                .build()
            Git(repository)
        } catch (error: IOException) {
            throw IOException("Could not open the active project's Git repository.", error)
        } catch (error: SecurityException) {
            throw IOException("Could not access the active project's Git repository.", error)
        }
        return try {
            action(git)
        } catch (error: IOException) {
            throw error
        } catch (error: GitAPIException) {
            throw IOException("Git operation failed: ${safeGitMessage(error)}", error)
        } catch (error: IllegalArgumentException) {
            throw IOException("Git operation failed: ${safeGitMessage(error)}", error)
        } finally {
            git.close()
        }
    }

    private fun ensureOrigin(git: Git) {
        val remote = git.repository.config.getString("remote", "origin", "url")
            ?: throw IOException("This project has no GitHub origin remote.")
        validateGitHubRemote(remote)
    }

    private fun cleanupFailedClone(staging: File, original: Exception) {
        try {
            store.discardGitClone(staging)
        } catch (cleanupError: IOException) {
            original.addSuppressed(cleanupError)
        }
    }

    private fun protectRepository(git: Git) {
        val excludeFile = File(git.repository.directory, "info/exclude")
        val parent = excludeFile.parentFile
        if (parent == null || (!parent.exists() && !parent.mkdirs())) {
            throw IOException("Could not protect local recovery data from Git operations.")
        }
        val exclusions = setOf(".recovery/", ".recovery", ".codespace-staging/")
        val existing = if (excludeFile.exists()) excludeFile.readLines().toSet() else emptySet()
        val missing = exclusions - existing
        if (missing.isNotEmpty()) {
            excludeFile.appendText(missing.joinToString(separator = "\n", prefix = if (existing.isEmpty()) "" else "\n", postfix = "\n"))
        }
        val hooksDirectory = File(git.repository.directory, "codespace-disabled-hooks")
        if (!hooksDirectory.exists() && !hooksDirectory.mkdirs()) {
            throw IOException("Could not disable untrusted repository hooks.")
        }
        git.repository.config.setString("core", null, "hooksPath", hooksDirectory.absolutePath)
        git.repository.config.save()
    }

    private fun validateGitHubRemote(remote: String?) {
        val uri = try {
            URI(remote ?: "")
        } catch (error: URISyntaxException) {
            throw IOException("The repository remote is invalid.", error)
        }
        if (uri.scheme != "https" || uri.host != GITHUB_HOST || uri.userInfo != null ||
            uri.port !in setOf(-1, 443) || uri.query != null || uri.fragment != null ||
            !GITHUB_REPOSITORY_PATH.matches(uri.path.orEmpty())
        ) {
            throw IOException("Only credential-free HTTPS remotes on github.com are supported.")
        }
    }

    private fun credentials(token: String): CredentialsProvider {
        if (token.isBlank() || token.length > MAX_ACCESS_TOKEN_LENGTH) {
            throw IOException("The GitHub credential is invalid. Reconnect your account.")
        }
        return UsernamePasswordCredentialsProvider("x-access-token", token)
    }

    private fun rejectSymlinks(directory: File) {
        val pending = ArrayDeque<File>()
        pending.add(directory)
        while (pending.isNotEmpty()) {
            val current = pending.removeLast()
            if (current.canonicalFile != current.absoluteFile) {
                throw IOException("Repositories containing symbolic links are not supported.")
            }
            if (!current.isDirectory) continue
            val children = current.listFiles()
                ?: throw IOException("Could not inspect the cloned repository safely.")
            children.forEach(pending::addLast)
        }
    }

    private fun directorySize(directory: File): Long {
        var total = 0L
        val pending = ArrayDeque<File>()
        pending.add(directory)
        while (pending.isNotEmpty()) {
            val current = pending.removeLast()
            if (current.canonicalFile != current.absoluteFile) {
                throw IOException("Repositories containing symbolic links are not supported.")
            }
            if (current.isDirectory) {
                val children = current.listFiles()
                    ?: throw IOException("Could not inspect the cloned repository size.")
                children.forEach(pending::addLast)
            } else if (current.isFile) {
                total += current.length()
                if (total > MAX_CLONE_DISK_BYTES) return total
            }
        }
        return total
    }

    private fun validateProjectPath(path: String): String {
        if (path.isBlank() || path.startsWith('/') || path.contains('\\') ||
            path.split('/').any {
                it.isBlank() || it == "." || it == ".." || it == ".recovery" || it == ".git"
            }
        ) {
            throw IOException("Use a valid project-relative file path.")
        }
        return path
    }

    private fun validateBranchName(name: String) {
        if (name.isBlank() || name.length > MAX_BRANCH_NAME_LENGTH ||
            name.startsWith('-') || name.startsWith('/') || name.endsWith('/') ||
            name.contains("..") || name.contains("@{") ||
            name.any { it.isWhitespace() || it.code < 32 || it in "~^:?*[\\]" }
        ) {
            throw IOException("The branch name is not valid.")
        }
    }

    private fun summarizeCommit(commit: RevCommit): GitCommitSummary =
        GitCommitSummary(
            id = commit.name,
            shortId = commit.id.abbreviate(7).name(),
            author = commit.authorIdent?.name ?: "Unknown",
            committedAt = commit.committerIdent?.whenAsInstant?.let(Date::from) ?: Date(0),
            message = commit.shortMessage.take(MAX_COMMIT_SUMMARY_LENGTH),
        )

    private fun safeGitMessage(error: Throwable): String =
        (error.message ?: "unexpected error")
            .replace(Regex("""(?i)https://[^/@\s]+:[^/@\s]+@""")) { "https://[redacted]@" }
            .take(MAX_GIT_ERROR_LENGTH)

    private class LimitedOutputStream(private val maximumBytes: Int) :
        ByteArrayOutputStream(), AutoCloseable {
        override fun write(b: Int) {
            checkLimit(1)
            super.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            checkLimit(len)
            super.write(b, off, len)
        }

        private fun checkLimit(additional: Int) {
            if (size() + additional > maximumBytes) {
                throw IOException("The diff exceeds the 1 MiB display limit.")
            }
        }
    }

    companion object {
        private const val GITHUB_HOST = "github.com"
        private const val NETWORK_TIMEOUT_SECONDS = 20
        private const val MAX_REPOSITORY_SIZE_KILOBYTES = 100L * 1024
        private const val MAX_CLONE_DISK_BYTES = 128L * 1024 * 1024
        private const val MAX_DIFF_BYTES = 1024 * 1024
        private const val MAX_DIFF_ENTRIES = 1_000
        private const val DEFAULT_HISTORY_LIMIT = 25
        private const val MAX_HISTORY_LIMIT = 50
        private const val MAX_COMMIT_MESSAGE_LENGTH = 500
        private const val MAX_IDENTITY_LENGTH = 120
        private const val MAX_BRANCH_NAME_LENGTH = 120
        private const val MAX_COMMIT_SUMMARY_LENGTH = 240
        private const val MAX_GIT_ERROR_LENGTH = 300
        private const val MAX_ACCESS_TOKEN_LENGTH = 16_384
        private val GITHUB_REPOSITORY_PATH = Regex("""^/[^/]+/[^/]+(?:\.git)?$""")
    }
}
