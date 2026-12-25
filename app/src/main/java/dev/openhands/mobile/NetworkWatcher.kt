package dev.openhands.mobile

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

/**
 * Reports when a default network becomes available again. Registration is best effort: a device
 * without the permission or service simply never fires the callback.
 */
class NetworkWatcher(context: Context, private val onAvailable: () -> Unit) {

    private val manager = context.applicationContext
        .getSystemService(ConnectivityManager::class.java)

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            onAvailable()
        }
    }

    private var registered = false

    fun start() {
        if (registered) return
        registered = runCatching { manager?.registerDefaultNetworkCallback(callback) }.isSuccess
    }

    fun stop() {
        if (!registered) return
        runCatching { manager?.unregisterNetworkCallback(callback) }
        registered = false
    }
}
