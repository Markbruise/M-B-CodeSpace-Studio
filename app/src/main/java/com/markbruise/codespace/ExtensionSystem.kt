package com.markbruise.codespace

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class ExtensionPermission(val id: String, val label: String) {
    PROJECT_READ("project.read", "Read project files"),
    PROJECT_WRITE("project.write", "Modify project files"),
    NETWORK("network", "Make network requests"),
    TERMINAL_EXECUTE("terminal.execute", "Run terminal commands"),
    GITHUB_ACCESS("github.access", "Access GitHub"),
    AI_REQUEST("ai.request", "Send requests to an AI provider"),
    ;

    companion object {
        fun fromId(id: String): ExtensionPermission? = entries.firstOrNull { it.id == id }
    }
}

enum class ExtensionSettingType {
    BOOLEAN,
    TEXT,
    CHOICE,
}

data class ExtensionSettingDefinition(
    val key: String,
    val label: String,
    val type: ExtensionSettingType,
    val defaultValue: String,
    val choices: List<String> = emptyList(),
)

data class ExtensionManifest(
    val identifier: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val apiVersion: Int,
    val minimumStudioVersion: String?,
    val maximumStudioVersion: String?,
    val permissions: Set<ExtensionPermission>,
    val activationEvents: Set<String>,
    val settings: List<ExtensionSettingDefinition>,
) {
    fun compatibilityIssue(): String? {
        if (apiVersion != SUPPORTED_EXTENSION_API_VERSION) {
            return "Requires extension API $apiVersion; this Studio supports API $SUPPORTED_EXTENSION_API_VERSION."
        }
        minimumStudioVersion?.let {
            if (compareExtensionVersions(BuildConfig.VERSION_NAME, it) < 0) {
                return "Requires M-B Studio $it or later."
            }
        }
        maximumStudioVersion?.let {
            if (compareExtensionVersions(BuildConfig.VERSION_NAME, it) > 0) {
                return "Supports M-B Studio up to $it."
            }
        }
        return null
    }

    fun toJson(): JSONObject =
        JSONObject()
            .put("identifier", identifier)
            .put("name", name)
            .put("version", version)
            .put("author", author)
            .put("description", description)
            .put("apiVersion", apiVersion)
            .put("minimumStudioVersion", minimumStudioVersion)
            .put("maximumStudioVersion", maximumStudioVersion)
            .put("permissions", JSONArray(permissions.map { it.id }))
            .put("activationEvents", JSONArray(activationEvents))
            .put(
                "settings",
                JSONArray().apply {
                    settings.forEach { setting ->
                        put(
                            JSONObject()
                                .put("key", setting.key)
                                .put("label", setting.label)
                                .put("type", setting.type.name.lowercase())
                                .put("defaultValue", setting.defaultValue)
                                .put("choices", JSONArray(setting.choices)),
                        )
                    }
                },
            )

    companion object {
        fun parse(json: JSONObject): ExtensionManifest {
            try {
                if (FORBIDDEN_EXECUTABLE_FIELDS.any(json::has)) {
                    throw IOException("Executable entry points are not supported by this extension API.")
                }
                val identifier = requiredString(json, "identifier", MAX_IDENTIFIER_LENGTH)
                if (!IDENTIFIER_PATTERN.matches(identifier)) {
                    throw IOException("Extension identifiers must use reverse-domain lowercase characters.")
                }
                val version = requiredString(json, "version", MAX_VERSION_LENGTH)
                if (!VERSION_PATTERN.matches(version)) {
                    throw IOException("Extension versions must use MAJOR.MINOR.PATCH numeric versions.")
                }
                val minimumStudioVersion =
                    optionalVersion(json, "minimumStudioVersion")
                val maximumStudioVersion =
                    optionalVersion(json, "maximumStudioVersion")
                if (minimumStudioVersion != null && maximumStudioVersion != null &&
                    compareExtensionVersions(minimumStudioVersion, maximumStudioVersion) > 0
                ) {
                    throw IOException("The minimum Studio version cannot exceed the maximum version.")
                }

                val permissionArray = json.getJSONArray("permissions")
                if (permissionArray.length() > ExtensionPermission.entries.size) {
                    throw IOException("The extension requests too many permissions.")
                }
                val permissions = buildSet {
                    repeat(permissionArray.length()) { index ->
                        val id = permissionArray.getString(index)
                        val permission =
                            ExtensionPermission.fromId(id)
                                ?: throw IOException("Unknown extension permission: $id.")
                        if (!add(permission)) {
                            throw IOException("The extension manifest contains a duplicate permission.")
                        }
                    }
                }
                val activationArray = json.getJSONArray("activationEvents")
                if (activationArray.length() > SUPPORTED_ACTIVATION_EVENTS.size) {
                    throw IOException("The extension declares too many activation events.")
                }
                val activationEvents = buildSet {
                    repeat(activationArray.length()) { index ->
                        val event = activationArray.getString(index)
                        if (event !in SUPPORTED_ACTIVATION_EVENTS) {
                            throw IOException("Unsupported extension activation event: $event.")
                        }
                        if (!add(event)) {
                            throw IOException("The extension manifest contains a duplicate activation event.")
                        }
                    }
                }
                val settingsArray = json.optJSONArray("settings") ?: JSONArray()
                if (settingsArray.length() > MAX_SETTINGS) {
                    throw IOException("An extension may declare at most $MAX_SETTINGS settings.")
                }
                val settings = ArrayList<ExtensionSettingDefinition>(settingsArray.length())
                val settingKeys = mutableSetOf<String>()
                repeat(settingsArray.length()) { index ->
                    val item = settingsArray.getJSONObject(index)
                    val key = requiredString(item, "key", MAX_SETTING_KEY_LENGTH)
                    if (!SETTING_KEY_PATTERN.matches(key) || !settingKeys.add(key)) {
                        throw IOException("Extension setting keys must be unique and use letters, numbers, dots, or hyphens.")
                    }
                    val label = requiredString(item, "label", MAX_SETTING_LABEL_LENGTH)
                    val type =
                        when (requiredString(item, "type", 16)) {
                            "boolean" -> ExtensionSettingType.BOOLEAN
                            "text" -> ExtensionSettingType.TEXT
                            "choice" -> ExtensionSettingType.CHOICE
                            else -> throw IOException("Unsupported extension setting type.")
                        }
                    val defaultValue = item.getString("defaultValue")
                    if (defaultValue.length > MAX_SETTING_VALUE_LENGTH) {
                        throw IOException("An extension setting default exceeds the supported size.")
                    }
                    val choicesArray = item.optJSONArray("choices") ?: JSONArray()
                    if (choicesArray.length() > MAX_SETTING_CHOICES) {
                        throw IOException("An extension setting has too many choices.")
                    }
                    val choices = List(choicesArray.length()) { choicesArray.getString(it) }
                    when (type) {
                        ExtensionSettingType.BOOLEAN -> {
                            if (defaultValue !in setOf("true", "false") || choices.isNotEmpty()) {
                                throw IOException("Boolean settings require a true or false default and no choices.")
                            }
                        }
                        ExtensionSettingType.TEXT -> {
                            if (choices.isNotEmpty()) {
                                throw IOException("Text settings cannot declare choices.")
                            }
                        }
                        ExtensionSettingType.CHOICE -> {
                            if (choices.isEmpty() || choices.any { it.length > MAX_SETTING_VALUE_LENGTH } ||
                                choices.distinct().size != choices.size || defaultValue !in choices
                            ) {
                                throw IOException("Choice settings require unique choices containing the default value.")
                            }
                        }
                    }
                    settings += ExtensionSettingDefinition(key, label, type, defaultValue, choices)
                }

                return ExtensionManifest(
                    identifier = identifier,
                    name = requiredString(json, "name", MAX_NAME_LENGTH),
                    version = version,
                    author = requiredString(json, "author", MAX_AUTHOR_LENGTH),
                    description = requiredString(json, "description", MAX_DESCRIPTION_LENGTH),
                    apiVersion = json.getInt("apiVersion").also {
                        if (it < 1) throw IOException("Extension API versions must be positive.")
                    },
                    minimumStudioVersion = minimumStudioVersion,
                    maximumStudioVersion = maximumStudioVersion,
                    permissions = permissions,
                    activationEvents = activationEvents,
                    settings = settings,
                )
            } catch (error: JSONException) {
                throw IOException("The extension manifest is missing a required field or has an invalid type.", error)
            }
        }

        private fun requiredString(json: JSONObject, field: String, maximumLength: Int): String {
            val value = json.getString(field).trim()
            if (value.isEmpty() || value.length > maximumLength) {
                throw IOException("The extension manifest has an empty or oversized $field field.")
            }
            return value
        }

        private fun optionalVersion(json: JSONObject, field: String): String? {
            if (!json.has(field) || json.isNull(field)) return null
            val value = json.getString(field)
            if (!VERSION_PATTERN.matches(value)) {
                throw IOException("The extension manifest has an invalid $field.")
            }
            return value
        }
    }
}

