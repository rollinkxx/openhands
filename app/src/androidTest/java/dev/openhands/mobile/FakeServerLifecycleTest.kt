package dev.openhands.mobile

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `close()` runs in `tearDown` while the WebView may still be connecting, and an exception that
 * escapes a pool thread kills the whole instrumentation process. These tests hold that race open
 * on purpose: close during a request, close twice, and close while connections keep arriving.
 */
@RunWith(AndroidJUnit4::class)
class FakeServerLifecycleTest {

    @Test
    fun servesARequestBeforeClose() {
        val server = FakeServer()
        server.start()
        val response = Socket("127.0.0.1", server.port).use { socket ->
            socket.getOutputStream().apply {
                write("GET /ok HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                flush()
            }
            socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        }
        server.close()
        assertTrue("response should carry the fixture page", response.contains("Halaman uji lokal"))
        assertTrue("server never recorded /ok", server.hasServed("/ok"))
    }

    @Test
    fun closeWhileARequestIsInFlightDoesNotThrow() {
        val server = FakeServer()
        server.start()
        Socket("127.0.0.1", server.port).use { socket ->
            // A request line without the blank line that ends the headers: the handler is blocked
            // reading, which is the state a WebView leaves behind when it aborts a load.
            socket.getOutputStream().apply {
                write("GET /in-flight HTTP/1.1\r\nHost: 127.0.0.1\r\n".toByteArray())
                flush()
            }
            awaitServed(server, "/in-flight")
            server.close()
            server.close()
        }
        // An uncaught exception on a pool thread would kill the process before this point.
        Thread.sleep(SETTLE_MS)
        assertTrue("server should refuse connections after close", connectionRefused(server))
    }

    /**
     * The accept loop is between `accept()` and handing the socket to the pool when `close()` lands,
     * which is the window that killed the offline job. The default handler is swapped for the
     * duration so an escape fails this test with the stack trace instead of killing the process.
     */
    @Test
    fun noExceptionEscapesWhenClosingUnderLoad() {
        val escaped = AtomicReference<Throwable>()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> escaped.compareAndSet(null, error) }
        try {
            repeat(ROUNDS) {
                val server = FakeServer()
                server.start()
                val stop = AtomicBoolean(false)
                val connector = Thread { hammer(server, stop) }.apply { isDaemon = true }
                connector.start()
                Thread.sleep(SETTLE_MS / 10)
                server.close()
                Thread.sleep(SETTLE_MS / 15)
                stop.set(true)
                connector.join(TimeUnit.SECONDS.toMillis(2))
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
        assertNull("an exception escaped a FakeServer thread: ${escaped.get()}", escaped.get())
    }

    private fun hammer(server: FakeServer, stop: AtomicBoolean) {
        while (!stop.get()) {
            try {
                Socket("127.0.0.1", server.port).use { socket ->
                    socket.getOutputStream().apply {
                        write("GET /race HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                        flush()
                    }
                }
            } catch (e: IOException) {
                // Expected once the server is closing or closed.
            }
        }
    }

    private fun connectionRefused(server: FakeServer): Boolean =
        runCatching { Socket("127.0.0.1", server.port).close() }.isFailure

    private fun awaitServed(server: FakeServer, path: String) {
        val deadline = SystemClock.uptimeMillis() + TimeUnit.SECONDS.toMillis(5)
        while (SystemClock.uptimeMillis() < deadline) {
            if (server.hasServed(path)) return
            Thread.sleep(20)
        }
        fail("server never saw $path")
    }

    private companion object {
        const val SETTLE_MS = 300L
        const val ROUNDS = 20
    }
}
