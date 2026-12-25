package dev.openhands.mobile

import android.content.Intent
import android.webkit.WebChromeClient.FileChooserParams

/**
 * What the page asked the picker for, in the terms the intent needs. Kept apart from [Intent] so
 * the rules can be unit tested on the JVM, where Android classes are stubs.
 */
class FileChooserRequest(val multiple: Boolean, val type: String, val mimeTypes: List<String>?)

/**
 * Turns a WebView file chooser request into a picker intent.
 *
 * The picker only offers multi-select when the page asked for it, and the MIME filter follows what
 * the page accepts: one family collapses to that family, a mix keeps the list, and anything
 * unconstrained falls back to any type.
 */
object FileChooserIntents {

    fun build(mode: Int, acceptTypes: Array<String>?): FileChooserRequest {
        val types = acceptTypes.orEmpty().filter { it.isNotBlank() }
        val families = types.map(::family).distinct()
        return when {
            types.isEmpty() || types.any { it == "*/*" } ->
                FileChooserRequest(mode == FileChooserParams.MODE_OPEN_MULTIPLE, "*/*", null)
            families.size == 1 ->
                FileChooserRequest(mode == FileChooserParams.MODE_OPEN_MULTIPLE, families.single(), null)
            else ->
                FileChooserRequest(mode == FileChooserParams.MODE_OPEN_MULTIPLE, "*/*", types)
        }
    }

    fun intentFor(request: FileChooserRequest): Intent =
        Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = request.type
            if (request.multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            request.mimeTypes?.let { putExtra(Intent.EXTRA_MIME_TYPES, it.toTypedArray()) }
        }

    /** `image/png` and `image/jpeg` both belong to the image family. */
    private fun family(type: String): String {
        val slash = type.indexOf('/')
        return if (slash <= 0) "*/*" else type.substring(0, slash) + "/*"
    }
}
