package com.markbruise.codespace

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProjectCreationScreen(
    store: StudioProjectStore,
    gitHubIntegration: GitHubIntegration?,
    onBack: () -> Unit,
    onProjectReady: () -> Unit,
    onOpenAiStudio: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var projectName by rememberSaveable { mutableStateOf("") }
    var location by rememberSaveable { mutableStateOf("") }
    var archiveUrl by rememberSaveable { mutableStateOf("") }
    var selectedTemplateId by rememberSaveable { mutableStateOf("empty") }
    var selectedLanguage by rememberSaveable { mutableStateOf("Other") }
    var languageMenuExpanded by remember { mutableStateOf(false) }
    var showGitHubImport by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun performImport(name: String, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        errorMessage = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { operation() }
                withContext(Dispatchers.IO) { store.openProject(if (location.isBlank()) name else "${location.trimEnd('/')}/$name") }
                onProjectReady()
            } catch (error: IOException) {
                errorMessage = error.message ?: "Could not import the project."
            } finally {
                busy = false
            }
        }
    }

    val deviceImportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                val name = projectName.trim()
                if (name.isBlank()) {
                    errorMessage = "Enter a project name before importing."
                } else {
                    performImport(name) {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: throw IOException("Could not open the selected project archive.")
                        input.use { store.importProject(name, it, location) }
                    }
                }
            }
        }

    val templates = remember(store) { store.availableProjectTemplates() }
    val selectedTemplate = templates.firstOrNull { it.id == selectedTemplateId }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onBack) { Text("Back") }
                Column(Modifier.weight(1f)) {
                    Text("New Project", style = MaterialTheme.typography.titleLarge)
                    Text("Create a local project or import an existing one.", style = MaterialTheme.typography.bodySmall)
                }
                if (busy) CircularProgressIndicator(Modifier.width(24.dp), strokeWidth = 2.dp)
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = projectName,
                    onValueChange = { projectName = it.take(100) },
                    label = { Text("Project name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                )
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it.take(200) },
                    label = { Text("Location inside Projects (optional)") },
                    supportingText = {
                        Text(
                            "App-private storage: projects/<location>/<project name>. " +
                                "GitHub clones use the default Projects folder.",
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                )
                TextButton(
                    onClick = { languageMenuExpanded = true },
                    enabled = !busy,
                    modifier = Modifier.semantics { contentDescription = "Project language: $selectedLanguage" },
                ) { Text("Programming language: $selectedLanguage") }
                DropdownMenu(
                    expanded = languageMenuExpanded,
                    onDismissRequest = { languageMenuExpanded = false },
                ) {
                    PROJECT_LANGUAGES.forEach { language ->
                        DropdownMenuItem(
                            text = { Text(language) },
                            onClick = {
                                selectedLanguage = language
                                languageMenuExpanded = false
                            },
                        )
                    }
                }
                Text("Choose a template", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                templates.forEach { template ->
                    TemplateCard(
                        title = template.title,
                        description = template.description,
                        selected = selectedTemplateId == template.id,
                        enabled = !busy,
                        onClick = {
                            selectedTemplateId = template.id
                            selectedLanguage = template.language
                        },
                    )
                }
                TemplateCard(
                    title = "Import from GitHub",
                    description = if (gitHubIntegration == null) {
                        "GitHub is unavailable in this workspace."
                    } else {
                        "Authorize GitHub and clone a repository using the existing secure device flow."
                    },
                    selected = false,
                    enabled = !busy && gitHubIntegration != null,
                    onClick = { showGitHubImport = true },
                )
                TemplateCard(
                    title = "Import from Device",
                    description = "Import a ZIP archive from Android document storage.",
                    selected = false,
                    enabled = !busy,
                    onClick = { deviceImportLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
                )
                Text("Import from URL", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = archiveUrl,
                    onValueChange = { archiveUrl = it.take(2_000) },
                    label = { Text("HTTPS project ZIP URL") },
                    supportingText = { Text("Redirects are not followed. Download and expanded archive sizes are bounded.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                )
                TextButton(
                    onClick = {
                        val name = projectName.trim()
                        if (name.isBlank()) {
                            errorMessage = "Enter a project name before importing."
                        } else {
                            performImport(name) {
                                ProjectArchiveDownloader.importFromUrl(store, name, location, archiveUrl)
                            }
                        }
                    },
                    enabled = !busy && archiveUrl.isNotBlank(),
                ) { Text("Import archive URL") }
                TemplateCard(
                    title = "AI Project Builder",
                    description = "Open AI Studio to plan and generate project content with a configured provider.",
                    selected = selectedTemplateId == "ai-builder",
                    enabled = !busy,
                    onClick = {
                        val name = projectName.trim()
                        if (name.isBlank()) {
                            errorMessage = "Enter a project name before starting the AI Project Builder."
                        } else {
                            busy = true
                            errorMessage = null
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        store.createProject(name, location, "empty", selectedLanguage)
                                    }
                                    selectedTemplateId = "ai-builder"
                                    val prompt =
                                        "Build a $selectedLanguage project named \"$name\". Ask me for missing requirements, then propose a file structure and complete starter code as JSON project files."
                                    onOpenAiStudio(prompt)
                                } catch (error: IOException) {
                                    errorMessage = error.message ?: "Could not create the AI project workspace."
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                )
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (selectedTemplateId != "ai-builder" && selectedTemplate != null) {
                    if (selectedTemplate.language != "Other" &&
                        selectedTemplate.language != selectedLanguage
                    ) {
                        Text(
                            "${selectedTemplate.title} uses ${selectedTemplate.language}. " +
                                "Select the matching language or choose another template.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Button(
                        onClick = {
                            val name = projectName.trim()
                            if (name.isBlank()) {
                                errorMessage = "Enter a project name."
                            } else {
                                busy = true
                                errorMessage = null
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            store.createProject(name, location, selectedTemplate.id, selectedLanguage)
                                        }
                                        onProjectReady()
                                    } catch (error: IOException) {
                                        errorMessage = error.message ?: "Could not create the project."
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        enabled = !busy && projectName.isNotBlank() &&
                            (selectedTemplate.language == "Other" ||
                                selectedTemplate.language == selectedLanguage),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Create ${selectedTemplate.title}") }
                } else {
                    Text(
                        "AI Project Builder is a guided AI workflow; it does not create source files until you review and apply generated content.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    if (showGitHubImport && gitHubIntegration != null) {
        GitHubWorkspaceDialog(
            integration = gitHubIntegration,
            canSwitchProject = true,
            onProjectCloned = { onProjectReady() },
            onOpenConflictFile = { errorMessage = "Resolve Git conflicts from Source Control after opening the project." },
            onDismiss = { showGitHubImport = false },
        )
    }
}

@Composable
private fun TemplateCard(
    title: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val PROJECT_LANGUAGES =
    listOf("Other", "Kotlin", "Java", "Python", "HTML/CSS/JavaScript")