data class MarketplaceExtension(
    val manifest: ExtensionManifest,
    val packageUrl: String,
    val sha256: String,
)

data class ExtensionMarketplace(
    val name: String,
    val catalogUrl: String,
)

data class InstalledExtension(
    val manifest: ExtensionManifest,
    val packageFileName: String,
    val sha256: String,
    val sourceCatalogUrl: String?,
    val enabled: Boolean,
    val grantedPermissions: Set<ExtensionPermission>,
    val settingValues: Map<String, String>,
)

interface ExtensionRemote {
    @Throws(IOException::class)
    fun browse(catalogUrl: String): List<MarketplaceExtension>

    @Throws(IOException::class)
    fun openPackage(packageUrl: String): InputStream
}

class UrlExtensionRemote : ExtensionRemote {
    override fun browse(catalogUrl: String): List<MarketplaceExtension> {
        val response = request(catalogUrl, MAX_CATALOG_BYTES)
        val root =
            try {
                JSONObject(response)
            } catch (error: JSONException) {
                throw IOException("The marketplace returned invalid JSON.", error)
            }
        try {
            if (root.getInt("schemaVersion") != CATALOG_SCHEMA_VERSION) {
                throw IOException("This marketplace uses an unsupported catalog schema.")
            }
            val extensions = root.getJSONArray("extensions")
            if (extensions.length() > MAX_MARKETPLACE_EXTENSIONS) {
                throw IOException("The marketplace contains too many extensions.")
            }
            val seen = mutableSetOf<Pair<String, String>>()
            return List(extensions.length()) { index ->
                val item = extensions.getJSONObject(index)
                val manifest = ExtensionManifest.parse(item)
                val packageUrl = item.getString("packageUrl")
                validateHttpsUrl(packageUrl, "extension package")
                val sha256 = item.getString("sha256").lowercase()
                if (!SHA256_PATTERN.matches(sha256)) {
                    throw IOException("Marketplace package checksums must be SHA-256 hex strings.")
                }
                if (!seen.add(manifest.identifier to manifest.version)) {
                    throw IOException("The marketplace contains a duplicate extension version.")
                }
                MarketplaceExtension(manifest, packageUrl, sha256)
            }
        } catch (error: JSONException) {
            throw IOException("The marketplace catalog is missing required fields or has invalid types.", error)
        }
    }

