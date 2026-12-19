package com.markbruise.codespace

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun UpdateCenterScreen(
    repository: UpdateCenterRepository,
    extensionManager: ExtensionManager,
    aiAssistantService: AiAssistantService?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var snapshot by remember { mutableStateOf(UpdateCenterSnapshot()) }
    var manifest by remember { mutableStateOf<RemoteUpdateManifest?>(null) }
    var extensionCheck by remember { mutableStateOf<ExtensionUpdateCheck?>(null) }
    var providerCatalog by remember { mutableStateOf<AiProviderCatalog?>(null) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    val extensionErrors = remember { mutableStateListOf<String>() }

    fun reloadLocalState() {
        try {
            snapshot = repository.snapshot()
            manifest = repository.availableManifest()
            downloadedApk = snapshot.installedApkPath?.let(::File)?.takeIf(File::isFile)
        } catch (error: IOException) {
            errorMessage = error.message ?: "Could not read update-center history."
        }
    }

    fun performOperation(operation: suspend () -> String) {
        if (busy) return
        busy = true
        errorMessage = null
        infoMessage = null
        scope.launch {
            try {
                infoMessage = withContext(Dispatchers.IO) { operation() }
                reloadLocalState()
            } catch (error: IOException) {
                errorMessage = error.message ?: "The update operation failed."
                reloadLocalState()
            } catch (error: SecurityException) {
                errorMessage = error.message ?: "Android denied this update operation."
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(repository) {
        try {
            reloadLocalState()
            providerCatalog = withContext(Dispatchers.IO) { repository.installedAiProviderCatalog() }
            val savedTemplates = withContext(Dispatchers.IO) { repository.installedProjectTemplates() }
            if (savedTemplates.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    (context.applicationContext as StudioApplication)
                        .projectStore
                        .replaceRemoteProjectTemplates(savedTemplates)
                }
            }
        } catch (error: IOException) {
            errorMessage = error.message ?: "Could not load update-center data."
        }
    }

    val currentManifest = manifest
    val appUpdateAvailable = currentManifest?.isNewerThan(BuildConfig.VERSION_NAME) == true

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onBack, enabled = !busy) { Text("Back") }
                Column(Modifier.weight(1f)) {
                    Text("Update Center", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Verified releases, extensions, templates, and provider recommendations",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (busy) {
                    CircularProgressIndicator(
                        Modifier.width(24.dp).semantics { contentDescription = "Checking for updates" },
                        strokeWidth = 2.dp,
                    )
                }
            }
            Text("Installed version: ${BuildConfig.VERSION_NAME}")
            Text(
                "Only project release assets with verified SHA-256 checksums are accepted. " +
                    "APK installation is handed to Android and requires your approval.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    Text("Update notifications are enabled.")
                } else {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                    ) { Text("Enable update notifications") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy,
                    onClick = {
                        performOperation {
                            val checked = withContext(Dispatchers.IO) {
                                repository.checkForUpdates(BuildConfig.VERSION_NAME)
                            }
                            manifest = checked
                            if (checked.isNewerThan(BuildConfig.VERSION_NAME)) {
                                "Studio ${checked.version} is available."
                            } else {
                                "Studio is up to date."
                            }
                        }
                    },
                ) { Text("Check for updates") }
                TextButton(
                    enabled = !busy,
                    onClick = {
                        performOperation {
                            val result = withContext(Dispatchers.IO) {
                                repository.checkExtensionUpdates()
                            }
                            extensionCheck = result
                            extensionErrors.clear()
                            extensionErrors.addAll(result.failures)
                            "Found ${result.updates.size} extension update(s)."
                        }
                    },
                ) { Text("Check extensions") }
            }
            snapshot.lastCheckedMillis.takeIf { it > 0 }?.let {
                Text("Last automatic or manual check: ${java.text.DateFormat.getDateTimeInstance().format(it)}")
            }
            snapshot.errorMessage?.let { UpdateMessage(it, isError = true) }
            errorMessage?.let { UpdateMessage(it, isError = true) }
            infoMessage?.let { UpdateMessage(it, isError = false) }

            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Studio release", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    when {
                        currentManifest == null -> Text("Check GitHub Releases to load the remote version manifest.")
                        appUpdateAvailable && BuildConfig.DEBUG -> {
                            Text("Version ${currentManifest.version} is available.")
                            Text(
                                "This is a testing build. The production APK uses a different app identity and cannot replace this testing installation. Keep this build until a matching testing update is available. Export your projects before switching to the production app.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        appUpdateAvailable -> {
                            Text("Version ${currentManifest.version} is available.")
                            if (downloadedApk == null) {
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        performOperation {
                                            val file = withContext(Dispatchers.IO) {
                                                repository.downloadVerifiedApk(currentManifest)
                                            }
                                            downloadedApk = file
                                            "APK downloaded and checksum verified. Android will ask before installing."
                                        }
                                    },
                                ) { Text("Download verified APK") }
                            } else {
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        val apk = downloadedApk ?: return@Button
                                        try {
                                            val installerOpened =
                                                installVerifiedApk(context, apk, currentManifest.apk.sha256)
                                            if (installerOpened) {
                                                scope.launch(Dispatchers.IO) {
                                                    repository.recordInstallHandoff(currentManifest.version)
                                                    snapshot = repository.snapshot()
                                                }
                                            } else {
                                                infoMessage =
                                                    "Allow installs from M-B CodeSpace Studio in Android settings, then return and tap Install with Android."
                                            }
                                        } catch (error: IOException) {
                                            errorMessage = error.message ?: "Could not open Android's installer."
                                        } catch (error: SecurityException) {
                                            errorMessage = error.message ?: "Android denied the installation request."
                                        } catch (error: android.content.ActivityNotFoundException) {
                                            errorMessage = "Android does not have a package installer available."
                                        }
                                    },
                                ) { Text("Install with Android") }
                            }
                        }
                        else -> Text("No newer Studio release is available.")
                    }
                    if (currentManifest != null) {
                        TextButton(onClick = {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(currentManifest.releaseNotesUrl),
                            )
                            try {
                                context.startActivity(intent)
                            } catch (error: android.content.ActivityNotFoundException) {
                                errorMessage = "No browser is available to open the release notes."
                            }
                        }) { Text("Release notes") }
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Project templates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Remote templates are validated data and remain inert until chosen during project creation.")
                    TextButton(
                        enabled = !busy && currentManifest != null,
                        onClick = {
                            val current = currentManifest ?: return@TextButton
                            performOperation {
                                val templates = withContext(Dispatchers.IO) {
                                    repository.downloadProjectTemplates(current)
                                }
                                "${
                                    templates.size
                                } verified remote template(s) are now available in New Project."
                            }
                        },
                    ) { Text("Update template catalog") }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("AI provider configuration", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Refreshes supported-provider model recommendations only. It never changes endpoints, " +
                            "API keys, or saved provider choices.",
                    )
                    TextButton(
                        enabled = !busy && currentManifest != null,
                        onClick = {
                            val current = currentManifest ?: return@TextButton
                            performOperation {
                                providerCatalog = withContext(Dispatchers.IO) {
                                    repository.downloadAiProviderCatalog(current)
                                }
                                "AI provider recommendations updated."
                            }
                        },
                    ) { Text("Update provider recommendations") }
                    providerCatalog?.recommendedModels?.forEach { (provider, models) ->
                        Text(provider.title, style = MaterialTheme.typography.labelLarge)
                        models.forEach { model ->
                            TextButton(
                                enabled = !busy && aiAssistantService != null,
                                onClick = {
                                    performOperation {
                                        withContext(Dispatchers.IO) {
                                            aiAssistantService?.updateRecommendedModel(provider, model)
                                                ?: throw IOException("AI provider settings are unavailable.")
                                        }
                                        "Set ${provider.title} model to $model. Provider endpoints and credentials were preserved."
                                    }
                                },
                            ) { Text("Use $model") }
                        }
                    }
                    if (providerCatalog == null) {
                        Text("No remote provider recommendations have been installed yet.")
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Extension updates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (extensionCheck == null) {
                        Text("Check configured extension marketplaces for newer packages.")
                    } else if (extensionCheck?.updates.isNullOrEmpty()) {
                        Text("No extension updates found.")
                    }
                    extensionCheck?.updates?.forEach { update ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "${update.item.manifest.name} ${update.item.manifest.version}",
                                Modifier.weight(1f),
                            )
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    performOperation {
                                        val updated = withContext(Dispatchers.IO) {
                                            extensionManager.updateFromMarketplace(
                                                update.item,
                                                update.marketplaceUrl,
                                            )
                                        }
                                        extensionCheck = extensionCheck?.copy(
                                            updates = extensionCheck?.updates.orEmpty().filterNot {
                                                it.item.manifest.identifier == updated.manifest.identifier
                                            },
                                        )
                                        "Updated ${updated.manifest.name} ${updated.manifest.version}."
                                    }
                                },
                            ) { Text("Update") }
                        }
                    }
                    extensionErrors.forEach { UpdateMessage(it, isError = true) }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Update history", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (snapshot.history.isEmpty()) Text("No update activity yet.")
                    snapshot.history.asReversed().forEach { entry ->
                        Text(
                            "${java.text.DateFormat.getDateTimeInstance().format(entry.timestampMillis)} — ${entry.message}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            Spacer(Modifier.padding(2.dp))
        }
    }
}

@Composable
private fun UpdateMessage(message: String, isError: Boolean) {
    Text(
        message,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodySmall,
    )
}
