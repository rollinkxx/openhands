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
import java.util.concurrent.Executors

class MainActivity : Activity(), WebController.Listener {

    private enum class Screen { SPLASH, LOGIN, WEB }

    private lateinit var binding: ActivityMainBinding
    private lateinit var endpoints: Endpoints
    private lateinit var tokenStore: TokenStore
    private lateinit var authClient: AuthClient
    private lateinit var controller: WebController

    private val limiter = LoginLimiter()
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var screen = Screen.SPLASH
    private var loginInFlight = false
    private var silentCheckDone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Startup.mark("activity.onCreate")

        endpoints = AppConfig.resolve(intent)
        tokenStore = TokenStore(this)
        authClient = AuthClient(endpoints)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        controller = WebController(this, binding.webContainer, binding.webProgress, endpoints, this)
        bindUi()
        playSplashIntro()

        when (savedInstanceState?.getString(KEY_SCREEN)) {
            Screen.WEB.name -> enterWeb(savedInstanceState)
            Screen.LOGIN.name -> showScreen(Screen.LOGIN)
            else -> openNextScreen(savedInstanceState)
        }
        Startup.markFirstFrame()
        registerBackCallback()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SCREEN, screen.name)
        if (screen == Screen.WEB) controller.saveState(outState)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (controller.onActivityResult(requestCode, resultCode, data)) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onDestroy() {
        controller.destroy()
        executor.shutdownNow()
        super.onDestroy()
    }

    // region screens

    private fun bindUi() {
        binding.loginButton.setOnClickListener { submitToken() }
        binding.toggleToken.setOnCheckedChangeListener { _, show ->
            binding.tokenInput.inputType = if (show) {
                android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            binding.tokenInput.setSelection(binding.tokenInput.text?.length ?: 0)
        }
        binding.offlineRetry.setOnClickListener {
            binding.offlinePanel.visibility = View.GONE
            controller.reload()
        }
        binding.toolbarReload.setOnClickListener { controller.reload() }
        binding.toolbarLogout.setOnClickListener { logout() }
    }

    private fun openNextScreen(savedInstanceState: Bundle?) {
        val token = tokenStore.load()
        if (token == null) {
            mainHandler.postDelayed({ if (screen == Screen.SPLASH) showScreen(Screen.LOGIN) }, SPLASH_MIN_MS)
        } else {
            mainHandler.postDelayed({ if (screen == Screen.SPLASH) enterWeb(savedInstanceState) }, SPLASH_MIN_MS)
            silentValidate(token)
        }
    }

    private fun enterWeb(savedInstanceState: Bundle?) {
        val wasSplash = screen == Screen.SPLASH
        showScreen(Screen.WEB)
        if (wasSplash) controller.create(savedInstanceState)
        if (!silentCheckDone) {
            silentCheckDone = true
            tokenStore.load()?.let { silentValidate(it) }
        }
    }

    private fun showScreen(target: Screen) {
        screen = target
        binding.splashContainer.visibility = if (target == Screen.SPLASH) View.VISIBLE else View.GONE
        binding.loginContainer.visibility = if (target == Screen.LOGIN) View.VISIBLE else View.GONE
        binding.webContainer.visibility = if (target == Screen.WEB) View.VISIBLE else View.GONE
        binding.topBar.visibility = if (target == Screen.WEB) View.VISIBLE else View.GONE
        if (target == Screen.LOGIN && !loginInFlight) binding.loginProgress.visibility = View.GONE
        if (target != Screen.SPLASH) binding.splashContainer.animate().cancel()
    }

    private fun logout() {
        tokenStore.clear()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        controller.destroy()
        silentCheckDone = false
        binding.tokenInput.text?.clear()
        setError(null)
        showScreen(Screen.LOGIN)
    }

    // endregion

    // region login

    private fun submitToken() {
        if (loginInFlight) return
        val token = binding.tokenInput.text?.toString()?.trim().orEmpty()
        when {
            token.isEmpty() -> setError(getString(R.string.error_token_empty))
            !token.startsWith(TOKEN_PREFIX) -> setError(getString(R.string.error_token_format))
            limiter.isLocked(System.currentTimeMillis()) -> {
                val seconds = (limiter.remainingLockMillis(System.currentTimeMillis()) / 1000)
                    .coerceAtLeast(1L)
                    .toInt()
                setError(
                    resources.getQuantityString(
                        R.plurals.error_too_many_attempts_plural,
                        seconds,
                        seconds,
                    ),
                )
            }
            else -> validate(token)
        }
    }

    private fun validate(token: String) {
        loginInFlight = true
        setError(null)
        binding.loginProgress.visibility = View.VISIBLE
        binding.loginButton.isEnabled = false
        binding.tokenInput.isEnabled = false

        executor.execute {
            val result = authClient.validate(token)
            mainHandler.post { onAuthResult(token, result) }
        }
    }

    private fun onAuthResult(token: String, result: AuthResult) {
        loginInFlight = false
        binding.loginProgress.visibility = View.GONE
        binding.loginButton.isEnabled = true
        binding.tokenInput.isEnabled = true

        when (result) {
            AuthResult.Valid -> {
                limiter.onSuccess()
                tokenStore.save(token)
                binding.tokenInput.text?.clear()
                setError(null)
                enterWeb(null)
            }
            AuthResult.Unauthorized -> {
                limiter.onFailure(System.currentTimeMillis())
                setError(getString(R.string.error_token_invalid))
            }
            is AuthResult.HttpError -> setError(getString(R.string.error_server, result.code))
            AuthResult.NetworkError -> setError(getString(R.string.error_network))
        }
    }

    /** Re-checks a stored token without blocking the UI; a 401 sends the user back to login. */
    private fun silentValidate(token: String) {
        executor.execute {
            val result = authClient.validate(token)
            mainHandler.post {
                if (result == AuthResult.Unauthorized) {
                    tokenStore.clear()
                    controller.destroy()
                    showScreen(Screen.LOGIN)
                    setError(getString(R.string.error_session_expired))
                }
            }
        }
    }

    private fun setError(message: String?) {
        binding.loginError.text = message.orEmpty()
        binding.loginError.visibility = if (message.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    // endregion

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
        if (offline) binding.webProgress.visibility = View.GONE
        binding.offlinePanel.visibility = if (offline) View.VISIBLE else View.GONE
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
        if (screen == Screen.WEB && controller.canGoBack()) {
            controller.goBack()
            return true
        }
        if (screen == Screen.WEB) {
            showScreen(Screen.LOGIN)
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
        const val TOKEN_PREFIX = "sk-oh-"
    }
}