    override fun openPackage(packageUrl: String): InputStream {
        validateHttpsUrl(packageUrl, "extension package")
        val connection = connect(packageUrl)
        val status =
            try {
                connection.responseCode
            } catch (error: IOException) {
                connection.disconnect()
                throw IOException("Could not connect to the extension package host: ${error.message ?: "network error"}", error)
            }
        if (status !in 200..299) {
            connection.disconnect()
            throw IOException("The extension package host returned HTTP $status.")
        }
        return try {
            object : FilterInputStream(connection.inputStream) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        connection.disconnect()
                    }
                }
            }
        } catch (error: IOException) {
            connection.disconnect()
            throw IOException("Could not read the extension package: ${error.message ?: "network error"}", error)
        }
    }

    private fun request(url: String, maximumBytes: Int): String {
        validateHttpsUrl(url, "marketplace")
        val connection = connect(url)
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IOException("The marketplace returned HTTP $status.")
            }
            val bytes = connection.inputStream.use { readBounded(it, maximumBytes) }
            return bytes.toString(Charsets.UTF_8)
        } catch (error: IOException) {
            throw IOException("Could not load the marketplace: ${error.message ?: "network error"}", error)
        } finally {
            connection.disconnect()
        }
    }

    private fun connect(url: String): HttpURLConnection {
        val connection =
            try {
                URL(url).openConnection() as? HttpURLConnection
                    ?: throw IOException("The URL does not support HTTP.")
            } catch (error: IllegalArgumentException) {
                throw IOException("The URL is invalid.", error)
            }
        connection.connectTimeout = NETWORK_TIMEOUT_MILLIS
        connection.readTimeout = NETWORK_TIMEOUT_MILLIS
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/json, application/octet-stream")
        connection.setRequestProperty("User-Agent", STUDIO_USER_AGENT)
        return connection
    }
}

interface ExtensionStorage {
    @Throws(IOException::class)
    fun get(key: String): String?

    @Throws(IOException::class)
    fun put(key: String, value: String)

    @Throws(IOException::class)
    fun remove(key: String)
}

interface ExtensionApi {
    val apiVersion: Int
    val extensionId: String
    val storage: ExtensionStorage

    fun hasPermission(permission: ExtensionPermission): Boolean
}

