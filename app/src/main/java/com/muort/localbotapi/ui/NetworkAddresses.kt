package com.muort.localbotapi.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.net.Inet4Address

object NetworkAddresses {
    fun wifiIpv4(context: Context): String? {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val wifi = manager.allNetworks.firstOrNull { network ->
            val capabilities = manager.getNetworkCapabilities(network)
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN).not()
        } ?: return null
        val link = manager.getLinkProperties(wifi) ?: return null
        return ipv4From(link)
    }

    private fun ipv4From(link: LinkProperties): String? {
        return link.linkAddresses
            .map { it.address }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }
            ?.hostAddress
    }
}

@Composable
fun rememberWifiIpv4(): String? {
    val context = LocalContext.current
    var address by remember { mutableStateOf(NetworkAddresses.wifiIpv4(context)) }

    DisposableEffect(context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val refresh = Runnable { address = NetworkAddresses.wifiIpv4(context) }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                main.post(refresh)
            }

            override fun onLost(network: Network) {
                main.post(refresh)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities
            ) {
                main.post(refresh)
            }
        }
        val registered = runCatching {
            manager?.registerDefaultNetworkCallback(callback)
        }.isSuccess
        onDispose {
            if (registered) {
                runCatching { manager?.unregisterNetworkCallback(callback) }
            }
        }
    }
    return address
}
