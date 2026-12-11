package io.n1lex.hermes

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import io.n1lex.hermes.data.MachineStore
import io.n1lex.hermes.data.ProbeResult
import io.n1lex.hermes.data.normalizeMachineUrl
import io.n1lex.hermes.data.probeMachine
import io.n1lex.hermes.ui.ConnectScreen
import io.n1lex.hermes.ui.ErrorScreen
import io.n1lex.hermes.ui.HermesTheme
import io.n1lex.hermes.ui.LoadingScreen
import io.n1lex.hermes.notify.HermesNotifications
import io.n1lex.hermes.service.TurnKeepAliveService
import io.n1lex.hermes.share.ShareReader
import io.n1lex.hermes.ui.TerminalKeyRow
import io.n1lex.hermes.update.AvailableUpdate
import io.n1lex.hermes.update.UpdateChecker
import io.n1lex.hermes.web.HermesWebHost
import io.n1lex.hermes.web.WebHostCallbacks
import kotlinx.coroutines.launch
import java.io.File

private sealed interface Screen {
    data class Loading(val label: String) : Screen
    data class Connect(val error: String? = null, val busy: Boolean = false) : Screen
    data object Web : Screen
    data class Error(val title: String, val message: String) : Screen
}

/** TerminalKeyRow: 40dp keys + 2×4dp padding. */
private val TERMINAL_ROW_HEIGHT = 48.dp
private const val KEY_NOTIF_ASKED = "notifications_asked"
/** The title's ● can blink away during an attention flash; treat it as running this long after. */
private const val WORKING_GRACE_MS = 8_000L

/** Oldest WebView major the Desktop v1.0.0 renderer is comfortable on (anchor positioning, :has). */
private const val MIN_WEBVIEW_MAJOR = 125

class MainActivity : ComponentActivity(), WebHostCallbacks {
    private lateinit var machines: MachineStore
    private var host: HermesWebHost? = null

    private var screen by mutableStateOf<Screen>(Screen.Loading("Запуск…"))
    private var barColor by mutableIntStateOf(0xFF0A0A1A.toInt())
    private var navBarColor by mutableIntStateOf(0xFF0A0A1A.toInt())
    private var lastUrl = ""
    private var ready = false

    private var terminalFocused by mutableStateOf(false)
    private var stickyCtrl by mutableStateOf(false)
    private var stickyAlt by mutableStateOf(false)
    private var update by mutableStateOf<AvailableUpdate?>(null)

    /** Last time the page title carried the "turn running" mark (●), on the monotonic clock. */
    private var workingSeenAt = 0L
    private var inBackground = false
    private val main = Handler(Looper.getMainLooper())
    private val workCheck = Runnable { checkKeepAlive() }

    /** Actions that need the WebView host, kept until it exists (cold start from a share or a tap). */
    private val pendingHostActions = mutableListOf<(HermesWebHost) -> Unit>()

