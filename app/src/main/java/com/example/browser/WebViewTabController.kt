package com.example.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Environment
import android.os.Message
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.security.UrlSecurityPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume

/**
 * Wraps a single Android WebView instance for one BrowserTab, supporting:
 * - Multi-Profile persistent & isolated session jars via androidx.webkit ProfileStore
 * - Native window.open() WebViewTransport popup tabs sharing the active profile
 * - In-app JS alert/confirm/prompt dialogs and SAF file upload chooser
 * - Find-in-Page, cookie flushing, renderer crash recovery, and real MotionEvent taps
 */
class WebViewTabController(
    private val context: Context,
    val tabId: String,
    val isPrivate: Boolean,
    val profileName: String = Profile.DEFAULT_PROFILE_NAME,
    private val onStateChanged: (TabWebViewEvent) -> Unit,
    private val onOpenPopupUrl: (String) -> Unit,
    private val onOpenWindowTransport: ((WebView.WebViewTransport, Message) -> Unit)? = null,
    private val onCloseWindowRequested: (() -> Unit)? = null,
    private val onDownloadRequested: (url: String, mimeType: String?, userAgent: String?) -> Unit
) {
    enum class JsDialogType { ALERT, CONFIRM, PROMPT }

    sealed class TabWebViewEvent {
        data class PageStarted(val url: String) : TabWebViewEvent()
        data class PageFinished(val url: String, val title: String, val canBack: Boolean, val canFwd: Boolean) : TabWebViewEvent()
        data class ProgressChanged(val progress: Int, val title: String?) : TabWebViewEvent()
        data class NetworkError(val url: String, val description: String) : TabWebViewEvent()
        data class SslSecurityError(val url: String, val errorCode: Int) : TabWebViewEvent()
        data class ConsoleJsError(val message: String, val line: Int) : TabWebViewEvent()
        data class RendererGone(val didCrash: Boolean) : TabWebViewEvent()
        data class GoogleWebViewRestrictionDetected(val url: String) : TabWebViewEvent()
        data class JsDialogRequested(
            val type: JsDialogType,
            val url: String,
            val message: String,
            val defaultValue: String?,
            val jsResult: JsResult?,
            val jsPromptResult: JsPromptResult?
        ) : TabWebViewEvent()
        data class FileChooserRequested(
            val callback: ValueCallback<Array<Uri>>,
            val allowMultiple: Boolean
        ) : TabWebViewEvent()
        data class FindMatchCount(val activeOrdinal: Int, val totalMatches: Int) : TabWebViewEvent()
    }

    private var webView: WebView? = null
    @Volatile
    private var pendingNavigationDeferred: CompletableDeferred<String>? = null
    @Volatile
    var isDestroyed: Boolean = false
        private set

    val isTrueMultiProfileIsolated: Boolean
        get() = isMultiProfileSupported() && profileName != Profile.DEFAULT_PROFILE_NAME

    @SuppressLint("SetJavaScriptEnabled")
    fun getOrCreateWebView(): WebView {
        webView?.let { return it }
        isDestroyed = false
        val wv = WebView(context).apply {
            if (isMultiProfileSupported() && profileName != Profile.DEFAULT_PROFILE_NAME) {
                runCatching {
                    ProfileStore.getInstance().getOrCreateProfile(profileName)
                    WebViewCompat.setProfile(this, profileName)
                }
            }

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                @Suppress("DEPRECATION")
                databaseEnabled = !isPrivate || isTrueMultiProfileIsolated
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
                loadsImagesAutomatically = true
                setSupportMultipleWindows(true)
                javaScriptCanOpenWindowsAutomatically = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = if (isPrivate && !isTrueMultiProfileIsolated) {
                    WebSettings.LOAD_NO_CACHE
                } else {
                    WebSettings.LOAD_DEFAULT
                }
            }

            if (isMultiProfileSupported() && profileName != Profile.DEFAULT_PROFILE_NAME) {
                runCatching {
                    val profile = ProfileStore.getInstance().getProfile(profileName)
                    profile?.cookieManager?.setAcceptCookie(true)
                    profile?.cookieManager?.setAcceptThirdPartyCookies(this, !isPrivate)
                }
            } else {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, !isPrivate)
            }

            setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
                onStateChanged(TabWebViewEvent.FindMatchCount(activeMatchOrdinal, numberOfMatches))
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val targetUrl = request?.url?.toString() ?: return false
                    return when (UrlSecurityPolicy.evaluateNavigation(targetUrl, httpsOnly = false)) {
                        is UrlSecurityPolicy.UrlDecision.Blocked -> true
                        else -> false
                    }
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    flushCookies()
                    onStateChanged(TabWebViewEvent.PageStarted(url.orEmpty()))
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val finalUrl = url.orEmpty()
                    val title = view?.title.orEmpty()
                    flushCookies()
                    if (finalUrl.contains("accounts.google.com", ignoreCase = true) &&
                        (finalUrl.contains("rejected", ignoreCase = true) ||
                            title.contains("403", ignoreCase = true) ||
                            title.contains("disallowed", ignoreCase = true))
                    ) {
                        onStateChanged(TabWebViewEvent.GoogleWebViewRestrictionDetected(finalUrl))
                    }
                    onStateChanged(
                        TabWebViewEvent.PageFinished(
                            url = finalUrl,
                            title = title,
                            canBack = view?.canGoBack() == true,
                            canFwd = view?.canGoForward() == true
                        )
                    )
                    pendingNavigationDeferred?.complete(finalUrl)
                    pendingNavigationDeferred = null
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        val desc = error?.description?.toString() ?: "Network error"
                        val errUrl = request.url?.toString().orEmpty()
                        onStateChanged(TabWebViewEvent.NetworkError(errUrl, desc))
                        pendingNavigationDeferred?.completeExceptionally(
                            IllegalStateException("Navigation failed: $desc")
                        )
                        pendingNavigationDeferred = null
                    }
                }

                override fun onReceivedSslError(
                    view: WebView?,
                    handler: SslErrorHandler?,
                    error: SslError?
                ) {
                    handler?.cancel()
                    val errUrl = error?.url.orEmpty()
                    onStateChanged(
                        TabWebViewEvent.SslSecurityError(
                            url = errUrl,
                            errorCode = error?.primaryError ?: -1
                        )
                    )
                    pendingNavigationDeferred?.completeExceptionally(
                        SecurityException("TLS certificate verification failed for $errUrl")
                    )
                    pendingNavigationDeferred = null
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    val crashed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        detail?.didCrash() == true
                    } else {
                        true
                    }
                    pendingNavigationDeferred?.completeExceptionally(
                        IllegalStateException("WebView renderer process terminated (didCrash=$crashed)")
                    )
                    pendingNavigationDeferred = null
                    (view?.parent as? ViewGroup)?.removeView(view)
                    runCatching { view?.destroy() }
                    webView = null
                    onStateChanged(TabWebViewEvent.RendererGone(crashed))
                    return true
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    super.onProgressChanged(view, newProgress)
                    onStateChanged(TabWebViewEvent.ProgressChanged(newProgress, view?.title))
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    val transport = resultMsg?.obj as? WebView.WebViewTransport
                    val transportHandler = onOpenWindowTransport
                    if (transport != null && transportHandler != null) {
                        transportHandler(transport, resultMsg)
                        return true
                    }
                    val extra = view?.hitTestResult?.extra
                    if (!extra.isNullOrBlank()) {
                        onOpenPopupUrl(extra)
                    }
                    return false
                }

                override fun onCloseWindow(window: WebView?) {
                    super.onCloseWindow(window)
                    onCloseWindowRequested?.invoke()
                }

                override fun onJsAlert(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    result: JsResult?
                ): Boolean {
                    if (result == null) return false
                    onStateChanged(
                        TabWebViewEvent.JsDialogRequested(
                            type = JsDialogType.ALERT,
                            url = url.orEmpty(),
                            message = message.orEmpty(),
                            defaultValue = null,
                            jsResult = result,
                            jsPromptResult = null
                        )
                    )
                    return true
                }

                override fun onJsConfirm(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    result: JsResult?
                ): Boolean {
                    if (result == null) return false
                    onStateChanged(
                        TabWebViewEvent.JsDialogRequested(
                            type = JsDialogType.CONFIRM,
                            url = url.orEmpty(),
                            message = message.orEmpty(),
                            defaultValue = null,
                            jsResult = result,
                            jsPromptResult = null
                        )
                    )
                    return true
                }

                override fun onJsPrompt(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    defaultValue: String?,
                    result: JsPromptResult?
                ): Boolean {
                    if (result == null) return false
                    onStateChanged(
                        TabWebViewEvent.JsDialogRequested(
                            type = JsDialogType.PROMPT,
                            url = url.orEmpty(),
                            message = message.orEmpty(),
                            defaultValue = defaultValue,
                            jsResult = result,
                            jsPromptResult = result
                        )
                    )
                    return true
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    val cb = filePathCallback ?: return false
                    val multi = fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                    onStateChanged(TabWebViewEvent.FileChooserRequested(cb, multi))
                    return true
                }

                override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
                    if (consoleMessage?.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) {
                        onStateChanged(
                            TabWebViewEvent.ConsoleJsError(
                                message = consoleMessage.message().orEmpty(),
                                line = consoleMessage.lineNumber()
                            )
                        )
                    }
                    return super.onConsoleMessage(consoleMessage)
                }
            }

            setDownloadListener { url, userAgent, _, mimeType, _ ->
                onDownloadRequested(url, mimeType, userAgent)
            }
        }
        webView = wv
        return wv
    }

    suspend fun loadUrlAndWait(url: String, timeoutMs: Long): String = withContext(Dispatchers.Main) {
        if (isDestroyed) throw IllegalStateException("Tab $tabId was closed")
        val wv = getOrCreateWebView()
        val deferred = CompletableDeferred<String>()
        pendingNavigationDeferred?.cancel()
        pendingNavigationDeferred = deferred
        wv.loadUrl(url)
        withTimeout(timeoutMs) {
            deferred.await()
        }
    }

    suspend fun waitForNextNavigation(timeoutMs: Long): String = withContext(Dispatchers.Main) {
        if (isDestroyed) throw IllegalStateException("Tab $tabId was closed")
        val deferred = CompletableDeferred<String>()
        pendingNavigationDeferred?.cancel()
        pendingNavigationDeferred = deferred
        withTimeout(timeoutMs) {
            deferred.await()
        }
    }

    suspend fun evaluateJs(script: String): String = withContext(Dispatchers.Main) {
        if (isDestroyed) throw IllegalStateException("Tab $tabId was closed")
        val wv = getOrCreateWebView()
        suspendCancellableCoroutine { cont ->
            wv.evaluateJavascript(script) { result ->
                if (cont.isActive) {
                    cont.resume(result ?: "null")
                }
            }
        }
    }

    /**
     * Dispatches a real Android MotionEvent tap at view coordinates (cssX * scale, cssY * scale),
     * producing genuine isTrusted=true input events when WebView is attached and laid out.
     */
    suspend fun dispatchRealTouch(cssX: Float, cssY: Float): Boolean = withContext(Dispatchers.Main) {
        if (isDestroyed) return@withContext false
        val wv = getOrCreateWebView()
        if (wv.width <= 0 || wv.height <= 0) return@withContext false
        val density = context.resources.displayMetrics.density
        val viewX = (cssX * density).coerceIn(1f, (wv.width - 1).toFloat())
        val viewY = (cssY * density).coerceIn(1f, (wv.height - 1).toFloat())
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, viewX, viewY, 0)
        val up = MotionEvent.obtain(downTime, downTime + 45L, MotionEvent.ACTION_UP, viewX, viewY, 0)
        wv.dispatchTouchEvent(down)
        delay(45L)
        wv.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        true
    }

    suspend fun loadUrlNow(url: String) = withContext(Dispatchers.Main) {
        if (!isDestroyed) getOrCreateWebView().loadUrl(url)
    }

    suspend fun reload() = withContext(Dispatchers.Main) {
        if (!isDestroyed) getOrCreateWebView().reload()
    }

    suspend fun stopLoading() = withContext(Dispatchers.Main) {
        webView?.stopLoading()
    }

    suspend fun goBack(): Boolean = withContext(Dispatchers.Main) {
        val wv = webView ?: return@withContext false
        if (wv.canGoBack()) {
            wv.goBack()
            true
        } else {
            false
        }
    }

    suspend fun goForward(): Boolean = withContext(Dispatchers.Main) {
        val wv = webView ?: return@withContext false
        if (wv.canGoForward()) {
            wv.goForward()
            true
        } else {
            false
        }
    }

    fun findInPage(query: String) {
        if (query.isBlank()) {
            webView?.clearMatches()
        } else {
            webView?.findAllAsync(query)
        }
    }

    fun findNextInPage(forward: Boolean) {
        webView?.findNext(forward)
    }

    fun clearFindInPage() {
        webView?.clearMatches()
    }

    suspend fun getCurrentUrl(): String = withContext(Dispatchers.Main) {
        webView?.url ?: "about:blank"
    }

    suspend fun getCurrentTitle(): String = withContext(Dispatchers.Main) {
        webView?.title.orEmpty()
    }

    fun getCookieHeaderForUrl(url: String): String {
        val target = url.takeIf { it.startsWith("http") } ?: return ""
        return runCatching {
            if (isMultiProfileSupported() && profileName != Profile.DEFAULT_PROFILE_NAME) {
                ProfileStore.getInstance().getProfile(profileName)?.cookieManager?.getCookie(target).orEmpty()
            } else {
                CookieManager.getInstance().getCookie(target).orEmpty()
            }
        }.getOrDefault("")
    }

    suspend fun captureScreenshot(targetPath: String?): String = withContext(Dispatchers.Main) {
        if (isDestroyed) throw IllegalStateException("Tab $tabId was closed")
        val wv = getOrCreateWebView()
        val width = wv.width.takeIf { it > 0 } ?: 1080
        val height = wv.height.takeIf { it > 0 } ?: 1920
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        wv.draw(canvas)

        val outFile = if (!targetPath.isNullOrBlank()) {
            val safeName = File(targetPath).name.ifBlank { "shot_${System.currentTimeMillis()}.png" }
            File(File(context.filesDir, "screenshots").apply { mkdirs() }, safeName)
        } else {
            File(File(context.filesDir, "screenshots").apply { mkdirs() }, "shot_${tabId}_${System.currentTimeMillis()}.png")
        }
        withContext(Dispatchers.IO) {
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            bitmap.recycle()
        }
        outFile.absolutePath
    }

    fun flushCookies() {
        runCatching {
            if (isMultiProfileSupported() && profileName != Profile.DEFAULT_PROFILE_NAME) {
                ProfileStore.getInstance().getProfile(profileName)?.cookieManager?.flush()
            } else {
                CookieManager.getInstance().flush()
            }
        }
    }

    fun destroy() {
        flushCookies()
        isDestroyed = true
        pendingNavigationDeferred?.cancel()
        pendingNavigationDeferred = null
        webView?.apply {
            stopLoading()
            clearHistory()
            (parent as? ViewGroup)?.removeView(this)
            removeAllViews()
            destroy()
        }
        webView = null
        // Only delete ephemeral private/task-isolated profiles; keep persistent in-app profiles saved!
        if (isMultiProfileSupported() && isEphemeralProfileName(profileName)) {
            runCatching { ProfileStore.getInstance().deleteProfile(profileName) }
        }
    }

    companion object {
        fun isEphemeralProfileName(name: String): Boolean =
            name.startsWith("priv_") || name.startsWith("iso_")

        fun isMultiProfileSupported(): Boolean =
            runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)

        fun enqueueSystemDownload(
            context: Context,
            url: String,
            mimeType: String?,
            userAgent: String?
        ): Result<Long> {
            return runCatching {
                val uri = Uri.parse(url)
                val fileName = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: "download_${System.currentTimeMillis()}"
                val req = DownloadManager.Request(uri).apply {
                    setTitle(fileName)
                    setDescription("Downloaded by AutoBrowser Pro")
                    if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                    if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                }
                val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(req)
            }
        }
    }
}
