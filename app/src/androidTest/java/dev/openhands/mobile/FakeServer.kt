package dev.openhands.mobile

import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal HTTP/1.1 server on the loopback interface so instrumentation tests never
 * touch the real network.
 */
class FakeServer : Closeable {

    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val pool = Executors.newCachedThreadPool { task ->
        // Daemon threads: a handler still blocked on a socket must never keep the test process up.
        Thread(task, "FakeServer").apply { isDaemon = true }
    }
    private val closed = AtomicBoolean(false)
    private val started = AtomicBoolean(false)

    val port: Int get() = server.localPort
    val baseUrl: String get() = "http://127.0.0.1:$port"

    @Volatile var pageStatus: Int = 200
    @Volatile var pageHtml: String = DEFAULT_PAGE

    /** Milliseconds to wait after the headers before the body is written. */
    @Volatile var bodyDelayMs: Long = 0

    val requestPaths = CopyOnWriteArrayList<String>()

    /** One entry per request, with the Cookie header the client sent (null when absent). */
    data class RecordedRequest(val path: String, val cookie: String?)

    val requests = CopyOnWriteArrayList<RecordedRequest>()

    fun start() {
        if (closed.get() || !started.compareAndSet(false, true)) return
        pool.execute { acceptLoop() }
    }

    private fun acceptLoop() {
        while (!closed.get()) {
            val socket = try {
                server.accept()
            } catch (e: Exception) {
                break
            }
            try {
                pool.execute { handle(socket) }
            } catch (e: RejectedExecutionException) {
                // close() won the race with this connection. Dropping it is fine; letting the
                // rejection escape would kill the instrumented process.
                runCatching { socket.close() }
            }
        }
    }

    fun hasServed(pathPrefix: String): Boolean = requestPaths.any { it.startsWith(pathPrefix) }

    private fun handle(socket: Socket) {
        // The WebView aborts requests on reload or navigation and closes the socket early, and an
        // uncaught exception in a pool thread would kill the instrumented process.
        runCatching { serve(socket) }
        runCatching { socket.close() }
    }

    private fun serve(socket: Socket) {
        socket.use {
            val reader = BufferedReader(InputStreamReader(it.getInputStream(), Charsets.US_ASCII))
            val requestLine = reader.readLine() ?: return
            val path = requestLine.split(' ').getOrElse(1) { "/" }
            requestPaths += path
            var cookie: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Cookie:", ignoreCase = true)) {
                    cookie = line.substringAfter(':').trim()
                }
            }
            requests += RecordedRequest(path, cookie)