class ExtensionManager(
    private val rootDirectory: File,
    private val remote: ExtensionRemote = UrlExtensionRemote(),
) {
    private val packagesDirectory = File(rootDirectory, "packages")
    private val storageDirectory = File(rootDirectory, "storage")
    private val indexFile = File(rootDirectory, "index.json")

    @Synchronized
    @Throws(IOException::class)
    fun installed(): List<InstalledExtension> =
        readState().extensions.values.sortedBy { it.manifest.name.lowercase() }

    @Synchronized
    @Throws(IOException::class)
    fun marketplaces(): List<ExtensionMarketplace> = readState().marketplaces

    @Synchronized
    @Throws(IOException::class)
    fun addMarketplace(name: String, catalogUrl: String) {
        val safeName = name.trim()
        if (safeName.isEmpty() || safeName.length > MAX_MARKETPLACE_NAME_LENGTH) {
            throw IOException("Enter a marketplace name of at most $MAX_MARKETPLACE_NAME_LENGTH characters.")
        }
        validateHttpsUrl(catalogUrl, "marketplace")
        val state = readState()
        if (state.marketplaces.any { it.catalogUrl == catalogUrl }) {
            throw IOException("That marketplace has already been added.")
        }
        if (state.marketplaces.size >= MAX_MARKETPLACES) {
            throw IOException("A maximum of $MAX_MARKETPLACES marketplaces can be configured.")
        }
        writeState(state.copy(marketplaces = state.marketplaces + ExtensionMarketplace(safeName, catalogUrl)))
    }

    @Synchronized
    @Throws(IOException::class)
    fun removeMarketplace(catalogUrl: String) {
        val state = readState()
        if (state.marketplaces.none { it.catalogUrl == catalogUrl }) {
            throw IOException("The marketplace is no longer configured.")
        }
        writeState(state.copy(marketplaces = state.marketplaces.filterNot { it.catalogUrl == catalogUrl }))
    }

    @Throws(IOException::class)
    fun browseMarketplace(catalogUrl: String): List<MarketplaceExtension> {
        validateHttpsUrl(catalogUrl, "marketplace")
        return remote.browse(catalogUrl)
    }

    @Synchronized
    @Throws(IOException::class)
    fun importPackage(input: InputStream): InstalledExtension {
        ensureDirectories()
        val staged = File(packagesDirectory, ".${UUID.randomUUID()}.importing")
        var operationError: IOException? = null
        try {
            copyBounded(input, staged, MAX_PACKAGE_BYTES)
            val (manifest, expandedBytes) = inspectPackage(staged)
            if (expandedBytes > MAX_PACKAGE_EXPANDED_BYTES) {
                throw IOException("The extension package expands beyond the supported size.")
            }
            requireCompatible(manifest)
            return installValidated(staged, manifest, sha256(staged), sourceCatalogUrl = null)
        } catch (error: IOException) {
            operationError = error
            throw error
        } finally {
            if (staged.exists() && !staged.delete()) {
                val cleanupError = IOException("Could not remove the temporary extension package.")
                if (operationError != null) operationError.addSuppressed(cleanupError)
                else throw cleanupError
            }
        }
    }

    @Synchronized
    @Throws(IOException::class)
    fun installFromMarketplace(item: MarketplaceExtension, catalogUrl: String): InstalledExtension {
        validateHttpsUrl(catalogUrl, "marketplace")
        validateHttpsUrl(item.packageUrl, "extension package")
        val validatedManifest = ExtensionManifest.parse(item.manifest.toJson())
        if (validatedManifest != item.manifest) {
            throw IOException("The marketplace extension metadata is invalid.")
        }
        if (!SHA256_PATTERN.matches(item.sha256)) {
            throw IOException("The marketplace package checksum is invalid.")
        }
        requireCompatible(validatedManifest)
        ensureDirectories()
        val staged = File(packagesDirectory, ".${UUID.randomUUID()}.downloading")
        var operationError: IOException? = null
        try {
            remote.openPackage(item.packageUrl).use { copyBounded(it, staged, MAX_PACKAGE_BYTES) }
            val digest = sha256(staged)
            if (!digest.equals(item.sha256, ignoreCase = true)) {
                throw IOException("The downloaded extension package failed its SHA-256 integrity check.")
            }
            val packagedManifest = inspectPackage(staged).first
            if (packagedManifest != item.manifest) {
                throw IOException("The downloaded package manifest does not match the marketplace catalog.")
            }
            return installValidated(staged, packagedManifest, digest, catalogUrl)
        } catch (error: IOException) {
            operationError = error
            throw error
        } finally {
            if (staged.exists() && !staged.delete()) {
                val cleanupError = IOException("Could not remove the temporary extension download.")
                if (operationError != null) operationError.addSuppressed(cleanupError)
                else throw cleanupError
            }
        }
    }

    @Synchronized
    @Throws(IOException::class)
    fun updateFromMarketplace(item: MarketplaceExtension, catalogUrl: String): InstalledExtension {
        val validatedManifest = ExtensionManifest.parse(item.manifest.toJson())
        if (validatedManifest != item.manifest) {
            throw IOException("The marketplace extension metadata is invalid.")
        }
        val current =
            readState().extensions[validatedManifest.identifier]
                ?: throw IOException("Install this extension before updating it.")
        if (compareExtensionVersions(validatedManifest.version, current.manifest.version) <= 0) {
            throw IOException("The marketplace version is not newer than the installed version.")
        }
        return installFromMarketplace(item, catalogUrl)
    }

    @Synchronized
    @Throws(IOException::class)
    fun setEnabled(identifier: String, enabled: Boolean) {
        val state = readState()
        val installed = state.extensions[identifier] ?: throw IOException("The extension is not installed.")
        if (enabled) requireCompatible(installed.manifest)
        val updated = installed.copy(enabled = enabled)
        writeState(state.copy(extensions = state.extensions + (identifier to updated)))
    }

    @Synchronized
    @Throws(IOException::class)
    fun setPermissionGranted(identifier: String, permission: ExtensionPermission, granted: Boolean) {
        val state = readState()
        val installed = state.extensions[identifier] ?: throw IOException("The extension is not installed.")
        if (permission !in installed.manifest.permissions) {
            throw IOException("The extension did not request ${permission.id}.")
        }
        val permissions =
            if (granted) installed.grantedPermissions + permission
            else installed.grantedPermissions - permission
        writeState(
            state.copy(
                extensions =
                    state.extensions + (identifier to installed.copy(grantedPermissions = permissions)),
            ),
        )
    }

    @Synchronized
    @Throws(IOException::class)
    fun setSetting(identifier: String, key: String, value: String) {
        val state = readState()
        val installed = state.extensions[identifier] ?: throw IOException("The extension is not installed.")
        val definition =
            installed.manifest.settings.firstOrNull { it.key == key }
                ?: throw IOException("That setting is not declared by the extension.")
        validateSettingValue(definition, value)
        writeState(
            state.copy(
                extensions =
                    state.extensions + (identifier to installed.copy(
                        settingValues = installed.settingValues + (key to value),
                    )),
            ),
        )
    }

    @Synchronized
    @Throws(IOException::class)
    fun uninstall(identifier: String) {
        val state = readState()
        val installed = state.extensions[identifier] ?: throw IOException("The extension is not installed.")
        val packageFile = File(packagesDirectory, installed.packageFileName)
        val removalFile = File(packagesDirectory, ".${UUID.randomUUID()}.removing")
        if (!packageFile.renameTo(removalFile)) {
            throw IOException("Could not safely remove the installed extension package.")
        }
        try {
            writeState(state.copy(extensions = state.extensions - identifier))
        } catch (error: IOException) {
            if (!removalFile.renameTo(packageFile)) {
                error.addSuppressed(IOException("Could not restore the extension package after uninstall failed."))
            }
            throw error
        }
        if (!removalFile.delete()) {
            throw IOException("The extension was uninstalled, but its package file could not be removed.")
        }
        File(storageDirectory, "$identifier.json").takeIf(File::exists)?.let {
            if (!it.delete()) {
                throw IOException("The extension was uninstalled, but its private storage could not be removed.")
            }
        }
    }

    @Synchronized
    @Throws(IOException::class)
    fun apiFor(identifier: String): ExtensionApi {
        val installed = readState().extensions[identifier] ?: throw IOException("The extension is not installed.")
        if (!installed.enabled) throw IOException("The extension is disabled.")
        requireCompatible(installed.manifest)
        return object : ExtensionApi {
            override val apiVersion = SUPPORTED_EXTENSION_API_VERSION
            override val extensionId = identifier
            override val storage: ExtensionStorage = storageFor(identifier)

            override fun hasPermission(permission: ExtensionPermission): Boolean =
                synchronized(this@ExtensionManager) {
                    readState().extensions[identifier]?.let {
                        it.enabled && it.manifest.compatibilityIssue() == null &&
                            permission in it.manifest.permissions &&
                            permission in it.grantedPermissions
                    } ?: false
                }
        }
    }

    private fun installValidated(
        staged: File,
        manifest: ExtensionManifest,
        digest: String,
        sourceCatalogUrl: String?,
    ): InstalledExtension {
        val state = readState()
        val current = state.extensions[manifest.identifier]
        if (current != null && compareExtensionVersions(manifest.version, current.manifest.version) <= 0) {
            throw IOException("An equal or newer version of this extension is already installed.")
        }
        if (current == null && state.extensions.size >= MAX_INSTALLED_EXTENSIONS) {
            throw IOException("A maximum of $MAX_INSTALLED_EXTENSIONS extensions can be installed.")
        }
        val currentPackageBytes =
            state.extensions.values.sumOf { File(packagesDirectory, it.packageFileName).length() }
        val replacedPackageBytes =
            current?.let { File(packagesDirectory, it.packageFileName).length() } ?: 0L
        if (currentPackageBytes - replacedPackageBytes + staged.length() > MAX_INSTALLED_PACKAGE_BYTES) {
            throw IOException("Installed extension packages are limited to $MAX_INSTALLED_PACKAGE_BYTES bytes in total.")
        }
        val packageName = "${manifest.identifier}-${manifest.version}.mbextension"
        val destination = File(packagesDirectory, packageName)
        if (destination.exists()) throw IOException("The extension package already exists in local storage.")
        if (!staged.renameTo(destination)) throw IOException("Could not move the extension into local storage.")

        val retainedSettings =
            manifest.settings.associate { setting ->
                val previous = current?.settingValues?.get(setting.key)
                setting.key to if (previous != null && isValidSettingValue(setting, previous)) {
                    previous
                } else {
                    setting.defaultValue
                }
            }
        val installed =
            InstalledExtension(
                manifest = manifest,
                packageFileName = packageName,
                sha256 = digest,
                sourceCatalogUrl = sourceCatalogUrl,
                enabled = current?.enabled ?: false,
                grantedPermissions = current?.grantedPermissions?.intersect(manifest.permissions).orEmpty(),
                settingValues = retainedSettings,
            )
        try {
            writeState(state.copy(extensions = state.extensions + (manifest.identifier to installed)))
        } catch (error: IOException) {
            if (!destination.delete()) {
                error.addSuppressed(IOException("Could not remove the unregistered extension package."))
            }
            throw error
        }
        current?.let { previous ->
            if (previous.packageFileName != packageName) {
                val previousFile = File(packagesDirectory, previous.packageFileName)
                if (previousFile.exists() && !previousFile.delete()) {
                    throw IOException("The extension was updated, but its previous package could not be removed.")
                }
            }
        }
        return installed
    }

    private fun storageFor(identifier: String): ExtensionStorage =
        object : ExtensionStorage {
            private fun storageFile() = File(storageDirectory, "$identifier.json")

            override fun get(key: String): String? = synchronized(this@ExtensionManager) {
                ensureExtensionCanUseApi(identifier)
                validateStorageKey(key)
                val file = storageFile()
                if (!file.exists()) return@synchronized null
                val json = readJsonFile(file, MAX_EXTENSION_STORAGE_BYTES)
                try {
                    if (json.has(key)) json.getString(key) else null
                } catch (error: JSONException) {
                    throw IOException("Could not read extension storage.", error)
                }
            }

            override fun put(key: String, value: String) = synchronized(this@ExtensionManager) {
                ensureExtensionCanUseApi(identifier)
                validateStorageKey(key)
                if (value.length > MAX_EXTENSION_STORAGE_VALUE_LENGTH) {
                    throw IOException("Extension storage values are limited to $MAX_EXTENSION_STORAGE_VALUE_LENGTH characters.")
                }
                ensureDirectories()
                val file = storageFile()
                val json = if (file.exists()) readJsonFile(file, MAX_EXTENSION_STORAGE_BYTES) else JSONObject()
                json.put(key, value)
                if (json.toString().toByteArray(Charsets.UTF_8).size > MAX_EXTENSION_STORAGE_BYTES) {
                    throw IOException("Extension storage is limited to $MAX_EXTENSION_STORAGE_BYTES bytes.")
                }
                writeJsonAtomically(file, json)
            }

            override fun remove(key: String) = synchronized(this@ExtensionManager) {
                ensureExtensionCanUseApi(identifier)
                validateStorageKey(key)
                val file = storageFile()
                if (!file.exists()) return@synchronized
                val json = readJsonFile(file, MAX_EXTENSION_STORAGE_BYTES)
                json.remove(key)
                writeJsonAtomically(file, json)
            }
        }

    private fun ensureDirectories() {
        if (!packagesDirectory.exists() && !packagesDirectory.mkdirs()) {
            throw IOException("Could not create extension package storage.")
        }
        if (!storageDirectory.exists() && !storageDirectory.mkdirs()) {
            throw IOException("Could not create extension private storage.")
        }
    }

    private fun ensureExtensionCanUseApi(identifier: String) {
        val installed = readState().extensions[identifier]
            ?: throw IOException("The extension is no longer installed.")
        if (!installed.enabled) throw IOException("The extension is disabled.")
        requireCompatible(installed.manifest)
    }

    private fun readState(): ExtensionState {
        if (!indexFile.exists()) return ExtensionState()
        val root = readJsonFile(indexFile, MAX_INDEX_BYTES)
        try {
            if (root.getInt("schemaVersion") != INDEX_SCHEMA_VERSION) {
                throw IOException("The local extension registry uses an unsupported version.")
            }
            val installed = linkedMapOf<String, InstalledExtension>()
            val extensions = root.getJSONArray("extensions")
            if (extensions.length() > MAX_INSTALLED_EXTENSIONS) {
                throw IOException("The local extension registry contains too many installed extensions.")
            }
            repeat(extensions.length()) { index ->
                val item = extensions.getJSONObject(index)
                val manifest = ExtensionManifest.parse(item.getJSONObject("manifest"))
                val packageName = item.getString("packageFileName")
                val packageFile = File(packagesDirectory, packageName)
                if (packageName != "${manifest.identifier}-${manifest.version}.mbextension" ||
                    !packageFile.isFile || packageFile.length() !in 1..MAX_PACKAGE_BYTES.toLong()
                ) {
                    throw IOException("The installed package for ${manifest.identifier} is missing or invalid.")
                }
                val grants = parsePermissions(item.getJSONArray("grantedPermissions"))
                if (!manifest.permissions.containsAll(grants)) {
                    throw IOException("The local extension registry contains an unrequested permission grant.")
                }
                val settingsJson = item.getJSONObject("settingValues")
                val settings = mutableMapOf<String, String>()
                repeat(settingsJson.length()) { settingIndex ->
                    val key = settingsJson.names()?.getString(settingIndex)
                        ?: throw IOException("The local extension settings are invalid.")
                    val setting = manifest.settings.firstOrNull { it.key == key }
                        ?: throw IOException("The local extension registry contains an unknown setting.")
                    val value = settingsJson.getString(key)
                    validateSettingValue(setting, value)
                    settings[key] = value
                }
                val checksum = item.getString("sha256")
                if (!SHA256_PATTERN.matches(checksum)) {
                    throw IOException("The local extension registry contains an invalid package checksum.")
                }
                val installedExtension =
                    InstalledExtension(
                        manifest = manifest,
                        packageFileName = packageName,
                        sha256 = checksum,
                        sourceCatalogUrl = item.optString("sourceCatalogUrl")
                            .takeIf(String::isNotEmpty)
                            ?.also { validateHttpsUrl(it, "marketplace") },
                        enabled = item.getBoolean("enabled"),
                        grantedPermissions = grants,
                        settingValues = settings,
                    )
                if (installed.put(manifest.identifier, installedExtension) != null) {
                    throw IOException("The local extension registry contains duplicate identifiers.")
                }
            }
            if (installed.values.sumOf { File(packagesDirectory, it.packageFileName).length() } >
                MAX_INSTALLED_PACKAGE_BYTES
            ) {
                throw IOException("Installed extension packages exceed the supported storage limit.")
            }
            val marketplaceJson = root.getJSONArray("marketplaces")
            val marketplaces = List(marketplaceJson.length()) { index ->
                val item = marketplaceJson.getJSONObject(index)
                val name = item.getString("name")
                val url = item.getString("catalogUrl")
                validateHttpsUrl(url, "marketplace")
                ExtensionMarketplace(name, url)
            }
            if (marketplaces.size > MAX_MARKETPLACES) {
            throw IOException("The local extension registry contains too many marketplaces.")
            }
            if (marketplaces.map { it.catalogUrl }.distinct().size != marketplaces.size) {
                throw IOException("The local extension registry contains duplicate marketplaces.")
            }
            return ExtensionState(installed, marketplaces)
        } catch (error: JSONException) {
            throw IOException("The local extension registry is corrupt.", error)
        }
    }

    private fun writeState(state: ExtensionState) {
        val root =
            JSONObject()
                .put("schemaVersion", INDEX_SCHEMA_VERSION)
                .put(
                    "extensions",
                    JSONArray().apply {
                        state.extensions.values.forEach { installed ->
                            put(
                                JSONObject()
                                    .put("manifest", installed.manifest.toJson())
                                    .put("packageFileName", installed.packageFileName)
                                    .put("sha256", installed.sha256)
                                    .put("sourceCatalogUrl", installed.sourceCatalogUrl)
                                    .put("enabled", installed.enabled)
                                    .put(
                                        "grantedPermissions",
                                        JSONArray(installed.grantedPermissions.map { it.id }),
                                    )
                                    .put("settingValues", JSONObject(installed.settingValues)),
                            )
                        }
                    },
                )
                .put(
                    "marketplaces",
                    JSONArray().apply {
                        state.marketplaces.forEach { marketplace ->
                            put(
                                JSONObject()
                                    .put("name", marketplace.name)
                                    .put("catalogUrl", marketplace.catalogUrl),
                            )
                        }
                    },
                )
        if (root.toString().toByteArray(Charsets.UTF_8).size > MAX_INDEX_BYTES) {
            throw IOException("The local extension registry exceeded its storage limit.")
        }
        ensureDirectories()
        writeJsonAtomically(indexFile, root)
    }

    private fun requireCompatible(manifest: ExtensionManifest) {
        manifest.compatibilityIssue()?.let { throw IOException(it) }
    }

    private data class ExtensionState(
        val extensions: Map<String, InstalledExtension> = emptyMap(),
        val marketplaces: List<ExtensionMarketplace> = emptyList(),
    )
}

