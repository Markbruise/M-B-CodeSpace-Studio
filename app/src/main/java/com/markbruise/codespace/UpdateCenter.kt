package com.markbruise.codespace

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class UpdateAsset(val name: String, val sha256: String)

data class RemoteUpdateManifest(
    val version: String,
    val apk: UpdateAsset,
    val projectTemplates: UpdateAsset,
    val aiProviderCatalog: UpdateAsset,
    val minimumSupportedVersion: String? = null,
    val releaseNotes: String = "",
) {
    fun isMandatoryFor(versionName: String): Boolean =
        minimumSupportedVersion?.let { compareExtensionVersions(it, versionName.substringBefore('-')) > 0 } == true
    val releaseNotesUrl: String
        get() = "$RELEASES_ROOT/tag/v$version"

    fun assetUrl(asset: UpdateAsset): String =
        "$RELEASES_ROOT/download/v$version/${asset.name}"

    fun isNewerThan(versionName: String): Boolean =
        compareExtensionVersions(version, versionName.substringBefore('-')) > 0
}

private fun copyAndHashBounded(input: InputStream, output: java.io.OutputStream, maximumBytes: Int): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        if (total > maximumBytes) {
            throw IOException("The update asset exceeds the supported download size.")
        }
        digest.update(buffer, 0, count)
        output.write(buffer, 0, count)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}


data class UpdateHistoryEntry(val timestampMillis: Long, val message: String)

/**
 * Failed checks must not consume the normal 24-hour interval. A clock that
 * moved backwards also makes the previous timestamp unreliable, so retry.
 */
internal fun isUpdateCheckDue(state: UpdateCenterSnapshot, nowMillis: Long): Boolean =
    state.errorMessage != null ||
        state.lastCheckedMillis <= 0L ||
        nowMillis < state.lastCheckedMillis ||
        nowMillis - state.lastCheckedMillis >= UpdateCenterRepository.CHECK_INTERVAL_MILLIS

data class UpdateCenterSnapshot(
    val lastCheckedMillis: Long = 0,
    val availableVersion: String? = null,
    val installedApkPath: String? = null,
    val errorMessage: String? = null,
    val history: List<UpdateHistoryEntry> = emptyList(),
)

data class ExtensionUpdate(
    val marketplaceUrl: String,
    val item: MarketplaceExtension,
)

data class ExtensionUpdateCheck(
    val updates: List<ExtensionUpdate>,
    val failures: List<String>,
)

interface UpdateCenterRemote {
    @Throws(IOException::class)
    fun latestManifest(): String

    @Throws(IOException::class)
    fun download(url: String, maximumBytes: Int): ByteArray

    @Throws(IOException::class)
    fun downloadToFile(url: String, maximumBytes: Int, destination: File): String
}

