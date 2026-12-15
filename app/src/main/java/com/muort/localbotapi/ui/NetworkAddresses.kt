package com.muort.localbotapi.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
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

private fun ipv4From(link: LinkProperties): String? =
    link.linkAddresses
        .map { it.address }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { !it.isLoopbackAddress }
        ?.hostAddress

/**
 * 跟踪 Wi-Fi 的 IPv4 地址。
 *
 * 不再用 `ConnectivityManager.allNetworks`（API 31 起废弃），改成按
 * `TRANSPORT_WIFI` 注册 NetworkCallback，从 `onLinkPropertiesChanged` 里取地址；
 * 多条 Wi-Fi（比如热点并存）时取第一条有 IPv4 的。
 */
@Composable
fun rememberWifiIpv4(): String? {
    val context = LocalContext.current
    var address by remember { mutableStateOf<String?>(null) }

    DisposableEffect(context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val addresses = LinkedHashMap<Network, String?>()

        fun publish() {
            address = addresses.values.firstOrNull { !it.isNullOrEmpty() }
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                main.post { publish() }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                val ip = ipv4From(linkProperties)
                main.post {
                    addresses[network] = ip
                    publish()
                }
            }

            override fun onLost(network: Network) {
                main.post {
                    addresses.remove(network)
                    publish()
                }
            }
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()

        val registered = runCatching {
            manager?.registerNetworkCallback(request, callback)
        }.isSuccess

        onDispose {
            if (registered) {
                runCatching { manager?.unregisterNetworkCallback(callback) }
            }
        }
    }
    return address
}