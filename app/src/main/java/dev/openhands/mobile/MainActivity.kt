package dev.openhands.mobile

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.Toast
import androidx.annotation.RequiresApi
import dev.openhands.mobile.databinding.ActivityMainBinding

/**
 * Single activity that wraps the OpenHands web app. There is no in-app login: the site's own
 * OAuth flow (GitHub, Bitbucket, GitLab) runs inside the WebView and keeps its session cookie.
 */
class MainActivity : Activity(), WebController.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var endpoints: Endpoints
    internal lateinit var controller: WebController

    private val mainHandler = Handler(Looper.getMainLooper())
    private val retryGate = RetryGate()
    private var networkWatcher: NetworkWatcher? = null

    private var screen = AppScreen.SPLASH
    private var fullTitle: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Startup.mark("activity.onCreate")

        AppStatus.reset()
        endpoints = AppConfig.resolve(intent)
        binding = ActivityMainBinding.inflate(layoutInflater)
        Startup.mark("layout inflated")
        setContentView(binding.root)
        Startup.mark("content view attached")
        fullTitle = getString(R.string.app_name)
        binding.toolbarTitle.contentDescription = fullTitle

        controller = WebController(this, binding.webContainer, binding.webProgress, endpoints, this)
        applyWindowInsets()
        bindUi()
        playSplashIntro()
        watchNetwork()

        if (savedInstanceState?.getString(KEY_SCREEN) == AppScreen.WEB.name) {
            enterWeb(savedInstanceState)
        } else {
            val hold = maxOf(SPLASH_MIN_MS, AppConfig.splashMillis(intent))
            mainHandler.postDelayed(
                {
                    if (!isFinishing && !isDestroyed && screen == AppScreen.SPLASH) enterWeb(null)
                },
                hold,
            )
        }
        Startup.markFirstFrame()
        registerBackCallback()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SCREEN, screen.name)
        if (screen == AppScreen.WEB) controller.saveState(outState)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (controller.onActivityResult(requestCode, resultCode, data)) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onResume() {
        super.onResume()
        controller.onActivityResume()
        controller.setVisible(true)
        // The animation setting can change while the app is in the background.
        applyTitleMotion()
    }

    override fun onPause() {
        controller.setVisible(false)
        controller.onActivityPause()
        super.onPause()
    }

    override fun onDestroy() {
        // The splash runnable is posted on this handler; leaving it queued would enter the web
        // screen and create a WebView on a destroyed activity.
        mainHandler.removeCallbacksAndMessages(null)
        networkWatcher?.stop()
        controller.destroy()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        if (controller.onRequestPermissionsResult(requestCode, grantResults)) return
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    // region screens

    private fun bindUi() {
        binding.offlineRetry.setOnClickListener {
            binding.offlinePanel.visibility = View.GONE
            controller.reload()
        }
        binding.toolbarReload.setOnClickListener { controller.reload() }
        binding.toolbarLogout.setOnClickListener { signOutOfSite() }
        binding.pullToRefresh.onRefresh = { controller.reload() }
        binding.pullToRefresh.scrollProbe = { x, y, onResult ->
            controller.probeScrollAt(x, y, onResult)
        }
    }

    private fun enterWeb(savedInstanceState: Bundle?) {
        showScreen(AppScreen.WEB)
        if (controller.webView == null) controller.create(savedInstanceState)
    }

    private fun showScreen(target: AppScreen) {
        screen = target
        AppStatus.screen = target
        binding.splashContainer.visibility = if (target == AppScreen.SPLASH) View.VISIBLE else View.GONE
        binding.pullToRefresh.visibility = if (target == AppScreen.WEB) View.VISIBLE else View.GONE
        binding.topBar.visibility = if (target == AppScreen.WEB) View.VISIBLE else View.GONE
        if (target != AppScreen.SPLASH) binding.splashContainer.animate().cancel()
    }

    /**
     * "Keluar situs": the app stores no credentials, so signing out means dropping the site's
     * session cookie, its local storage and the WebView cache, then loading the site again.
     *
     * The reload waits for the asynchronous cookie removal, so the new request cannot carry the
     * old session cookie.
     */
    private fun signOutOfSite() {
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies {
            cookies.flush()
            WebStorage.getInstance().deleteAllData()
            controller.clearCache()
            AppStatus.web = WebStatus.Idle
            retryGate.onLoaded()
            controller.reload()
        }
        Toast.makeText(this, R.string.signed_out, Toast.LENGTH_SHORT).show()
    }

    // endregion

    // region network

    private fun watchNetwork() {
        networkWatcher = NetworkWatcher(this) {
            // One automatic reload per error episode: a flapping network must not loop.
            if (retryGate.onNetworkAvailable()) {
                mainHandler.post {
                    binding.offlinePanel.visibility = View.GONE
                    controller.reload()
                }
            }
        }.also { it.start() }
    }

    // endregion

    /**
     * targetSdk 36 enforces edge-to-edge, so the system bars and the keyboard overlap the
     * content unless the insets are consumed here.
     */
    private fun applyWindowInsets() {
        binding.root.setOnApplyWindowInsetsListener { view, insets ->
            val top: Int
            val bottom: Int
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                top = bars.top
                bottom = maxOf(bars.bottom, insets.getInsets(android.view.WindowInsets.Type.ime()).bottom)
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            view.setPadding(0, top, 0, bottom)
            insets
        }
        binding.root.requestApplyInsets()
    }

    // region splash

    private fun playSplashIntro() {
        val logo = binding.splashLogo
        logo.alpha = 0f
        logo.scaleX = 0.72f
        logo.scaleY = 0.72f
        logo.rotationY = -32f
        logo.cameraDistance = 14000f
        logo.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .rotationY(0f)
            .setDuration(520L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .start()

        listOf(
            binding.splashRingOuter to 0.55f,
            binding.splashRingMid to 0.75f,
            binding.splashRingInner to 0.95f,
        ).forEachIndexed { index, ring ->
            ring.first.alpha = 0f
            ring.first.animate().alpha(ring.second).setStartDelay(90L * index).setDuration(480L).start()
        }

        binding.splashTagline.alpha = 0f
        binding.splashTagline.translationY = 24f
        binding.splashTagline.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(260L)
            .setDuration(420L)
            .start()
    }

    // endregion

    // region web callbacks

    override fun onExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.error_no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRendererGone() {
        binding.offlinePanel.visibility = View.GONE
        controller.recover()
        Toast.makeText(this, R.string.web_recovered, Toast.LENGTH_SHORT).show()
    }

    override fun onOfflineChanged(offline: Boolean) {
        if (offline) {
            binding.webProgress.visibility = View.GONE
            binding.pullToRefresh.finishRefresh()
            retryGate.onError()
        }
        binding.offlinePanel.visibility = if (offline) View.VISIBLE else View.GONE
    }

    override fun onPageLoaded() {
        retryGate.onLoaded()
        binding.pullToRefresh.finishRefresh()
    }

    // endregion

    // region header title

    /**
     * The header names the conversation that is open. The full name goes into the content
     * description, and into the view itself while the marquee runs; a user who turned animations
     * off gets the 40-character cut with an ellipsis instead.
     */
    override fun onConversationTitle(raw: String?) {
        val title = ConversationTitle.display(raw, getString(R.string.app_name))
        // Setting the same text again restarts the marquee, so an unchanged title is left alone.
        if (title == fullTitle) return
        fullTitle = title
        binding.toolbarTitle.contentDescription = title
        applyTitleMotion()
    }

    /**
     * A marquee only runs on a selected view, and only when the system allows animation: a user who
     * turned animations off gets a plain ellipsis instead of a title that keeps moving.
     */
    private fun applyTitleMotion() {
        val title = fullTitle ?: return
        val animate = Settings.Global.getFloat(
            contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) != 0f
        val text = if (animate) title else ConversationTitle.truncate(title)
        if (binding.toolbarTitle.text.toString() != text) binding.toolbarTitle.text = text
        binding.toolbarTitle.ellipsize =
            if (animate) TextUtils.TruncateAt.MARQUEE else TextUtils.TruncateAt.END
        binding.toolbarTitle.isSelected = animate
    }

    // endregion

    // region header theme

    /**
     * The header takes the colour of the page surface, so the app and the site do not look like two
     * different apps. The last colour is kept while a reload runs, which avoids a flash.
     */
    override fun onSurfaceColor(body: String?, root: String?) {
        val fallback = systemSurfaceColor()
        val surface = SurfacePalette.resolve(body, SurfacePalette.resolve(root, fallback))
        val text = SurfacePalette.textColorFor(surface)
        applyHeaderColors(SurfacePalette.shiftForSeparation(surface, text), text)
    }

    private fun applyHeaderColors(header: Rgb, text: Rgb) {
        val argb = header.toArgb()
        binding.topBar.setBackgroundColor(argb)
        // The root background shows through the status and navigation bar strips, because
        // targetSdk 36 draws edge to edge.
        binding.root.setBackgroundColor(argb)
        @Suppress("DEPRECATION")
        window.statusBarColor = argb
        @Suppress("DEPRECATION")
        window.navigationBarColor = argb
        val textArgb = text.toArgb()
        binding.toolbarTitle.setTextColor(textArgb)
        binding.toolbarReload.setTextColor(textArgb)
        binding.toolbarLogout.setTextColor(textArgb)
        setLightSystemBarIcons(text.r == 0)
    }

    /** Light icons on a dark header, dark icons on a light one. */
    private fun setLightSystemBarIcons(lightIcons: Boolean) {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val controller = window.insetsController ?: return
            val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            controller.setSystemBarsAppearance(if (lightIcons) mask else 0, mask)
        } else {
            @Suppress("DEPRECATION")
            var flags = window.decorView.systemUiVisibility
            flags = if (lightIcons) {
                flags or android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                    android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            } else {
                flags and (android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                    android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR).inv()
            }
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = flags
        }
    }

    /** Last fallback: the colour the current theme paints behind everything. */
    private fun systemSurfaceColor(): Rgb {
        val value = android.util.TypedValue()
        val resolved = theme.resolveAttribute(android.R.attr.colorBackground, value, true)
        val argb = if (resolved) value.data else android.graphics.Color.WHITE
        return Rgb((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
    }


    // endregion

    // region back navigation

    private fun registerBackCallback() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            BackHandler.register(this) { handleBack() }
        }
    }

    // API 33+ dispatches back through OnBackInvokedCallback (see registerBackCallback);
    // this override only serves API 26-32 where onBackPressed is still the entry point.
    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            super.onBackPressed()
            return
        }
        if (handleBack()) return
        super.onBackPressed()
    }

    /** @return true when the WebView consumed the back press. */
    private fun handleBack(): Boolean {
        if (screen == AppScreen.WEB && controller.canGoBack()) {
            controller.goBack()
            return true
        }
        return false
    }

    @RequiresApi(33)
    private object BackHandler {
        fun register(activity: Activity, onBack: () -> Boolean) {
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) {
                val consumed = runCatching { onBack() }.getOrDefault(false)
                if (!consumed) activity.finish()
            }
        }
    }

    // endregion

    private companion object {
        const val KEY_SCREEN = "screen"
        const val SPLASH_MIN_MS = 650L
    }
}