class GitHubReleaseUpdateRemote : UpdateCenterRemote {
    override fun latestManifest(): String {
        val releaseBytes = requestBytes(LATEST_RELEASE_API, MAX_METADATA_BYTES)
        val release = parseJson(releaseBytes, "GitHub release metadata")
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) {
            throw IOException("The latest GitHub release is not a stable published release.")
        }
        val tag = release.optString("tag_name")
        if (!VERSION_TAG.matches(tag)) {
            throw IOException("GitHub returned an invalid Studio release tag.")
        }
        val manifestAsset = try {
            findAsset(release.optJSONArray("assets"), MANIFEST_FILE)
        } catch (error: JSONException) {
            throw IOException("GitHub returned malformed release asset metadata.", error)
        } ?: throw IOException("The latest release does not contain an update manifest.")
        val url = manifestAsset.optString("browser_download_url")
        validateReleaseUrl(url, tag, MANIFEST_FILE)
        val expectedDigest = manifestAsset.optString("digest")
            .removePrefix("sha256:")
            .lowercase()
        if (!SHA256.matches(expectedDigest)) {
            throw IOException("GitHub did not provide a valid update-manifest SHA-256 digest.")
        }
        val bytes = download(url, MAX_METADATA_BYTES)
        if (!sha256(bytes).equals(expectedDigest, ignoreCase = true)) {
            throw IOException("The update manifest failed GitHub's SHA-256 integrity check.")
        }
        val manifestText = bytes.toString(Charsets.UTF_8)
        val verifiedManifest = UpdateCenterRepository.parseManifest(manifestText)
        if (verifiedManifest.version != tag.removePrefix("v")) {
            throw IOException("The update manifest version did not match the GitHub release tag.")
        }
        // Release notes are fetched from GitHub's release metadata, not interpreted as executable content.
        return JSONObject(manifestText)
            .put("releaseNotes", release.optString("body").take(MAX_RELEASE_NOTES_CHARS))
            .toString()
    }

    override fun download(url: String, maximumBytes: Int): ByteArray {
        validateAllowedDownloadUrl(url)
        require(maximumBytes in 1..MAX_DOWNLOAD_BYTES)
        return requestBytes(url, maximumBytes, followReleaseRedirects = true)
    }

    override fun downloadToFile(url: String, maximumBytes: Int, destination: File): String {
        validateAllowedDownloadUrl(url)
        require(maximumBytes in 1..MAX_DOWNLOAD_BYTES)
        return requestFile(url, maximumBytes, destination)
    }

    private fun requestBytes(
        initialUrl: String,
        maximumBytes: Int,
        followReleaseRedirects: Boolean = false,
    ): ByteArray {
        var url = initialUrl
        repeat(MAX_REDIRECTS + 1) { redirect ->
            val connection =
                try {
                    URL(url).openConnection() as? HttpURLConnection
                        ?: throw IOException("The update URL does not support HTTPS.")
                } catch (error: IllegalArgumentException) {
                    throw IOException("The update URL is invalid.", error)
                }
            try {
                connection.connectTimeout = NETWORK_TIMEOUT_MILLIS
                connection.readTimeout = NETWORK_TIMEOUT_MILLIS
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty(
                    "Accept",
                    if (url == LATEST_RELEASE_API) "application/vnd.github+json" else "application/octet-stream",
                )
                val status = connection.responseCode
                if (status in REDIRECT_STATUS_CODES && followReleaseRedirects) {
                    if (redirect == MAX_REDIRECTS) {
                        throw IOException("The GitHub release download redirected too many times.")
                    }
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("GitHub returned a redirect without a location.")
                    val nextUrl = URI(url).resolve(location).toString()
                    validateDownloadRedirect(nextUrl)
                    url = nextUrl
                } else {
                    if (status !in 200..299) {
                        throw IOException("The update server returned HTTP $status.")
                    }
                    if (connection.contentLength > maximumBytes) {
                        throw IOException("The update asset exceeds the supported download size.")
                    }
                    return connection.inputStream.use { readBounded(it, maximumBytes) }
                }
            } catch (error: IOException) {
                throw IOException("Could not retrieve the update asset: ${error.message ?: "network error"}", error)
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("The GitHub release download could not be completed.")
    }

    private fun requestFile(initialUrl: String, maximumBytes: Int, destination: File): String {
        var url = initialUrl
        repeat(MAX_REDIRECTS + 1) { redirect ->
            val connection =
                try {
                    URL(url).openConnection() as? HttpURLConnection
                        ?: throw IOException("The update URL does not support HTTPS.")
                } catch (error: IllegalArgumentException) {
                    throw IOException("The update URL is invalid.", error)
                }
            try {
                connection.connectTimeout = NETWORK_TIMEOUT_MILLIS
                connection.readTimeout = NETWORK_TIMEOUT_MILLIS
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Accept", "application/octet-stream")
                val status = connection.responseCode
                if (status in REDIRECT_STATUS_CODES) {
                    if (redirect == MAX_REDIRECTS) {
                        throw IOException("The GitHub release download redirected too many times.")
                    }
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("GitHub returned a redirect without a location.")
                    val nextUrl = URI(url).resolve(location).toString()
                    validateDownloadRedirect(nextUrl)
                    url = nextUrl
                } else {
                    if (status !in 200..299) {
                        throw IOException("The update server returned HTTP $status.")
                    }
                    if (connection.contentLength > maximumBytes) {
                        throw IOException("The update asset exceeds the supported download size.")
                    }
                    return connection.inputStream.use { input ->
                        destination.outputStream().use { output ->
                            copyAndHashBounded(input, output, maximumBytes)
                        }
                    }
                }
            } catch (error: IOException) {
                throw IOException("Could not retrieve the update asset: ${error.message ?: "network error"}", error)
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("The GitHub release download could not be completed.")
    }

    private fun readBounded(input: java.io.InputStream, maximumBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > maximumBytes) {
                throw IOException("The update asset exceeds the supported download size.")
            }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun findAsset(assets: JSONArray?, name: String): JSONObject? {
        if (assets == null || assets.length() > MAX_RELEASE_ASSETS) {
            throw IOException("GitHub returned an invalid release asset list.")
        }
        return (0 until assets.length())
            .map { assets.getJSONObject(it) }
            .singleOrNull { it.optString("name") == name }
    }

    private fun validateReleaseUrl(url: String, tag: String, fileName: String) {
        val uri = parseHttpsUri(url)
        val expectedPath = "/$GITHUB_REPOSITORY/releases/download/$tag/$fileName"
        if (uri.host != GITHUB_HOST || uri.path != expectedPath || uri.userInfo != null ||
            uri.query != null || uri.fragment != null
        ) {
            throw IOException("The GitHub release asset URL did not match the expected repository and release.")
        }
    }

    private fun validateAllowedDownloadUrl(url: String) {
        val uri = parseHttpsUri(url)
        if (uri.host != GITHUB_HOST ||
            !uri.path.orEmpty().startsWith("/$GITHUB_REPOSITORY/releases/download/")
        ) {
            throw IOException("Update downloads must use this project's GitHub Releases.")
        }
    }

    private fun validateDownloadRedirect(url: String) {
        val uri = parseHttpsUri(url)
        if (uri.host !in RELEASE_DOWNLOAD_HOSTS || (uri.port != -1 && uri.port != 443) ||
            uri.userInfo != null ||
            uri.fragment != null
        ) {
            throw IOException("GitHub redirected the update to an untrusted download host.")
        }
    }

    private fun parseHttpsUri(value: String): URI {
        val uri = try {
            URI(value)
        } catch (error: URISyntaxException) {
            throw IOException("The update URL is invalid.", error)
        }
        if (uri.scheme != "https" || uri.host.isNullOrBlank() ||
            (uri.port != -1 && uri.port != 443) || uri.userInfo != null ||
            uri.fragment != null
        ) {
            throw IOException("Update URLs must use HTTPS and cannot contain credentials or fragments.")
        }
        return uri
    }

    private fun parseJson(bytes: ByteArray, name: String): JSONObject =
        try {
            JSONObject(bytes.toString(Charsets.UTF_8))
        } catch (error: JSONException) {
            throw IOException("$name was not valid JSON.", error)
        }

    private companion object {
        const val GITHUB_HOST = "github.com"
        const val GITHUB_REPOSITORY = "Markbruise/M-B-CodeSpace-Studio"
        const val RELEASES_ROOT = "https://github.com/$GITHUB_REPOSITORY/releases"
        const val LATEST_RELEASE_API =
            "https://api.github.com/repos/$GITHUB_REPOSITORY/releases/latest"
        const val MANIFEST_FILE = "update-manifest.json"
        const val MAX_METADATA_BYTES = 1024 * 1024
        const val MAX_DOWNLOAD_BYTES = 128 * 1024 * 1024
        const val MAX_RELEASE_ASSETS = 100
        const val MAX_RELEASE_NOTES_CHARS = 6_000
        const val NETWORK_TIMEOUT_MILLIS = 15_000
        const val MAX_REDIRECTS = 3
        const val USER_AGENT = "M-B-CodeSpace-Studio/0.1"
        val VERSION_TAG = Regex("v[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")
        val SHA256 = Regex("[a-fA-F0-9]{64}")
        val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
        val RELEASE_DOWNLOAD_HOSTS =
            setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    }
}

class UpdateCenterRepository(
    private val storageDirectory: File,
    private val downloadDirectory: File,
    private val extensionManager: ExtensionManager,
    private val projectStore: StudioProjectStore,
    private val remote: UpdateCenterRemote = GitHubReleaseUpdateRemote(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val stateFile = File(storageDirectory, "state.json")
    private val templateCatalogFile = File(storageDirectory, "project-templates.json")
    private val providerCatalogFile = File(storageDirectory, "ai-provider-catalog.json")

    @Synchronized
    fun snapshot(): UpdateCenterSnapshot = readState()

    @Synchronized
    fun availableManifest(): RemoteUpdateManifest? = readManifestFromState()

    @Synchronized
    @Throws(IOException::class)
    fun checkIfDue(currentVersion: String): RemoteUpdateManifest? {
        val state = readState()
        if (!isUpdateCheckDue(state, nowMillis())) {
            return readManifestFromState()
        }
        return checkForUpdates(currentVersion)
    }

    @Synchronized
    @Throws(IOException::class)
    fun checkForUpdates(currentVersion: String): RemoteUpdateManifest {
        val checkedAt = nowMillis()
        return try {
            val manifest = parseManifest(remote.latestManifest())
            writeState(
                UpdateCenterSnapshot(
                    lastCheckedMillis = checkedAt,
                    availableVersion = manifest.version.takeIf { manifest.isNewerThan(currentVersion) },
                    installedApkPath = readState().installedApkPath,
                    history = appendHistory(
                        readState().history,
                        if (manifest.isNewerThan(currentVersion)) {
                            "Studio update ${manifest.version} is available."
                        } else {
                            "Checked for Studio updates; this version is up to date."
                        },
                    ),
                    errorMessage = null,
                ),
                manifest,
            )
            manifest
        } catch (error: IOException) {
            val previous = readState()
            writeState(
                previous.copy(
                    lastCheckedMillis = checkedAt,
                    errorMessage = error.message ?: "Could not check for updates.",
                    history = appendHistory(
                        previous.history,
                        "Update check failed: ${error.message ?: "network error"}",
                    ),
                ),
            )
            throw error
        }
    }

    @Throws(IOException::class)
    fun checkExtensionUpdates(): ExtensionUpdateCheck {
        val installed = extensionManager.installed().associateBy { it.manifest.identifier }
        val updates = mutableListOf<ExtensionUpdate>()
        val failures = mutableListOf<String>()
        extensionManager.marketplaces().forEach { marketplace ->
            try {
                extensionManager.browseMarketplace(marketplace.catalogUrl)
                    .groupBy { it.manifest.identifier }
                    .values
                    .mapNotNull { entries ->
                        entries.maxWithOrNull(
                            compareBy<MarketplaceExtension> { it.manifest.version.split('.').map(String::toInt)[0] }
                                .thenBy { it.manifest.version.split('.').map(String::toInt)[1] }
                                .thenBy { it.manifest.version.split('.').map(String::toInt)[2] },
                        )
                    }
                    .filter { item ->
                        val local = installed[item.manifest.identifier]
                        local != null &&
                            compareExtensionVersions(item.manifest.version, local.manifest.version) > 0
                    }
                    .forEach { updates += ExtensionUpdate(marketplace.catalogUrl, it) }
            } catch (error: IOException) {
                failures += "${marketplace.name}: ${error.message ?: "catalog unavailable"}"
            }
        }
        recordHistory(
            if (failures.isEmpty()) {
                "Checked ${extensionManager.marketplaces().size} extension marketplace(s); found ${updates.size} update(s)."
            } else {
                "Extension update check completed with ${failures.size} marketplace error(s)."
            },
        )
        return ExtensionUpdateCheck(updates, failures)
    }

    @Synchronized
    @Throws(IOException::class)
    fun downloadVerifiedApk(manifest: RemoteUpdateManifest): File {
        verifyManifestForCurrentRelease(manifest)
        if (!manifest.isNewerThan(BuildConfig.VERSION_NAME.substringBefore('-'))) {
            throw IOException("The available APK is not newer than the installed Studio version.")
        }
        ensureDirectory(downloadDirectory)
        val target = File(downloadDirectory, "studio-${manifest.version}.apk")
        if (!target.isFile || !matchesFileSha256(target, manifest.apk.sha256)) {
            val staging = File(downloadDirectory, ".studio-${manifest.version}-${System.nanoTime()}.apk.part")
            try {
                val digest = remote.downloadToFile(
                    manifest.assetUrl(manifest.apk),
                    MAX_APK_BYTES,
                    staging,
                )
                if (!digest.equals(manifest.apk.sha256, ignoreCase = true)) {
                    throw IOException("The downloaded ${manifest.apk.name} failed its SHA-256 integrity check.")
                }
                if (!staging.renameTo(target)) {
                    throw IOException("Could not finalize the verified APK download.")
                }
            } finally {
                if (staging.exists() && !staging.delete()) {
                    throw IOException("Could not remove the temporary APK download.")
                }
            }
        }
        val state = readState()
        writeState(
            state.copy(
                installedApkPath = target.absolutePath,
                history = appendHistory(state.history, "Downloaded and verified Studio ${manifest.version} APK."),
            ),
            manifest,
        )
        return target
    }

    @Synchronized
    @Throws(IOException::class)
    fun downloadProjectTemplates(manifest: RemoteUpdateManifest): List<ProjectTemplate> {
        verifyManifestForCurrentRelease(manifest)
        val bytes = verifiedAsset(manifest, manifest.projectTemplates, MAX_CATALOG_BYTES)
        val templates = parseProjectTemplates(bytes.toString(Charsets.UTF_8))
        writeCatalog(templateCatalogFile, bytes)
        projectStore.replaceRemoteProjectTemplates(templates)
        recordHistory("Updated the remote project-template catalog (${templates.size} templates).")
        return templates
    }

    @Synchronized
    @Throws(IOException::class)
    fun downloadAiProviderCatalog(manifest: RemoteUpdateManifest): AiProviderCatalog {
        verifyManifestForCurrentRelease(manifest)
        val bytes = verifiedAsset(manifest, manifest.aiProviderCatalog, MAX_CATALOG_BYTES)
        val catalog = parseAiProviderCatalog(bytes.toString(Charsets.UTF_8))
        writeCatalog(providerCatalogFile, bytes)
        recordHistory("Updated the AI provider model catalog.")
        return catalog
    }

    @Synchronized
    @Throws(IOException::class)
    fun installedProjectTemplates(): List<ProjectTemplate> =
        if (!templateCatalogFile.isFile) emptyList()
        else parseProjectTemplates(readBoundedFile(templateCatalogFile, MAX_CATALOG_BYTES).toString(Charsets.UTF_8))

    @Synchronized
    @Throws(IOException::class)
    fun installedAiProviderCatalog(): AiProviderCatalog? =
        if (!providerCatalogFile.isFile) null
        else parseAiProviderCatalog(readBoundedFile(providerCatalogFile, MAX_CATALOG_BYTES).toString(Charsets.UTF_8))

    @Synchronized
    @Throws(IOException::class)
    fun recordInstallHandoff(version: String) {
        recordHistory("Opened Android's installer for Studio $version; installation awaits system approval.")
    }

    private fun verifiedAsset(
        manifest: RemoteUpdateManifest,
        asset: UpdateAsset,
        maximumBytes: Int,
    ): ByteArray {
        val bytes = remote.download(manifest.assetUrl(asset), maximumBytes)
        if (!sha256(bytes).equals(asset.sha256, ignoreCase = true)) {
            throw IOException("The downloaded ${asset.name} failed its SHA-256 integrity check.")
        }
        return bytes
    }

    private fun verifyManifestForCurrentRelease(manifest: RemoteUpdateManifest) {
        val saved = readManifestFromState()
        if (saved != manifest) {
            throw IOException("The update manifest is not the currently verified release.")
        }
    }

    private fun readManifestFromState(): RemoteUpdateManifest? {
        if (!stateFile.isFile) return null
        val json = try {
            JSONObject(readBoundedFile(stateFile, MAX_STATE_BYTES).toString(Charsets.UTF_8))
        } catch (error: JSONException) {
            throw IOException("The local update manifest is invalid.", error)
        }
        val savedManifest = json.optJSONObject("manifest") ?: return null
        return parseManifest(savedManifest.toString())
    }

    private fun readState(): UpdateCenterSnapshot {
        if (!stateFile.isFile) return UpdateCenterSnapshot()
        return try {
            val json = JSONObject(readBoundedFile(stateFile, MAX_STATE_BYTES).toString(Charsets.UTF_8))
            val entries = json.optJSONArray("history") ?: JSONArray()
            val history = (0 until entries.length()).mapNotNull { index ->
                entries.optJSONObject(index)?.let {
                    UpdateHistoryEntry(it.optLong("timestampMillis"), it.optString("message"))
                }
            }
            UpdateCenterSnapshot(
                lastCheckedMillis = json.optLong("lastCheckedMillis"),
                availableVersion = json.optString("availableVersion").takeIf(String::isNotBlank),
                installedApkPath = json.optString("installedApkPath").takeIf(String::isNotBlank),
                errorMessage = json.optString("errorMessage").takeIf(String::isNotBlank),
                history = history,
            )
        } catch (error: JSONException) {
            throw IOException("The local update history is invalid and could not be loaded.", error)
        }
    }

    private fun writeState(snapshot: UpdateCenterSnapshot, manifest: RemoteUpdateManifest? = null) {
        ensureDirectory(storageDirectory)
        val json = JSONObject()
            .put("lastCheckedMillis", snapshot.lastCheckedMillis)
            .put("availableVersion", snapshot.availableVersion)
            .put("installedApkPath", snapshot.installedApkPath)
            .put("errorMessage", snapshot.errorMessage)
            .put(
                "history",
                JSONArray().apply {
                    snapshot.history.forEach {
                        put(JSONObject().put("timestampMillis", it.timestampMillis).put("message", it.message))
                    }
                },
            )
            .put("manifest", manifest?.toJson() ?: readManifestFromState()?.toJson())
        writeAtomic(stateFile, json.toString().toByteArray(Charsets.UTF_8))
    }

    private fun recordHistory(message: String) {
        val state = readState()
        writeState(state.copy(history = appendHistory(state.history, message)))
    }

    private fun appendHistory(
        history: List<UpdateHistoryEntry>,
        message: String,
    ): List<UpdateHistoryEntry> =
        (history + UpdateHistoryEntry(nowMillis(), message)).takeLast(MAX_HISTORY_ENTRIES)

    private fun writeCatalog(file: File, bytes: ByteArray) {
        ensureDirectory(storageDirectory)
        writeAtomic(file, bytes)
    }

    private fun ensureDirectory(directory: File) {
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create update-center storage.")
        }
        if (!directory.isDirectory) throw IOException("Update-center storage is not a directory.")
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val temporary = File(target.parentFile, ".${target.name}.tmp")
        try {
            FileOutputStream(temporary).use { it.write(bytes) }
            if (!temporary.renameTo(target)) {
                throw IOException("Could not save update-center data.")
            }
        } finally {
            if (temporary.exists() && !temporary.delete()) {
                throw IOException("Could not clean up temporary update-center data.")
            }
        }
    }

    private fun readBoundedFile(file: File, maximumBytes: Int): ByteArray {
        if (file.length() !in 0..maximumBytes.toLong()) {
            throw IOException("The local update-center file exceeds its size limit.")
        }
        return file.readBytes()
    }

    companion object {
        const val CHECK_INTERVAL_MILLIS = 24 * 60 * 60 * 1000L
        private const val MAX_STATE_BYTES = 64 * 1024
        private const val MAX_CATALOG_BYTES = 1024 * 1024
        private const val MAX_APK_BYTES = 128 * 1024 * 1024
        private const val MAX_HISTORY_ENTRIES = 30
        private const val MAX_RELEASE_NOTES_CHARS = 6_000

        fun parseManifest(text: String): RemoteUpdateManifest {
            val json = try {
                JSONObject(text)
            } catch (error: JSONException) {
                throw IOException("The remote update manifest is invalid JSON.", error)
            }
            try {
                if (json.getInt("schemaVersion") != 1) {
                    throw IOException("The remote update manifest uses an unsupported schema.")
                }
                val version = json.getString("version")
                if (!VERSION.matches(version)) {
                    throw IOException("The remote update manifest contains an invalid version.")
                }
                return RemoteUpdateManifest(
                    version = version,
                    apk = parseAsset(json.getJSONObject("apk"), "app-release.apk"),
                    projectTemplates = parseAsset(json.getJSONObject("projectTemplates"), "project-templates.json"),
                    aiProviderCatalog = parseAsset(json.getJSONObject("aiProviderCatalog"), "ai-provider-catalog.json"),
                    minimumSupportedVersion = json.optString("minimumSupportedVersion")
                        .takeIf(String::isNotBlank)
                        ?.also {
                            if (!VERSION.matches(it) || compareExtensionVersions(it, version) > 0) {
                                throw IOException("The minimum supported Studio version is invalid.")
                            }
                        },
                    releaseNotes = json.optString("releaseNotes").take(MAX_RELEASE_NOTES_CHARS),
                )
            } catch (error: JSONException) {
                throw IOException("The remote update manifest is missing required fields.", error)
            }
        }

        fun parseProjectTemplates(text: String): List<ProjectTemplate> {
            val json = parseCatalogJson(text, "project-template catalog")
            try {
                if (json.getInt("schemaVersion") != 1) {
                    throw IOException("The project-template catalog uses an unsupported schema.")
                }
                val items = json.getJSONArray("templates")
                if (items.length() > MAX_TEMPLATES) {
                    throw IOException("The remote catalog contains too many project templates.")
                }
                val seen = mutableSetOf<String>()
                var totalContent = 0
                return List(items.length()) { index ->
                    val item = items.getJSONObject(index)
                    val id = item.getString("id")
                    if (!id.startsWith("remote-") || !TEMPLATE_ID.matches(id) || !seen.add(id)) {
                        throw IOException("Remote template IDs must be unique and start with remote-.")
                    }
                    val fileJson = item.getJSONObject("files")
                    if (fileJson.length() !in 1..MAX_TEMPLATE_FILES) {
                        throw IOException("Each remote template must have a bounded, non-empty file list.")
                    }
                    val files = linkedMapOf<String, String>()
                    val iterator = fileJson.keys()
                    while (iterator.hasNext()) {
                        val path = iterator.next()
                        if (!safeTemplatePath(path)) {
                            throw IOException("A remote template contains an unsafe file path.")
                        }
                        val content = fileJson.getString(path)
                        totalContent += content.toByteArray(Charsets.UTF_8).size
                        if (content.length > MAX_TEMPLATE_FILE_CHARS || totalContent > MAX_TEMPLATE_CONTENT_BYTES) {
                            throw IOException("The remote project-template content exceeds its size limit.")
                        }
                        files[path] = content
                    }
                    ProjectTemplate(
                        id = id,
                        title = boundedText(item.getString("title"), 100, "template title"),
                        description = boundedText(item.getString("description"), 500, "template description"),
                        language = boundedText(item.getString("language"), 60, "template language"),
                        files = files,
                    )
                }
            } catch (error: JSONException) {
                throw IOException("The project-template catalog is missing required fields.", error)
            } catch (error: IllegalArgumentException) {
                throw IOException("The project-template catalog contains invalid template data.", error)
            }
        }

        fun parseAiProviderCatalog(text: String): AiProviderCatalog {
            val json = parseCatalogJson(text, "AI provider catalog")
            try {
                if (json.getInt("schemaVersion") != 1) {
                    throw IOException("The AI provider catalog uses an unsupported schema.")
                }
                val providers = json.getJSONArray("providers")
                if (providers.length() > AiProviderId.entries.size) {
                    throw IOException("The AI provider catalog contains too many entries.")
                }
                val result = linkedMapOf<AiProviderId, List<String>>()
                repeat(providers.length()) { index ->
                    val provider = providers.getJSONObject(index)
                    val id = AiProviderId.entries.firstOrNull {
                        it.name.equals(provider.getString("id"), ignoreCase = true)
                    } ?: throw IOException("The AI provider catalog contains an unknown provider.")
                    if (id == AiProviderId.CUSTOM || id == AiProviderId.GITHUB_COPILOT) {
                        throw IOException("Only supported first-party provider recommendations can be updated.")
                    }
                    val models = provider.getJSONArray("recommendedModels")
                    if (models.length() !in 1..MAX_RECOMMENDED_MODELS || id in result) {
                        throw IOException("AI provider model recommendations are invalid or duplicated.")
                    }
                    result[id] = List(models.length()) { modelIndex ->
                        val model = models.getString(modelIndex)
                        if (!MODEL_NAME.matches(model)) {
                            throw IOException("An AI model recommendation has an invalid name.")
                        }
                        model
                    }
                }
                return AiProviderCatalog(result)
            } catch (error: JSONException) {
                throw IOException("The AI provider catalog is missing required fields.", error)
            }
        }

        fun verifySha256(bytes: ByteArray, expected: String): Boolean =
            SHA256.matches(expected) && sha256(bytes).equals(expected, ignoreCase = true)

        private fun parseAsset(json: JSONObject, expectedName: String): UpdateAsset {
            val name = json.getString("name")
            val digest = json.getString("sha256").lowercase()
            if (name != expectedName || !SHA256.matches(digest)) {
                throw IOException("The update manifest contains an invalid asset descriptor.")
            }
            return UpdateAsset(name, digest)
        }

        private fun parseCatalogJson(text: String, name: String): JSONObject =
            try {
                JSONObject(text)
            } catch (error: JSONException) {
                throw IOException("The $name is invalid JSON.", error)
            }

        private fun safeTemplatePath(path: String): Boolean {
            if (path.isBlank() || path.length > 200 || path.startsWith('/') ||
                '\\' in path || ':' in path || path.any(Char::isISOControl)
            ) return false
            val segments = path.split('/')
            return segments.all { it.isNotBlank() && it != "." && it != ".." } &&
                !path.split('/').any { it.startsWith(".") }
        }

        private fun boundedText(value: String, maxLength: Int, field: String): String {
            if (value.isBlank() || value.length > maxLength || value.any(Char::isISOControl)) {
                throw IOException("A remote $field is empty, oversized, or contains control characters.")
            }
            return value
        }

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }

        private val VERSION = Regex("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")
        private val SHA256 = Regex("[a-fA-F0-9]{64}")
        private val TEMPLATE_ID = Regex("remote-[a-z0-9][a-z0-9-]{0,40}")
        private val MODEL_NAME = Regex("[A-Za-z0-9._:/-]{1,120}")
        private const val MAX_TEMPLATES = 30
        private const val MAX_TEMPLATE_FILES = 40
        private const val MAX_TEMPLATE_FILE_CHARS = 32_000
        private const val MAX_TEMPLATE_CONTENT_BYTES = 512 * 1024
        private const val MAX_RECOMMENDED_MODELS = 20
    }
}

data class AiProviderCatalog(val recommendedModels: Map<AiProviderId, List<String>>)

fun installVerifiedApk(context: Context, apkFile: File, expectedSha256: String): Boolean {
    if (!matchesFileSha256(apkFile, expectedSha256)) {
        throw IOException("The downloaded APK changed after checksum verification.")
    }
    val packageInfo = context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        ?: throw IOException("Android could not inspect the downloaded APK.")
    if (packageInfo.packageName != BuildConfig.APPLICATION_ID ||
        packageInfo.versionName?.let { compareExtensionVersions(it, BuildConfig.VERSION_NAME.substringBefore('-')) > 0 } != true
    ) {
        throw IOException("The APK is not a newer M-B CodeSpace Studio package.")
    }
    val canInstallUnknownSources =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            // Android 5–7 use the device-wide unknown-sources setting.
            android.provider.Settings.Secure.getInt(
                context.contentResolver,
                android.provider.Settings.Secure.INSTALL_NON_MARKET_APPS,
                0,
            ) == 1
        }
    if (!canInstallUnknownSources) {
        val settingsIntent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                )
            } else {
                Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)
            }
        context.startActivity(settingsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return false
    }
    val contentUri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.updatefiles",
        apkFile,
    )
    context.startActivity(
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(contentUri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    return true
}

private fun matchesFileSha256(file: File, expected: String): Boolean {
    if (!Regex("[a-fA-F0-9]{64}").matches(expected) || !file.isFile) return false
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    val actual = digest.digest().joinToString("") { "%02x".format(it) }
    return actual.equals(expected, ignoreCase = true)
}

private fun RemoteUpdateManifest.toJson(): JSONObject =
    JSONObject()
        .put("schemaVersion", 1)
        .put("version", version)
        .put("apk", apk.toJson())
        .put("projectTemplates", projectTemplates.toJson())
        .put("aiProviderCatalog", aiProviderCatalog.toJson())
        .put("minimumSupportedVersion", minimumSupportedVersion)
        .put("releaseNotes", releaseNotes)

private fun UpdateAsset.toJson(): JSONObject =
    JSONObject().put("name", name).put("sha256", sha256)

private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

private const val RELEASES_ROOT = "https://github.com/Markbruise/M-B-CodeSpace-Studio/releases"
