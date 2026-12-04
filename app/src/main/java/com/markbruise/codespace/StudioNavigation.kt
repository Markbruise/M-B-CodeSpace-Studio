package com.markbruise.codespace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class StudioDestination(val route: String, val title: String)

val STUDIO_DESTINATIONS = listOf(
    StudioDestination("home", "Home"),
    StudioDestination("projects", "Projects"),
    StudioDestination("new-project", "New Project"),
    StudioDestination("ai-studio", "AI Studio"),
    StudioDestination("source-control", "Source Control"),
    StudioDestination("extensions", "Extensions"),
    StudioDestination("development", "Development"),
    StudioDestination("build-deploy", "Build & Deploy"),
    StudioDestination("settings", "Settings"),
)

@Composable
fun StudioNavigationMenu(
    currentRoute: String,
    onNavigate: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    TextButton(
        onClick = { expanded = true },
        modifier = Modifier.semantics { contentDescription = "Main navigation" },
    ) { Text("Navigate") }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        STUDIO_DESTINATIONS.forEach { destination ->
            DropdownMenuItem(
                text = {
                    Text(
                        if (currentRoute == destination.route) {
                            "${destination.title}  •"
                        } else {
                            destination.title
                        },
                    )
                },
                onClick = {
                    expanded = false
                    onNavigate(destination.route)
                },
            )
        }
    }
}

@Composable
fun StudioRouteHeader(
    currentRoute: String,
    onNavigate: (String) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioNavigationMenu(currentRoute, onNavigate)
            Text(
                STUDIO_DESTINATIONS.first { it.route == currentRoute }.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun StudioProjectsScreen(
    store: StudioProjectStore,
    onOpenProject: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var projects by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedProject by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    androidx.compose.runtime.LaunchedEffect(store) {
        try {
            projects = withContext(Dispatchers.IO) { store.projectNames() }
        } catch (error: IOException) {
            errorMessage = error.message ?: "Could not load projects."
        } finally {
            loading = false
        }
    }
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Projects on this device", style = MaterialTheme.typography.titleLarge)
        Text(
            "Stored in app-private storage. Export a ZIP to move a project to another device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.width(20.dp), strokeWidth = 2.dp)
                Text("Loading projects…")
            }
        } else if (projects.isEmpty() && errorMessage == null) {
            Text("No projects yet. Create one from New Project.")
        }
        projects.forEach { name ->
            Card(
                onClick = { selectedProject = name },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (name == store.activeProject()) "Currently open" else "Local project",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = { selectedProject = name }) { Text("Open") }
                }
            }
        }
        errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    selectedProject?.let { project ->
        AlertDialog(
            onDismissRequest = { selectedProject = null },
            title = { Text("Open $project?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Unsaved documents should be saved before switching projects.")
                    errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.openProject(project) }
                                selectedProject = null
                                onOpenProject(project)
                            } catch (error: IOException) {
                                errorMessage = error.message ?: "Could not open the project."
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text("Open project") }
            },
            dismissButton = {
                TextButton(onClick = { selectedProject = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
fun SourceControlScreen(
    integration: GitHubIntegration?,
    onProjectCloned: () -> Unit,
) {
    var showGit by remember { mutableStateOf(false) }
    var conflictFile by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Source Control", style = MaterialTheme.typography.titleLarge)
        Text(
            "Git operations use the existing JGit workspace and GitHub device authorization. " +
                "GitHub connection requires a public OAuth client ID configured at build time.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(enabled = integration != null, onClick = { showGit = true }) {
            Text("Open GitHub and Git")
        }
        if (integration == null) {
            Text("Source control is unavailable in this workspace.", color = MaterialTheme.colorScheme.tertiary)
        }
    }
    if (showGit && integration != null) {
        GitHubWorkspaceDialog(
            integration = integration,
            canSwitchProject = true,
            onProjectCloned = { onProjectCloned() },
            onOpenConflictFile = {
                conflictFile = it
                showGit = false
            },
            onDismiss = { showGit = false },
        )
    }
    conflictFile?.let { path ->
        AlertDialog(
            onDismissRequest = { conflictFile = null },
            title = { Text("Resolve conflict") },
            text = { Text("Open $path from the workspace explorer and resolve the conflict manually.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        conflictFile = null
                        onProjectCloned()
                    },
                ) { Text("Go to workspace") }
            },
            dismissButton = {
                TextButton(onClick = { conflictFile = null }) { Text("Close") }
            },
        )
    }
}

@Composable
fun StudioCapabilityScreen(
    route: String,
    onOpenHome: () -> Unit,
    projectStore: StudioProjectStore? = null,
) {
    if (route == "development" && projectStore != null) {
        ProjectDevelopmentScreen(projectStore, onOpenHome)
        return
    }
    val (title, description, status) = when (route) {
        "development" -> Triple(
            "Development",
            "The integrated workspace supports code editing and a sandboxed, local HTML/CSS/JavaScript preview.",
            "An operating-system terminal, language runtimes, debugger, and Android build runtime are not enabled.",
        )
        else -> Triple(
            "Build & Deploy",
            "Build and deployment workflows are not enabled in this version.",
            "No build is simulated. Android build execution and app deployment require a verified isolated runtime.",
        )
    }
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(description, style = MaterialTheme.typography.bodyMedium)
        Card(Modifier.fillMaxWidth()) {
            Text(
                status,
                Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        Button(onClick = onOpenHome) { Text("Open workspace") }
    }
}

@Composable
private fun ProjectDevelopmentScreen(
    store: StudioProjectStore,
    onOpenHome: () -> Unit,
) {
    var findings by remember { mutableStateOf<List<ProjectDiagnostic>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val projectName = remember(store) { runCatching { store.activeProject() }.getOrDefault("Current project") }

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Development", style = MaterialTheme.typography.titleLarge)
        Text("Project: $projectName", style = MaterialTheme.typography.titleMedium)
        Text(
            "Run read-only checks for supported source and JSON files. These checks are advisory, not a compiler or debugger.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !scanning,
                onClick = {
                    scanning = true
                    error = null
                    scope.launch {
                        try {
                            findings = withContext(Dispatchers.IO) {
                                store.listFiles()
                                    .filter { it.substringAfterLast('.', "").lowercase() in setOf("kt", "kts", "java", "js", "jsx", "ts", "tsx", "py", "json") }
                                    .take(500)
                                    .associateWith { store.readFile(it) }
                                    .let(ProjectDiagnostics::analyzeAll)
                            }
                        } catch (failure: Exception) {
                            error = failure.message ?: "Could not inspect this project."
                        } finally {
                            scanning = false
                        }
                    }
                },
            ) { Text(if (scanning) "Scanning…" else "Run diagnostics") }
            Button(onClick = onOpenHome) { Text("Workspace") }
        }
        if (scanning) CircularProgressIndicator()
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        findings?.let { results ->
            val warningCount = results.count { it.severity == ProjectDiagnostic.Severity.WARNING }
            val errorCount = results.count { it.severity == ProjectDiagnostic.Severity.ERROR }
            Text("Results: ${results.size} findings · $errorCount errors · $warningCount warnings")
            if (results.isEmpty()) {
                Text("No findings from the available checks.")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    results.forEach { finding ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "${finding.severity} · ${finding.file}:${finding.line}:${finding.column} · ${finding.code}",
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(finding.message, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Text(
                "Runtime status: WebView preview is available for local web projects. Terminal, language execution, debugging, and Android builds are not enabled yet.",
                Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
}

@Composable
fun StudioRouteFrame(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        StudioRouteHeader(currentRoute, onNavigate)
        androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxWidth()) {
            content()
        }
    }
}
