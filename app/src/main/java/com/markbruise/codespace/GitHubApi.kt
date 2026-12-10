package com.markbruise.codespace

import android.content.Context
import android.os.SystemClock
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class GitHubDeviceAuthorization(
    internal val clientId: String,
    internal val deviceCode: String,
    internal val scope: String,
    val userCode: String,
    val verificationUri: String,
    val expiresAtElapsedRealtime: Long,
    val intervalSeconds: Int,
)

data class GitHubRepository(
    val id: Long,
    val name: String,
    val fullName: String,
    val isPrivate: Boolean,
    val cloneUrl: String,
    val defaultBranch: String?,
    val sizeKilobytes: Long,
    val htmlUrl: String,
)

data class GitHubRepositoryPage(
    val repositories: List<GitHubRepository>,
    val hasNextPage: Boolean,
)

sealed interface GitHubPollResult {
    data object Pending : GitHubPollResult
    data object SlowDown : GitHubPollResult
    data object Expired : GitHubPollResult
    data object Denied : GitHubPollResult
    data class Authorized(val login: String) : GitHubPollResult
}

sealed interface GitHubTokenPoll {
    data object Pending : GitHubTokenPoll
    data object SlowDown : GitHubTokenPoll
    data object Expired : GitHubTokenPoll
    data object Denied : GitHubTokenPoll
    data class Authorized(val accessToken: String) : GitHubTokenPoll
}

data class JsonHttpResponse(
    val statusCode: Int,
    val body: String,
    val headers: Map<String, List<String>>,
)

interface JsonHttpTransport {
    @Throws(IOException::class)
    fun execute(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
    ): JsonHttpResponse
}

class UrlConnectionJsonTransport : JsonHttpTransport {
    override fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
    ): JsonHttpResponse {
        val connection = URL(url).openConnection() as? HttpURLConnection
            ?: throw IOException("The provider URL does not support HTTP.")
        try {
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            for ((name, value) in headers) {
                connection.setRequestProperty(name, value)
            }
            if (body != null) {
                connection.doOutput = true
                if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.use(::readBoundedResponse).orEmpty()
            return JsonHttpResponse(status, responseBody, connection.headerFields)
        } catch (error: IOException) {
            throw IOException("Network request failed: ${error.message ?: "connection error"}", error)
        } finally {
            connection.disconnect()
        }
    }

    private fun readBoundedResponse(input: java.io.InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > MAX_RESPONSE_BYTES) {
                throw IOException("The server response exceeded the size limit.")
            }
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 10_000
        const val READ_TIMEOUT_MILLIS = 20_000
        const val MAX_RESPONSE_BYTES = 1024 * 1024
        const val USER_AGENT = "M-B-CodeSpace-Studio/0.1"
    }
}

interface GitHubApi {
    @Throws(IOException::class)
    fun requestDeviceAuthorization(clientId: String, scope: String): GitHubDeviceAuthorization

    @Throws(IOException::class)
    fun pollDeviceAuthorization(flow: GitHubDeviceAuthorization): GitHubTokenPoll

    @Throws(IOException::class)
    fun currentLogin(accessToken: String): String

    @Throws(IOException::class)
    fun listRepositories(accessToken: String, page: Int): GitHubRepositoryPage

    @Throws(IOException::class)
    fun createRepository(
        accessToken: String,
        name: String,
        isPrivate: Boolean,
        description: String,
    ): GitHubRepository
}

