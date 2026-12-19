package com.markbruise.codespace

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ExtensionTab(val title: String) {
    INSTALLED("Installed"),
    MARKETPLACE("Marketplace"),
    SOURCES("Marketplaces"),
}

private data class CatalogEntry(
    val sourceUrl: String,
    val sourceName: String,
    val extension: MarketplaceExtension,
)

@Composable
fun ExtensionManagementScreen(
    manager: ExtensionManager,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed = remember { mutableStateListOf<InstalledExtension>() }
    val marketplaces = remember { mutableStateListOf<ExtensionMarketplace>() }
    val catalogEntries = remember { mutableStateListOf<CatalogEntry>() }
    var selectedTab by rememberSaveable { mutableStateOf(ExtensionTab.INSTALLED) }
    var search by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var showAddMarketplace by remember { mutableStateOf(false) }
    var pendingInstall by remember { mutableStateOf<CatalogEntry?>(null) }
    var pendingUninstall by remember { mutableStateOf<InstalledExtension?>(null) }
    var marketplaceName by rememberSaveable { mutableStateOf("") }
    var marketplaceUrl by rememberSaveable { mutableStateOf("") }
    var expandedSettings by rememberSaveable { mutableStateOf("") }

    suspend fun reloadLocalState() {
        val result =
            withContext(Dispatchers.IO) {
                manager.installed() to manager.marketplaces()
            }
        installed.clear()
        installed.addAll(result.first)
        marketplaces.clear()
        marketplaces.addAll(result.second)
    }

    fun performOperation(operation: suspend () -> Unit) {
        if (busy || loading) return
        scope.launch {
            busy = true
            errorMessage = null
            infoMessage = null
            try {
                operation()
                reloadLocalState()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                errorMessage = error.message ?: "The extension operation failed."
                try {
                    reloadLocalState()
                } catch (reloadError: Exception) {
                    if (reloadError is CancellationException) throw reloadError
                    errorMessage += " Registry refresh failed: ${reloadError.message ?: "unknown error"}"
                }
            } finally {
                busy = false
            }
        }
    }

    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                performOperation {
                    val result =
                        withContext(Dispatchers.IO) {
                            val input = context.contentResolver.openInputStream(uri)
                                ?: throw IOException("Could not open the selected extension package.")
                            input.use(manager::importPackage)
                        }
                    infoMessage = "Installed ${result.manifest.name} ${result.manifest.version}. It remains inactive."
                    selectedTab = ExtensionTab.INSTALLED
                }
            }
        }

    LaunchedEffect(manager) {
        loading = true
        try {
            reloadLocalState()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            errorMessage = error.message ?: "Could not load extension data."
        } finally {
            loading = false
        }
    }

    fun refreshCatalogs() {
        performOperation {
            val entries = mutableListOf<CatalogEntry>()
            val failures = mutableListOf<String>()
            for (marketplace in marketplaces) {
                try {
                    val extensions =
                        withContext(Dispatchers.IO) {
                            manager.browseMarketplace(marketplace.catalogUrl)
                        }
                    entries += extensions.map {
                        CatalogEntry(marketplace.catalogUrl, marketplace.name, it)
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    failures += "${marketplace.name}: ${error.message ?: "catalog unavailable"}"
                }
            }
            catalogEntries.clear()
            catalogEntries.addAll(entries)
            selectedTab = ExtensionTab.MARKETPLACE
            if (failures.isNotEmpty()) {
                throw IOException(failures.joinToString(separator = "\n"))
            }
            infoMessage = "Loaded ${entries.size} extension${if (entries.size == 1) "" else "s"}."
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onBack) { Text("Back") }
                Column(Modifier.weight(1f)) {
                    Text("Extensions", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Manage packages and catalogs",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (busy) CircularProgressIndicator(Modifier.width(24.dp), strokeWidth = 2.dp)
            }
            Spacer(Modifier.padding(4.dp))
            Text(
                "Packages are not loaded or executed. Permission grants are recorded only; " +
                    "a sandboxed extension runtime is not available in this build.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TextButton(onClick = { showAddMarketplace = true }, enabled = !busy && !loading) {
                    Text("Add marketplace")
                }
                TextButton(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    enabled = !busy && !loading,
                ) { Text("Import package") }
                TextButton(
                    onClick = ::refreshCatalogs,
                    enabled = !busy && !loading && marketplaces.isNotEmpty(),
                ) {
                    Text("Refresh catalogs")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExtensionTab.entries.forEach { tab ->
                    TextButton(
                        onClick = { selectedTab = tab },
                        enabled = selectedTab != tab,
                    ) {
                        Text(
                            tab.title,
                            color = if (selectedTab == tab) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (selectedTab == tab) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Search extensions") },
                singleLine = true,
                enabled = !busy && !loading,
            )
            errorMessage?.let { ExtensionMessage(it, isError = true) }
            infoMessage?.let { ExtensionMessage(it, isError = false) }
            if (loading) {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                    Text("Loading extensions...", Modifier.padding(top = 8.dp))
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (selectedTab) {
                        ExtensionTab.INSTALLED -> {
                            val matches = installed.filter { matchesSearch(it.manifest, search) }
                            if (matches.isEmpty()) {
                                Text(
                                    if (installed.isEmpty()) "No extensions installed."
                                    else "No installed extensions match your search.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            matches.forEach { extension ->
                                InstalledExtensionCard(
                                    extension = extension,
                                    busy = busy,
                                    showSettings = expandedSettings == extension.manifest.identifier,
                                    onEnabledChange = { enabled ->
                                        performOperation {
                                            withContext(Dispatchers.IO) {
                                                manager.setEnabled(extension.manifest.identifier, enabled)
                                            }
                                        }
                                    },
                                    onPermissionChange = { permission, granted ->
                                        performOperation {
                                            withContext(Dispatchers.IO) {
                                                manager.setPermissionGranted(
                                                    extension.manifest.identifier,
                                                    permission,
                                                    granted,
                                                )
                                            }
                                        }
                                    },
                                    onSettingChange = { key, value ->
                                        performOperation {
                                            withContext(Dispatchers.IO) {
                                                manager.setSetting(extension.manifest.identifier, key, value)
                                            }
                                        }
                                    },
                                    onToggleSettings = {
                                        expandedSettings =
                                            if (expandedSettings == extension.manifest.identifier) ""
                                            else extension.manifest.identifier
                                    },
                                    onUninstall = { pendingUninstall = extension },
                                )
                            }
                        }
                        ExtensionTab.MARKETPLACE -> {
                            if (marketplaces.isEmpty()) {
                                Text(
                                    "Add an HTTPS marketplace catalog to browse extensions.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else if (catalogEntries.isEmpty()) {
                                Text(
                                    "No catalog results. Refresh catalogs to try again.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            catalogEntries
                                .filter { matchesSearch(it.extension.manifest, search) }
                                .forEach { entry ->
                                    MarketplaceExtensionCard(
                                        entry = entry,
                                        installed = installed.firstOrNull {
                                            it.manifest.identifier == entry.extension.manifest.identifier
                                        },
                                        busy = busy,
                                        onInstall = { pendingInstall = entry },
                                    )
                                }
                        }
                        ExtensionTab.SOURCES -> {
                            if (marketplaces.isEmpty()) {
                                Text("No marketplaces added.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            marketplaces.filter {
                                it.name.contains(search, ignoreCase = true) ||
                                    it.catalogUrl.contains(search, ignoreCase = true)
                            }.forEach { marketplace ->
                                Card(Modifier.fillMaxWidth()) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(marketplace.name, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                marketplace.catalogUrl,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        TextButton(
                                            enabled = !busy,
                                            onClick = {
                                                performOperation {
                                                    withContext(Dispatchers.IO) {
                                                        manager.removeMarketplace(marketplace.catalogUrl)
                                                    }
                                                    catalogEntries.removeAll {
                                                        it.sourceUrl == marketplace.catalogUrl
                                                    }
                                                }
                                            },
                                        ) { Text("Remove") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddMarketplace) {
        AlertDialog(
            onDismissRequest = { showAddMarketplace = false },
            title = { Text("Add marketplace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Use an HTTPS URL to a JSON catalog. Catalogs and packages are not signed.")
                    OutlinedTextField(
                        value = marketplaceName,
                        onValueChange = { marketplaceName = it },
                        label = { Text("Marketplace name") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = marketplaceUrl,
                        onValueChange = { marketplaceUrl = it },
                        label = { Text("HTTPS catalog URL") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val name = marketplaceName
                        val url = marketplaceUrl
                        showAddMarketplace = false
                        performOperation {
                            withContext(Dispatchers.IO) { manager.addMarketplace(name, url) }
                            marketplaceName = ""
                            marketplaceUrl = ""
                            selectedTab = ExtensionTab.SOURCES
                        }
                    },
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAddMarketplace = false }) { Text("Cancel") }
            },
        )
    }

    pendingInstall?.let { entry ->
        val issue = entry.extension.manifest.compatibilityIssue()
        val current = installed.firstOrNull {
            it.manifest.identifier == entry.extension.manifest.identifier
        }
        val isUpdate = current != null
        AlertDialog(
            onDismissRequest = { pendingInstall = null },
            title = { Text(if (isUpdate) "Update extension?" else "Install extension?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${entry.extension.manifest.name} ${entry.extension.manifest.version}")
                    Text("Marketplace: ${entry.sourceName}")
                    Text(
                        "Requested permissions: " +
                            (entry.extension.manifest.permissions.joinToString { it.id }.ifEmpty { "none" }),
                    )
                    Text("No permissions are granted automatically.")
                    Text("SHA-256 will be checked against this catalog. Extension code will not run.")
                    issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && issue == null &&
                        (current == null || extensionVersionIsNewer(
                            entry.extension.manifest.version,
                            current.manifest.version,
                        )),
                    onClick = {
                        pendingInstall = null
                        performOperation {
                            val result =
                                withContext(Dispatchers.IO) {
                                    if (isUpdate) {
                                        manager.updateFromMarketplace(entry.extension, entry.sourceUrl)
                                    } else {
                                        manager.installFromMarketplace(entry.extension, entry.sourceUrl)
                                    }
                                }
                            infoMessage = "${result.manifest.name} ${result.manifest.version} installed."
                            selectedTab = ExtensionTab.INSTALLED
                        }
                    },
                ) { Text(if (isUpdate) "Update" else "Install") }
            },
            dismissButton = {
                TextButton(onClick = { pendingInstall = null }) { Text("Cancel") }
            },
        )
    }

    pendingUninstall?.let { extension ->
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { Text("Uninstall ${extension.manifest.name}?") },
            text = { Text("The package, settings, permission decisions, and extension storage will be removed.") },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        pendingUninstall = null
                        performOperation {
                            withContext(Dispatchers.IO) {
                                manager.uninstall(extension.manifest.identifier)
                            }
                            infoMessage = "${extension.manifest.name} was uninstalled."
                        }
                    },
                ) { Text("Uninstall") }
            },
            dismissButton = {
                TextButton(onClick = { pendingUninstall = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun InstalledExtensionCard(
    extension: InstalledExtension,
    busy: Boolean,
    showSettings: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onPermissionChange: (ExtensionPermission, Boolean) -> Unit,
    onSettingChange: (String, String) -> Unit,
    onToggleSettings: () -> Unit,
    onUninstall: () -> Unit,
) {
    val compatibilityIssue = extension.manifest.compatibilityIssue()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(extension.manifest.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${extension.manifest.identifier} | ${extension.manifest.version} | ${extension.manifest.author}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = extension.enabled,
                    onCheckedChange = onEnabledChange,
                    enabled = !busy && compatibilityIssue == null,
                    modifier = Modifier.semantics {
                        contentDescription = "Enable ${extension.manifest.name}"
                    },
                )
            }
            Text(extension.manifest.description, style = MaterialTheme.typography.bodyMedium)
            compatibilityIssue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text(
                "Management enabled: ${if (extension.enabled) "yes" else "no"}; extension code is not executed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
            Text(
                "Activation events: ${extension.manifest.activationEvents.joinToString().ifEmpty { "none" }}",
                style = MaterialTheme.typography.bodySmall,
            )
            if (extension.manifest.permissions.isNotEmpty()) {
                Text("Requested permissions", fontWeight = FontWeight.SemiBold)
                extension.manifest.permissions.forEach { permission ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(permission.label, style = MaterialTheme.typography.bodySmall)
                            Text(permission.id, style = MaterialTheme.typography.labelSmall)
                        }
                        Switch(
                            checked = permission in extension.grantedPermissions,
                            onCheckedChange = { onPermissionChange(permission, it) },
                            enabled = !busy,
                            modifier = Modifier.semantics {
                                contentDescription = "Grant ${permission.label} to ${extension.manifest.name}"
                            },
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onToggleSettings, enabled = !busy) {
                    Text(if (showSettings) "Hide settings" else "Settings")
                }
                TextButton(onClick = onUninstall, enabled = !busy) { Text("Uninstall") }
            }
            if (showSettings) {
                if (extension.manifest.settings.isEmpty()) {
                    Text("This extension declares no settings.")
                }
                extension.manifest.settings.forEach { definition ->
                    ExtensionSettingControl(
                        definition = definition,
                        value = extension.settingValues[definition.key] ?: definition.defaultValue,
                        enabled = !busy,
                        onChange = { onSettingChange(definition.key, it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MarketplaceExtensionCard(
    entry: CatalogEntry,
    installed: InstalledExtension?,
    busy: Boolean,
    onInstall: () -> Unit,
) {
    val manifest = entry.extension.manifest
    val compatibilityIssue = manifest.compatibilityIssue()
    val installedVersion = installed?.manifest?.version
    val updateAvailable = installedVersion != null && extensionVersionIsNewer(manifest.version, installedVersion)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(manifest.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${manifest.identifier} | ${manifest.version} | ${manifest.author}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = onInstall,
                    enabled = !busy && compatibilityIssue == null &&
                        (installed == null || updateAvailable),
                ) {
                    Text(if (installed == null) "Install" else if (updateAvailable) "Update" else "Installed")
                }
            }
            Text(manifest.description)
            Text("Marketplace: ${entry.sourceName}", style = MaterialTheme.typography.labelSmall)
            Text(
                "Permissions: ${manifest.permissions.joinToString { it.id }.ifEmpty { "none" }}",
                style = MaterialTheme.typography.bodySmall,
            )
            compatibilityIssue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (installed != null && !updateAvailable) {
                Text("Installed version: $installedVersion", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ExtensionSettingControl(
    definition: ExtensionSettingDefinition,
    value: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
) {
    when (definition.type) {
        ExtensionSettingType.BOOLEAN -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(definition.label, Modifier.weight(1f))
                Switch(
                    checked = value == "true",
                    onCheckedChange = { onChange(it.toString()) },
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = definition.label },
                )
            }
        }
        ExtensionSettingType.TEXT -> {
            var editedValue by remember(definition.key, value) { mutableStateOf(value) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = editedValue,
                    onValueChange = { editedValue = it.take(256) },
                    modifier = Modifier.weight(1f),
                    label = { Text(definition.label) },
                    enabled = enabled,
                    singleLine = true,
                )
                TextButton(
                    onClick = { onChange(editedValue) },
                    enabled = enabled && editedValue != value,
                ) { Text("Save") }
            }
        }
        ExtensionSettingType.CHOICE -> {
            Column {
                Text(definition.label)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    definition.choices.forEach { choice ->
                        TextButton(
                            onClick = { onChange(choice) },
                            enabled = enabled && choice != value,
                        ) {
                            Text(
                                choice,
                                color = if (choice == value) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtensionMessage(message: String, isError: Boolean) {
    Text(
        message,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodySmall,
    )
}

private fun matchesSearch(manifest: ExtensionManifest, query: String): Boolean =
    query.isBlank() || listOf(manifest.name, manifest.identifier, manifest.author, manifest.description)
        .any { it.contains(query, ignoreCase = true) }

private fun extensionVersionIsNewer(candidate: String, installed: String): Boolean =
    compareExtensionVersions(candidate, installed) > 0
