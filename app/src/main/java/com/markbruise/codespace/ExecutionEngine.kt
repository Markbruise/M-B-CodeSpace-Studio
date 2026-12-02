package com.markbruise.codespace

import android.net.Uri
import java.io.IOException

data class ExecutionLimits(
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    val maximumOutputBytes: Long = DEFAULT_MAX_OUTPUT_BYTES,
    val maximumInputBytes: Long = DEFAULT_INPUT_BYTES,
    val maximumMemoryBytes: Long = DEFAULT_MEMORY_BYTES,
    val maximumProcessCount: Int = 1,
    val maximumCpuMillis: Long = minOf(timeoutMillis, DEFAULT_CPU_MILLIS),
) {
    init {
        require(timeoutMillis in 1L..MAX_TIMEOUT_MILLIS) {
            "Execution timeout must be between 1 ms and 5 minutes."
        }
        require(maximumOutputBytes in 1L..MAX_OUTPUT_BYTES) {
            "Execution output limit must be between 1 byte and 1 MiB."
        }
        require(maximumInputBytes in 1L..MAX_INPUT_BYTES) {
            "Execution input limit must be between 1 byte and 256 KiB."
        }
        require(maximumMemoryBytes in MIN_MEMORY_BYTES..MAX_MEMORY_BYTES) {
            "Execution memory limit must be between 16 MiB and 512 MiB."
        }
        require(maximumProcessCount in 1..MAX_PROCESS_COUNT) {
            "Execution process limit must be between 1 and 4."
        }
        require(maximumCpuMillis in 1L..timeoutMillis) {
            "CPU time limit must be positive and no longer than the wall-clock timeout."
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 30_000L
        const val DEFAULT_MAX_OUTPUT_BYTES = 64 * 1024L
        const val MAX_TIMEOUT_MILLIS = 5 * 60 * 1000L
        const val MAX_OUTPUT_BYTES = 1024 * 1024L
        const val DEFAULT_INPUT_BYTES = 16 * 1024L
        const val MAX_INPUT_BYTES = 256 * 1024L
        const val DEFAULT_MEMORY_BYTES = 128L * 1024 * 1024
        const val MIN_MEMORY_BYTES = 16L * 1024 * 1024
        const val MAX_MEMORY_BYTES = 512L * 1024 * 1024
        const val MAX_PROCESS_COUNT = 4
        const val DEFAULT_CPU_MILLIS = 10_000L
    }
}

data class ExecutionRequest(
    val projectName: String,
    val command: String,
    val arguments: List<String> = emptyList(),
    val workingDirectory: String = "",
    val environment: Map<String, String> = emptyMap(),
    val limits: ExecutionLimits = ExecutionLimits(),
) {
    init {
        require(
            projectName.isNotBlank() &&
                '/' !in projectName &&
                '\\' !in projectName &&
                projectName.none { it.code < 32 },
        ) {
            "Execution requires a valid project name."
        }
        require(command.isNotBlank() && '\u0000' !in command) { "Command cannot be empty." }
        require(command.length <= MAX_ARGUMENT_LENGTH && arguments.size <= MAX_ARGUMENT_COUNT) {
            "Command or argument list exceeds its limit."
        }
        require(
            workingDirectory.isEmpty() ||
                (!workingDirectory.startsWith('/') &&
                    !workingDirectory.contains('\\') &&
                    workingDirectory.split('/').none { it.isBlank() || it == "." || it == ".." }),
        ) {
            "Working directory must be a project-relative path."
        }
        require(environment.all { (key, value) ->
            key in ALLOWED_ENVIRONMENT_KEYS &&
                key.length <= MAX_ENVIRONMENT_KEY_LENGTH &&
                value.length <= MAX_ENVIRONMENT_VALUE_LENGTH &&
                '\u0000' !in value
        }) {
            "Environment variables must have valid names and values."
        }
        require(environment.size <= MAX_ENVIRONMENT_VARIABLES) {
            "Too many environment variables were requested."
        }
        require(arguments.all { '\u0000' !in it && it.length <= MAX_ARGUMENT_LENGTH }) {
            "Arguments contain an invalid or oversized value."
        }
    }

    private companion object {
        const val MAX_ENVIRONMENT_VARIABLES = 64
        const val MAX_ENVIRONMENT_KEY_LENGTH = 128
        const val MAX_ENVIRONMENT_VALUE_LENGTH = 4_096
        const val MAX_ARGUMENT_LENGTH = 4_096
        const val MAX_ARGUMENT_COUNT = 128
        val ALLOWED_ENVIRONMENT_KEYS = setOf("LANG", "LC_ALL", "TZ", "HOME", "TMPDIR", "PATH", "TERM")
    }
}

data class ExecutionOutput(
    val text: String,
    val isError: Boolean = false,
)

data class ExecutionExit(
    val exitCode: Int?,
    val timedOut: Boolean = false,
    val stoppedByUser: Boolean = false,
    val error: String? = null,
)

interface ExecutionSession {
    val isRunning: Boolean
    val exit: ExecutionExit?
    suspend fun writeInput(text: String)
    suspend fun stop()
    suspend fun awaitExit(): ExecutionExit
}

interface ExecutionEngine {
    val id: String

    /** Implementations must reject requests whose isolation or resource limits cannot be enforced. */
    suspend fun start(
        request: ExecutionRequest,
        onOutput: (ExecutionOutput) -> Unit,
    ): ExecutionSession
}

data class WebPreviewDocument(
    val projectName: String,
    val entryPoint: String,
    val baseUrl: String,
    val html: String,
)

class WebPreviewEngine(private val store: StudioProjectStore) {
    @Throws(IOException::class)
    fun prepare(projectName: String, entryPoint: String): WebPreviewDocument {
        val html = store.readPreviewAsset(projectName, entryPoint)
        if (html.mimeType != "text/html") {
            throw IOException("Choose an HTML file to preview.")
        }
        return WebPreviewDocument(
            projectName = projectName,
            entryPoint = entryPoint,
            baseUrl = previewBaseUrl(projectName, entryPoint),
            html = addContentSecurityPolicy(html.bytes.toString(Charsets.UTF_8)),
        )
    }

    @Throws(IOException::class)
    fun readAsset(projectName: String, requestUrl: String): PreviewAsset? {
        val uri = Uri.parse(requestUrl)
        if (uri.scheme != "https" ||
            uri.host != PREVIEW_HOST ||
            uri.userInfo != null ||
            uri.port !in setOf(-1, 443)
        ) {
            return null
        }
        val encodedPath = uri.encodedPath?.removePrefix("/") ?: return null
        val decodedPath = Uri.decode(encodedPath)
        val requestSegments = decodedPath.split('/')
        if (requestSegments.size < 2 || requestSegments.first() != projectName) return null
        val path = requestSegments.drop(1).joinToString("/")
        val asset = store.readPreviewAsset(projectName, path)
        return if (asset.mimeType == "text/html") {
            asset.copy(bytes = addContentSecurityPolicy(asset.bytes.toString(Charsets.UTF_8)).toByteArray(Charsets.UTF_8))
        } else {
            asset
        }
    }

    private fun previewBaseUrl(projectName: String, entryPoint: String): String {
        val path = (listOf(projectName) + entryPoint.split('/'))
            .joinToString("/") { Uri.encode(it) }
        return "https://$PREVIEW_HOST/$path"
    }

    private fun addContentSecurityPolicy(html: String): String {
        val policy =
            "<meta http-equiv=\"Content-Security-Policy\" content=\"" +
                "default-src 'self' data: blob:; " +
                "script-src 'self' 'unsafe-inline' blob:; " +
                "style-src 'self' 'unsafe-inline'; " +
                "img-src 'self' data: blob:; font-src 'self' data:; " +
                "connect-src 'self'; media-src 'self' data: blob:; worker-src 'none'; " +
                "object-src 'none'; frame-src 'none'; base-uri 'self'; form-action 'none'\">"
        val htmlTag = HTML_TAG.find(html)
        if (htmlTag != null) {
            return html.substring(0, htmlTag.range.last + 1) + policy +
                html.substring(htmlTag.range.last + 1)
        }
        val rootTag = ROOT_TAG.find(html)
        if (rootTag != null) {
            return html.substring(0, rootTag.range.last + 1) +
                "<head>$policy</head>" + html.substring(rootTag.range.last + 1)
        }
        return "<!doctype html><html><head>$policy</head><body>$html</body></html>"
    }

    companion object {
        const val PREVIEW_HOST = "codespace.local"
        private val HTML_TAG = Regex("<head(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
        private val ROOT_TAG = Regex("<html(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    }
}