class GitHubApiClient(
    private val transport: JsonHttpTransport = UrlConnectionJsonTransport(),
    private val nowElapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
) : GitHubApi {
    override fun requestDeviceAuthorization(
        clientId: String,
        scope: String,
    ): GitHubDeviceAuthorization {
        if (scope !in setOf(PUBLIC_REPOSITORY_SCOPE, PRIVATE_REPOSITORY_SCOPE)) {
            throw IOException("Only the public or explicitly selected private repository scope is supported.")
        }
        val response = transport.execute(
            method = "POST",
            url = DEVICE_CODE_URL,
            headers = mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/x-www-form-urlencoded",
            ),
            body = formBody(
                "client_id" to clientId,
                "scope" to scope,
            ),
        )
        val json = parseResponse(response)
        val verificationUri = requiredString(json, "verification_uri", "device authorization")
        val uri = Uri.parse(verificationUri)
        if (uri.scheme != "https" || uri.host != GITHUB_HOST ||
            uri.path != DEVICE_VERIFICATION_PATH || uri.userInfo != null
        ) {
            throw IOException("GitHub returned an unsafe device verification URL.")
        }
        val interval = json.optInt("interval", DEFAULT_POLL_INTERVAL_SECONDS)
        val expiration = json.optInt("expires_in", DEFAULT_DEVICE_CODE_TTL_SECONDS)
        if (interval !in MIN_POLL_INTERVAL_SECONDS..MAX_POLL_INTERVAL_SECONDS ||
            expiration !in MIN_DEVICE_CODE_TTL_SECONDS..MAX_DEVICE_CODE_TTL_SECONDS
        ) {
            throw IOException("GitHub returned invalid device authorization timing.")
        }
        val deviceCode = requiredString(json, "device_code", "device authorization")
        val userCode = requiredString(json, "user_code", "device authorization")
        if (deviceCode.length > MAX_DEVICE_CODE_LENGTH || userCode.length > MAX_USER_CODE_LENGTH) {
            throw IOException("GitHub returned an oversized device authorization code.")
        }
        return GitHubDeviceAuthorization(
            clientId = clientId,
            deviceCode = deviceCode,
            scope = scope,
            userCode = userCode,
            verificationUri = verificationUri,
            expiresAtElapsedRealtime = nowElapsedRealtime() + expiration * 1000L,
            intervalSeconds = interval,
        )
    }

    override fun pollDeviceAuthorization(flow: GitHubDeviceAuthorization): GitHubTokenPoll {
        val response = transport.execute(
            method = "POST",
            url = ACCESS_TOKEN_URL,
            headers = mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/x-www-form-urlencoded",
            ),
            body = formBody(
                "client_id" to flow.clientId,
                "device_code" to flow.deviceCode,
                "grant_type" to DEVICE_GRANT_TYPE,
            ),
        )
        val json = parseResponse(response, allowOAuthError = true)
        return when (json.optString("error")) {
            "authorization_pending" -> GitHubTokenPoll.Pending
            "slow_down" -> GitHubTokenPoll.SlowDown
            "expired_token" -> GitHubTokenPoll.Expired
            "access_denied" -> GitHubTokenPoll.Denied
            else -> json.optString("access_token").takeIf(String::isNotBlank)?.let {
                GitHubTokenPoll.Authorized(it)
            } ?: throw IOException("GitHub returned an unexpected device authorization response.")
        }
    }

    override fun currentLogin(accessToken: String): String {
        val json = parseResponse(
            transport.execute("GET", "$API_ROOT/user", authHeaders(accessToken)),
        )
        return requiredString(json, "login", "user profile")
    }

    override fun listRepositories(accessToken: String, page: Int): GitHubRepositoryPage {
        if (page !in 1..MAX_REPOSITORY_PAGES) {
            throw IOException("Repository pagination is outside its supported range.")
        }
        val response = transport.execute(
            "GET",
            "$API_ROOT/user/repos?per_page=$REPOSITORIES_PER_PAGE&page=$page&sort=updated",
            authHeaders(accessToken),
        )
        val json = parseArrayResponse(response)
        return GitHubRepositoryPage(
            repositories = try {
                List(json.length()) { index -> parseRepository(json.getJSONObject(index)) }
            } catch (error: JSONException) {
                throw IOException("GitHub returned an invalid repository list.", error)
            },
            hasNextPage = response.headers.values.filterNotNull().flatten()
                .firstOrNull { it.startsWith("<") && "rel=\"next\"" in it }
                ?.contains("rel=\"next\"") == true,
        )
    }

    override fun createRepository(
        accessToken: String,
        name: String,
        isPrivate: Boolean,
        description: String,
    ): GitHubRepository {
        if (!REPOSITORY_NAME.matches(name) || name in setOf(".", "..")) {
            throw IOException("Use a repository name containing only letters, numbers, dot, underscore, or hyphen.")
        }
        if (description.length > MAX_DESCRIPTION_LENGTH) {
            throw IOException("Repository descriptions are limited to 350 characters.")
        }
        val body = JSONObject()
            .put("name", name)
            .put("private", isPrivate)
            .put("description", description)
            .put("auto_init", false)
            .toString()
        val response = transport.execute(
            "POST",
            "$API_ROOT/user/repos",
            authHeaders(accessToken),
            body,
        )
        return parseRepository(parseResponse(response))
    }

    private fun authHeaders(accessToken: String): Map<String, String> {
        if (accessToken.isBlank() || accessToken.length > MAX_ACCESS_TOKEN_LENGTH) {
            throw IOException("The saved GitHub credential is invalid. Reconnect the account.")
        }
        return mapOf(
            "Authorization" to "Bearer $accessToken",
            "X-GitHub-Api-Version" to GITHUB_API_VERSION,
        )
    }

    private fun parseRepository(json: JSONObject): GitHubRepository {
        val cloneUrl = requiredString(json, "clone_url", "repository")
        val cloneUri = Uri.parse(cloneUrl)
        if (cloneUri.scheme != "https" || cloneUri.host != GITHUB_HOST || cloneUri.userInfo != null) {
            throw IOException("GitHub returned a repository URL outside github.com.")
        }
        val sizeKilobytes = json.optLong("size")
        if (sizeKilobytes < 0) {
            throw IOException("GitHub returned an invalid repository size.")
        }
        return GitHubRepository(
            id = requiredLong(json, "id", "repository"),
            name = requiredString(json, "name", "repository"),
            fullName = requiredString(json, "full_name", "repository"),
            isPrivate = requiredBoolean(json, "private", "repository"),
            cloneUrl = cloneUrl,
            defaultBranch = json.optString("default_branch").takeIf(String::isNotBlank),
            sizeKilobytes = sizeKilobytes,
            htmlUrl = json.optString("html_url"),
        )
    }

    private fun parseResponse(
        response: JsonHttpResponse,
        allowOAuthError: Boolean = false,
    ): JSONObject {
        val json = try {
            JSONObject(response.body)
        } catch (error: JSONException) {
            throw IOException("GitHub returned an invalid response.", error)
        }
        if (response.statusCode !in 200..299 && !(allowOAuthError && json.has("error"))) {
            throw apiFailure(response.statusCode, json)
        }
        return json
    }

    private fun parseArrayResponse(response: JsonHttpResponse): JSONArray {
        if (response.statusCode !in 200..299) {
            val error = try {
                JSONObject(response.body)
            } catch (_: JSONException) {
                JSONObject()
            }
            throw apiFailure(response.statusCode, error)
        }
        return try {
            JSONArray(response.body)
        } catch (error: JSONException) {
            throw IOException("GitHub returned an invalid repository list.", error)
        }
    }

    private fun requiredString(json: JSONObject, field: String, resource: String): String =
        try {
            json.getString(field).takeIf(String::isNotBlank)
                ?: throw IOException("GitHub returned an incomplete $resource response.")
        } catch (error: JSONException) {
            throw IOException("GitHub returned an incomplete $resource response.", error)
        }

    private fun requiredLong(json: JSONObject, field: String, resource: String): Long =
        try {
            json.getLong(field)
        } catch (error: JSONException) {
            throw IOException("GitHub returned an incomplete $resource response.", error)
        }

    private fun requiredBoolean(json: JSONObject, field: String, resource: String): Boolean =
        try {
            json.getBoolean(field)
        } catch (error: JSONException) {
            throw IOException("GitHub returned an incomplete $resource response.", error)
        }

    private fun apiFailure(status: Int, json: JSONObject): IOException {
        val description = json.optString("message").take(MAX_ERROR_LENGTH)
        return when (status) {
            401 -> IOException("GitHub authorization expired. Reconnect your account.")
            403 -> IOException(
                if (description.isNotBlank()) "GitHub denied the operation: $description"
                else "GitHub denied the operation or its rate limit was reached.",
            )
            404 -> IOException("GitHub could not find the requested account or repository.")
            409 -> IOException("GitHub reported a repository conflict.")
            422 -> IOException(
                if (description.isNotBlank()) "GitHub rejected the request: $description"
                else "GitHub rejected the request.",
            )
            in 500..599 -> IOException("GitHub is temporarily unavailable (HTTP $status).")
            else -> IOException("GitHub request failed (HTTP $status).")
        }
    }

    private fun formBody(vararg values: Pair<String, String>): String =
        values.joinToString("&") { (key, value) ->
            "${formEncode(key)}=${formEncode(value)}"
        }

    private fun formEncode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        const val REPOSITORIES_PER_PAGE = 20
        const val MAX_REPOSITORY_PAGES = 100
        private const val PUBLIC_REPOSITORY_SCOPE = "public_repo"
        private const val PRIVATE_REPOSITORY_SCOPE = "repo"
        private const val GITHUB_HOST = "github.com"
        private const val API_ROOT = "https://api.github.com"
        private const val DEVICE_CODE_URL = "https://github.com/login/device/code"
        private const val DEVICE_VERIFICATION_PATH = "/login/device"
        private const val ACCESS_TOKEN_URL = "https://github.com/login/oauth/access_token"
        private const val DEVICE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        private const val GITHUB_API_VERSION = "2022-11-28"
        private const val DEFAULT_POLL_INTERVAL_SECONDS = 5
        private const val MIN_POLL_INTERVAL_SECONDS = 1
        private const val MAX_POLL_INTERVAL_SECONDS = 60
        private const val DEFAULT_DEVICE_CODE_TTL_SECONDS = 900
        private const val MIN_DEVICE_CODE_TTL_SECONDS = 60
        private const val MAX_DEVICE_CODE_TTL_SECONDS = 1800
        private const val MAX_ACCESS_TOKEN_LENGTH = 16_384
        private const val MAX_DEVICE_CODE_LENGTH = 2_048
        private const val MAX_USER_CODE_LENGTH = 64
        private const val MAX_DESCRIPTION_LENGTH = 350
        private const val MAX_ERROR_LENGTH = 240
        private val REPOSITORY_NAME = Regex("[A-Za-z0-9._-]{1,100}")
    }
}

