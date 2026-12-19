package com.deskone.ui.components

import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.deskone.AppGraph
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/** 只提示默认网络的实际变化，短暂的 Wi-Fi 与移动网络切换不弹提示。 */
@Composable
internal fun NetworkFeedback(graph: AppGraph) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context, graph) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return@LaunchedEffect
        var previous = manager.activeNetwork != null
        callbackFlow {
            val listener = object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) { trySend(false) }
                override fun onAvailable(network: Network) { trySend(true) }
            }
            if (runCatching { manager.registerDefaultNetworkCallback(listener) }.isFailure) {
                close()
                return@callbackFlow
            }
            awaitClose { manager.unregisterNetworkCallback(listener) }
        }.distinctUntilChanged().collectLatest { connected ->
            if (!connected) delay(900)
            if (previous != connected && (manager.activeNetwork != null) == connected) {
                graph.shell.showToast(if (connected) "网络已恢复" else "网络连接已断开")
                previous = connected
            }
        }
    }
}
