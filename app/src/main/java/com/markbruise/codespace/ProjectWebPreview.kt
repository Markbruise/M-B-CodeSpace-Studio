package com.markbruise.codespace

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import android.webkit.WebViewRenderProcess
import android.webkit.WebViewRenderProcessClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ProjectWebPreview(
    store: StudioProjectStore,
    projectName: String,
    entryPoint: String?,
    reloadKey: Int,
    onConsoleOutput: (ExecutionOutput) -> Unit,
) {
    val context = LocalContext.current
    val engine = remember(store) { WebPreviewEngine(store) }
    val performanceProfile = remember(projectName, entryPoint) {
        DevicePerformanceProfile.detect(context)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val outputCallback by rememberUpdatedState(onConsoleOutput)
    val webViewRef = remember { AtomicReference<WebView?>(null) }
    val documentRef = remember { AtomicReference<WebPreviewDocument?>(null) }
    val resourceBudget = remember(projectName, entryPoint) {
        PreviewResourceBudget(
            maximumRequests = performanceProfile.maximumPreviewRequests,
            maximumBytes = performanceProfile.maximumPreviewBytes,
        )
    }
    var status by remember(projectName, entryPoint) { mutableStateOf("Preview not started.") }
    var document by remember(projectName, entryPoint, reloadKey) {
        mutableStateOf<WebPreviewDocument?>(null)
    }

    LaunchedEffect(projectName, entryPoint, reloadKey) {
        val selectedEntry = entryPoint
        document = null
        documentRef.set(null)
        resourceBudget.reset()
        if (selectedEntry == null) {
            status = "No HTML file is available. Create an HTML file to preview the project."
        } else {
            status = "Preparing $selectedEntry…"
            try {
                val prepared = withContext(Dispatchers.IO) {
                    engine.prepare(projectName, selectedEntry)
                }
                documentRef.set(prepared)
                document = prepared
                status = "Loading $selectedEntry…"
            } catch (error: IOException) {
                status = error.message ?: "Could not load the project preview."
            }
        }

    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> webViewRef.get()?.apply {
                    onResume()
                    resumeTimers()
                }
                Lifecycle.Event.ON_PAUSE -> webViewRef.get()?.apply {
                    onPause()
                    pauseTimers()
                }
                Lifecycle.Event.ON_DESTROY -> webViewRef.get()?.stopLoading()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val mainThread = remember { Handler(Looper.getMainLooper()) }

    Column(Modifier.fillMaxSize()) {
        Text(
            if (performanceProfile.useLightweightMode) {
                "Lightweight preview mode · device has limited available memory"
            } else {
                status
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall,
        )
        document?.let {
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { context ->
                    WebView(context).apply {
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = false
                            databaseEnabled = false
                            allowFileAccess = false
                            allowContentAccess = false
                            allowFileAccessFromFileURLs = false
                            allowUniversalAccessFromFileURLs = false
                            javaScriptCanOpenWindowsAutomatically = false
                            setSupportMultipleWindows(false)
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                safeBrowsingEnabled = true
                            }
                            blockNetworkLoads = true
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView,
                                request: WebResourceRequest,
                            ): WebResourceResponse {
                                val uri = request.url
                                if (request.method !in setOf("GET", "HEAD") ||
                                    uri.scheme != "https" ||
                                    uri.host != WebPreviewEngine.PREVIEW_HOST ||
                                    uri.userInfo != null
                                ) {
                                    return deniedResource()
                                }
                                return try {
                                    val asset = resourceBudget.read {
                                        val latest = documentRef.get() ?: return@read null
                                        engine.readAsset(
                                            latest.projectName,
                                            uri.toString(),
                                        )
                                    } ?: return deniedResource()
                                    WebResourceResponse(
                                        asset.mimeType,
                                        if (asset.mimeType.startsWith("text/") ||
                                            asset.mimeType in setOf(
                                                "application/json",
                                                "image/svg+xml",
                                            )
                                        ) "UTF-8" else null,
                                        ByteArrayInputStream(asset.bytes),
                                    )
                                } catch (error: IOException) {
                                    notFoundResource(error.message ?: "Preview resource unavailable.")
                                }
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean =
                                request.url.scheme != "https" ||
                                    request.url.host != WebPreviewEngine.PREVIEW_HOST

                            override fun onPageStarted(
                                view: WebView,
                                url: String,
                                favicon: Bitmap?,
                            ) {
                                mainThread.post { status = "Running project preview…" }
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                mainThread.post { status = "Preview ready · JavaScript runs in WebView." }
                            }

                            override fun onReceivedError(
                                view: WebView,
                                request: WebResourceRequest,
                                error: WebResourceError,
                            ) {
                                if (request.isForMainFrame) {
                                    mainThread.post {
                                        status = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                            "Preview error: ${error.description}"
                                        } else {
                                            "Preview error (details unavailable on this Android version)."
                                        }
                                    }
                                }
                            }

                            override fun onRenderProcessGone(
                                view: WebView,
                                detail: android.webkit.RenderProcessGoneDetail,
                            ): Boolean {
                                mainThread.post {
                                    status = "Preview stopped because its isolated WebView renderer exited."
                                }
                                return true
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                val location = "${message.sourceId().substringAfterLast('/')}:${message.lineNumber()}"
                                val output = ExecutionOutput(
                                    text = "$location: ${message.message()}".take(MAX_CONSOLE_LINE_LENGTH),
                                    isError = message.messageLevel() == ConsoleMessage.MessageLevel.ERROR,
                                )
                                mainThread.post { outputCallback(output) }
                                return true
                            }
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            setWebViewRenderProcessClient(
                                object : WebViewRenderProcessClient() {
                                    override fun onRenderProcessUnresponsive(
                                        view: WebView,
                                        renderer: WebViewRenderProcess?,
                                    ) {
                                        mainThread.post {
                                            status = "Preview stopped: the WebView renderer became unresponsive."
                                        }
                                        renderer?.terminate()
                                    }

                                    override fun onRenderProcessResponsive(
                                        view: WebView,
                                        renderer: WebViewRenderProcess?,
                                    ) = Unit
                                },
                            )
                        }
                        webViewRef.set(this)
                    }
                },
                update = { webView ->
                    val latest = documentRef.get()
                    val loadKey = latest?.let { "$reloadKey:${System.identityHashCode(it)}" }
                    if (latest != null && webView.tag != loadKey) {
                        resourceBudget.reset()
                        webView.tag = loadKey
                        webView.loadDataWithBaseURL(
                            latest.baseUrl,
                            latest.html,
                            "text/html",
                            "UTF-8",
                            null,
                        )
                    }
                },
            )
        }
    }

    DisposableEffect(document) {
        onDispose {
            webViewRef.getAndSet(null)?.apply {
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
            documentRef.set(null)
        }
    }
}

