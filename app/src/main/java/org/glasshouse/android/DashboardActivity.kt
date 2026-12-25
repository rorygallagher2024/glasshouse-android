package org.glasshouse.android

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** One TV's web dashboard, full screen, with a way back to the list of TVs. */
class DashboardActivity : AppCompatActivity() {

    private lateinit var store: TvStore
    private lateinit var tv: Tv
    private lateinit var web: WebView
    private lateinit var strip: View
    private lateinit var bar: View
    private lateinit var barRule: View
    private lateinit var back: View
    private lateinit var backIcon: ImageView
    private lateinit var backLabel: TextView
    private lateinit var navMenu: View
    private lateinit var navIcon: ImageView
    private lateinit var navLabel: TextView
    private lateinit var content: View
    private lateinit var progress: LinearProgressIndicator
    private lateinit var errorView: View
    private lateinit var errorText: TextView
    private lateinit var retry: View
    private lateinit var wakeButton: View
    private lateinit var refresh: SwipeRefreshLayout

    private val probes = Executors.newSingleThreadExecutor()

    /** The TV's volume steps from the phone's keys, in order and apart from the probes. */
    private val steps = Executors.newSingleThreadExecutor()
    private val stepsInFlight = AtomicInteger()
    private val volumeKeys = VolumeKeys()
    private val motion by lazy { MotionSensor(this) }

    /** When a failed volume step was last reported, so a held key gives one message. */
    private var stepFailedAt = 0L

    /** Opened from the card's Remote: the dashboard's remote view alone. */
    private var remoteView = false

    /**
     * Whether the page says its remote is on screen, as the dashboard's modal
     * or on its own. Cleared by each new page; a dashboard too old to say so
     * is judged by its address instead.
     */
    private var remoteOpen = false

    /**
     * The dashboard's tab on screen, by its key ("control"), as the page
     * reports it. Cleared by each new page; empty from a dashboard too old
     * to say.
     */
    private var tabShowing = ""
    private val main = Handler(Looper.getMainLooper())

    /**
     * Bumped by every load, so a probe or timeout from an earlier one is
     * ignored. Read by the wake loop on the probe thread.
     */
    @Volatile private var loadId = 0

    /**
     * Set when the main frame fails to load. The WebView then commits its own
     * error page, which must not replace the offline message.
     */
    private var mainFrameFailed = false

    /**
     * The dashboard's own menu, as the page reports it: whether its sections
     * are a drawer at this width (so the bar shows the menu button), and
     * whether that drawer is open (so Back closes it first).
     */
    private var navAvailable = false
    private var navOpen = false

    /** The finger is on a part of the page that scrolls by itself, such as a dialog. */
    private var onInnerScroll = false

    /** When the app went to the background, to recheck the TV on return. */
    private var pausedAt = 0L

    /**
     * Rechecks the TV while its dashboard is open: the page itself carries on
     * showing its last readings when the TV goes off, until something is
     * tapped and fails.
     */
    private val recheck = object : Runnable {
        override fun run() {
            checkStillThere()
            main.postDelayed(this, RECHECK_MS)
        }
    }

