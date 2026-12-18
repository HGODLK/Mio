// Modified for DeskOne: 独立 agent-host 只需要带 Bearer 的连接和 AgentChannel。
package com.deskone.dsh

import kotlinx.coroutines.CoroutineScope

/** 一个 agent-host 的连接入口。旧的 DSH RPC / Mux / 会话跟随已从这里移除。 */
class DshClient(val connection: DshConnection) {
    fun close() = connection.close()

    companion object {
        fun create(
            baseUrl: String,
            token: String,
            hostHeader: String? = null,
            client: okhttp3.OkHttpClient = DshConnection.defaultClient(),
            scope: CoroutineScope? = null,
        ): DshClient = DshClient(DshConnection(baseUrl, hostHeader, client, token))
    }
}