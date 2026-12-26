package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T7: the splash runnable is posted on the main handler and never removed in onDestroy, so it
 * enters the web screen after the activity is gone. Correct behaviour: the screen stays SPLASH.
 *
 * Kept in its own class because the runnable creates a WebView on a destroyed activity, which can
 * take the whole instrumentation process down; isolating it keeps the other audit results intact.
 */
@AuditOnly
@RunWith(AndroidJUnit4::class)
class SplashRunnableAuditTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var server: FakeServer? = null

    @Before
    fun setUp() {
        AppStatus.reset()
    }

    @After
    fun tearDown() {
        server?.close()
        AppStatus.reset()
    }

    @Test
    fun t7_splashRunnableDoesNotCreateAWebViewAfterDestroy() {
        val fake = FakeServer().also {
            it.start()
            server = it
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + "/")
            putExtra(AppConfig.EXTRA_SPLASH_MS, 2000)
        }
        val scenario = ActivityScenario.launch<MainActivity>(intent)
        scenario.close()
        assertEquals(
            "setup: the splash already ended before the activity was closed",
            AppScreen.SPLASH,
            AppStatus.screen,
        )
        // Wait longer than the splash hold so the posted runnable has a chance to fire.
        Thread.sleep(3000)
        assertEquals(
            "the splash runnable ran after the activity was destroyed and entered the web screen",
            AppScreen.SPLASH,
            AppStatus.screen,
        )
    }
}
