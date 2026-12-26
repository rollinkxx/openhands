package dev.openhands.mobile

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.util.Log
import android.webkit.WebViewClient
import org.json.JSONObject
import android.widget.FrameLayout
import android.widget.ProgressBar

/**
 * Owns the WebView: security hardening, navigation policy, progress, offline
 * reporting, file chooser and renderer-process recovery.
 */
class WebController(
    private val activity: Activity,
    private val container: FrameLayout,
    private val progressBar: ProgressBar,
    private val endpoints: Endpoints,
    private val listener: Listener,
) {

    interface Listener {
        fun onExternalUrl(url: String)
        fun onRendererGone()
        fun onOfflineChanged(offline: Boolean)
        fun onPageLoaded()

        /** The page's own surface colours, so the header can match them. */
        fun onSurfaceColor(body: String?, root: String?)

        /** The open conversation's name, or null when the page shows none. */
        fun onConversationTitle(raw: String?)
    }

    var webView: WebView? = null
        private set

    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingPermissionRequest: PermissionRequest? = null
    private var titlePolling = false
    private var lastUrl: String = endpoints.webUrl
    private var errorThisLoad = false

    fun create(savedInstanceState: Bundle?) {
        val view = WebView(activity)
        view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        configure(view)
        container.addView(view, 0)
        webView = view

        // restoreState returns null when the Bundle holds no WebView state, and then nothing would
        // ever load; fall back to the site URL in that case.
        val restored = savedInstanceState?.let { view.restoreState(it) }
        if (restored == null) view.loadUrl(endpoints.webUrl)
        // Timers are never touched here: pauseTimers() also stops parsing, so a WebView created
        // while the first page is still loading must be left alone.
    }

    fun saveState(outState: Bundle) {
        webView?.saveState(outState)
    }

    fun currentUrlOrNull(): String? = webView?.url

    fun canGoBack(): Boolean = webView?.canGoBack() == true

    fun goBack() {
        webView?.goBack()
    }

    fun reload() {
        listener.onOfflineChanged(false)
        val view = webView
        if (view == null) {
            create(null)
        } else {
            view.reload()
        }
    }

    /** Drops the WebView's cached responses; sign-out uses it so no page survives the session. */
    fun clearCache() {
        webView?.clearCache(true)
    }

    /**
     * A paused WebView keeps running JavaScript timers, so a page that has finished loading is
     * paused explicitly. pauseTimers() also stops parsing, so a page that is still loading (or has
     * failed) is left alone: pausing it here is what stalled the first load in v1.1.4.
     */
    fun onActivityPause() {
        if (AppStatus.web != WebStatus.Loaded) return
        val view = webView ?: return
        view.onPause()
        view.pauseTimers()
        timersPaused = true
    }

    fun onActivityResume() {
        webView?.onResume()
        if (timersPaused) {
            webView?.resumeTimers()
            timersPaused = false
        }
    }

    /**
     * The conversation name changes without a page load, so it is polled. Polling only runs while
     * the activity is resumed: a hidden WebView must not cost battery.
     */
    fun setVisible(visible: Boolean) {
        titlePolling = visible
        // The container outlives the WebView, so the timer survives a renderer restart.
        container.removeCallbacks(titlePoll)
        if (visible) container.postDelayed(titlePoll, TITLE_POLL_MS)
    }

    private val titlePoll = object : Runnable {
        override fun run() {
            if (!titlePolling) return
            if (AppStatus.web == WebStatus.Loaded) probeTitle()
            container.postDelayed(this, TITLE_POLL_MS)
        }
    }

    fun destroy() {
        setVisible(false)
        pendingPermissionRequest?.deny()
        pendingPermissionRequest = null
        webView?.let {
            container.removeView(it)
            it.stopLoading()
            it.webChromeClient = null
            it.webViewClient = WebViewClient()
            it.destroy()
        }
        webView = null
    }

    /**
     * The page asked for the microphone. The app holds the runtime permission, so it asks the user
     * once and forwards the answer; a denial is passed back to the page as a denial, not a crash.
     */
    private fun requestAudioPermission(request: PermissionRequest) {
        if (activity.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
            return
        }
        pendingPermissionRequest?.deny()
        pendingPermissionRequest = request
        activity.requestPermissions(
            arrayOf(android.Manifest.permission.RECORD_AUDIO),
            AUDIO_PERMISSION_REQUEST,
        )
    }

    /** @return true when this result belongs to the microphone request. */
    fun onRequestPermissionsResult(
        requestCode: Int,
        grantResults: IntArray,
    ): Boolean {
        if (requestCode != AUDIO_PERMISSION_REQUEST) return false
        val request = pendingPermissionRequest ?: return true
        pendingPermissionRequest = null
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (granted) {
            request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
        } else {
            request.deny()
        }
        return true
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != FILE_CHOOSER_REQUEST) return false
        val callback = fileChooserCallback ?: return true
        fileChooserCallback = null
        val uris = if (resultCode == Activity.RESULT_OK && data != null) {
            val picked = data.clipData?.let { clip ->
                Array(clip.itemCount) { clip.getItemAt(it).uri }
            } ?: listOfNotNull(data.data).toTypedArray()
            val unique = ArrayList<Uri>(picked.size)
            for (uri in picked) if (!unique.contains(uri)) unique.add(uri)
            if (unique.isEmpty()) null else unique.toTypedArray()
        } else {
            null
        }
        AppStatus.fileChooserUris = uris?.map { it.toString() }
        AppStatus.fileChooserAnswered = true
        callback.onReceiveValue(uris)
        return true
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(view: WebView) {
        val isNight = activity.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, false)
        }

        // Release builds must not expose the WebView to remote debugging.
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        // Keep the renderer alive while the app is visible; the site is a single page app and
        // losing the renderer costs a full reload.
        view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)

        with(view.settings) {
            cacheMode = WebSettings.LOAD_DEFAULT
            javaScriptEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            domStorageEnabled = true
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            setGeolocationEnabled(false)
            builtInZoomControls = true
            displayZoomControls = false
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                setAlgorithmicDarkeningAllowed(isNight)
            } else if (android.os.Build.VERSION.SDK_INT >= 29) {
                @Suppress("DEPRECATION")
                forceDark = if (isNight) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF
            }
        }

        view.webViewClient = object : WebViewClient() {
            // Single page apps change conversation without a load, so the name is re-read here.
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                probeTitle()
            }

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val url = request.url.toString()
                return when (UrlPolicy.decide(url)) {
                    NavDecision.INTERNAL -> false
                    NavDecision.EXTERNAL -> {
                        listener.onExternalUrl(url)
                        true
                    }
                    NavDecision.BLOCKED -> true
                }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                lastUrl = url ?: lastUrl
                errorThisLoad = false
                AppStatus.webLoadAttempts++
                AppStatus.webCommitVisible = false
                AppStatus.webFinalUrl = url
                AppStatus.webTitle = null
                AppStatus.webTextLength = -1
                progressBar.visibility = ProgressBar.VISIBLE
                AppStatus.web = WebStatus.Loading
            }

            // Fires when the renderer has pixels for the current page, which is the earliest
            // moment a screenshot can show content instead of the old surface.
            override fun onPageCommitVisible(view: WebView, url: String?) {
                AppStatus.webCommitVisible = true
                probePage(view, stage = "commit")
            }

            override fun onPageFinished(view: WebView, url: String?) {
                progressBar.visibility = ProgressBar.GONE
                // Chromium finishes the load of its own error page too, so the retry panel is
                // only dismissed when this load did not fail.
                if (!errorThisLoad) {
                    AppStatus.web = WebStatus.Loaded
                    listener.onOfflineChanged(false)
                    listener.onPageLoaded()
                }
                probePage(view, stage = "finished")
                probeTitle()
            }

    // Only a main-frame transport error shows the retry panel. HTTP status errors
            // (onReceivedHttpError) still render server content and must not replace it.
            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError,
            ) {
                if (request.isForMainFrame) {
                    errorThisLoad = true
                    progressBar.visibility = ProgressBar.GONE
                    AppStatus.web = WebStatus.Error(error.errorCode, error.description?.toString().orEmpty())
                    listener.onOfflineChanged(true)
                }
            }

            override fun onReceivedSslError(
                view: WebView,
                handler: SslErrorHandler,
                error: android.net.http.SslError,
            ) {
                handler.cancel()
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: android.webkit.RenderProcessGoneDetail,
            ): Boolean {
                Log.e(
                    "OpenHandsWebDiag",
                    "renderer process gone: crashed=${detail.didCrash()} url=${view.url}",
                )
                AppStatus.web = WebStatus.Error(-1, "renderer process gone")
                container.removeView(view)
                view.destroy()
                webView = null
                listener.onRendererGone()
                return true
            }
        }

        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress < 100) ProgressBar.VISIBLE else ProgressBar.GONE
            }

            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = callback
                return try {
                    val intent = FileChooserIntents.intentFor(
                        FileChooserIntents.build(params.mode, params.acceptTypes),
                    )
                    activity.startActivityForResult(
                        Intent.createChooser(intent, activity.getString(R.string.choose_file)),
                        FILE_CHOOSER_REQUEST,
                    )
                    true
                } catch (e: ActivityNotFoundException) {
                    fileChooserCallback = null
                    false
                }
            }

            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message,
            ): Boolean = false

            override fun onPermissionRequest(request: PermissionRequest) {
                val wantsAudio = request.resources.any {
                    it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                }
                if (!wantsAudio) {
                    request.deny()
                    return
                }
                requestAudioPermission(request)
            }
        }

        view.setDownloadListener { url, _, _, _, _ ->
            when (UrlPolicy.decide(url)) {
                NavDecision.BLOCKED -> Unit
                else -> listener.onExternalUrl(url)
            }
        }
    }

    /**
     * Records what the page actually contains so a white screenshot can be told apart from a
     * page without content. Values land in AppStatus and in logcat under OpenHandsWebDiag.
     */
    private fun probePage(view: WebView, stage: String) {
        // evaluateJavascript must run on the thread that owns the WebView.
        view.post {
            val currentUrl = view.url ?: AppStatus.webFinalUrl
            AppStatus.webFinalUrl = currentUrl
            view.evaluateJavascript(PROBE_JS) { raw ->
                val json = runCatching { JSONObject(raw) }.getOrElse { error ->
                    Log.w(
                        "OpenHandsWebDiag",
                        "probe parse failed stage=$stage raw=$raw error=${error.message}",
                    )
                    null
                }
                val title = json?.optString("t").orEmpty()
                val textLength = json?.optInt("n", -1) ?: -1
                val probeError = json?.optString("e").orEmpty()
                val href = json?.optString("u").orEmpty().ifEmpty { currentUrl.orEmpty() }
                listener.onSurfaceColor(json?.optString("bg"), json?.optString("hb"))
                AppStatus.webFinalUrl = href
                AppStatus.webTitle = title
                AppStatus.webTextLength = textLength
                Log.i(
                    "OpenHandsWebDiag",
                    "stage=$stage url=$href title=$title textLength=$textLength " +
                        "probeError=$probeError raw=$raw",
                )
                if (textLength < 0) {
                    Log.w(
                        "OpenHandsWebDiag",
                        "probe returned no body text stage=$stage probeError=$probeError raw=$raw",
                    )
                }
            }
        }
    }

    /**
     * Reads the open conversation's name. The site keeps it in one element and swaps it as the user
     * moves between conversations, so this runs on load, on history changes and on a timer.
     */
    private fun probeTitle() {
        val view = webView ?: return
        if (!isProbeAllowed(view.url)) return
        // Every caller is already on the UI thread, so no view.post hop is needed.
        view.evaluateJavascript(TITLE_JS) { raw ->
            val json = runCatching { JSONObject(raw) }.getOrNull()
            listener.onConversationTitle(json?.optString("t"))
        }
    }

    /** Re-probes the visible page; used by tests while a single page app finishes hydrating. */
    fun probeCurrentPage() {
        webView?.let { probePage(it, stage = "manual") }
    }

    /**
     * Asks the page whether the element under [x],[y] can still scroll up. The site scrolls inside
     * page containers, so the WebView's own scroll position says nothing about a conversation.
     *
     * Only the app's own host is probed, and only through `evaluateJavascript`: no JavaScript
     * bridge is exposed to the page.
     */
    fun probeScrollAt(x: Float, y: Float, onResult: (ScrollProbe) -> Unit) {
        val view = webView
        if (view == null || !isProbeAllowed(view.url)) {
            onResult(ScrollProbe.FAILED)
            return
        }
        // Touch coordinates are device pixels; elementFromPoint wants CSS pixels, so undo both
        // the display density and any pinch zoom.
        val scale = view.scale.takeIf { it > 0f } ?: 1f
        val pixelsPerCss = activity.resources.displayMetrics.density * scale
        val cssX = (x / pixelsPerCss).toInt()
        val cssY = (y / pixelsPerCss).toInt()
        view.post {
            view.evaluateJavascript(scrollProbeJs(cssX, cssY)) { raw ->
                val json = runCatching { JSONObject(raw) }.getOrNull()
                val kind = json?.optString("k").orEmpty()
                Log.i(
                    "OpenHandsWebDiag",
                    "scroll probe x=$cssX y=$cssY kind=$kind raw=$raw",
                )
                onResult(
                    when (kind) {
                        "scrolled" -> ScrollProbe.CAN_SCROLL_UP
                        "top" -> ScrollProbe.AT_TOP
                        else -> ScrollProbe.FAILED
                    },
                )
            }
        }
    }

    /** Runs a script and hands back its raw result; diagnostics and tests read page state with it. */
    fun evaluateScript(script: String, onResult: (String?) -> Unit) {
        val view = webView ?: return onResult(null)
        view.post { view.evaluateJavascript(script) { onResult(it) } }
    }

    private fun isProbeAllowed(url: String?): Boolean =
        UrlPolicy.decide(url) == NavDecision.INTERNAL

    /** Recreates the WebView after the renderer process died and reloads the last page. */
    fun recover() {
        destroy()
        create(null)
        webView?.loadUrl(lastUrl)
    }

    private companion object {
        const val FILE_CHOOSER_REQUEST = 1001
        const val AUDIO_PERMISSION_REQUEST = 1002

        /**
         * pauseTimers()/resumeTimers() are process-wide, so the record of a pause is too: a WebView
         * recreated while the activity is paused (rotation, renderer recovery) is resumed by the
         * next onActivityResume().
         */
        private var timersPaused = false

        // Must return an object literal: a returned string is JSON-escaped by
        // evaluateJavascript and would not parse as JSON on the Kotlin side.
        // k: 'scrolled' when anything under the finger can still scroll up, 'top' when nothing
        // can, 'unknown' when the point hit no element. Anything but 'top' leaves the gesture
        // to the page.
        fun scrollProbeJs(x: Int, y: Int): String =
            "(function(){try{" +
                "var se=document.scrollingElement||document.documentElement;" +
                "if(se&&se.scrollTop>0)return {k:'scrolled',why:'scrollingElement'};" +
                "var n=document.elementFromPoint($x,$y);" +
                "if(!n)return {k:'unknown',why:'no-element'};" +
                "while(n&&n!==document.body&&n!==document.documentElement){" +
                "if(n.scrollTop>0)return {k:'scrolled',why:'ancestor'};" +
                "n=n.parentElement;}" +
                "return {k:'top',why:'reached-root'};" +
                "}catch(e){return {k:'error',e:String(e&&e.message||e)};}})()"

        const val TITLE_POLL_MS = 2_000L

        // Must return an object literal: a returned string is JSON-escaped by evaluateJavascript.
        // The title attribute holds the full name; textContent is the fallback when it is absent.
        const val TITLE_JS =
            "(function(){try{" +
                "var el=document.querySelector('[data-testid=\"conversation-name-title\"]');" +
                "if(!el)return {t:''};" +
                "var a=el.getAttribute('title');" +
                "var s=(a&&a.trim())?a:el.textContent;" +
                "return {t:s||''};" +
                "}catch(e){return {t:''};}})()"

        const val PROBE_JS =
            "(function(){try{" +
                "var b=document.body;" +
                "var text=b?(b.innerText||b.textContent||''):null;" +
                "function g(el){return el?getComputedStyle(el).backgroundColor:'';}" +
                "return {t:document.title||'',n:text===null?-1:text.length,u:location.href," +
                "bg:g(b),hb:g(document.documentElement),e:''};" +
                "}catch(e){return {t:document.title||'',n:-1,u:location.href," +
                "e:String(e&&e.message||e)};}})()"
    }
}