private class PreviewResourceBudget(
    private val maximumRequests: Int = MAX_PREVIEW_RESOURCE_REQUESTS,
    private val maximumBytes: Long = MAX_PREVIEW_RESOURCE_BYTES,
) {
    private var requestCount = 0
    private var bytesRead = 0L

    @Synchronized
    fun read(load: () -> PreviewAsset?): PreviewAsset? {
        if (requestCount >= maximumRequests) {
            throw IOException("The preview exceeded its resource request limit.")
        }
        requestCount++
        val asset = load() ?: return null
        bytesRead += asset.bytes.size
        if (bytesRead > maximumBytes) {
            throw IOException("The preview exceeded its resource size limit.")
        }
        return asset
    }

    @Synchronized
    fun reset() {
        requestCount = 0
        bytesRead = 0
    }

    private companion object {
        const val MAX_PREVIEW_RESOURCE_REQUESTS = 256
        const val MAX_PREVIEW_RESOURCE_BYTES = 16L * 1024 * 1024
    }
}

private fun deniedResource(): WebResourceResponse =
    WebResourceResponse(
        "text/plain",
        "UTF-8",
        403,
        "Blocked by preview policy",
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )

private fun notFoundResource(message: String): WebResourceResponse =
    WebResourceResponse(
        "text/plain",
        "UTF-8",
        404,
        message.take(MAX_CONSOLE_LINE_LENGTH),
        emptyMap(),
        ByteArrayInputStream(ByteArray(0)),
    )

private const val MAX_CONSOLE_LINE_LENGTH = 2_048
