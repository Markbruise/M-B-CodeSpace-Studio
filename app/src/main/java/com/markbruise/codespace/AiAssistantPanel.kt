package com.markbruise.codespace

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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AiAssistantPanel(
    service: AiAssistantService?,
    initialContext: String = "",
    currentFileName: String? = null,
    onApplyResponse: ((String) -> Unit)? = null,
    onCreateProject: ((String) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var providerId by rememberSaveable { mutableStateOf(AiProviderId.OPENAI) }
    var details by remember { mutableStateOf<AiConnectionDetails?>(null) }
    var endpoint by remember { mutableStateOf(AiAssistantService.OPENAI_ENDPOINT) }
    var model by remember { mutableStateOf(AiAssistantService.OPENAI_DEFAULT_MODEL) }
    var apiKey by remember { mutableStateOf("") }
    var task by rememberSaveable { mutableStateOf(AiTask.CHAT) }
    var taskMenuExpanded by remember { mutableStateOf(false) }
    var userContext by remember(currentFileName, initialContext) { mutableStateOf(initialContext) }
    var pendingRequest by remember { mutableStateOf<AiRequest?>(null) }
    var pendingChatUserMessage by remember { mutableStateOf("") }
    val chatHistory = remember(providerId) { mutableStateListOf<AiChatTurn>() }
    var response by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var confirmApply by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val providerDescriptors = remember { AiProviderRegistry().descriptors() }

    LaunchedEffect(service) {
        if (service != null) {
            try {
                val current = withContext(Dispatchers.IO) { service.connectionDetails() }
                providerId = current.providerId
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                errorMessage = error.message ?: "Could not read the AI provider settings."
            }
        }
    }

    LaunchedEffect(service, providerId) {
        if (service != null) {
            try {
                val current = withContext(Dispatchers.IO) { service.connectionDetails(providerId) }
                details = current
                endpoint = current.endpoint.ifBlank { providerEndpoint(providerId) }
                model = current.model.ifBlank { providerModel(providerId) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                errorMessage = error.message ?: "Could not read the AI provider settings."
            }
        }
    }

    // AiStudioScreen owns the single bounded vertical scroll container.
    // A nested fillMaxSize + verticalScroll here causes unbounded-height measurement.
    Column(
        Modifier.fillMaxWidth().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("AI Studio", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(
            "Requests use only the context shown here and require confirmation. Project files are not sent automatically.",
            style = MaterialTheme.typography.bodySmall,
        )
        if (service == null) {
            Text("No AI provider service is available in this workspace.")
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                providerDescriptors.forEach { descriptor ->
                    Card(
                        onClick = {
                            providerId = descriptor.id
                            details = null
                            errorMessage = null
                            response = null
                        },
                        enabled = !busy,
                        colors = CardDefaults.cardColors(
                            containerColor = if (providerId == descriptor.id) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        ),
                        modifier = Modifier.width(188.dp),
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(descriptor.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                when {
                                    descriptor.id == providerId && details?.isConfigured == true -> "Configured"
                                    descriptor.available -> "Configure with your key"
                                    else -> "Awaiting approved sign-in"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            providerDescriptors.firstOrNull { it.id == providerId }?.let {
                Text(it.status, style = MaterialTheme.typography.bodySmall)
            }
            if (providerId == AiProviderId.GITHUB_COPILOT) {
                Text(
                    "Copilot is not connected: this build has no approved Copilot sign-in or public provider API integration.",
                    color = MaterialTheme.colorScheme.tertiary,
                )
            } else {
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it.take(500) },
                    label = {
                        Text(
                            if (providerId == AiProviderId.CUSTOM) "HTTPS chat-completions endpoint"
                            else "Provider HTTPS endpoint",
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = providerId == AiProviderId.OPENAI || providerId == AiProviderId.CUSTOM,
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it.take(120) },
                    label = { Text("Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it.take(16_384) },
                    label = { Text(if (details?.isConfigured == true) "Replace saved API key" else "API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = !busy && apiKey.isNotBlank(),
                        onClick = {
                            busy = true
                            errorMessage = null
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        service.configure(providerId, endpoint, model, apiKey)
                                    }
                                    apiKey = ""
                                    details = withContext(Dispatchers.IO) {
                                        service.connectionDetails(providerId)
                                    }
                                } catch (error: Exception) {
                                    if (error is CancellationException) throw error
                                    errorMessage = error.message ?: "Could not save AI provider settings."
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text("Save provider") }
                    TextButton(
                        enabled = !busy && details?.isConfigured == true,
                        onClick = {
                            busy = true
                            errorMessage = null
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { service.disconnect(providerId) }
                                    details = AiConnectionDetails("", "", false, providerId)
                                    apiKey = ""
                                    response = null
                                } catch (error: Exception) {
                                    if (error is CancellationException) throw error
                                    errorMessage = error.message ?: "Could not disconnect the AI provider."
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text("Disconnect") }
                }
                Text(
                    if (details?.isConfigured == true) {
                        "Provider configured: ${providerId.title}. The key is stored using Android Keystore encryption."
                    } else {
                        "${providerId.title} is not configured."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (task == AiTask.CHAT && chatHistory.isNotEmpty()) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            chatHistory.clear()
                            response = null
                        },
                    ) { Text("Clear chat") }
                    chatHistory.forEach { turn ->
                        Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                            Column(Modifier.fillMaxWidth().padding(8.dp)) {
                                Text("You", fontWeight = FontWeight.SemiBold)
                                Text(turn.user)
                                Spacer(Modifier.height(6.dp))
                                Text(providerId.title, fontWeight = FontWeight.SemiBold)
                                Text(turn.assistant)
                            }
                        }
                    }
                }
                TextButton(enabled = !busy, onClick = { taskMenuExpanded = true }) {
                    Text("Task: ${task.title}")
                }
                DropdownMenu(
                    expanded = taskMenuExpanded,
                    onDismissRequest = { taskMenuExpanded = false },
                ) {
                    AiTask.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.title) },
                            onClick = {
                                task = option
                                taskMenuExpanded = false
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = userContext,
                    onValueChange = { userContext = it.take(AiRequest.MAX_CONTEXT_LENGTH) },
                    label = {
                        Text(
                            when {
                                task == AiTask.CHAT && currentFileName != null ->
                                    "Message with context from $currentFileName"
                                task == AiTask.CHAT -> "Paste code, error text, or your request"
                                currentFileName != null ->
                                    "Context for $currentFileName (review before sending)"
                                else -> "Paste code, error text, or your request"
                            },
                        )
                    },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    enabled = !busy && details?.isConfigured == true && userContext.isNotBlank(),
                    onClick = {
                        try {
                            val currentMessage = userContext.trim()
                            val requestContext = if (task == AiTask.CHAT && chatHistory.isNotEmpty()) {
                                buildString {
                                    chatHistory.forEach { turn ->
                                        append("User: ").append(turn.user)
                                            .append("\nAssistant: ").append(turn.assistant)
                                            .append("\n\n")
                                    }
                                    append("User: ").append(currentMessage)
                                }
                            } else {
                                currentMessage
                            }
                            pendingRequest = AiRequest(task, requestContext)
                            pendingChatUserMessage = currentMessage
                            errorMessage = null
                        } catch (error: IllegalArgumentException) {
                            errorMessage = "Enter up to ${AiRequest.MAX_CONTEXT_LENGTH} characters of context."
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Review and send") }
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                        Text("Waiting for provider…", Modifier.padding(start = 8.dp))
                    }
                }
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                response?.let {
                    Text("Provider response", style = MaterialTheme.typography.titleSmall)
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(it, Modifier.fillMaxWidth().padding(8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                    if (onApplyResponse != null && currentFileName != null &&
                        task in setOf(AiTask.EDIT_FILE, AiTask.AGENT)
                    ) {
                        TextButton(onClick = { confirmApply = true }) {
                            Text("Review replacement for $currentFileName")
                        }
                    }
                    if (onCreateProject != null && task == AiTask.CREATE_PROJECT) {
                        TextButton(onClick = { onCreateProject(it) }) {
                            Text("Review generated project files")
                        }
                    }
                }
            }
        }
    }

    pendingRequest?.let { request ->
        AlertDialog(
            onDismissRequest = { pendingRequest = null },
            title = { Text("Review AI request") },
            text = {
                Column(Modifier.fillMaxWidth().height(360.dp).verticalScroll(rememberScrollState())) {
                    Text("Provider: ${providerId.title}")
                    Text("Model: ${details?.model ?: "Unavailable"}")
                    Spacer(Modifier.height(8.dp))
                    Text("Exact messages to be sent:")
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(
                            request.consentText(),
                            Modifier.fillMaxWidth().padding(8.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        pendingRequest = null
                        busy = true
                        response = null
                        errorMessage = null
                        val chatMessage = pendingChatUserMessage
                        scope.launch {
                            try {
                                val generated = withContext(Dispatchers.IO) {
                                    service?.generate(providerId, request)
                                }
                                response = generated
                                if (request.task == AiTask.CHAT && generated != null) {
                                    if (chatHistory.size >= MAX_CHAT_TURNS) chatHistory.removeAt(0)
                                    chatHistory.add(AiChatTurn(chatMessage, generated))
                                    userContext = ""
                                }
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                errorMessage = error.message ?: "The AI provider request failed."
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text("Send to provider") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRequest = null }) { Text("Cancel") }
            },
        )
    }

    if (confirmApply && response != null && onApplyResponse != null && currentFileName != null) {
        AlertDialog(
            onDismissRequest = { confirmApply = false },
            title = { Text("Review file replacement") },
            text = {
                Text(
                    "Replace the editor contents of $currentFileName with the complete AI response? " +
                        "Nothing is saved until you review and save the file.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onApplyResponse(response.orEmpty())
                        confirmApply = false
                    },
                ) { Text("Use response in editor") }
            },
            dismissButton = {
                TextButton(onClick = { confirmApply = false }) { Text("Cancel") }
            },
        )
    }
}

private fun providerEndpoint(providerId: AiProviderId): String =
    when (providerId) {
        AiProviderId.OPENAI -> AiAssistantService.OPENAI_ENDPOINT
        AiProviderId.FREEMODEL -> AiAssistantService.FREEMODEL_ENDPOINT
        AiProviderId.GEMINI -> AiAssistantService.GEMINI_ENDPOINT
        AiProviderId.ANTHROPIC -> AiAssistantService.ANTHROPIC_ENDPOINT
        AiProviderId.CUSTOM -> AiAssistantService.OPENAI_ENDPOINT
        AiProviderId.GITHUB_COPILOT -> ""
    }

private fun providerModel(providerId: AiProviderId): String =
    when (providerId) {
        AiProviderId.OPENAI -> AiAssistantService.OPENAI_DEFAULT_MODEL
        AiProviderId.FREEMODEL -> AiAssistantService.FREEMODEL_DEFAULT_MODEL
        AiProviderId.GEMINI -> AiAssistantService.GEMINI_DEFAULT_MODEL
        AiProviderId.ANTHROPIC -> AiAssistantService.ANTHROPIC_DEFAULT_MODEL
        AiProviderId.CUSTOM, AiProviderId.GITHUB_COPILOT -> ""
    }

private data class AiChatTurn(val user: String, val assistant: String)

private const val MAX_CHAT_TURNS = 20