            val (status, body, contentType) = when {
                pageStatus == 200 -> Triple("200 OK", pageHtml, "text/html; charset=utf-8")
                else -> Triple("$pageStatus Error", "<html><body>error</body></html>", "text/html; charset=utf-8")
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            // no-store keeps every load on the wire, so a reload is always observable here.
            val header = "HTTP/1.1 $status\r\n" +
                "Content-Type: $contentType\r\n" +
                "Cache-Control: no-store\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            it.getOutputStream().apply {
                write(header.toByteArray(Charsets.US_ASCII))
                flush()
                // A slow body keeps the page in the Loading state long enough for a test to
                // background the activity mid-load.
                if (bodyDelayMs > 0) Thread.sleep(bodyDelayMs)
                write(bytes)
                flush()
            }
        }
    }

    /**
     * Idempotent. The socket goes first so a blocked `accept()` returns, then the pool stops
     * taking work and gets a moment to finish the handlers that are already running.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { server.close() }
        pool.shutdownNow()
        runCatching { pool.awaitTermination(CLOSE_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
    }

    companion object {
        private const val CLOSE_TIMEOUT_MS = 500L

        /**
         * The site scrolls inside page containers, so the WebView's own scrollY stays 0 while a
         * conversation is scrolled. This page reproduces that shape.
         */
        const val DEEP_SCROLL_PAGE =
            "<!doctype html><html><head><title>Dalam</title><style>" +
                "html,body{margin:0;height:100%;overflow:hidden}" +
                "#wrapper{height:100%;overflow:auto}" +
                "#inner{height:3000px;background:linear-gradient(#ffffff,#000000)}" +
                "</style></head><body><div id=\"wrapper\"><div id=\"inner\">" +
                "<h1>Percakapan lama</h1></div></div></body></html>"

        /**
         * A conversation-shaped page: heading, paragraphs and cards. A page with a single heading
         * leaves more than 90% of the frame in one colour, which the screenshot gate rejects as
         * uniform, so the fixtures carry real content.
         */
        const val DARK_PAGE =
            "<!doctype html><html><head><title>Gelap</title><style>" +
                "body{margin:0;background:#181818;color:#eee;font:16px/1.5 sans-serif}" +
                "main{padding:16px}h1{font-size:20px;margin:0 0 12px}p{margin:0 0 12px}" +
                ".card{background:#232323;border:1px solid #3a3a3a;border-radius:12px;" +
                "padding:12px;margin-bottom:12px}" +
                "</style></head><body><main><h1>Percakapan gelap</h1>" +
                "<p>Pesan pertama dari pengguna.</p>" +
                "<div class=\"card\">Balasan asisten dengan latar kartu.</div>" +
                "<div class=\"card\">Balasan kedua yang lebih panjang, supaya kartu " +
                "menutupi lebih banyak tinggi layar.</div></main></body></html>"

        const val LIGHT_PAGE =
            "<!doctype html><html><head><title>Terang</title><style>" +
                "body{margin:0;background:#f5f5f5;color:#111;font:16px/1.5 sans-serif}" +
                "main{padding:16px}h1{font-size:20px;margin:0 0 12px}p{margin:0 0 12px}" +
                ".card{background:#ffffff;border:1px solid #d0d0d0;border-radius:12px;" +
                "padding:12px;margin-bottom:12px}" +
                "</style></head><body><main><h1>Percakapan terang</h1>" +
                "<p>Pesan pertama dari pengguna.</p>" +
                "<div class=\"card\">Balasan asisten dengan latar kartu.</div>" +
                "<div class=\"card\">Balasan kedua yang lebih panjang, supaya kartu " +
                "menutupi lebih banyak tinggi layar.</div></main></body></html>"

        /** Text of the tap target on [filePickerPage]; the tests find it through accessibility. */
        const val FILE_PICKER_LABEL = "Pilih berkas uji"

        /**
         * A page with a file input the tests can tap. The label is a full-width block, so a tap
         * anywhere in it activates the hidden input and the WebView asks for a file chooser.
         */
        fun filePickerPage(multiple: Boolean, accept: String): String =
            "<!doctype html><html><head><title>Pilih</title><style>" +
                "body{margin:0;font:16px/1.5 sans-serif;background:#f5f5f5;color:#111}" +
                "label{display:block;height:320px;padding:24px;background:#dbeafe;font-size:20px}" +
                "</style></head><body><label for=\"pick\">$FILE_PICKER_LABEL</label>" +
                "<input type=\"file\" id=\"pick\" accept=\"$accept\"" +
                (if (multiple) " multiple" else "") + " hidden></body></html>"

        /**
         * A page shaped like the site: the conversation name lives in one element, and the full
         * name is in its title attribute.
         */
        fun conversationPage(title: String?, text: String): String =
            "<!doctype html><html><head><title>Percakapan</title><style>" +
                "body{margin:0;background:#f5f5f5;color:#111;font:16px/1.5 sans-serif}" +
                "main{padding:16px}h1{font-size:20px;margin:0 0 12px}p{margin:0 0 12px}" +
                ".card{background:#fff;border:1px solid #d0d0d0;border-radius:12px;" +
                "padding:12px;margin-bottom:12px}" +
                "</style></head><body><main><h1 data-testid=\"conversation-name-title\"" +
                (if (title != null) " title=\"$title\"" else "") + ">$text</h1>" +
                "<p>Pesan pertama dari pengguna.</p>" +
                "<div class=\"card\">Balasan asisten dengan latar kartu.</div>" +
                "<div class=\"card\">Balasan kedua yang lebih panjang, supaya kartu " +
                "menutupi lebih banyak tinggi layar.</div></main></body></html>"

        const val DEFAULT_PAGE =
            "<!doctype html><html><head><title>Uji</title></head>" +
                "<body><h1 id=\"page-title\">Halaman uji lokal</h1></body></html>"
    }
}