private fun inspectPackage(file: File): Pair<ExtensionManifest, Long> {
    val names = mutableSetOf<String>()
    var manifest: ExtensionManifest? = null
    var totalExpanded = 0L
    var entries = 0
    ZipInputStream(FileInputStream(file)).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            entries++
            if (entries > MAX_PACKAGE_ENTRIES) throw IOException("The extension package has too many files.")
            val name = entry.name
            if (!isSafePackagePath(name) || !names.add(name)) {
                throw IOException("The extension package contains an unsafe or duplicate file path.")
            }
            var entryBytes = 0L
            val output = if (name == EXTENSION_MANIFEST_FILE && !entry.isDirectory) ByteArrayOutputStream() else null
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = zip.read(buffer)
                if (count < 0) break
                entryBytes += count
                totalExpanded += count
                if (entryBytes > MAX_PACKAGE_ENTRY_BYTES || totalExpanded > MAX_PACKAGE_EXPANDED_BYTES) {
                    throw IOException("The extension package expands beyond the supported size.")
                }
                if (output != null && entryBytes > MAX_MANIFEST_BYTES) {
                    throw IOException("The extension manifest is too large.")
                }
                output?.write(buffer, 0, count)
            }
            if (name == EXTENSION_MANIFEST_FILE) {
                if (entry.isDirectory) throw IOException("The extension manifest must be a file.")
                if (entryBytes > MAX_MANIFEST_BYTES) throw IOException("The extension manifest is too large.")
                val json =
                    try {
                        JSONObject(output!!.toString(Charsets.UTF_8.name()))
                    } catch (error: JSONException) {
                        throw IOException("The extension package has an invalid manifest.", error)
                    }
                if (manifest != null) throw IOException("The extension package contains multiple manifests.")
                manifest = ExtensionManifest.parse(json)
            }
            zip.closeEntry()
        }
    }
    return (manifest ?: throw IOException("The extension package is missing its root manifest.json.")) to totalExpanded
}

