package com.markbruise.codespace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AiStudioScreen(
    service: AiAssistantService?,
    projectStore: StudioProjectStore,
    onBack: () -> Unit,
    initialPrompt: String = "",
    onProjectFilesChanged: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val files = remember { mutableStateListOf<String>() }
    var fileMenuExpanded by remember { mutableStateOf(false) }
    var selectedFile by remember { mutableStateOf<String?>(null) }
    var fileContext by remember { mutableStateOf(initialPrompt) }
    var editedContents by remember { mutableStateOf<String?>(null) }
    var pendingGeneratedFiles by remember { mutableStateOf<Map<String, String>?>(null) }
    var generatedFolderName by remember { mutableStateOf("ai-generated") }
    var confirmGeneratedProject by remember { mutableStateOf(false) }
    var contextRevision by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var loadingFiles by remember { mutableStateOf(true) }

    LaunchedEffect(projectStore) {
        try {
            files.clear()
            files.addAll(withContext(Dispatchers.IO) { projectStore.listFiles() })
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            errorMessage = error.message ?: "Could not load project files."
        } finally {
            loadingFiles = false
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onBack) { Text("Back") }
                Column {
                    Text("AI Studio", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Provider configuration, chat, coding tasks, and reviewed file edits",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(enabled = !busy, onClick = { fileMenuExpanded = true }) {
                    Text(selectedFile ?: "Choose project file")
                }
                DropdownMenu(
                    expanded = fileMenuExpanded,
                    onDismissRequest = { fileMenuExpanded = false },
                ) {
                    files.forEach { path ->
                        DropdownMenuItem(
                            text = { Text(path) },
                            onClick = {
                                selectedFile = path
                                fileContext = ""
                                editedContents = null
                                infoMessage = null
                                fileMenuExpanded = false
                            },
                        )
                    }
                }
                TextButton(
                    enabled = !busy && selectedFile != null,
                    onClick = {
                        val path = selectedFile ?: return@TextButton
                        busy = true
                        errorMessage = null
                        scope.launch {
                            try {
                                val contents = withContext(Dispatchers.IO) { projectStore.readFile(path) }
                                if (contents.length > AiRequest.MAX_CONTEXT_LENGTH) {
                                    throw IOException(
                                        "This file is larger than the AI context limit. Paste only the relevant section.",
                                    )
                                }
                                fileContext = contents
                                contextRevision += 1
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                errorMessage = error.message ?: "Could not read the selected file."
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text("Load context") }
            }
            Text(
                "Project: ${projectStore.activeProject()}. Loading a file is local; it is sent only after you review the exact request.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (loadingFiles) Text("Loading project files…")
            else if (files.isEmpty()) Text("This project has no files yet. Use AI Project Generation to create a reviewed starter structure.")
            errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            infoMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                key(selectedFile, contextRevision) {
                    AiAssistantPanel(
                        service = service,
                        initialContext = fileContext,
                        currentFileName = selectedFile,
                        onApplyResponse = { contents -> editedContents = contents },
                        onCreateProject = { response ->
                            try {
                                pendingGeneratedFiles = AiGeneratedProjectParser.parse(response)
                                errorMessage = null
                                confirmGeneratedProject = true
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                errorMessage = error.message ?: "Could not read the generated project files."
                            }
                        },
                    )
                }
                editedContents?.let { contents ->
                    Text("Review generated file contents", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = contents,
                        onValueChange = { editedContents = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 8,
                        maxLines = 20,
                    )
                    Button(
                        enabled = !busy && selectedFile != null,
                        onClick = {
                            val path = selectedFile ?: return@Button
                            busy = true
                            errorMessage = null
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { projectStore.saveFile(path, contents) }
                                    fileContext = contents
                                    editedContents = null
                                    contextRevision += 1
                                    infoMessage = "Saved $path. Review changes in the workspace before running it."
                                    onProjectFilesChanged()
                                } catch (error: Exception) {
                                    if (error is CancellationException) throw error
                                    errorMessage = error.message ?: "Could not save the edited file."
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Save reviewed file") }
                }
                if (busy) Text("Working…")
            }
            Text(
                "Agent mode is limited to one approved provider response. It cannot run commands or modify files without review.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    pendingGeneratedFiles?.let { generatedFiles ->
        if (confirmGeneratedProject) {
            AlertDialog(
                onDismissRequest = {
                    confirmGeneratedProject = false
                    pendingGeneratedFiles = null
                },
                title = { Text("Review generated project files") },
                text = {
                    Column(
                        Modifier.fillMaxWidth().height(360.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("${generatedFiles.size} files will be created in the current project.")
                        OutlinedTextField(
                            value = generatedFolderName,
                            onValueChange = { generatedFolderName = it.take(100) },
                            label = { Text("New folder name") },
                            singleLine = true,
                        )
                        generatedFiles.keys.forEach { path ->
                            Text(path, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            "AI output is untrusted. Review the response above and inspect files before running them.",
                            color = MaterialTheme.colorScheme.tertiary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !busy && generatedFolderName.isNotBlank(),
                        onClick = {
                            busy = true
                            errorMessage = null
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        projectStore.createGeneratedProject(generatedFolderName, generatedFiles)
                                        files.clear()
                                        files.addAll(projectStore.listFiles())
                                    }
                                    pendingGeneratedFiles = null
                                    confirmGeneratedProject = false
                                    infoMessage = "Created ${generatedFiles.size} files in $generatedFolderName."
                                    onProjectFilesChanged()
                                } catch (error: Exception) {
                                    if (error is CancellationException) throw error
                                    errorMessage = error.message ?: "Could not create the generated files."
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text("Create files") }
                },
                dismissButton = {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            confirmGeneratedProject = false
                            pendingGeneratedFiles = null
                        },
                    ) { Text("Cancel") }
                },
            )
        }
    }
}
