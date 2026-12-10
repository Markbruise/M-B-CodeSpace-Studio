package com.markbruise.codespace

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun GitHubWorkspaceDialog(
    integration: GitHubIntegration,
    canSwitchProject: Boolean,
    onProjectCloned: (String) -> Unit,
    onOpenConflictFile: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repositories = remember { mutableStateListOf<GitHubRepository>() }
    val branches = remember { mutableStateListOf<String>() }
    val commits = remember { mutableStateListOf<GitCommitSummary>() }
    var login by remember { mutableStateOf<String?>(integration.connectedLogin()) }
    var privateRepositoryScope by remember { mutableStateOf(false) }
    var flow by remember { mutableStateOf<GitHubDeviceAuthorization?>(null) }
    var pollIntervalSeconds by remember { mutableIntStateOf(5) }
    var includePrivate by remember { mutableStateOf(false) }
    var repositoryPage by remember { mutableIntStateOf(1) }
    var hasMoreRepositories by remember { mutableStateOf(false) }
    var repositoryName by remember { mutableStateOf("") }
    var repositoryDescription by remember { mutableStateOf("") }
    var makeRepositoryPrivate by remember { mutableStateOf(false) }
    var cloneBusy by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var localStatus by remember { mutableStateOf<GitRepositoryStatus?>(null) }
    var diffText by remember { mutableStateOf<String?>(null) }
    var historyText by remember { mutableStateOf<String?>(null) }
    var commitMessage by remember { mutableStateOf("") }
    var authorName by remember { mutableStateOf("") }
    var authorEmail by remember { mutableStateOf("") }
    var newBranchName by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var selectedPage by remember { mutableStateOf("Repositories") }
    var showPushConfirmation by remember { mutableStateOf(false) }

    fun launchOperation(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        errorMessage = null
        scope.launch {
            try {
                operation()
            } catch (error: IOException) {
                errorMessage = error.message ?: "The GitHub operation failed."
            } finally {
                cloneBusy = null
                busy = false
            }
        }
    }

    fun loadRepositories(page: Int = 1) = launchOperation {
        val result = withContext(Dispatchers.IO) { integration.listRepositories(page) }
        if (page == 1) repositories.clear()
        repositories.addAll(result.repositories)
        repositoryPage = page
        hasMoreRepositories = result.hasNextPage
    }

    suspend fun refreshLocalStatusNow() {
        val status = withContext(Dispatchers.IO) { integration.repositoryStatus() }
        localStatus = status
        branches.clear()
        branches.addAll(withContext(Dispatchers.IO) { integration.localBranches() })
        message = if (status.clean) "Working tree is clean." else "Working tree has changes."
    }

    fun refreshLocalStatus() = launchOperation {
        refreshLocalStatusNow()
    }

    LaunchedEffect(login) {
        if (login != null) {
            try {
                privateRepositoryScope = withContext(Dispatchers.IO) {
                    integration.hasPrivateRepositoryScope()
                }
                if (repositories.isEmpty()) {
                    val result = withContext(Dispatchers.IO) { integration.listRepositories(1) }
                    repositories.addAll(result.repositories)
                    repositoryPage = 1
                    hasMoreRepositories = result.hasNextPage
                }
            } catch (error: IOException) {
                errorMessage = error.message ?: "Could not load GitHub repositories."
            }
        }
    }

    LaunchedEffect(flow) {
        val activeFlow = flow ?: return@LaunchedEffect
        var intervalSeconds = activeFlow.intervalSeconds
        pollIntervalSeconds = intervalSeconds
        while (SystemClock.elapsedRealtime() < activeFlow.expiresAtElapsedRealtime) {
            delay(intervalSeconds * 1_000L)
            try {
                when (val result = withContext(Dispatchers.IO) {
                    integration.pollDeviceAuthorization(activeFlow)
                }) {
                    GitHubPollResult.Pending -> Unit
                    GitHubPollResult.SlowDown -> {
                        intervalSeconds = (intervalSeconds + 5).coerceAtMost(60)
                        pollIntervalSeconds = intervalSeconds
                    }
                    GitHubPollResult.Expired -> {
                        message = "The device code expired. Start a new connection."
                        flow = null
                    }
                    GitHubPollResult.Denied -> {
                        message = "GitHub authorization was denied."
                        flow = null
                    }
                    is GitHubPollResult.Authorized -> {
                        login = result.login
                        privateRepositoryScope = activeFlow.scope == "repo"
                        message = "Connected as ${result.login}."
                        flow = null
                    }
                }
            } catch (error: IOException) {
                errorMessage = error.message ?: "Could not complete GitHub authorization."
                flow = null
            }
            if (flow == null) break
        }
        if (flow != null && SystemClock.elapsedRealtime() >= activeFlow.expiresAtElapsedRealtime) {
            message = "The device code expired. Start a new connection."
            flow = null
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.94f).widthIn(max = 720.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "GitHub and Git",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Row {
                    TextButton(onClick = { selectedPage = "Repositories" }) {
                        Text("Repositories", fontWeight = if (selectedPage == "Repositories") FontWeight.Bold else FontWeight.Normal)
                    }
                    TextButton(onClick = { selectedPage = "Local Git" }) {
                        Text("Local Git", fontWeight = if (selectedPage == "Local Git") FontWeight.Bold else FontWeight.Normal)
                    }
                }
                login?.let {
                    Text("Connected as $it")
                    TextButton(
                        enabled = !busy && flow == null,
                        onClick = {
                            launchOperation {
                                withContext(Dispatchers.IO) { integration.disconnect() }
                                login = null
                                privateRepositoryScope = false
                                repositories.clear()
                                message = "Disconnected locally. Revoke the OAuth grant in GitHub settings if needed."
                            }
                        },
                    ) { Text("Disconnect") }
                }
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                        Text("Working…", modifier = Modifier.padding(start = 8.dp))
                    }
                }
                when (selectedPage) {
                    "Repositories" -> {
                        if (login == null) {
                            Text(
                                "Device authorization uses GitHub's public OAuth client ID. " +
                                    "Private repositories require the broader repo permission.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = includePrivate,
                                    onCheckedChange = { includePrivate = it },
                                )
                                Text("Allow access to private repositories")
                            }
                            Button(
                                enabled = !busy && flow == null,
                                onClick = {
                                    launchOperation {
                                        val newFlow = withContext(Dispatchers.IO) {
                                            integration.beginDeviceAuthorization(includePrivate)
                                        }
                                        flow = newFlow
                                        pollIntervalSeconds = newFlow.intervalSeconds
                                        message = "Open the verification page and enter the displayed code."
                                    }
                                },
                            ) { Text("Connect GitHub") }
                        }
                        flow?.let { activeFlow ->
                            SelectionContainer {
                                Text("Device code: ${activeFlow.userCode}", style = MaterialTheme.typography.titleMedium)
                            }
                            Text("Authorization is checked every $pollIntervalSeconds seconds.")
                            Row {
                                TextButton(
                                    onClick = {
                                        try {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(activeFlow.verificationUri)),
                                            )
                                        } catch (_: ActivityNotFoundException) {
                                            errorMessage = "No browser is available to open the GitHub verification page."
                                        }
                                    },
                                ) { Text("Open GitHub verification") }
                                TextButton(onClick = { flow = null; message = "GitHub connection cancelled." }) {
                                    Text("Cancel")
                                }
                            }
                        }
                        if (login != null) {
                            Row {
                                TextButton(
                                    enabled = !busy,
                                    onClick = { loadRepositories(1) },
                                ) { Text("Refresh repositories") }
                                if (hasMoreRepositories) {
                                    TextButton(
                                        enabled = !busy,
                                        onClick = { loadRepositories(repositoryPage + 1) },
                                    ) { Text("Load next page") }
                                }
                            }
                            Text("Create repository")
                            OutlinedTextField(
                                value = repositoryName,
                                onValueChange = { repositoryName = it },
                                label = { Text("Repository name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = repositoryDescription,
                                onValueChange = { repositoryDescription = it.take(350) },
                                label = { Text("Description (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = makeRepositoryPrivate,
                                    onCheckedChange = { makeRepositoryPrivate = it },
                                )
                                Text("Private repository")
                                TextButton(
                                    enabled = !busy && repositoryName.isNotBlank() &&
                                        (!makeRepositoryPrivate || privateRepositoryScope),
                                    onClick = {
                                        launchOperation {
                                            val created = withContext(Dispatchers.IO) {
                                                integration.createRepository(
                                                    repositoryName.trim(),
                                                    makeRepositoryPrivate,
                                                    repositoryDescription.trim(),
                                                )
                                            }
                                            repositories.add(0, created)
                                            repositoryName = ""
                                            repositoryDescription = ""
                                            message = "Created ${created.fullName}."
                                        }
                                    },
                                ) { Text("Create") }
                            }
                            if (makeRepositoryPrivate && !privateRepositoryScope) {
                                Text(
                                    "Private access is not enabled. Disconnect, then reconnect with " +
                                        "private-repository access selected.",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(
                                "Recent repositories",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Column(
                                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                repositories.forEach { repository ->
                                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        Text(
                                            repository.fullName + if (repository.isPrivate) " · private" else "",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            "${repository.sizeKilobytes / 1024} MiB · ${repository.defaultBranch ?: "no default branch"}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        TextButton(
                                            enabled = !busy && canSwitchProject &&
                                                repository.sizeKilobytes <= 100L * 1024,
                                            onClick = {
                                                cloneBusy = repository.fullName
                                                launchOperation {
                                                    withContext(Dispatchers.IO) {
                                                        integration.cloneRepository(repository, repository.name)
                                                    }
                                                    cloneBusy = null
                                                    onProjectCloned(repository.name)
                                                }
                                            },
                                        ) {
                                            Text(
                                                if (!canSwitchProject) "Save/close changes to clone"
                                                else if (repository.sizeKilobytes > 100L * 1024) "Over mobile clone limit"
                                                else if (cloneBusy == repository.fullName) "Cloning…"
                                                else "Clone project",
                                            )
                                        }
                                            TextButton(
                                                enabled = !busy,
                                                onClick = {
                                                    launchOperation {
                                                        withContext(Dispatchers.IO) {
                                                            integration.setOrigin(repository)
                                                        }
                                                        message = "Set origin to ${repository.fullName}. Push to publish local commits."
                                                    }
                                                },
                                            ) { Text("Set current project's origin") }
                                    }
                                }
                                if (repositories.isEmpty()) Text("No repositories loaded.")
                            }
                        }
                    }
                    else -> {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                        if (!canSwitchProject) {
                            Text(
                                "Save edited files and wait for project loading before changing Git state.",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row {
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    launchOperation {
                                        withContext(Dispatchers.IO) { integration.initializeLocalRepository() }
                                        refreshLocalStatusNow()
                                    }
                                },
                            ) { Text("Initialize Git") }
                            TextButton(enabled = !busy, onClick = ::refreshLocalStatus) { Text("Refresh status") }
                            TextButton(
                                enabled = !busy && login != null && canSwitchProject,
                                onClick = {
                                    launchOperation {
                                        val result = withContext(Dispatchers.IO) { integration.pull() }
                                        if (!result.successful) {
                                            throw IOException(
                                                "Git pull did not complete successfully: ${result.message}" +
                                                    if (result.conflicts.isEmpty()) "" else
                                                        " · resolve conflicts in: ${result.conflicts.joinToString()}"
                                            )
                                        }
                                        message = "Pull completed: ${result.message}" +
                                            if (result.conflicts.isEmpty()) "" else " · conflicts: ${result.conflicts.joinToString()}"
                                        localStatus = withContext(Dispatchers.IO) { integration.repositoryStatus() }
                                    }
                                },
                            ) { Text("Pull") }
                            TextButton(
                                enabled = !busy && login != null && canSwitchProject,
                                onClick = { showPushConfirmation = true },
                            ) { Text("Push") }
                        }
                        localStatus?.let { status ->
                            Text(
                                "Branch: ${status.branch ?: "unborn"} · " +
                                    if (status.clean) "clean" else "changes present",
                            )
                            Text(
                                "Staged: ${status.staged.size} · Modified: ${status.modified.size} · " +
                                    "Untracked: ${status.untracked.size}",
                            )
                            if (status.conflicts.isNotEmpty()) {
                                Text("Conflicts", color = MaterialTheme.colorScheme.error)
                                status.conflicts.forEach { path ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(onClick = { onOpenConflictFile(path) }) {
                                            Text("Open $path", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        TextButton(
                                            enabled = !busy && canSwitchProject,
                                            onClick = {
                                                launchOperation {
                                                    withContext(Dispatchers.IO) { integration.markResolved(path) }
                                                    refreshLocalStatusNow()
                                                }
                                            },
                                        ) { Text("Mark resolved") }
                                    }
                                }
                            }
                        }
                        Row {
                            TextButton(
                                enabled = !busy && canSwitchProject,
                                onClick = {
                                    launchOperation {
                                        commits.clear()
                                        commits.addAll(withContext(Dispatchers.IO) { integration.history() })
                                        historyText = commits.joinToString("\n\n") {
                                            "${it.shortId} · ${it.author}\n${it.message}"
                                        }.ifBlank { "No commits yet." }
                                    }
                                },
                            ) { Text("History") }
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    launchOperation {
                                        diffText = withContext(Dispatchers.IO) { integration.diff() }
                                            .ifBlank { "No staged or unstaged changes." }
                                    }
                                },
                            ) { Text("Diff") }
                        }
                        historyText?.takeIf(String::isNotBlank)?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                        diffText?.takeIf(String::isNotBlank)?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Branches", style = MaterialTheme.typography.titleSmall)
                        branches.forEach { branch ->
                            TextButton(
                                enabled = !busy && canSwitchProject,
                                onClick = {
                                    launchOperation {
                                        withContext(Dispatchers.IO) {
                                            integration.checkoutBranch(branch)
                                        }
                                        refreshLocalStatusNow()
                                    }
                                },
                            ) { Text("Checkout $branch") }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = newBranchName,
                                onValueChange = { newBranchName = it },
                                label = { Text("New branch") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                enabled = !busy && canSwitchProject && newBranchName.isNotBlank(),
                                onClick = {
                                    launchOperation {
                                        withContext(Dispatchers.IO) {
                                            integration.checkoutBranch(newBranchName.trim(), create = true)
                                        }
                                        newBranchName = ""
                                        refreshLocalStatusNow()
                                    }
                                },
                            ) { Text("Create") }
                        }
                        Text("Commit", style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(
                            value = commitMessage,
                            onValueChange = { commitMessage = it.take(500) },
                            label = { Text("Commit message") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row {
                            OutlinedTextField(
                                value = authorName,
                                onValueChange = { authorName = it.take(120) },
                                label = { Text("Author name") },
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(
                                value = authorEmail,
                                onValueChange = { authorEmail = it.take(120) },
                                label = { Text("Author email") },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        TextButton(
                            enabled = !busy && canSwitchProject,
                            onClick = {
                                launchOperation {
                                    val id = withContext(Dispatchers.IO) {
                                        integration.commit(commitMessage, authorName, authorEmail)
                                    }
                                    commitMessage = ""
                                    message = "Created commit ${id.take(12)}."
                                    refreshLocalStatusNow()
                                }
                            },
                        ) { Text("Commit all non-recovery project files") }
                        }
                    }
                }
            }
        }
    }
    if (showPushConfirmation) {
        AlertDialog(
            onDismissRequest = { showPushConfirmation = false },
            title = { Text("Publish local commits to GitHub?") },
            text = {
                Text(
                    "This sends commits from every local branch to the configured GitHub remote. " +
                        "Your project source and committed changes may become visible to people with access " +
                        "to that repository. Review the Diff and confirm that the remote and repository " +
                        "visibility are correct before continuing."
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        showPushConfirmation = false
                        launchOperation {
                            val updates = withContext(Dispatchers.IO) { integration.push() }
                            message = updates.joinToString().ifBlank { "Push completed with no ref updates." }
                            refreshLocalStatusNow()
                        }
                    },
                ) { Text("Publish commits") }
            },
            dismissButton = {
                TextButton(onClick = { showPushConfirmation = false }) { Text("Cancel") }
            },
        )
    }
}