interface GitHubCredentialRepository {
    fun token(): String?
    fun login(): String?
    fun scope(): String?
    fun save(token: String, login: String, scope: String)
    fun clear()
}

class AndroidGitHubCredentialRepository(context: Context, private val secrets: SecretStore) :
    GitHubCredentialRepository {
    private val preferences =
        context.getSharedPreferences(ACCOUNT_PREFERENCES, Context.MODE_PRIVATE)

    override fun token(): String? = secrets.get(TOKEN_SECRET_KEY)

    override fun login(): String? = preferences.getString(KEY_LOGIN, null)

    override fun scope(): String? = preferences.getString(KEY_SCOPE, null)

    override fun save(token: String, login: String, scope: String) {
        secrets.put(TOKEN_SECRET_KEY, token)
        if (!preferences.edit()
                .putString(KEY_LOGIN, login)
                .putString(KEY_SCOPE, scope)
                .commit()
        ) {
            secrets.remove(TOKEN_SECRET_KEY)
            throw IOException("Could not save the GitHub account state.")
        }
    }

    override fun clear() {
        secrets.remove(TOKEN_SECRET_KEY)
        if (!preferences.edit().remove(KEY_LOGIN).remove(KEY_SCOPE).commit()) {
            throw IOException("The GitHub token was removed, but account state could not be cleared.")
        }
    }

    private companion object {
        const val ACCOUNT_PREFERENCES = "github_account"
        const val KEY_LOGIN = "login"
        const val KEY_SCOPE = "scope"
        const val TOKEN_SECRET_KEY = "github.oauth.token"
    }
}

