package com.musicplayer.android.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

interface ConnectivityObserver {
    val isOnline: Flow<Boolean>
}

class NetworkConnectivityObserver(
    private val context: Context
) : ConnectivityObserver {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    override val isOnline: Flow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(hasValidatedInternet(network) || isCurrentlyConnected())
            }

            override fun onLost(network: Network) {
                val active = runCatching { connectivityManager.activeNetwork }.getOrNull()
                if (active == null || active == network) {
                    trySend(false)
                } else {
                    trySend(isCurrentlyConnected())
                }
            }

            override fun onUnavailable() {
                trySend(false)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities
            ) {
                val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                trySend(hasInternet)
            }
        }

        // Send initial state immediately
        trySend(isCurrentlyConnected())

        val registered = try {
            connectivityManager.registerDefaultNetworkCallback(callback)
            true
        } catch (_: Exception) {
            trySend(isCurrentlyConnected())
            false
        }

        awaitClose {
            if (registered) {
                try {
                    connectivityManager.unregisterNetworkCallback(callback)
                } catch (_: Exception) {
                    // Ignore if already unregistered or system service disconnected
                }
            }
        }
    }.distinctUntilChanged()

    fun observe(): Flow<Boolean> = isOnline

    private fun hasValidatedInternet(network: Network): Boolean {
        val capabilities = runCatching { connectivityManager.getNetworkCapabilities(network) }.getOrNull() ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun isCurrentlyConnected(): Boolean {
        val activeNetwork = runCatching { connectivityManager.activeNetwork }.getOrNull() ?: return false
        return hasValidatedInternet(activeNetwork)
    }
}
