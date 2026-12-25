package dev.openhands.mobile

import android.app.Activity
import android.app.Instrumentation.ActivityResult
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.Intents.intended
import androidx.test.espresso.intent.Intents.intending
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.espresso.intent.rule.IntentsRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Drives the real WebView file chooser: a tap on the fixture page must launch a picker that offers
 * multi-select when the page asked for it, and the URIs the picker returns must reach the WebView.
 */
@RunWith(AndroidJUnit4::class)
class FileChooserIntentTest {

    @get:Rule
    val intents = IntentsRule()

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
    fun multipleModeLaunchesAPickerThatAllowsSeveralFiles() {
        withPicker(multiple = true, accept = "image/*") { chooser ->
            val inner = innerIntent(chooser)
            assertTrue(
                "EXTRA_ALLOW_MULTIPLE must be set",
                inner.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false),
            )
            assertEquals("image/*", inner.type)
            assertEquals(Intent.ACTION_GET_CONTENT, inner.action)
            assertTrue("the picker must stay openable", inner.categories.contains(Intent.CATEGORY_OPENABLE))
        }
    }

    @Test
    fun singleModeLaunchesAPickerForOneFile() {
        withPicker(multiple = false, accept = "image/*") { chooser ->
            assertFalse(
                "EXTRA_ALLOW_MULTIPLE must be absent",
                innerIntent(chooser).hasExtra(Intent.EXTRA_ALLOW_MULTIPLE),
            )
        }
    }

    @Test
    fun mixedAcceptTypesKeepTheList() {
        withPicker(multiple = true, accept = "image/png,application/pdf") { chooser ->
            val inner = innerIntent(chooser)
            assertEquals("*/*", inner.type)
            assertEquals(
                listOf("image/png", "application/pdf"),
                inner.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList(),
            )
        }
    }

    @Test
    fun twoPickedUrisReachTheWebView() {
        val first = Uri.parse("content://dev.openhands.test/first.png")
        val second = Uri.parse("content://dev.openhands.test/second.png")
        withPicker(multiple = true, accept = "image/*", result = clipOf(first, second)) {
            assertEquals(listOf(first.toString(), second.toString()), awaitUris(2))
        }
    }

    @Test
    fun duplicateUrisAreDropped() {
        val same = Uri.parse("content://dev.openhands.test/same.png")
        withPicker(multiple = true, accept = "image/*", result = clipOf(same, same)) {
            assertEquals(listOf(same.toString()), awaitUris(1))
        }
    }

    @Test
    fun cancellingThePickerAnswersWithNull() {
        withPicker(multiple = true, accept = "image/*", result = null) {
            awaitCondition("the chooser callback was never answered") { AppStatus.fileChooserAnswered }
            assertNull("cancel must answer with null, not an empty array", AppStatus.fileChooserUris)
        }
    }

    private fun clipOf(vararg uris: Uri): Intent {
        val clip = ClipData.newRawUri("picked", uris.first())
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        return Intent().apply { clipData = clip }
    }

    /**
     * Launches the fixture page, taps the file input, stubs the picker result and hands the launched
     * chooser intent to [block] while the activity is still alive.
     */
    private fun withPicker(
        multiple: Boolean,
        accept: String,
        result: Intent? = null,
        block: (Intent) -> Unit,
    ) {
        val fake = FakeServer().also {
            it.pageHtml = FakeServer.filePickerPage(multiple, accept)
            it.start()
            server = it
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + "/")
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            awaitCondition("fixture page did not load") { AppStatus.web == WebStatus.Loaded }
            intending(hasAction(Intent.ACTION_CHOOSER)).respondWith(
                ActivityResult(if (result == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, result),
            )
            tapFileInput()
            awaitCondition("no file chooser was launched") {
                Intents.getIntents().any { it.action == Intent.ACTION_CHOOSER }
            }
            intended(hasAction(Intent.ACTION_CHOOSER))
            block(Intents.getIntents().first { it.action == Intent.ACTION_CHOOSER })
        }
    }

    @Suppress("DEPRECATION")
    private fun innerIntent(chooser: Intent): Intent {
        val inner = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull("the chooser carried no EXTRA_INTENT", inner)
        return inner!!
    }

    private fun tapFileInput() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val label = device.wait(Until.findObject(By.text(FakeServer.FILE_PICKER_LABEL)), 10_000)
        if (label != null) {
            val bounds = label.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        } else {
            // The accessibility tree does not always expose WebView text; the label fills the top
            // of the page, so a tap there hits the same element.
            Log.w("OpenHandsWebDiag", "file input label not in the accessibility tree, tapping by position")
            device.click(device.displayWidth / 2, device.displayHeight / 3)
        }
    }

    private fun awaitUris(expected: Int): List<String> {
        awaitCondition("the WebView callback did not receive $expected URI(s)") {
            AppStatus.fileChooserAnswered && AppStatus.fileChooserUris?.size == expected
        }
        return AppStatus.fileChooserUris.orEmpty()
    }

    private fun awaitCondition(reason: String, timeoutMs: Long = 20_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(100L)
        }
        fail("Timeout after ${timeoutMs}ms: $reason (${AppStatus.describe()})")
    }
}
