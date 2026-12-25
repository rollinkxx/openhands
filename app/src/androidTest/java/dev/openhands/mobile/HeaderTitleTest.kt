package dev.openhands.mobile

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The header names the conversation that is open, and falls back to the app name. */
@RunWith(AndroidJUnit4::class)
class HeaderTitleTest {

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
    fun headerShowsTheConversationName() {
        launch(FakeServer.conversationPage(title = "Rapat Anggaran Q1", text = "Tampilan")).use { scenario ->
            awaitHeader(scenario, "Rapat Anggaran Q1")
            assertEquals(
                "the content description must carry the full name",
                "Rapat Anggaran Q1",
                scenario.contentDescription(),
            )
        }
    }

    @Test
    fun headerFollowsTheNameWhenThePageChangesIt() {
        launch(FakeServer.conversationPage(title = null, text = "Percakapan lama")).use { scenario ->
            awaitHeader(scenario, "Percakapan lama")

            scenario.onActivity {
                it.controller.evaluateScript(
                    "(function(){var el=document.querySelector('[data-testid=\"conversation-name-title\"]');" +
                        "el.textContent='Percakapan baru';return 'ok';})()",
                ) { }
            }

            awaitHeader(scenario, "Percakapan baru")
        }
    }

    @Test
    fun headerFallsBackToTheAppNameWithoutTheElement() {
        launch(FakeServer.DEFAULT_PAGE).use { scenario ->
            awaitHeader(scenario, context.getString(R.string.app_name))
        }
    }

    private fun launch(page: String): ActivityScenario<MainActivity> {
        val fake = FakeServer().also {
            it.pageHtml = page
            it.start()
            server = it
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + "/")
        }
        val scenario = ActivityScenario.launch<MainActivity>(intent)
        awaitCondition("fixture page was not loaded") { AppStatus.web == WebStatus.Loaded }
        return scenario
    }

    private fun awaitHeader(scenario: ActivityScenario<MainActivity>, expected: String) {
        awaitCondition("header never showed '$expected'") { scenario.headerText() == expected }
    }

    private fun ActivityScenario<MainActivity>.headerText(): String {
        var text = ""
        onActivity { text = it.findViewById<TextView>(R.id.toolbarTitle).text.toString() }
        return text
    }

    private fun ActivityScenario<MainActivity>.contentDescription(): String? {
        var description: String? = null
        onActivity { description = it.findViewById<TextView>(R.id.toolbarTitle).contentDescription?.toString() }
        return description
    }

    private fun awaitCondition(reason: String, timeoutMs: Long = 15_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(100L)
        }
        fail("Timeout after ${timeoutMs}ms: $reason (${AppStatus.describe()})")
    }
}