private fun isSafePackagePath(path: String): Boolean {
    if (path.isEmpty() || path.length > MAX_PACKAGE_PATH_LENGTH ||
        path.startsWith('/') || path.startsWith('\\') || '\\' in path ||
        path.any { it.code < 0x20 } || path.contains(':')
    ) return false
    val segments = path.removeSuffix("/").split('/')
    return segments.all { it.isNotEmpty() && it != "." && it != ".." }
}

private fun copyBounded(input: InputStream, destination: File, maximumBytes: Int) {
    FileOutputStream(destination).use { output ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > maximumBytes) throw IOException("The extension package exceeds the $maximumBytes-byte limit.")
            output.write(buffer, 0, count)
        }
        output.fd.sync()
    }
}

private fun readBounded(input: InputStream, maximumBytes: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        if (total > maximumBytes) throw IOException("The response exceeded the supported size.")
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    FileInputStream(file).use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun readJsonFile(file: File, maximumBytes: Int): JSONObject {
    val size = file.length()
    if (size !in 1..maximumBytes.toLong()) {
        throw IOException("A local extension data file is empty or exceeds its size limit.")
    }
    return try {
        JSONObject(file.readText(Charsets.UTF_8))
    } catch (error: JSONException) {
        throw IOException("A local extension data file is corrupt.", error)
    }
}

private fun writeJsonAtomically(file: File, json: JSONObject) {
    val parent = file.parentFile
    if (parent != null && !parent.exists() && !parent.mkdirs()) {
        throw IOException("Could not create local extension storage.")
    }
    val suffix = UUID.randomUUID().toString()
    val temporary = File(parent, ".${file.name}.$suffix.tmp")
    val backup = File(parent, ".${file.name}.$suffix.bak")
    var operationError: IOException? = null
    try {
        FileOutputStream(temporary).use { output ->
            output.write(json.toString().toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        // Rename siblings on the same filesystem; retain the old registry until the new file is in place.
        if (file.exists() && !file.renameTo(backup)) {
            throw IOException("Could not preserve the local extension registry.")
        }
        if (!temporary.renameTo(file)) {
            if (backup.exists() && !backup.renameTo(file)) {
                throw IOException("Could not restore the previous local extension registry.")
            }
            throw IOException("Could not save the local extension registry.")
        }
        if (backup.exists() && !backup.delete()) {
            throw IOException("Saved the extension registry, but could not remove its recovery copy.")
        }
    } catch (error: IOException) {
        operationError = error
        if (!file.exists() && backup.exists() && !backup.renameTo(file)) {
            error.addSuppressed(IOException("Could not restore the previous local extension registry."))
        }
        throw error
    } finally {
        if (temporary.exists() && !temporary.delete()) {
            val cleanupError = IOException("Could not remove temporary extension registry data.")
            if (operationError != null) operationError.addSuppressed(cleanupError)
            else throw cleanupError
        }
        if (backup.exists() && file.exists() && !backup.delete()) {
            val cleanupError = IOException("Could not remove extension registry recovery data.")
            if (operationError != null) operationError.addSuppressed(cleanupError)
            else throw cleanupError
        }
    }
}

private fun validateSettingValue(definition: ExtensionSettingDefinition, value: String) {
    if (!isValidSettingValue(definition, value)) {
        throw IOException("The value is invalid for extension setting ${definition.key}.")
    }
}

private fun isValidSettingValue(definition: ExtensionSettingDefinition, value: String): Boolean =
    value.length <= MAX_SETTING_VALUE_LENGTH &&
        (definition.type != ExtensionSettingType.BOOLEAN || value in setOf("true", "false")) &&
        (definition.type != ExtensionSettingType.CHOICE || value in definition.choices)

private fun validateStorageKey(key: String) {
    if (!STORAGE_KEY_PATTERN.matches(key)) {
        throw IOException("Extension storage keys must use 1-128 letters, numbers, dots, underscores, or hyphens.")
    }
}

private fun parsePermissions(array: JSONArray): Set<ExtensionPermission> =
    buildSet {
        repeat(array.length()) { index ->
            val id = array.getString(index)
            val permission = ExtensionPermission.fromId(id)
                ?: throw IOException("The local extension registry contains an unknown permission.")
            if (!add(permission)) throw IOException("The local extension registry contains duplicate permissions.")
        }
    }

private fun validateHttpsUrl(value: String, resourceName: String) {
    if (value.length > MAX_URL_LENGTH) {
        throw IOException("The $resourceName URL exceeds the supported length.")
    }
    val uri =
        try {
            URI(value)
        } catch (error: URISyntaxException) {
            throw IOException("The $resourceName URL is invalid.", error)
        }
    if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null ||
        uri.fragment != null
    ) {
        throw IOException("The $resourceName URL must be a valid HTTPS URL without user info or a fragment.")
    }
}

internal fun compareExtensionVersions(left: String, right: String): Int {
    val leftParts = left.split('.').map(String::toInt)
    val rightParts = right.split('.').map(String::toInt)
    for (index in 0..2) {
        val comparison = leftParts[index].compareTo(rightParts[index])
        if (comparison != 0) return comparison
    }
    return 0
}

private const val SUPPORTED_EXTENSION_API_VERSION = 1
private const val CATALOG_SCHEMA_VERSION = 1
private const val INDEX_SCHEMA_VERSION = 1
private const val EXTENSION_MANIFEST_FILE = "manifest.json"
private const val MAX_IDENTIFIER_LENGTH = 128
private const val MAX_VERSION_LENGTH = 32
private const val MAX_NAME_LENGTH = 80
private const val MAX_AUTHOR_LENGTH = 120
private const val MAX_DESCRIPTION_LENGTH = 600
private const val MAX_SETTINGS = 32
private const val MAX_SETTING_KEY_LENGTH = 64
private const val MAX_SETTING_LABEL_LENGTH = 80
private const val MAX_SETTING_VALUE_LENGTH = 256
private const val MAX_SETTING_CHOICES = 32
private const val MAX_MARKETPLACE_NAME_LENGTH = 80
private const val MAX_MARKETPLACES = 20
private const val MAX_INSTALLED_EXTENSIONS = 50
private const val MAX_URL_LENGTH = 2_048
private const val MAX_CATALOG_BYTES = 1024 * 1024
private const val MAX_MARKETPLACE_EXTENSIONS = 500
private const val MAX_PACKAGE_BYTES = 8 * 1024 * 1024
private const val MAX_INSTALLED_PACKAGE_BYTES = 64 * 1024 * 1024
private const val MAX_PACKAGE_EXPANDED_BYTES = 32 * 1024 * 1024
private const val MAX_PACKAGE_ENTRY_BYTES = 8 * 1024 * 1024
private const val MAX_PACKAGE_ENTRIES = 512
private const val MAX_PACKAGE_PATH_LENGTH = 1_024
private const val MAX_MANIFEST_BYTES = 64 * 1024
private const val MAX_INDEX_BYTES = 1024 * 1024
private const val MAX_EXTENSION_STORAGE_BYTES = 256 * 1024
private const val MAX_EXTENSION_STORAGE_VALUE_LENGTH = 16 * 1024
private const val NETWORK_TIMEOUT_MILLIS = 15_000
private const val STUDIO_USER_AGENT = "M-B-CodeSpace-Studio/0.1"
private val IDENTIFIER_PATTERN = Regex("[a-z0-9]+(?:[.-][a-z0-9]+)+")
private val VERSION_PATTERN = Regex("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})")
private val SETTING_KEY_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9.-]{0,63}")
private val STORAGE_KEY_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
private val SHA256_PATTERN = Regex("[0-9a-f]{64}")
private val SUPPORTED_ACTIVATION_EVENTS =
    setOf("onStartup", "onProjectOpen", "onFileOpen", "onSave", "onCommand")
private val FORBIDDEN_EXECUTABLE_FIELDS = setOf("entry", "entryPoint", "main", "script", "nativeLibrary")
