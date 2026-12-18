package com.deskone.dsh

import org.json.JSONObject

open class DshException(message: String, cause: Throwable? = null) : Exception(message, cause)

class DshRemoteException(
    val code: String,
    message: String,
    val details: JSONObject = JSONObject(),
) : DshException(message) {
    val isGatewayError: Boolean get() = code.startsWith("gateway/")

    override fun toString(): String = "DshRemoteException($code): ${message ?: ""}"

    companion object {
        fun fromJson(value: Any?): DshRemoteException {
            val map = value as? JSONObject ?: JSONObject()
            return DshRemoteException(
                code = map.optString("code").ifEmpty { "unknown" },
                message = map.optString("message").ifEmpty { "Host returned an error without a message" },
                details = map.optJSONObject("details") ?: JSONObject(),
            )
        }
    }
}

class DshHttpException(
    val statusCode: Int,
    message: String,
    val body: String = "",
) : DshException(message) {
    val isUnauthorized: Boolean get() = statusCode == 401
    val isForbidden: Boolean get() = statusCode == 403
}

class DshTransportException(message: String, cause: Throwable? = null) : DshException(message, cause)
class DshProtocolException(message: String) : DshException(message)
class DshCarrierLostException(message: String, cause: Throwable? = null) : DshException(message, cause)
class DshCarrierRefusedException(val code: String, message: String) : DshException(message)
class DshClosedException(message: String = "closed") : DshException(message)