    private var pendingFiles: ValueCallback<Array<Uri>>? = null
    private var cameraOutput: Uri? = null
    private var pendingPermission: PermissionRequest? = null

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = pendingFiles ?: return@registerForActivityResult
        pendingFiles = null
        val data = result.data
        val uris: Array<Uri>? = if (result.resultCode != Activity.RESULT_OK) {
            null
        } else {
            val picked = buildList {
                data?.clipData?.let { clip -> for (i in 0 until clip.itemCount) add(clip.getItemAt(i).uri) }
                data?.data?.let { if (!contains(it)) add(it) }
            }
            when {
                picked.isNotEmpty() -> picked.toTypedArray()
                cameraOutput != null -> arrayOf(cameraOutput!!)
                else -> null
            }
        }
        cameraOutput = null
        callback.onReceiveValue(uris)
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val request = pendingPermission ?: return@registerForActivityResult
        pendingPermission = null
        val allowed = request.resources.filter { res ->
            val perm = permissionFor(res)
            perm == null || granted[perm] == true || hasPermission(perm)
        }
        if (allowed.isEmpty()) request.deny() else request.grant(allowed.toTypedArray())
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        notifPrefs().edit().putBoolean(KEY_NOTIF_ASKED, true).apply()
        host?.answerNotificationPermission(currentNotificationPermission())
    }

    private fun notifPrefs() = getSharedPreferences("shell", MODE_PRIVATE)

    private fun currentNotificationPermission() =
        HermesNotifications.webPermission(this, notifPrefs().getBoolean(KEY_NOTIF_ASKED, false))

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        splash.setKeepOnScreenCondition { !ready }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        machines = MachineStore(applicationContext)
        HermesNotifications.ensureChannels(this)
        handleIntent(intent)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val h = host
                if (screen == Screen.Web && h != null) h.handleBack { moveTaskToBack(true) } else moveTaskToBack(true)
            }
        })

        setContent {
            HermesTheme {
                when (val s = screen) {
                    is Screen.Loading -> LoadingScreen(s.label)
                    is Screen.Connect -> ConnectScreen(
                        initialUrl = lastUrl.ifBlank { BuildConfig.DEFAULT_MACHINE_URL },
                        error = s.error,
                        busy = s.busy,
                        onConnect = ::connect,
                    )
                    is Screen.Error -> ErrorScreen(s.title, s.message, onRetry = ::retry, onChangeMachine = ::changeMachine)
                    Screen.Web -> Box(
                        Modifier
                            .fillMaxSize()
                            // Insets show the top colour above the page and the bottom one below it.
                            .drawBehind {
                                drawRect(Color(barColor), size = Size(size.width, size.height / 2))
                                drawRect(Color(navBarColor), topLeft = Offset(0f, size.height / 2), size = Size(size.width, size.height / 2))
                            },
                    ) {
                        // The keyboard never resizes the WebView: resizing it on every frame of the IME
                        // animation relayouts the whole Webapp per frame and stutters. The page is told
                        // how much the keyboard (plus the terminal key row) covers, frame by frame, and
                        // fits itself into the rest (HermesWebHost.keyboardInset).
                        val density = LocalDensity.current
                        val imeBottom = WindowInsets.ime.getBottom(density)
                        val barsBottom = WindowInsets.systemBars.getBottom(density)
                        val rowPx = if (terminalFocused) with(density) { TERMINAL_ROW_HEIGHT.roundToPx() } else 0
                        val coveredPx = (imeBottom - barsBottom).coerceAtLeast(0) + rowPx
                        SideEffect {
                            host?.extraBottomCss = rowPx / density.density
                            host?.keyboardInset(coveredPx / density.density)
                        }
                        AndroidView(
                            // MATCH_PARENT is essential: with Compose's default WRAP_CONTENT the WebView sizes
                            // its initial containing block to the content, so the Webapp's html/body/#root
                            // `height: 100%` collapses to 0 and the screen stays blank.
                            factory = {
                                host!!.webView.also {
                                    (it.parent as? ViewGroup)?.removeView(it)
                                    it.layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
                        )
                        if (terminalFocused) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.systemBars)),
                                contentAlignment = Alignment.BottomCenter,
                            ) {
                                TerminalKeyRow(stickyCtrl, stickyAlt) { key -> host?.terminalKey(key) }
                            }
                        }
                    }
                }
                update?.let { u ->
                    AlertDialog(
                        onDismissRequest = { update = null },
                        title = { Text("Доступна версия ${u.version}") },
                        text = { Text("Сейчас установлена ${BuildConfig.VERSION_NAME}. Скачать новый APK и установить поверх?") },
                        confirmButton = {
                            TextButton(onClick = {
                                update = null
                                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.apkUrl))) }
                            }) { Text("Скачать") }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                UpdateChecker.snooze(this@MainActivity, u.version)
                                update = null
                            }) { Text("Позже") }
                        },
                    )
                }
            }
        }

        lifecycleScope.launch {
            val saved = machines.url()
            ready = true
            if (saved == null) screen = Screen.Connect() else open(saved)
        }
    }

    // ---- flow ---------------------------------------------------------------------------------

    private fun connect(raw: String) {
        val origin = normalizeMachineUrl(raw)
        if (origin == null) {
            screen = Screen.Connect(error = "Не похоже на адрес. Пример: https://hermes.example.com")
            return
        }
        lastUrl = origin
        if (origin.startsWith("http://")) {
            screen = Screen.Connect(error = "Нужен HTTPS: без него не работают микрофон, уведомления и буфер обмена.")
            return
        }
        screen = Screen.Connect(busy = true)
        lifecycleScope.launch {
            when (val r = probeMachine(origin)) {
                is ProbeResult.Ok -> {
                    machines.save(origin)
                    startWeb(origin)
                }
                is ProbeResult.Failed -> screen = Screen.Connect(error = r.reason)
            }
        }
    }

    private suspend fun open(origin: String) {
        lastUrl = origin
        screen = Screen.Loading("Подключаюсь к ${Uri.parse(origin).host}…")
        when (val r = probeMachine(origin)) {
            is ProbeResult.Ok -> startWeb(origin)
            is ProbeResult.Failed -> screen = Screen.Error("Hermes недоступен", r.reason)
        }
    }

    private fun startWeb(origin: String) {
        webViewTooOld()?.let { screen = Screen.Error("Обновите WebView", it); return }
        val existing = host
        if (existing == null || existing.origin != origin) {
            existing?.destroy()
            host = HermesWebHost(this, origin, this, currentNotificationPermission()).also { it.load() }
        } else {
            existing.reload()
        }
        screen = Screen.Web
        host?.let { h -> pendingHostActions.toList().also { pendingHostActions.clear() }.forEach { it(h) } }
        askNotificationsOnce()
        lifecycleScope.launch { UpdateChecker.check(this@MainActivity)?.let { update = it } }
    }

    /** First web launch on Android 13+: ask for notifications so "done / needs approval" can reach the
     *  user. The Webapp's own Settings → Notifications can ask again later. */
    private fun askNotificationsOnce() {
        if (android.os.Build.VERSION.SDK_INT < 33 || HermesNotifications.granted(this)) return
        if (notifPrefs().getBoolean(KEY_NOTIF_ASKED, false)) return
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // ---- intents: shares and notification taps --------------------------------------------------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun withHost(action: (HermesWebHost) -> Unit) {
        val h = host
        if (h != null && screen == Screen.Web) action(h) else pendingHostActions += action
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val sessionId = intent.getStringExtra(HermesNotifications.EXTRA_SESSION_ID)
        val pageId = intent.getStringExtra(HermesNotifications.EXTRA_NOTIFY_ID)
        if (sessionId != null || pageId != null) {
            val owner = intent.getStringExtra(HermesNotifications.EXTRA_OWNER)
            intent.removeExtra(HermesNotifications.EXTRA_SESSION_ID)
            intent.removeExtra(HermesNotifications.EXTRA_NOTIFY_ID)
            withHost { it.notificationClicked(pageId.orEmpty(), sessionId.orEmpty(), owner) }
            return
        }
        if (ShareReader.isShare(intent)) {
            val shareIntent = Intent(intent)
            intent.action = Intent.ACTION_MAIN // a recreated activity must not share twice
            lifecycleScope.launch {
                val content = ShareReader.read(this@MainActivity, shareIntent)
                if (content.skipped.isNotEmpty()) {
                    Toast.makeText(
                        this@MainActivity,
                        "Пропущено (больше 16 МБ или не читается): ${content.skipped.joinToString()}",
                        Toast.LENGTH_LONG,
                    ).show()
                }
                if (!content.isEmpty) withHost { it.deliver(content.toJson()) }
            }
        }
    }

    private fun retry() {
        lifecycleScope.launch {
            val origin = lastUrl.ifBlank { machines.url().orEmpty() }
            if (origin.isBlank()) screen = Screen.Connect() else open(origin)
        }
    }

    private fun changeMachine() {
        host?.destroy()
        host = null
        screen = Screen.Connect()
    }

    private fun webViewTooOld(): String? {
        val pkg = WebViewCompat.getCurrentWebViewPackage(this) ?: return "На устройстве не найден Android System WebView."
        val major = pkg.versionName?.substringBefore('.')?.toIntOrNull() ?: return null
        return if (major < MIN_WEBVIEW_MAJOR) {
            "Android System WebView $major слишком старый для Hermes. Обновите «Android System WebView» и Chrome в Google Play."
        } else null
    }

    // ---- WebHostCallbacks ---------------------------------------------------------------------

    override fun onThemeColor(top: Int, bottom: Int) {
        barColor = top
        navBarColor = bottom
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = ColorUtils.calculateLuminance(top) > 0.5
            isAppearanceLightNavigationBars = ColorUtils.calculateLuminance(bottom) > 0.5
        }
    }

    override fun onMainFrameError(title: String, message: String) {
        screen = Screen.Error(title, message)
    }

    override fun onRendererGone() {
        val origin = host?.origin ?: lastUrl
        (host?.webView?.parent as? ViewGroup)?.removeView(host?.webView)
        host?.destroy()
        host = null
        screen = Screen.Error("Страница упала", "Процесс WebView завершился. Нажмите «Повторить», чтобы открыть $origin заново.")
    }

    override fun onShowFileChooser(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        pendingFiles?.onReceiveValue(null)
        pendingFiles = callback
        val accepts = params.acceptTypes.filter { it.isNotBlank() }
        val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            if (accepts.isNotEmpty()) putExtra(Intent.EXTRA_MIME_TYPES, accepts.flatMap(::expandAccept).distinct().toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
        }
        val extras = mutableListOf<Intent>()
        val wantsImages = accepts.isEmpty() || accepts.any { it.startsWith("image") || it == "*/*" }
        if (wantsImages && hasPermission(Manifest.permission.CAMERA)) {
            val dir = File(cacheDir, "camera").apply { mkdirs() }
            val file = File(dir, "photo-${System.currentTimeMillis()}.jpg")
            cameraOutput = FileProvider.getUriForFile(this, "$packageName.files", file)
            extras += Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, cameraOutput)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } else {
            cameraOutput = null
        }
        val chooser = Intent.createChooser(pick, null).apply {
            if (extras.isNotEmpty()) putExtra(Intent.EXTRA_INITIAL_INTENTS, extras.toTypedArray())
        }
        return try {
            fileChooser.launch(chooser)
            true
        } catch (_: Exception) {
            pendingFiles = null
            false
        }
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        val needed = request.resources.mapNotNull(::permissionFor).filterNot(::hasPermission)
        if (needed.isEmpty()) {
            request.grant(request.resources.filter { permissionFor(it) != null || it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }.toTypedArray())
            return
        }
        pendingPermission?.deny()
        pendingPermission = request
        permissionLauncher.launch(needed.toTypedArray())
    }

    override fun onNotify(id: String, title: String, body: String, tag: String, sessionId: String, ownerJson: String?) {
        HermesNotifications.show(this, id, title, body, tag, sessionId, ownerJson)
    }

    override fun onNotifyClose(tag: String) = HermesNotifications.cancel(this, tag)

    override fun onNotificationPermissionRequest() {
        val h = host ?: return
        when {
            HermesNotifications.granted(this) -> h.answerNotificationPermission("granted")
            android.os.Build.VERSION.SDK_INT >= 33 -> notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> h.answerNotificationPermission(currentNotificationPermission())
        }
    }

    override fun onTitle(title: String) {
        if (title.contains('●')) workingSeenAt = SystemClock.elapsedRealtime()
        if (inBackground) {
            main.removeCallbacks(workCheck)
            main.postDelayed(workCheck, WORKING_GRACE_MS)
        }
    }

    override fun onTerminalFocus(focused: Boolean) {
        terminalFocused = focused
        if (!focused) {
            stickyCtrl = false
            stickyAlt = false
        }
    }

    override fun onTerminalSticky(ctrl: Boolean, alt: Boolean) {
        stickyCtrl = ctrl
        stickyAlt = alt
    }

    override fun onShareResult(ok: Boolean) {
        if (!ok) Toast.makeText(this, "Не получилось вставить в чат: откройте чат и поделитесь ещё раз", Toast.LENGTH_LONG).show()
    }

    // ---- background keep-alive ------------------------------------------------------------------

    private fun isWorking() = SystemClock.elapsedRealtime() - workingSeenAt < WORKING_GRACE_MS

    private fun checkKeepAlive() {
        if (inBackground && !isWorking()) TurnKeepAliveService.stop(this)
    }

    override fun onPause() {
        super.onPause()
        inBackground = true
        // Started here, while the activity still counts as foreground: Android refuses a foreground
        // service started from the background.
        if (screen == Screen.Web && isWorking()) {
            TurnKeepAliveService.start(this)
            main.postDelayed(workCheck, WORKING_GRACE_MS)
        }
    }

    override fun onResume() {
        super.onResume()
        inBackground = false
        main.removeCallbacks(workCheck)
        TurnKeepAliveService.stop(this)
    }

    // ---- lifecycle ----------------------------------------------------------------------------

    override fun onStop() {
        super.onStop()
        CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        if (isFinishing) host?.destroy()
        super.onDestroy()
    }

    // ---- helpers ------------------------------------------------------------------------------

    private fun permissionFor(resource: String): String? = when (resource) {
        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO
        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA
        else -> null
    }

    private fun hasPermission(perm: String) =
        ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED

    /** `accept` may hold extensions (".pdf"); the picker only understands MIME types. */
    private fun expandAccept(accept: String): List<String> = accept.split(',').map { it.trim() }.mapNotNull { a ->
        when {
            a.contains('/') -> a
            a.startsWith('.') -> android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(a.drop(1))
            else -> null
        }
    }.ifEmpty { listOf("*/*") }
}
