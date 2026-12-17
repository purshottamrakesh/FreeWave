package com.freewave.app.playback.source

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.annotation.VisibleForTesting
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Observes OS default network transitions (`Wi-Fi <-> 5G/LTE`) via [ConnectivityManager]
 * and immediately evicts half-open pooled sockets + IP-bound YTM URL caches so streaming
 * and downloads resume cleanly at full bandwidth without getting stuck.
 */
@Singleton
class NetworkResilienceMonitor @Inject constructor(
    @ApplicationContext context: Context,
    private val okHttpClient: OkHttpClient,
    private val ytmStreamProvider: YtmStreamProvider,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _isNetworkAvailable = MutableStateFlow(computeInitialConnected())
    val isNetworkAvailable: StateFlow<Boolean> = _isNetworkAvailable.asStateFlow()

    private val _isUnmeteredNetwork = MutableStateFlow(computeInitialUnmetered())
    val isUnmeteredNetwork: StateFlow<Boolean> = _isUnmeteredNetwork.asStateFlow()

    private val _networkEpoch = MutableStateFlow(0L)
    val networkEpoch: StateFlow<Long> = _networkEpoch.asStateFlow()

    @Volatile
    private var lastNetworkHandle: Long? = null

    init {
        registerCallback()
    }

    fun onHttpAuthOrSocketStale(uri: String) {
        scope.launch {
            okHttpClient.connectionPool.evictAll()
            if (uri.startsWith("ytm://")) {
                ytmStreamProvider.invalidate(uri.removePrefix("ytm://").substringBefore('?'))
            } else {
                ytmStreamProvider.clearAllCached()
            }
        }
    }

    private fun computeInitialConnected(): Boolean {
        val cm = connectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun computeInitialUnmetered(): Boolean {
        val cm = connectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun registerCallback() {
        val cm = connectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val handle = runCatching { network.networkHandle }.getOrNull()
                        val switchedInterface = lastNetworkHandle != null && handle != lastNetworkHandle
                        lastNetworkHandle = handle
                        _isNetworkAvailable.value = true
                        _isUnmeteredNetwork.value = runCatching {
                            cm.getNetworkCapabilities(network)
                                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
                        }.getOrDefault(false)
                        if (switchedInterface) {
                            resetNetworkStateAsync()
                        }
                        _networkEpoch.update { it + 1L }
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) {
                        val hasInternet =
                            networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        _isNetworkAvailable.value = hasInternet
                        _isUnmeteredNetwork.value = hasInternet &&
                            networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    }

                    override fun onLost(network: Network) {
                        val active = cm.activeNetwork
                        val activeCaps = active?.let { cm.getNetworkCapabilities(it) }
                        val stillConnected = activeCaps
                            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                        _isNetworkAvailable.value = stillConnected
                        _isUnmeteredNetwork.value = activeCaps != null &&
                            stillConnected &&
                            activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                        if (!stillConnected) {
                            resetNetworkStateAsync()
                        }
                    }
                },
            )
        }
    }

    private fun resetNetworkStateAsync() {
        scope.launch {
            runCatching { okHttpClient.connectionPool.evictAll() }
            ytmStreamProvider.clearAllCached()
        }
    }

    @VisibleForTesting
    fun overrideConnectivityForTest(available: Boolean, unmetered: Boolean) {
        _isNetworkAvailable.value = available
        _isUnmeteredNetwork.value = available && unmetered
    }
}
