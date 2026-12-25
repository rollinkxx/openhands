package dev.openhands.mobile

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The end-to-end probe: two real images in MediaStore, the real DocumentsUI picker, two URIs back
 * in the WebView. Excluded from the CI gate because DocumentsUI differs per device and locale; run
 * it on demand with `-Pandroid.testInstrumentationRunnerArguments.annotation=dev.openhands.mobile.ManualPicker`.
 */
@ManualPicker
@RunWith(AndroidJUnit4::class)
class FileChooserPickerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private var server: FakeServer? = null
    private val pushed = mutableListOf<Uri>()

    @Before
    fun setUp() {
        AppStatus.reset()
    }

    @After
    fun tearDown() {
        server?.close()
        pushed.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
        AppStatus.reset()
    }

    @Test
    fun pickingTwoImagesFromTheSystemPickerSendsTwoUris() {
        pushImage("openhands-first", Color.RED)
        pushImage("openhands-second", Color.BLUE)

        val fake = FakeServer().also {
            it.pageHtml = FakeServer.filePickerPage(multiple = true, accept = "image/*")
            it.start()
            server = it
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(AppConfig.EXTRA_API_BASE, fake.baseUrl)
            putExtra(AppConfig.EXTRA_WEB_URL, fake.baseUrl + "/")
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            awaitCondition("fixture page did not load") { AppStatus.web == WebStatus.Loaded }
            tapFileInput()

            assertNotNull(
                "the system picker never opened",
                device.wait(Until.hasObject(By.pkg(DOCUMENTS_UI)), 15_000),
            )
            Log.i(TAG, "picker opened: ${device.currentPackageName}")

            selectImage("openhands-first")
            selectImage("openhands-second")
            confirmSelection()

            awaitCondition("the WebView callback did not receive two URIs") {
                AppStatus.fileChooserAnswered && AppStatus.fileChooserUris?.size == 2
            }
            val received = AppStatus.fileChooserUris.orEmpty()
            Log.i(TAG, "picker returned $received")
            assertEquals(2, received.size)
            received.forEach { assertNotNull("returned URI must be a content URI: $it", Uri.parse(it).authority) }
        }
    }

    private fun pushImage(name: String, color: Int) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES)
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("could not create a MediaStore entry for $name", uri)
        context.contentResolver.openOutputStream(uri!!)!!.use { out ->
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(color)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
        }
        pushed += uri
        Log.i(TAG, "pushed $name as $uri")
    }

    private fun tapFileInput() {
        val label = device.wait(Until.findObject(By.text(FakeServer.FILE_PICKER_LABEL)), 10_000)
        if (label != null) {
            device.click(label.visibleBounds.centerX(), label.visibleBounds.centerY())
        } else {
            Log.w(TAG, "label not in the accessibility tree, tapping by position")
            device.click(device.displayWidth / 2, device.displayHeight / 3)
        }
    }

    private fun selectImage(name: String) {
        val node = device.wait(Until.findObject(By.textContains(name)), 10_000)
        if (node == null) {
            Log.w(TAG, "$name not on screen; opening the Images root")
            openImagesRoot()
        }
        val target = device.wait(Until.findObject(By.textContains(name)), 10_000)
        assertNotNull("$name is not visible in the picker", target)
        val bounds = target!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Log.i(TAG, "tapped $name at ${bounds.centerX()},${bounds.centerY()}")
        SystemClock.sleep(500)
    }

    private fun openImagesRoot() {
        val drawer = device.findObject(By.descContains("Show roots"))
            ?: device.findObject(By.descContains("Open navigation drawer"))
        if (drawer != null) {
            drawer.click()
            SystemClock.sleep(500)
            clickAny("Images", "Gambar")
            SystemClock.sleep(1000)
        }
    }

    private fun confirmSelection() {
        if (!clickAny("Open", "Add", "Select", "Done", "Buka", "Tambahkan", "Pilih")) {
            fail("no confirm button in the picker; screen: ${device.currentPackageName}")
        }
    }

    private fun clickAny(vararg labels: String): Boolean {
        for (label in labels) {
            val node: UiObject2? = device.findObject(By.text(label))
            if (node != null) {
                node.click()
                Log.i(TAG, "clicked '$label'")
                return true
            }
        }
        return false
    }

    private fun awaitCondition(reason: String, timeoutMs: Long = 30_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (predicate()) return
            SystemClock.sleep(200)
        }
        fail("Timeout after ${timeoutMs}ms: $reason (${AppStatus.describe()})")
    }

    private companion object {
        const val TAG = "OpenHandsWebDiag"
        const val DOCUMENTS_UI = "com.android.documentsui"
    }
}
