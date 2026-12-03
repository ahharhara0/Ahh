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
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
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
import com.example.auth.GoogleOAuthPolicyHelper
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
 * - Multi-Profile session isolation via androidx.webkit ProfileStore (when supported)
 * - Renderer process termination recovery (onRenderProcessGone)
 * - Strict TLS verification (no bypass) & zero exposed @JavascriptInterface
 * - Real Android MotionEvent touch dispatch for isTrusted == true input
 */
class WebViewTabController(
    private val context: Context,
    val tabId: String,
    val isPrivate: Boolean,
    val profileName: String = Profile.DEFAULT_PROFILE_NAME,
    private val onStateChanged: (TabWebViewEvent) -> Unit,
    private val onOpenPopupUrl: (String) -> Unit,
    private val onDownloadRequested: (url: String, mimeType: String?, userAgent: String?) -> Unit
) {
    sealed class TabWebViewEvent {
        data class PageStarted(val url: String) : TabWebViewEvent()
        data class PageFinished(val url: String, val title: String, val canBack: Boolean, val canFwd: Boolean) : TabWebViewEvent()
        data class ProgressChanged(val progress: Int, val title: String?) : TabWebViewEvent()
        data class NetworkError(val url: String, val description: String) : TabWebViewEvent()
        data class SslSecurityError(val url: String, val errorCode: Int) : TabWebViewEvent()
        data class ConsoleJsError(val message: String, val line: Int) : TabWebViewEvent()
        data class RendererGone(val didCrash: Boolean) : TabWebViewEvent()
        data class GoogleOAuthIntercepted(val url: String) : TabWebViewEvent()
        data class OAuthRedirectReceived(val uri: String) : TabWebViewEvent()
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
                databaseEnabled = !isPrivate || isTrueMultiProfileIsolated
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
                setSupportMultipleWindows(true)
                javaScriptCanOpenWindowsAutomatically = false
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

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val targetUrl = request?.url?.toString() ?: return false
                    if (GoogleOAuthPolicyHelper.isOAuthCallbackUri(targetUrl)) {
                        onStateChanged(TabWebViewEvent.OAuthRedirectReceived(targetUrl))
                        return true
                    }
                    if (GoogleOAuthPolicyHelper.isGoogleOAuthOrSignInUrl(targetUrl)) {
                        onStateChanged(TabWebViewEvent.GoogleOAuthIntercepted(targetUrl))
                        return true
                    }
                    return when (UrlSecurityPolicy.evaluateNavigation(targetUrl, httpsOnly = false)) {
                        is UrlSecurityPolicy.UrlDecision.Blocked -> true
                        else -> false
                    }
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    onStateChanged(TabWebViewEvent.PageStarted(url.orEmpty()))
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val finalUrl = url.orEmpty()
                    val title = view?.title.orEmpty()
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
                    // NEVER bypass TLS certificate warnings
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
                    val hitResult = view?.hitTestResult
                    val extra = hitResult?.extra
                    if (!extra.isNullOrBlank()) {
                        if (GoogleOAuthPolicyHelper.isGoogleOAuthOrSignInUrl(extra)) {
                            onStateChanged(TabWebViewEvent.GoogleOAuthIntercepted(extra))
                        } else {
                            onOpenPopupUrl(extra)
                        }
                    }
                    return false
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

    suspend fun getCurrentUrl(): String = withContext(Dispatchers.Main) {
        webView?.url ?: "about:blank"
    }

    suspend fun getCurrentTitle(): String = withContext(Dispatchers.Main) {
        webView?.title.orEmpty()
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

    fun destroy() {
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
        if (isMultiProfileSupported() && profileName != Profile.DEFAULT_PROFILE_NAME) {
            runCatching { ProfileStore.getInstance().deleteProfile(profileName) }
        }
    }

    companion object {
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
