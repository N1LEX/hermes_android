package io.n1lex.hermes.web

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.n1lex.hermes.BuildConfig
import org.json.JSONObject

/** What the Activity does for the WebView: OS dialogs, permissions and screen switches. */
interface WebHostCallbacks {
    /** Colours painted at the page's top and bottom edges, for the status and navigation bars. */
    fun onThemeColor(top: Int, bottom: Int)
    fun onMainFrameError(title: String, message: String)
    fun onRendererGone()
    fun onShowFileChooser(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
    fun onPermissionRequest(request: PermissionRequest)
    /** The page wants to show an OS notification. */
    fun onNotify(id: String, title: String, body: String, tag: String, sessionId: String, ownerJson: String?)
    fun onNotifyClose(tag: String)
    /** `Notification.requestPermission()` from the page; answer with [HermesWebHost.answerNotificationPermission]. */
    fun onNotificationPermissionRequest()
    /** The page title, which carries the Webapp's status marks (● a turn runs, ⚠ needs the user). */
    fun onTitle(title: String)
    fun onTerminalFocus(focused: Boolean)
    fun onTerminalSticky(ctrl: Boolean, alt: Boolean)
    fun onShareResult(ok: Boolean)
}

/**
 * The WebView that hosts the official Hermes Webapp (the Desktop v1.0.0 renderer served by the
 * gateway), plus the native bridges it lacks in a WebView. Only [origin] is trusted: the bridge
 * script and the message listener are installed for that origin alone, and navigation anywhere
 * else leaves the app (Custom Tabs / the matching app).
 */
@SuppressLint("SetJavaScriptEnabled")
private const val CURVE_SAMPLES = 20

class HermesWebHost(
    private val context: Context,
    val origin: String,
    private val callbacks: WebHostCallbacks,
    /** `Notification.permission` the page starts with: granted | default | denied. */
    private val initialNotificationPermission: String,
) {
    private val originUri: Uri = Uri.parse(origin)
    val webView: WebView = WebView(context)
    private var bridgeReady = false
    private val queued = mutableListOf<JSONObject>()

    init {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
            userAgentString = "$userAgentString HermesAndroid/${BuildConfig.VERSION_NAME}"
            safeBrowsingEnabled = true
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, false)
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, false)
        }
        webView.setBackgroundColor(android.graphics.Color.parseColor("#0A0A1A"))
        webView.overScrollMode = WebView.OVER_SCROLL_NEVER
        // The shell owns the keyboard (MainActivity reports it to the page frame by frame). Newer
        // WebViews also react to IME insets on their own — shrinking the visual viewport and panning
        // the focused field into view — which doubles up and shoves the page off screen. Hide the IME
        // from the WebView entirely.
        ViewCompat.setOnApplyWindowInsetsListener(webView) { v, insets ->
            val stripped = WindowInsetsCompat.Builder(insets)
                .setInsets(WindowInsetsCompat.Type.ime(), androidx.core.graphics.Insets.NONE)
                .setVisible(WindowInsetsCompat.Type.ime(), false)
                .build()
            ViewCompat.onApplyWindowInsets(v, stripped)
            insets
        }
        installImeAnimation()
        // Keep the renderer at foreground priority when the app is in the background, so an
        // answer that is still streaming can arrive and raise its notification.
        webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        installBridge()
        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()
        webView.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            download(url, contentDisposition, mimeType)
        }
    }

    // A (re)load replaces the document; messages wait for the new page's bridge `ready`.
    fun load(path: String = "/") {
        bridgeReady = false
        lastKeyboardInset = -1f
        webView.loadUrl(origin + path)
    }

    fun reload() {
        bridgeReady = false
        lastKeyboardInset = -1f
        webView.reload()
    }

    /** Android back: close an open dialog/sheet/menu first (Esc, as the Webapp expects), then walk
     *  the page history, then give up so the Activity can move to the background. */
    fun handleBack(onUnhandled: () -> Unit) {
        webView.evaluateJavascript("window.__hermesAndroidBack ? window.__hermesAndroidBack() : 'none'") { result ->
            val consumed = result?.trim('"') == "escape"
            when {
                consumed -> Unit
                webView.canGoBack() -> webView.goBack()
                else -> onUnhandled()
            }
        }
    }

    /** Calls `window.__hermesAndroidReceive(msg)` in the page, once its bridge has loaded. */
    fun deliver(msg: JSONObject) {
        if (!bridgeReady) {
            queued += msg
            return
        }
        webView.evaluateJavascript("window.__hermesAndroidReceive && window.__hermesAndroidReceive($msg)", null)
    }

    fun answerNotificationPermission(permission: String) =
        deliver(JSONObject().put("type", "notifyPermission").put("permission", permission))

    fun notificationClicked(pageId: String, sessionId: String, ownerJson: String?) {
        val msg = JSONObject().put("type", "notifyClick").put("id", pageId).put("sessionId", sessionId)
        ownerJson?.let { runCatching { msg.put("owner", JSONObject(it)) } }
        deliver(msg)
    }

    private var lastKeyboardInset = -1f
    private var imeAnimating = false

    /** CSS px of the terminal key row the shell shows above the keyboard. */
    var extraBottomCss = 0f

    /** CSS px at the bottom of the WebView covered by the keyboard (and the terminal key row).
     *  Called by Compose on every inset change; ignored while an IME animation is being played by
     *  the page itself (see [installImeAnimation]). */
    fun keyboardInset(cssPx: Float) {
        if (imeAnimating) return
        if (kotlin.math.abs(cssPx - lastKeyboardInset) < 0.5f) return
        lastKeyboardInset = cssPx
        webView.evaluateJavascript("window.__hermesAndroidKeyboard && window.__hermesAndroidKeyboard($cssPx)", null)
    }

    private fun coveredCss(insets: WindowInsetsCompat): Float {
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
        val css = (ime - bars).coerceAtLeast(0) / context.resources.displayMetrics.density
        return if (css > 0f) css + extraBottomCss else extraBottomCss
    }

    /**
     * Smooth keyboard: when the IME starts to animate, the page is told the end state once (one
     * relayout) plus the animation's duration and curve, and plays the composer's slide itself with
     * a compositor-driven Web Animation that follows the keyboard edge. Per-frame messages from
     * native would each cost a relayout and arrive a frame or two late.
     */
    private fun installImeAnimation() {
        ViewCompat.setWindowInsetsAnimationCallback(
            webView,
            object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                private var from = 0f

                override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() == 0) return
                    from = ViewCompat.getRootWindowInsets(webView)?.let(::coveredCss) ?: lastKeyboardInset.coerceAtLeast(0f)
                }

                override fun onStart(
                    animation: WindowInsetsAnimationCompat,
                    bounds: WindowInsetsAnimationCompat.BoundsCompat,
                ): WindowInsetsAnimationCompat.BoundsCompat {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() == 0) return bounds
                    val to = ViewCompat.getRootWindowInsets(webView)?.let(::coveredCss) ?: return bounds
                    if (kotlin.math.abs(to - from) < 1f) return bounds
                    imeAnimating = true
                    lastKeyboardInset = to
                    val curve = org.json.JSONArray()
                    val interp = animation.interpolator
                    for (i in 0..CURVE_SAMPLES) {
                        val t = i / CURVE_SAMPLES.toFloat()
                        curve.put(((interp?.getInterpolation(t) ?: t) * 1000).toInt() / 1000.0)
                    }
                    // durationMillis is unscaled; the IME really runs at the developer-options animator scale.
                    val scale = if (android.os.Build.VERSION.SDK_INT >= 33) android.animation.ValueAnimator.getDurationScale() else 1f
                    val duration = (animation.durationMillis * scale).toLong()
                    webView.evaluateJavascript(
                        "window.__hermesAndroidKeyboardAnim && window.__hermesAndroidKeyboardAnim($from, $to, $duration, $curve, ${System.currentTimeMillis()})",
                        null,
                    )
                    return bounds
                }

                override fun onProgress(
                    insets: WindowInsetsCompat,
                    running: MutableList<WindowInsetsAnimationCompat>,
                ): WindowInsetsCompat = insets

                override fun onEnd(animation: WindowInsetsAnimationCompat) {
                    if (animation.typeMask and WindowInsetsCompat.Type.ime() == 0) return
                    if (!imeAnimating) return
                    imeAnimating = false
                    val now = ViewCompat.getRootWindowInsets(webView)?.let(::coveredCss) ?: return
                    lastKeyboardInset = -1f
                    keyboardInset(now)
                }
            },
        )
    }

    /** Presses a terminal key (Escape, Tab, Ctrl, Alt, Arrow…, Home, End, PageUp, PageDown). */
    fun terminalKey(name: String) {
        webView.evaluateJavascript("window.__hermesAndroidKey && window.__hermesAndroidKey(${JSONObject.quote(name)})", null)
    }

    fun destroy() {
        webView.stopLoading()
        webView.destroy()
    }

    // ---- bridge -------------------------------------------------------------------------------

    private fun installBridge() {
        val rules = setOf(origin)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "hermesAndroid", rules) { _, message, sourceOrigin, isMainFrame, _ ->
                if (isMainFrame && sameOrigin(sourceOrigin)) onBridgeMessage(message.data ?: return@addWebMessageListener)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, bridgeScript(), rules)
        }
    }

    private fun bridgeScript(): String =
        "window.__HERMES_ANDROID_NOTIF__=${JSONObject.quote(initialNotificationPermission)};\n" +
            context.assets.open("bridge/hermes-bridge.js").bufferedReader().use { it.readText() }

    private fun onBridgeMessage(raw: String) {
        val msg = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (msg.optString("type")) {
            "ready" -> {
                bridgeReady = true
                val pending = queued.toList()
                queued.clear()
                pending.forEach(::deliver)
            }
            "themeColor" -> parseCssColor(msg.optString("color"))?.let { top ->
                callbacks.onThemeColor(top, parseCssColor(msg.optString("bottom")) ?: top)
            }
            "blob" -> saveBlob(msg.optString("filename"), msg.optString("mime"), msg.optString("data"))
            "blobError" -> toast("Не удалось сохранить файл: ${msg.optString("message")}")
            "notify" -> callbacks.onNotify(
                msg.optString("id"), msg.optString("title", "Hermes"), msg.optString("body"), msg.optString("tag"),
                msg.optString("sessionId"), msg.optJSONObject("owner")?.toString(),
            )
            "notifyClose" -> callbacks.onNotifyClose(msg.optString("tag"))
            "notifyPermission" -> callbacks.onNotificationPermissionRequest()
            "terminalFocus" -> callbacks.onTerminalFocus(msg.optBoolean("focused"))
            "terminalSticky" -> callbacks.onTerminalSticky(msg.optBoolean("ctrl"), msg.optBoolean("alt"))
            "shareResult" -> callbacks.onShareResult(msg.optBoolean("ok"))
        }
    }

    // ---- navigation ---------------------------------------------------------------------------

    private fun sameOrigin(uri: Uri?): Boolean =
        uri != null && uri.scheme == originUri.scheme && uri.host == originUri.host && uri.port == originUri.port

    private fun openExternally(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        try {
            if (scheme == "http" || scheme == "https") {
                CustomTabsIntent.Builder()
                    .setDefaultColorSchemeParams(CustomTabColorSchemeParams.Builder().setToolbarColor(0xFF0A0A1A.toInt()).build())
                    .build()
                    .launchUrl(context, uri)
            } else if (scheme == "intent") {
                val intent = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE); component = null; selector = null
                }
                context.startActivity(intent)
            } else if (scheme in setOf("mailto", "tel", "sms", "geo", "market", "tg")) {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } catch (_: ActivityNotFoundException) {
            toast("Нет приложения, чтобы открыть ссылку")
        } catch (_: Exception) {
            // malformed intent: URI — ignore
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            if (sameOrigin(uri)) return false
            if (uri.scheme == "about" || uri.scheme == "data" || uri.scheme == "blob") return false
            openExternally(uri)
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            // Fallback for WebViews without DOCUMENT_START_SCRIPT: inject as early as we can.
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) && sameOrigin(Uri.parse(url ?: ""))) {
                view.evaluateJavascript(bridgeScript(), null)
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            val (title, message) = when (error.errorCode) {
                ERROR_HOST_LOOKUP -> "Нет сети" to "Адрес ${originUri.host} не находится. Проверьте интернет."
                ERROR_CONNECT, ERROR_TIMEOUT -> "Сервер недоступен" to "Не удалось подключиться к ${originUri.host}."
                ERROR_FAILED_SSL_HANDSHAKE -> "Ошибка HTTPS" to error.description.toString()
                else -> "Ошибка загрузки" to "${error.description} (код ${error.errorCode})"
            }
            callbacks.onMainFrameError(title, message)
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (!request.isForMainFrame) return
            if (response.statusCode in setOf(502, 503, 504, 530)) {
                callbacks.onMainFrameError(
                    "Hermes недоступен",
                    "Сервер ответил HTTP ${response.statusCode}: gateway перезапускается или Webapp выключен.",
                )
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            callbacks.onRendererGone()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean = callbacks.onShowFileChooser(filePathCallback, fileChooserParams)

        override fun onPermissionRequest(request: PermissionRequest) {
            if (sameOrigin(request.origin)) callbacks.onPermissionRequest(request) else request.deny()
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            callbacks.onTitle(title.orEmpty())
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            if (BuildConfig.DEBUG) Log.d("HermesWeb", "${consoleMessage.messageLevel()}: ${consoleMessage.message()}")
            return true
        }
    }

    // ---- downloads (bridge 3) -----------------------------------------------------------------

    private fun download(url: String, contentDisposition: String?, mimeType: String?) {
        when {
            url.startsWith("blob:") -> {
                val js = "window.__hermesAndroidSaveBlob && window.__hermesAndroidSaveBlob(" +
                    "${JSONObject.quote(url)}, window.__hermesAndroidLastBlobName || '', ${JSONObject.quote(mimeType ?: "")})"
                webView.evaluateJavascript(js, null)
            }
            url.startsWith("data:") -> {
                val comma = url.indexOf(',')
                if (comma < 0) return
                val meta = url.substring(5, comma)
                val payload = url.substring(comma + 1)
                val bytes = if (meta.endsWith(";base64")) Base64.decode(payload, Base64.DEFAULT) else Uri.decode(payload).toByteArray()
                val mime = meta.substringBefore(';').ifBlank { "application/octet-stream" }
                writeToDownloads(URLUtil.guessFileName(url, contentDisposition, mime), mime, bytes)
            }
            else -> {
                val uri = Uri.parse(url)
                val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
                val request = DownloadManager.Request(uri)
                    .setTitle(name)
                    .setMimeType(mimeType)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Hermes/$name")
                    .addRequestHeader("User-Agent", webView.settings.userAgentString)
                if (sameOrigin(uri)) {
                    CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
                }
                val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
                toast("Скачивание: $name")
            }
        }
    }

    private fun saveBlob(filename: String, mime: String, base64: String) {
        if (base64.length > MAX_BLOB_BASE64) {
            toast("Файл слишком большой для сохранения из страницы")
            return
        }
        val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull() ?: return
        val name = filename.ifBlank { URLUtil.guessFileName(null, null, mime) }
        writeToDownloads(name, mime.ifBlank { "application/octet-stream" }, bytes)
    }

    private fun writeToDownloads(name: String, mime: String, bytes: ByteArray) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Hermes")
        }
        val item = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        if (item == null) {
            toast("Не удалось сохранить $name")
            return
        }
        resolver.openOutputStream(item)?.use { it.write(bytes) }
        toast("Сохранено в Загрузки/Hermes: $name")
    }

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    companion object {
        /** ~48 MiB of payload; larger files should come through a real URL download. */
        private const val MAX_BLOB_BASE64 = 64 * 1024 * 1024

        /** Parses what CSS hands back: #rgb, #rrggbb, #rrggbbaa, rgb()/rgba(). */
        fun parseCssColor(css: String): Int? {
            val s = css.trim().lowercase()
            return runCatching {
                when {
                    s.startsWith("#") -> {
                        val hex = s.drop(1)
                        when (hex.length) {
                            3 -> android.graphics.Color.parseColor("#" + hex.map { "$it$it" }.joinToString(""))
                            6 -> android.graphics.Color.parseColor(s)
                            8 -> android.graphics.Color.parseColor("#" + hex.substring(6) + hex.substring(0, 6))
                            else -> null
                        }
                    }
                    s.startsWith("rgb") -> {
                        val parts = s.substringAfter('(').substringBefore(')').split(',', ' ', '/').filter { it.isNotBlank() }
                        val (r, g, b) = parts.take(3).map { it.trim().toFloat().toInt().coerceIn(0, 255) }
                        val a = parts.getOrNull(3)?.trim()?.toFloat()?.let { (it * 255).toInt().coerceIn(0, 255) } ?: 255
                        if (a == 0) null else android.graphics.Color.argb(255, r, g, b)
                    }
                    s.startsWith("color(srgb") -> {
                        // Chromium serialises color-mix()/oklch results as color(srgb r g b [/ a]), 0..1.
                        val parts = s.substringAfter("srgb").substringBefore(')').split(' ', '/').filter { it.isNotBlank() }
                        val (r, g, b) = parts.take(3).map { (it.toFloat() * 255).toInt().coerceIn(0, 255) }
                        val a = parts.getOrNull(3)?.toFloat() ?: 1f
                        if (a == 0f) null else android.graphics.Color.argb(255, r, g, b)
                    }
                    else -> null
                }
            }.getOrNull()
        }
    }
}