class GitHubAuthManager(
    private val clientId: String,
    private val api: GitHubApi,
    private val credentials: GitHubCredentialRepository,
    private val nowElapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
) {
    fun connectedLogin(): String? = credentials.login()

    fun hasPrivateRepositoryScope(): Boolean =
        credentials.token() != null && credentials.scope() == "repo"

    fun beginDeviceAuthorization(includePrivateRepositories: Boolean): GitHubDeviceAuthorization {
        if (clientId.isBlank()) {
            throw IOException("GitHub OAuth is not configured. Set GITHUB_CLIENT_ID before building.")
        }
        val scope = if (includePrivateRepositories) "repo" else "public_repo"
        return api.requestDeviceAuthorization(clientId, scope)
    }

    fun poll(flow: GitHubDeviceAuthorization): GitHubPollResult {
        if (nowElapsedRealtime() >= flow.expiresAtElapsedRealtime) {
            return GitHubPollResult.Expired
        }
        return when (val result = api.pollDeviceAuthorization(flow)) {
            GitHubTokenPoll.Pending -> GitHubPollResult.Pending
            GitHubTokenPoll.SlowDown -> GitHubPollResult.SlowDown
            GitHubTokenPoll.Expired -> GitHubPollResult.Expired
            GitHubTokenPoll.Denied -> GitHubPollResult.Denied
            is GitHubTokenPoll.Authorized -> {
                val login = api.currentLogin(result.accessToken)
                credentials.save(result.accessToken, login, flow.scope)
                GitHubPollResult.Authorized(login)
            }
        }
    }

    fun disconnect() = credentials.clear()

    internal fun requireAccessToken(): String =
        credentials.token()?.takeIf(String::isNotBlank)
            ?: throw IOException("Connect a GitHub account before using repository operations.")
}
