package org.traccar.client

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.core.content.getSystemService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

class AndroidNetworkMonitor(
    context: Context,
    scope: CoroutineScope,
) : NetworkMonitor {

    private val connectivityManager: ConnectivityManager =
        checkNotNull(context.applicationContext.getSystemService())
    override val isOnline = MutableStateFlow(currentStatus())
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(
            network: Network,
            capabilities: NetworkCapabilities,
        ) {
            update(capabilities.isUsable())
        }

        override fun onLost(network: Network) {
            update(false)
        }

        override fun onUnavailable() {
            update(false)
        }
    }

    init {
        connectivityManager.registerDefaultNetworkCallback(callback)
        scope.coroutineContext[Job]?.invokeOnCompletion { close() }
    }

    private fun close() {
        connectivityManager.unregisterNetworkCallback(callback)
    }

    private fun update(online: Boolean) {
        if (isOnline.value != online) Log.log("Network ${if (online) "online" else "offline"}")
        isOnline.value = online
    }

    private fun currentStatus(): Boolean =
        connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork)
            ?.isUsable() == true

    private fun NetworkCapabilities.isUsable(): Boolean =
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
