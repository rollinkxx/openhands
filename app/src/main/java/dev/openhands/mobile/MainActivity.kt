package dev.openhands.mobile

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.webkit.CookieManager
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Startup.mark("activity.onCreate")

        AppStatus.reset()
        endpoints = AppConfig.resolve(intent)
        binding = ActivityMainBinding.inflate(layoutInflater)
        Startup.mark("layout inflated")
        setContentView(binding.root)
        Startup.mark("content view attached")

        controller = WebController(this, binding.webContainer, binding.webProgress, endpoints, this)
        applyWindowInsets()
        bindUi()
        playSplashIntro()
        watchNetwork()

        if (savedInstanceState?.getString(KEY_SCREEN) == AppScreen.WEB.name) {
            enterWeb(savedInstanceState)
        } else {
            val hold = maxOf(SPLASH_MIN_MS, AppConfig.splashMillis(intent))
            mainHandler.postDelayed({ if (screen == AppScreen.SPLASH) enterWeb(null) }, hold)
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

    override fun onDestroy() {
        networkWatcher?.stop()
        controller.destroy()
        super.onDestroy()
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
     * session cookie and loading the site again.
     */
    private fun signOutOfSite() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        AppStatus.web = WebStatus.Idle
        retryGate.onLoaded()
        controller.reload()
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
