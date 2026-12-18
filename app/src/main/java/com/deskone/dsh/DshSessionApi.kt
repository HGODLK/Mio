package com.deskone.dsh

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.TimeZone
import java.util.UUID

/** DSH 会话、模型、凭据与工作区 API；参数名按 dsh-go 0.3.0-rc.2 的源码。 */
class DshSessionApi(
    private val client: DshClient,
    private val rpc: DshRpcCaller = client.rpc,
    private val mux: DshMux = client.mux,
) {
    suspend fun listSessions(): List<SessionSummary> {
        val value = callObject("session/list", JSONObject().put("_request", JSONObject()))
        return objects(value.optJSONArray("items")).map(SessionSummary::fromJson)
    }

    suspend fun createSession(
        workspaceId: String? = null,
        cwd: String? = null,
        sessionId: String? = null,
        agentPreset: String? = null,
    ): SessionCreated {
        val request = JSONObject()
        if (workspaceId != null) request.put("workspaceId", workspaceId)
        if (cwd != null) request.put("cwd", cwd)
        if (sessionId != null) request.put("sessionId", sessionId)
        if (agentPreset != null) request.put("agentPreset", agentPreset)
        val value = callObject("session/create", JSONObject().put("request", request))
        return SessionCreated(value.optString("sessionId"), value.optString("agentPreset").takeIf { it.isNotEmpty() })
    }

    suspend fun prompt(
        sessionId: String,
        text: String,
        images: List<PromptImage> = emptyList(),
        fileReceiptIds: List<String> = emptyList(),
        requestId: String = UUID.randomUUID().toString(),
        mode: String = "queue",
        timeZone: String? = TimeZone.getDefault().id,
    ): String {
        val content = JSONArray()
        if (text.isNotEmpty()) content.put(JSONObject().put("type", "text").put("text", text))
        images.forEach { content.put(it.toJson()) }
        fileReceiptIds.forEach { content.put(JSONObject().put("type", "file").put("receiptId", it)) }
        if (content.length() == 0) throw IllegalArgumentException("prompt content must not be empty")
        val request = JSONObject()
            .put("requestId", requestId)
            .put("sessionId", sessionId)
            .put("mode", mode)
            .put("content", content)
        if (!timeZone.isNullOrBlank()) request.put("clientTimeZone", timeZone)
        rpc.call("session/prompt", JSONObject().put("request", request))
        return requestId
    }

    suspend fun cancel(sessionId: String) {
        rpc.call("session/cancel", JSONObject().put("request", JSONObject().put("sessionId", sessionId)))
    }

    suspend fun renameSession(sessionId: String, title: String): String {
        val value = callObject("session/rename", JSONObject().put("request", JSONObject().put("sessionId", sessionId).put("title", title)))
        return value.optString("title").ifEmpty { title }
    }

    suspend fun forkSession(sessionId: String, atSeq: Int? = null): String {
        val request = JSONObject().put("sessionId", sessionId)
        if (atSeq != null) request.put("atSeq", atSeq)
        val value = callObject("session/fork", JSONObject().put("request", request))
        return value.optString("sessionId")
    }

    suspend fun archiveSession(sessionId: String, stopActivity: Boolean? = null): List<String> {
        val request = JSONObject().put("sessionId", sessionId)
        if (stopActivity != null) request.put("stopActivity", stopActivity)
        val value = callObject("workspace/archiveSession", JSONObject().put("request", request))
        return strings(value.optJSONArray("archivedSessionIds"))
    }

    suspend fun unarchiveSession(sessionId: String): List<String> {
        val value = callObject("workspace/unarchiveSession", JSONObject().put("request", JSONObject().put("sessionId", sessionId)))
        return strings(value.optJSONArray("archivedSessionIds"))
    }

    suspend fun sessionPage(
        sessionId: String,
        throughSeq: Int,
        beforeSeq: Int? = null,
        maxMessages: Int? = null,
        turnWindow: Pair<Int, Int>? = null,
    ): HistoryPage {
        val request = JSONObject()
            .put("address", JSONObject().put("kind", "session").put("sessionId", sessionId))
            .put("throughSeq", throughSeq)
        if (beforeSeq != null) request.put("beforeSeq", beforeSeq)
        if (maxMessages != null) request.put("maxMessages", maxMessages)
        if (turnWindow != null) request.put("turnWindow", JSONObject().put("minMessages", turnWindow.first).put("minTurns", turnWindow.second))
        val value = callObject("session/page", JSONObject().put("request", request))
        val events = records(value.optJSONArray("records")).map(SessionLogEvent::fromJson)
        return HistoryPage(events, value.optBoolean("hasMore", false))
    }

    suspend fun updateQueue(
        sessionId: String,
        itemId: String,
        editText: String? = null,
        remove: Boolean = false,
        steer: Boolean = false,
    ) {
        val action = when {
            remove -> JSONObject().put("kind", "remove")
            steer -> JSONObject().put("kind", "steer")
            else -> JSONObject().put("kind", "edit")
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", editText.orEmpty())))
        }
        rpc.call("session/updateQueue", JSONObject().put("request", JSONObject()
            .put("sessionId", sessionId).put("itemId", itemId).put("action", action)))
    }

    suspend fun uploadFile(sessionId: String, bytes: ByteArray, name: String? = null): FileReceipt {
        val binary = tryBinaryUpload(sessionId, bytes, name)
        if (binary != null) return binary
        if (bytes.size > MAX_INLINE_UPLOAD_BYTES) {
            throw DshProtocolException("Host has no streaming file upload route; a file this large cannot be staged inline")
        }
        val request = JSONObject().put("data", Base64.getEncoder().encodeToString(bytes))
        if (!name.isNullOrBlank()) request.put("name", name)
        val value = callObject("fileUploads/upload", JSONObject()
            .put("agentId", sessionId)
            .put("request", request))
        return receipt(value, "fileUploads/upload")
    }

    private suspend fun tryBinaryUpload(sessionId: String, bytes: ByteArray, name: String?): FileReceipt? {
        val query = LinkedHashMap<String, String>().apply {
            put("sessionId", sessionId)
            if (!name.isNullOrBlank()) put("name", name)
        }
        val response = client.connection.postBytes("session/uploadFileBinary", bytes, query)
        if (response.statusCode == 404) return null
        if (response.statusCode != 200) {
            throw DshHttpException(response.statusCode, DshRpc.httpRpcStatusMessage(response.statusCode, "session/uploadFileBinary"), response.body)
        }
        val decoded = runCatching { JSONObject(response.body) }.getOrElse {
            throw DshProtocolException("session/uploadFileBinary: invalid response")
        }
        if (!decoded.optBoolean("ok", false)) throw DshRemoteException.fromJson(decoded.opt("error"))
        return receipt(decoded.optJSONObject("value") ?: JSONObject(), "session/uploadFileBinary")
    }

    private fun receipt(value: JSONObject, endpoint: String): FileReceipt {
        val id = value.optString("receiptId")
        if (id.isBlank()) throw DshProtocolException("$endpoint: no receipt")
        return FileReceipt(id)
    }

    suspend fun listModels(): ModelCatalog {
        return try {
            ModelCatalog.fromJson(rpc.call("models/catalog"))
        } catch (error: DshRemoteException) {
            if (!isEndpointAbsent(error)) throw error
            ModelCatalog.fromJson(rpc.call("session/modelCatalog"))
        }
    }

    suspend fun initializeDefaultModel() {
        try {
            rpc.call("models/initializeDefaultModel")
        } catch (error: DshRemoteException) {
            if (!isEndpointAbsent(error)) throw error
            rpc.call("session/initializeDefaultModel")
        }
    }

    suspend fun selectModel(sessionId: String, provider: String, model: String, reasoningEffort: String? = null): ModelSelection {
        val request = JSONObject().put("sessionId", sessionId).put("provider", provider).put("model", model)
        if (reasoningEffort != null) request.put("reasoningEffort", reasoningEffort)
        val value = callObject("session/selectModel", JSONObject().put("request", request))
        return ModelSelection.fromJson(value.opt("selected")) ?: ModelSelection(provider, model, reasoningEffort)
    }

    suspend fun listProviders(): List<Map<String, String>> = objects(rpc.call("llm/listProviders") as? JSONArray).map { item ->
        mapOf("id" to item.optString("id"), "name" to item.optString("name").ifEmpty { item.optString("id") })
    }

    suspend fun listConfigurableProviders(): List<Map<String, String>> = objects(rpc.call("llm/listConfigurableProviders") as? JSONArray).map { item ->
        mapOf("id" to item.optString("id"), "name" to item.optString("name").ifEmpty { item.optString("id") })
    }

    suspend fun discoverModels(provider: String? = null, baseUrl: String? = null, apiKey: String? = null): List<String> {
        val request = JSONObject()
        if (provider != null) request.put("provider", provider)
        if (baseUrl != null) request.put("baseURL", baseUrl)
        if (apiKey != null) request.put("apiKey", apiKey)
        val value = rpc.call("llm/discoverModels", JSONObject().put("settingsNs", "llm-pi-ai").put("request", request))
        return objects(value as? JSONArray).mapNotNull { item -> item.optString("id").takeIf { it.isNotEmpty() } ?: item.optString("model").takeIf { it.isNotEmpty() } }
    }

    suspend fun describeCredentials(refs: List<String>): Map<String, CredentialStatus> {
        val value = callObject("credentials/describe", JSONObject().put("refs", JSONArray(refs)))
        return value.keys().asSequence().associateWith { ref ->
            val item = value.optJSONObject(ref) ?: JSONObject()
            CredentialStatus(
                configured = item.optBoolean("configured", false),
                writable = item.optBoolean("writable", false),
                source = item.optString("source").takeIf { it.isNotEmpty() },
            )
        }
    }

    suspend fun setProviderKey(apiKey: String, ref: String = "DEEPSEEK_API_KEY") {
        checkRef(ref)
        require(apiKey.trim().isNotEmpty()) { "apiKey must not be empty" }
        rpc.call("credentials/set", JSONObject().put("ref", ref).put("value", apiKey))
    }

    suspend fun clearProviderKey(ref: String = "DEEPSEEK_API_KEY") {
        checkRef(ref)
        rpc.call("credentials/unset", JSONObject().put("ref", ref))
    }

    suspend fun permissionPresets(): JSONObject = callObject("permissionPresets/catalog")

    suspend fun createWorkspace(path: String): Workspace {
        val value = callObject("workspace/create", JSONObject().put("request", JSONObject().put("path", path)))
        return Workspace.fromJson(value.opt("workspace"))
    }

    suspend fun listDirectory(path: String? = null): JSONObject {
        val args = JSONObject()
        if (!path.isNullOrBlank()) args.put("path", path)
        return callObject("directoryPicker/list", args)
    }

    fun watchSession(sessionId: String, maxMessages: Int = 200): Flow<SessionStreamItem> =
        DshSessionFollower(
            sessionId = sessionId,
            mux = mux,
            pageLoader = { throughSeq -> sessionPage(sessionId, throughSeq) },
            maxMessages = maxMessages,
        ).flow()

    fun watchWorkspaces(): Flow<WorkspaceUpdate> = resilientFlow("workspace/follow", JSONObject()) { WorkspaceUpdate.fromJson(it) }

    fun watchSessionControl(): Flow<JSONObject> = resilientFlow("session/control", JSONObject()) { it as? JSONObject ?: JSONObject() }

    fun claimQuestionWait(sessionId: String, callId: String): MuxStream =
        mux.open("userQuestions/attachWait", JSONObject().put("agentId", sessionId).put("callId", callId))

    suspend fun answerContinuedQuestion(sessionId: String, callId: String, answers: List<QuestionAnswer>): Boolean {
        val payload = JSONObject().put("agentId", sessionId).put("callId", callId)
            .put("answer", JSONObject().put("answers", JSONArray().apply { answers.forEach { put(it.toJson()) } }))
        return rpc.call("userQuestions/answer", payload) == true
    }

    private fun <T> resilientFlow(
        endpoint: String,
        args: JSONObject,
        parse: (Any?) -> T,
    ): Flow<T> = flow {
        while (currentCoroutineContext().isActive) {
            mux.ready()
            val stream = mux.open(endpoint, args)
            try {
                for (item in stream.items) {
                    emit(parse(item))
                }
                delay(500)
            } catch (_: DshCarrierLostException) {
                // 新连接代会重新打开逻辑流。
            } catch (_: DshClosedException) {
                break
            }
        }
    }

    private suspend fun callObject(endpoint: String, args: JSONObject = JSONObject()): JSONObject =
        rpc.call(endpoint, args) as? JSONObject ?: throw DshProtocolException("$endpoint: expected object result")

    private fun objects(array: JSONArray?): List<JSONObject> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }

    private fun records(array: JSONArray?): List<JSONObject> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optJSONObject("event") }

    private fun strings(array: JSONArray?): List<String> =
        if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optString(it).takeIf { s -> s.isNotEmpty() } }

    private fun checkRef(ref: String) {
        require(REF_PATTERN.matches(ref)) { "credential refs are POSIX environment variable names" }
    }

    private fun isEndpointAbsent(error: DshRemoteException): Boolean =
        error.code in setOf("gateway/arguments-invalid", "gateway/input-invalid", "gateway/endpoint-unavailable", "gateway/not-found", "METHOD_NOT_ALLOWED")

    companion object {
        const val MAX_INLINE_UPLOAD_BYTES = 30 * 1024 * 1024
        private val REF_PATTERN = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    }
}