    /** Gives up on a page that has started but not arrived. */
    private val loadTimeout = Runnable {
        web.stopLoading()
        showError()
    }

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val pickFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        fileCallback?.onReceiveValue(pickedFiles(result.resultCode, result.data))
        fileCallback = null
    }

    /** The file waiting for the save screen, while it is open. */
    private var toSave: PageFile? = null
    private val pickPlace = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val file = toSave
        toSave = null
        val place = result.data?.data
        if (result.resultCode == RESULT_OK && place != null) writeFile(file, place)
    }

    /**
     * Opens Android's own save screen, which needs no storage permission and
     * lets the person choose the folder and the name.
     */
    private fun saveFile(file: PageFile) {
        // A second press while the save screen is opening.
        if (toSave != null) return
        toSave = file
        val ask = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(file.type)
            .putExtra(Intent.EXTRA_TITLE, file.name)
        try {
            pickPlace.launch(ask)
        } catch (e: ActivityNotFoundException) {
            toSave = null
            Toast.makeText(this, R.string.file_no_app, Toast.LENGTH_LONG).show()
        }
    }

    /** file is null when Android closed the app behind the save screen. */
    private fun writeFile(file: PageFile?, place: Uri) {
        val app = applicationContext
        thread {
            val saved = file != null && try {
                // "t": saving over a longer file leaves none of it behind.
                app.contentResolver.openOutputStream(place, "wt")?.use { it.write(file.bytes) } != null
            } catch (e: IOException) {
                false
            } catch (e: SecurityException) {
                false
            }
            main.post {
                Toast.makeText(app, if (saved) R.string.file_saved else R.string.file_not_saved, Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * The files a picker chose. FileChooserParams.parseResult reads only the
     * intent's data, but a picker allowed several (a page's `multiple`) hands
     * them back as clip data, and the photo picker does so for one as well.
     */
    private fun pickedFiles(resultCode: Int, data: Intent?): Array<Uri>? {
        if (resultCode != RESULT_OK || data == null) return null
        val clip = data.clipData
        if (clip != null && clip.itemCount > 0) {
            return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.toTypedArray().ifEmpty { null }
        }
        return data.data?.let { arrayOf(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        paintSystemBars()
        super.onCreate(savedInstanceState)
        store = TvStore(this)
        val saved = intent.getStringExtra(EXTRA_TV_ID)?.let { store.get(it) }
        if (saved == null) {
            finish()
            return
        }
        tv = saved
        remoteView = intent.getBooleanExtra(EXTRA_REMOTE, false)

        setContentView(R.layout.activity_dashboard)
        strip = findViewById(R.id.strip)
        bar = findViewById(R.id.bar)
        barRule = findViewById(R.id.bar_rule)
        back = findViewById(R.id.back)
        backIcon = findViewById(R.id.back_icon)
        backLabel = findViewById(R.id.back_label)
        back.setOnClickListener { finish() }
        navMenu = findViewById(R.id.nav_menu)
        navIcon = findViewById(R.id.nav_icon)
        navLabel = findViewById(R.id.nav_label)
        navMenu.setOnClickListener { web.evaluateJavascript("openNav()", null) }
        content = findViewById(R.id.content)
        fitAroundCutout()
        goImmersive()

        web = findViewById(R.id.web)
        progress = findViewById(R.id.progress)
        errorView = findViewById(R.id.error)
        errorText = findViewById(R.id.error_text)
        retry = findViewById(R.id.retry)
        retry.setOnClickListener { load() }
        wakeButton = findViewById(R.id.wake)
        wakeButton.setOnClickListener { wake() }
        refresh = findViewById(R.id.refresh)
        refresh.setOnRefreshListener { web.reload() }

        setUpWebView()
        paintBars(getColor(R.color.bg))
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (navOpen) {
                    web.evaluateJavascript("closeNav()", null)
                } else if (web.canGoBack()) {
                    web.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        if (intent.getBooleanExtra(EXTRA_WAKE, false)) wake() else load()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setUpWebView() {
        web.settings.apply {
            javaScriptEnabled = true
            // The dashboard keeps the token and its theme in localStorage.
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            // Lets the dashboard tell it is in the app, should it need to.
            userAgentString = "$userAgentString Glasshouse-Android/${BuildConfig.VERSION_NAME}"
        }
        // Only the TV's own pages load here, and all this can do is recolour
        // the bars, follow the page's menu, hand the volume keys to its remote,
        // give its Motion pad the phone's turning while the pad is held, and
        // offer a file to save, which the person then places or cancels.
        web.addJavascriptInterface(PageBridge(), "GlasshouseApp")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // The TV's own pages stay here; any other link opens in a browser.
                if (sameOrigin(request.url)) return false
                openInBrowser(request.url)
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                mainFrameFailed = false
                remoteOpen = false
                tabShowing = ""
                progress.visibility = View.VISIBLE
            }

            // Committed is the first moment the page's theme is applied, so
            // the bars change with the first paint rather than after loading.
            override fun onPageCommitVisible(view: WebView, url: String?) {
                main.removeCallbacks(loadTimeout)
                if (mainFrameFailed) return
                showPage()
                view.evaluateJavascript(WATCH_BACKGROUND, null)
                view.evaluateJavascript(WATCH_INNER_SCROLL, null)
                view.evaluateJavascript(PageFile.WATCH_DOWNLOADS, null)
            }

            // The remote's address can come and go without a new page, through
            // the dashboard's own history.
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                followPull()
            }

            override fun onPageFinished(view: WebView, url: String?) {
                progress.visibility = View.INVISIBLE
                refresh.isRefreshing = false
                view.evaluateJavascript(WATCH_BACKGROUND, null)
                view.evaluateJavascript(WATCH_INNER_SCROLL, null)
                view.evaluateJavascript(PageFile.WATCH_DOWNLOADS, null)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    mainFrameFailed = true
                    main.removeCallbacks(loadTimeout)
                    showError()
                }
            }

            // Never proceeds past a bad certificate: the page would carry the token.
            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                mainFrameFailed = true
                main.removeCallbacks(loadTimeout)
                showUntrusted()
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.setProgressCompat(newProgress, true)
            }

            // Without this, the sideload tab's package picker does nothing.
            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                return try {
                    pickFile.launch(fileChooserParams.createIntent())
                    true
                } catch (e: ActivityNotFoundException) {
                    fileCallback = null
                    false
                }
            }
        }
    }

    private fun sameOrigin(url: Uri): Boolean {
        val here = TvLink.parse(url.toString()) ?: return false
        return here.origin == tv.link.origin
    }

    /**
     * Checks the TV answers before handing the WebView its address, so an
     * offline TV shows as such within seconds instead of as a blank page.
     */
    private fun load() {
        val id = ++loadId
        val target = tv
        main.removeCallbacks(loadTimeout)
        if (!LocalNetwork.granted(this)) {
            showStatus(getString(R.string.dash_lan_denied), canRetry = true)
            return
        }
        showStatus(getString(R.string.dash_connecting, target.name), canRetry = false)
        showBusy()
        probes.execute {
            val result = TvProbe.check(target.link)
            main.post {
                if (id != loadId || isDestroyed) return@post
                when (result) {
                    TvProbe.Reach.ANSWERS -> {
                        progress.visibility = View.INVISIBLE
                        progress.isIndeterminate = false
                        web.loadUrl(if (remoteView) target.link.remoteUrl() else target.link.dashboardUrl())
                        main.postDelayed(loadTimeout, PAGE_TIMEOUT_MS)
                    }
                    TvProbe.Reach.NO_ANSWER -> showError()
                    TvProbe.Reach.UNTRUSTED_CERT -> showUntrusted()
                }
            }
        }
    }

    /**
     * Turns the TV on, then opens its dashboard. A TV whose server answers is
     * dark but awake (Active Standby, Always-on, Screen off) and is asked by
     * its own server; one that does not answer gets Wake-on-LAN, resent every
     * few seconds in case one is missed, until the server comes back.
     */
    private fun wake() {
        val id = ++loadId
        val target = tv
        main.removeCallbacks(loadTimeout)
        showStatus(getString(R.string.dash_waking, target.name), canRetry = false)
        showBusy()
        probes.execute {
            val result = TvPower.turnOn(this, target) { id == loadId }
            main.post {
                if (id != loadId || isDestroyed) return@post
                when (result) {
                    TvPower.TurnOn.On -> load()
                    is TvPower.TurnOn.Refused -> {
                        progress.visibility = View.INVISIBLE
                        val reason = controlFailure(result.reason)
                        showStatus(getString(R.string.dash_power_on_refused, target.name, reason), canRetry = true, canWake = true)
                    }
                    TvPower.TurnOn.NoAnswer -> if (target.mac == null) showError() else showWakeFailed()
                }
            }
        }
    }

    private fun showBusy() {
        progress.isIndeterminate = true
        progress.visibility = View.VISIBLE
    }

    private fun showPage() {
        errorView.visibility = View.GONE
        web.visibility = View.VISIBLE
        followPull()
        navMenu.visibility = if (navAvailable) View.VISIBLE else View.INVISIBLE
    }

    private fun showStatus(text: String, canRetry: Boolean, canWake: Boolean = false) {
        paintBars(getColor(R.color.bg))
        web.visibility = View.INVISIBLE
        refresh.isRefreshing = false
        refresh.isEnabled = false
        errorText.text = text
        // The page, and so its menu, is not on screen.
        navAvailable = false
        navOpen = false
        navMenu.visibility = View.INVISIBLE
        retry.visibility = if (canRetry) View.VISIBLE else View.GONE
        wakeButton.visibility = if (canWake) View.VISIBLE else View.GONE
        errorView.visibility = View.VISIBLE
    }

    private fun showError() {
        progress.visibility = View.INVISIBLE
        showStatus(getString(R.string.dash_unreachable, tv.name, tv.link.label), canRetry = true, canWake = tv.mac != null)
    }

    private fun showUntrusted() {
        progress.visibility = View.INVISIBLE
        showStatus(getString(R.string.dash_untrusted, tv.name, tv.link.label), canRetry = true)
    }

    private fun showWakeFailed() {
        progress.visibility = View.INVISIBLE
        // The TV's own setting, as last read: off means no packet will wake it.
        val text = if (tv.wakeOnLan == false) R.string.dash_wake_setting_off else R.string.dash_wake_failed
        showStatus(getString(text, tv.name), canRetry = true, canWake = true)
    }

    /**
     * Full screen: the system bars stay hidden until swiped in from an edge,
     * and come back hidden by themselves. Reapplied on regaining focus, since
     * a dialog or another app can bring them back.
     */
    private fun goImmersive() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /**
     * The page keeps clear of the camera cutout, which the strip fills in the
     * page's colour, and of the keyboard, which the bar makes way for. The
     * system bars, when swiped in, sit over it.
     */
    private fun fitAroundCutout() {
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val typing = insets.isVisible(WindowInsetsCompat.Type.ime())
            strip.updateLayoutParams { height = cutout.top }
            bar.visibility = if (typing) View.GONE else View.VISIBLE
            bar.updatePadding(left = cutout.left, right = cutout.right, bottom = cutout.bottom)
            content.updatePadding(left = cutout.left, right = cutout.right, bottom = if (typing) ime.bottom else 0)
            insets
        }
    }

    /**
     * The dashboard has its own Auto, Dark and Light setting, so the bars take
     * the page's actual background rather than the phone's theme, and the
     * strip and the swiped-in system bars run into the page without a seam.
     */
    private fun paintBars(background: Int) {
        val fg = if (isLightColour(background)) Color.BLACK else Color.WHITE
        paintSystemBars(background)
        strip.setBackgroundColor(background)
        bar.setBackgroundColor(background)
        barRule.setBackgroundColor(ColorUtils.setAlphaComponent(fg, 0x1F))
        web.setBackgroundColor(background)
        backIcon.setColorFilter(fg)
        backLabel.setTextColor(fg)
        navIcon.setColorFilter(fg)
        navLabel.setTextColor(fg)
        progress.setIndicatorColor(fg)
        refresh.setColorSchemeColors(fg)
        refresh.setProgressBackgroundColorSchemeColor(background)
    }

    private inner class PageBridge {
        // Called on the WebView's own thread.
        @JavascriptInterface
        fun pageBackground(css: String) {
            val colour = CssColour.parse(css) ?: return
            runOnUiThread {
                if (!isDestroyed && errorView.visibility != View.VISIBLE) paintBars(colour)
            }
        }

        /**
         * The dashboard's menu: whether its sections are a drawer at this
         * width, the section on screen, and whether the drawer is open. A
         * dashboard too old to send this keeps its own menu bar in the page.
         */
        @JavascriptInterface
        fun navState(drawer: Boolean, section: String, open: Boolean) {
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                navAvailable = drawer
                navOpen = drawer && open
                followPull()
                navLabel.text = section
                navMenu.contentDescription = getString(R.string.dash_menu_named, section)
                if (errorView.visibility != View.VISIBLE) navMenu.visibility = if (drawer) View.VISIBLE else View.INVISIBLE
            }
        }

        /** A touch began on a part of the page that scrolls by itself. */
        @JavascriptInterface
        fun innerScroll() {
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                onInnerScroll = true
                followPull()
            }
        }

        /**
         * The dashboard's remote opening or closing, as a modal or as its own
         * page: while open, the phone's volume keys step the TV's volume.
         */
        @JavascriptInterface
        fun remoteState(open: Boolean) {
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                remoteOpen = open
                followPull()
            }
        }

        /**
         * The dashboard's tab on screen, by its key: on Control, as in the
         * remote, the phone's volume keys step the TV's volume.
         */
        @JavascriptInterface
        fun tabState(tab: String) {
            runOnUiThread {
                if (!isDestroyed) tabShowing = tab
            }
        }

        /** A file the page made to be kept, its bytes in base64. */
        @JavascriptInterface
        fun saveFile(name: String, type: String, base64: String) {
            val bytes = try {
                Base64.decode(base64, Base64.DEFAULT)
            } catch (e: IllegalArgumentException) {
                return
            }
            val file = PageFile(name, type, bytes)
            runOnUiThread {
                if (!isDestroyed) saveFile(file)
            }
        }

        /** The remote's Motion pad: only where the phone has a gyroscope. */
        @JavascriptInterface
        fun motionAvailable(): Boolean = motion.available

        @JavascriptInterface
        fun motionStart() = motion.start()

        @JavascriptInterface
        fun motionStop() = motion.stop()

        /** "yaw,pitch": radians turned left and tilted up since the last read. */
        @JavascriptInterface
        fun motionRead(): String = motion.turn.take()
    }

    /**
     * The remote is on screen: the page said so, or its address is the
     * remote's. Only while the page itself is showing, not the offline message.
     */
    private fun remoteShowing(): Boolean =
        ::web.isInitialized && web.visibility == View.VISIBLE &&
            (remoteOpen || TvLink.isRemoteUrl(web.url))

    /**
     * Pull-to-refresh is off while the remote or the menu is on screen, and
     * for a touch on a part of the page that scrolls by itself. It only knows
     * whether the page is at the top, so it would otherwise take a downward
     * drag there and reload the page.
     */
    private fun followPull() {
        if (web.visibility == View.VISIBLE) refresh.isEnabled = !remoteShowing() && !navOpen && !onInnerScroll
    }

    // Each touch starts afresh: the page says at once if it is on a part that scrolls.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && onInnerScroll) {
            onInnerScroll = false
            followPull()
        }
        return super.dispatchTouchEvent(event)
    }

    /**
     * The phone's volume keys step the TV's volume: while the remote is on
     * screen, or the dashboard's Control tab, with its own volume controls.
     */
    private fun volumeKeysForTv(): Boolean =
        remoteShowing() ||
            (::web.isInitialized && web.visibility == View.VISIBLE && tabShowing == "control")

    /**
     * While the remote or the Control tab is on screen the phone's volume
     * keys step the TV's volume, as the card's buttons do; otherwise they are
     * the phone's own. Handled here, before the WebView sees them.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val up = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> true
            KeyEvent.KEYCODE_VOLUME_DOWN -> false
            else -> return super.dispatchKeyEvent(event)
        }
        if (!volumeKeysForTv()) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN &&
            volumeKeys.shouldStep(event.repeatCount, event.eventTime, stepsInFlight.get())) {
            stepVolume(up)
        }
        // The key's release is swallowed too, so the phone shows no volume panel.
        return true
    }

    private fun stepVolume(up: Boolean) {
        val target = tv
        stepsInFlight.incrementAndGet()
        steps.execute {
            val problem = try {
                TvProbe.volumeStep(target.link, up)
            } finally {
                stepsInFlight.decrementAndGet()
            }
            if (problem == null) return@execute
            main.post {
                if (isDestroyed) return@post
                val now = SystemClock.elapsedRealtime()
                if (now - stepFailedAt < STEP_FAILED_QUIET_MS) return@post
                stepFailedAt = now
                Toast.makeText(this, getString(R.string.tv_volume_failed, target.name,
                    controlFailure(problem)), Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goImmersive()
    }

    // pauseTimers also stops the dashboard's polling, which would otherwise
    // keep asking the TV for stats with the app in the background.
    override fun onResume() {
        super.onResume()
        if (!::web.isInitialized) return
        web.onResume()
        web.resumeTimers()
        // Coming back to a dashboard left open: the TV may have gone off since.
        if (pausedAt != 0L && SystemClock.elapsedRealtime() - pausedAt >= RESUME_CHECK_MS) checkStillThere()
        main.postDelayed(recheck, RECHECK_MS)
    }

    override fun onPause() {
        main.removeCallbacks(recheck)
        motion.stop()
        if (::web.isInitialized) {
            // A sign-in just made is written out now, for the list and the tile.
            CookieManager.getInstance().flush()
            web.onPause()
            web.pauseTimers()
            pausedAt = SystemClock.elapsedRealtime()
        }
        super.onPause()
    }

    /**
     * While the dashboard is showing, asks the TV whether it still answers,
     * and swaps the page for the offline message if not. A load started
     * meanwhile wins: its own probe decides.
     */
    private fun checkStillThere() {
        if (web.visibility != View.VISIBLE) return
        val id = loadId
        val target = tv
        probes.execute {
            val reach = TvProbe.check(target.link)
            main.post {
                if (id != loadId || isDestroyed || web.visibility != View.VISIBLE) return@post
                when (reach) {
                    TvProbe.Reach.ANSWERS -> Unit
                    TvProbe.Reach.NO_ANSWER -> { web.stopLoading(); showError() }
                    TvProbe.Reach.UNTRUSTED_CERT -> { web.stopLoading(); showUntrusted() }
                }
            }
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(loadTimeout)
        main.removeCallbacks(recheck)
        probes.shutdownNow()
        steps.shutdownNow()
        motion.stop()
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TV_ID = "tv_id"

        /** Set by the list's power button: wake the TV rather than just connect. */
        const val EXTRA_WAKE = "wake"

        /** Set by the card's Remote: open on the dashboard's remote alone. */
        const val EXTRA_REMOTE = "remote"

        /** One message for a run of failed volume steps, not one per step. */
        private const val STEP_FAILED_QUIET_MS = 3_000L

        private const val RESUME_CHECK_MS = 5_000L
        private const val RECHECK_MS = 30_000L


        /** For a server that answered the probe but then stalls on the page. */
        private const val PAGE_TIMEOUT_MS = 15_000L

        /** Tells the app when a touch begins on a part of the page that scrolls by itself. */
        private val WATCH_INNER_SCROLL = """
            (function () {
              if (window.__glasshouseInnerScroll) return;
              window.__glasshouseInnerScroll = true;
              addEventListener('touchstart', function (e) {
                for (var n = e.target; n && n.nodeType === 1 && n !== document.body; n = n.parentNode) {
                  if (n.scrollHeight > n.clientHeight && /auto|scroll/.test(getComputedStyle(n).overflowY)) {
                    return GlasshouseApp.innerScroll();
                  }
                }
              }, { capture: true, passive: true });
            })();
        """.trimIndent()

        /**
         * Reports the page's background now and whenever the dashboard's
         * theme switch sets or clears data-theme on the root element. Run on
         * commit and again on finish; the flag keeps it to one observer.
         */
        private val WATCH_BACKGROUND = """
            (function () {
              var root = document.documentElement;
              function report() { GlasshouseApp.pageBackground(getComputedStyle(root).backgroundColor); }
              report();
              if (window.__glasshouseWatch) return;
              window.__glasshouseWatch = new MutationObserver(report);
              window.__glasshouseWatch.observe(root, { attributes: true, attributeFilter: ['data-theme', 'class', 'style'] });
            })();
        """.trimIndent()
    }
}
