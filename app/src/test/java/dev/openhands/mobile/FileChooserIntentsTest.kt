package dev.openhands.mobile

import android.webkit.WebChromeClient.FileChooserParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileChooserIntentsTest {

    @Test
    fun multipleModeAsksForMultipleFiles() {
        val request = FileChooserIntents.build(FileChooserParams.MODE_OPEN_MULTIPLE, arrayOf("image/*"))
        assertTrue("MODE_OPEN_MULTIPLE must allow several files", request.multiple)
    }

    @Test
    fun singleModeAsksForOneFile() {
        val request = FileChooserIntents.build(FileChooserParams.MODE_OPEN, arrayOf("image/*"))
        assertFalse("MODE_OPEN must not allow several files", request.multiple)
    }

    @Test
    fun emptyAcceptTypesFallsBackToAnyType() {
        val request = FileChooserIntents.build(FileChooserParams.MODE_OPEN, arrayOf())
        assertEquals("*/*", request.type)
        assertNull("no filter means no EXTRA_MIME_TYPES", request.mimeTypes)
    }

    @Test
    fun nullAcceptTypesFallsBackToAnyType() {
        val request = FileChooserIntents.build(FileChooserParams.MODE_OPEN, null)
        assertEquals("*/*", request.type)
        assertNull(request.mimeTypes)
    }

    @Test
    fun oneFamilyCollapsesToThatFamily() {
        val request = FileChooserIntents.build(
            FileChooserParams.MODE_OPEN_MULTIPLE,
            arrayOf("image/png", "image/jpeg"),
        )
        assertEquals("image/*", request.type)
        assertNull("one family needs no EXTRA_MIME_TYPES", request.mimeTypes)
    }

    @Test
    fun mixedFamiliesKeepTheList() {
        val request = FileChooserIntents.build(
            FileChooserParams.MODE_OPEN_MULTIPLE,
            arrayOf("image/*", "application/pdf"),
        )
        assertEquals("*/*", request.type)
        assertEquals(listOf("image/*", "application/pdf"), request.mimeTypes)
    }

    @Test
    fun wildcardWinsOverEverythingElse() {
        val request = FileChooserIntents.build(
            FileChooserParams.MODE_OPEN,
            arrayOf("*/*", "image/*"),
        )
        assertEquals("*/*", request.type)
        assertNull(request.mimeTypes)
    }

    @Test
    fun blankEntriesAreIgnored() {
        val request = FileChooserIntents.build(FileChooserParams.MODE_OPEN, arrayOf("", "image/png", " "))
        assertEquals("image/*", request.type)
        assertNull(request.mimeTypes)
    }
}
