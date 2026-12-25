package dev.openhands.mobile

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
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
    }

    var webView: WebView? = null
        private set

    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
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

        if (savedInstanceState != null) {
            view.restoreState(savedInstanceState)
        } else {
            view.loadUrl(endpoints.webUrl)
        }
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

    fun destroy() {
        webView?.let {
            container.removeView(it)
            it.stopLoading()
            it.webChromeClient = null
            it.webViewClient = WebViewClient()
            it.destroy()
        }
        webView = null
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != FILE_CHOOSER_REQUEST) return false
        Log.i("OpenHandsWebDiag", "file chooser result code=$resultCode callback=${fileChooserCallback != null} data=${data != null}")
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
        AppStatus.fileChooserUris = uris?.map { it.toString() }.orEmpty()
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
