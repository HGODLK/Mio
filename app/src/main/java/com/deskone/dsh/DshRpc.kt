package com.deskone.dsh

import org.json.JSONObject
import java.util.UUID

sealed class RpcResult {
    data class Ok(val value: Any?) : RpcResult()
    data class Error(val error: DshRemoteException) : RpcResult()
}

interface DshRpcCaller {
    suspend fun call(endpoint: String, args: JSONObject = JSONObject(), timeoutMs: Long? = DshRpc.DEFAULT_TIMEOUT_MS): Any?
    suspend fun callResult(endpoint: String, args: JSONObject = JSONObject(), timeoutMs: Long? = DshRpc.DEFAULT_TIMEOUT_MS): RpcResult
}

/** 一元 RPC 的 HTTP 信封：POST /api/<endpoint> + client-request。 */
class DshRpc(private val connection: DshConnection) : DshRpcCaller {
    override suspend fun call(endpoint: String, args: JSONObject, timeoutMs: Long?): Any? {
        return when (val result = callResult(endpoint, args, timeoutMs)) {
            is RpcResult.Ok -> result.value
            is RpcResult.Error -> throw result.error
        }
    }

    suspend fun callObject(endpoint: String, args: JSONObject = JSONObject(), timeoutMs: Long? = DEFAULT_TIMEOUT_MS): JSONObject =
        call(endpoint, args, timeoutMs) as? JSONObject ?: throw DshProtocolException("$endpoint: expected object result")

    suspend fun callArray(endpoint: String, args: JSONObject = JSONObject(), timeoutMs: Long? = DEFAULT_TIMEOUT_MS): org.json.JSONArray =
        call(endpoint, args, timeoutMs) as? org.json.JSONArray ?: throw DshProtocolException("$endpoint: expected array result")

    override suspend fun callResult(endpoint: String, args: JSONObject, timeoutMs: Long?): RpcResult {
        checkRemoteEndpoint(endpoint)
        val rpcId = UUID.randomUUID().toString()
        val envelope = JSONObject()
            .put("type", "client-request")
            .put("rpcId", rpcId)
            .put("method", endpoint)
            .put("payload", JSONObject().put("args", args))
        val response = connection.postJsonWithRelogin(endpoint, envelope, timeoutMs)
        if (response.statusCode != 200) {
            throw DshHttpException(
                response.statusCode,
                httpRpcStatusMessage(response.statusCode, endpoint),
                response.body,
            )
        }
        val contentType = response.contentType.orEmpty()
        val decoded = if (contentType.startsWith("multipart/form-data", ignoreCase = true)) {
            decodeJsonPart(response.body, contentType)
        } else {
            parseJsonObject(response.body, "$endpoint: invalid JSON response")
        }
        return readRpcEnvelope(decoded, rpcId, endpoint)
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 120_000L
        private val SEGMENT = Regex("^[A-Za-z0-9_$.-]+$")

        fun checkRemoteEndpoint(endpoint: String) {
            val segments = endpoint.split('/')
            require(segments.isNotEmpty() && segments.none { it.isEmpty() || it == "." || it == ".." || !SEGMENT.matches(it) }) {
                "invalid Remote endpoint"
            }
        }

        fun readRpcEnvelope(decoded: JSONObject?, rpcId: String, endpoint: String): RpcResult {
            if (decoded == null || decoded.optString("type") != "server-response") {
                throw DshProtocolException("$endpoint: invalid server-response envelope")
            }
            val echoed = decoded.optString("rpcId")
            val result = decoded.optJSONObject("result")
                ?: throw DshProtocolException("$endpoint: server-response without result")
            return when (result.opt("ok")) {
                true -> {
                    if (echoed != rpcId) {
                        throw DshProtocolException("$endpoint: rpcId mismatch (sent $rpcId, got $echoed)")
                    }
                    RpcResult.Ok(result.opt("value").let { if (it == JSONObject.NULL) null else it })
                }
                false -> RpcResult.Error(DshRemoteException.fromJson(result.opt("error")))
                else -> throw DshProtocolException("$endpoint: result is neither ok nor error")
            }
        }

        fun httpRpcStatusMessage(status: Int, endpoint: String): String = when (status) {
            401 -> "not authenticated for $endpoint (missing/expired cookie or Host mismatch); log in again"
            403 -> "request to $endpoint refused by the Host/Origin trust fence"
            404 -> "endpoint $endpoint is not served by this Host"
            415 -> "Host rejected the content type for $endpoint"
            else -> "HTTP $status from $endpoint"
        }

        private fun parseJsonObject(text: String, error: String): JSONObject =
            runCatching { JSONObject(text) }.getOrElse { throw DshProtocolException(error) }

        /** 第一版只需取出 multipart 中的 JSON 部分。 */
        internal fun decodeJsonPart(body: String, contentType: String): JSONObject {
            val boundary = contentType.substringAfter("boundary=", "").trim().trim('"').substringBefore(';')
            if (boundary.isBlank()) throw DshProtocolException("multipart result without a boundary")
            for (part in body.split("--$boundary")) {
                val split = part.indexOf("\r\n\r\n")
                if (split < 0) continue
                val content = part.substring(split + 4).trimEnd('\r', '\n')
                if (content.startsWith("{")) return parseJsonObject(content, "multipart result has no JSON object")
            }
            throw DshProtocolException("multipart result has no JSON part")
        }
    }
}
