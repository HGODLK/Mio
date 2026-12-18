package com.deskone.dsh

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

enum class DshConnectionState { IDLE, CONNECTING, CONNECTED, RECONNECTING, UNAUTHORIZED, CLOSED }

data class MuxGeneration(val number: Int, val clientId: String, val home: String)

enum class ApprovalDecision(val wire: String) {
    ALLOW_ONCE("allowed-once"),
    REJECT("rejected"),
    PASS("next"),
}

data class ApprovalRequest(
    val eventId: String,
    val sessionId: String,
    val toolName: String,
    val callId: String?,
    val reason: String?,
    val displayReason: Map<String, String>,
    val raw: JSONObject,
) {
    fun describe(locale: String = "en"): String =
        displayReason[locale] ?: displayReason["en"] ?: reason ?: "Allow $toolName?"

    companion object {
        fun fromWaterfall(eventId: String, agentId: String, request: Any?): ApprovalRequest {
            val map = request.asObject()
            val display = LinkedHashMap<String, String>()
            map.optJSONObject("displayReason")?.let { obj ->
                obj.keys().forEach { key -> obj.optString(key).takeIf { it.isNotEmpty() }?.let { display[key] = it } }
            }
            return ApprovalRequest(
                eventId = eventId,
                sessionId = agentId,
                toolName = map.optString("toolName").ifEmpty { "tool" },
                callId = map.optString("callId").takeIf { it.isNotEmpty() },
                reason = map.optString("reason").takeIf { it.isNotEmpty() },
                displayReason = display,
                raw = map,
            )
        }
    }
}

data class QuestionOption(val label: String, val description: String?)
data class UserQuestion(
    val id: String,
    val question: String,
    val detail: String?,
    val header: String?,
    val options: List<QuestionOption>,
    val multiSelect: Boolean,
    val intent: JSONObject?,
)

data class UserQuestionRequest(
    val eventId: String,
    val sessionId: String,
    val questions: List<UserQuestion>,
    val waitCallId: String?,
    val timed: Boolean,
    val raw: JSONObject,
) {
    companion object {
        fun fromWaterfall(eventId: String, agentId: String, request: Any?): UserQuestionRequest {
            val map = request.asObject()
            val wait = map.optJSONObject("wait")
            val questions = (map.optJSONArray("questions") ?: JSONArray()).let { array ->
                (0 until array.length()).map { index ->
                    val q = array.optJSONObject(index) ?: JSONObject()
                    val options = q.optJSONArray("options")?.let { opts ->
                        (0 until opts.length()).map { optionIndex ->
                            val option = opts.optJSONObject(optionIndex) ?: JSONObject()
                            QuestionOption(option.optString("label"), option.optString("description").takeIf { it.isNotEmpty() })
                        }
                    }.orEmpty()
                    UserQuestion(
                        id = q.optString("id"),
                        question = q.optString("question"),
                        detail = q.optString("detail").takeIf { it.isNotEmpty() },
                        header = q.optString("header").takeIf { it.isNotEmpty() },
                        options = options,
                        multiSelect = q.optBoolean("multiSelect", false),
                        intent = q.optJSONObject("intent"),
                    )
                }
            }
            return UserQuestionRequest(
                eventId = eventId,
                sessionId = agentId,
                questions = questions,
                waitCallId = wait?.optString("callId")?.takeIf { it.isNotEmpty() },
                timed = wait?.optBoolean("timed", false) == true,
                raw = map,
            )
        }
    }
}

data class QuestionAnswer(val id: String, val selected: List<String> = emptyList(), val custom: String? = null) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("selected", JSONArray(selected))
        .apply { if (custom != null) put("custom", custom) }
}

data class SessionSummary(
    val sessionId: String,
    val updatedAt: Long,
    val running: Boolean,
    val blank: Boolean,
    val agentAvailable: Boolean,
    val cwd: String?,
    val parentSessionId: String?,
    val origin: String?,
    val title: String?,
    val raw: JSONObject,
) {
    val isSubagent: Boolean get() = origin == "subagent"

    companion object {
        fun fromJson(value: Any?): SessionSummary {
            val map = value.asObject()
            val projections = map.optJSONObject("projections")
            val title = projections?.optString("title")?.takeIf { it.isNotEmpty() }
                ?: map.optString("title").takeIf { it.isNotEmpty() }
            return SessionSummary(
                sessionId = map.optString("sessionId"),
                updatedAt = epochMs(map.opt("updatedAt")),
                running = map.optBoolean("running", false),
                blank = map.optBoolean("blank", false),
                agentAvailable = map.optBoolean("agentAvailable", false),
                cwd = map.optString("cwd").takeIf { it.isNotEmpty() },
                parentSessionId = map.optString("parentSessionId").takeIf { it.isNotEmpty() },
                origin = map.optString("origin").takeIf { it.isNotEmpty() },
                title = title,
                raw = map,
            )
        }
    }
}

data class SessionHeader(
    val id: String,
    val version: Int,
    val createdAt: Long,
    val isSeeded: Boolean,
    val cwd: String?,
    val parentSession: String?,
    val origin: String?,
    val agentPreset: String?,
) {
    companion object {
        fun fromJson(value: Any?): SessionHeader {
            val map = value.asObject()
            return SessionHeader(
                id = map.optString("id"),
                version = map.optInt("version"),
                createdAt = epochMs(map.opt("createdAt")),
                isSeeded = map.optBoolean("isSeeded", false),
                cwd = map.optString("cwd").takeIf { it.isNotEmpty() },
                parentSession = map.optString("parentSession").takeIf { it.isNotEmpty() },
                origin = map.optString("origin").takeIf { it.isNotEmpty() },
                agentPreset = map.optString("agentPreset").takeIf { it.isNotEmpty() },
            )
        }
    }
}

data class SessionLogEvent(
    val seq: Int,
    val time: Long,
    val type: String,
    val data: JSONObject,
    val raw: JSONObject,
) {
    companion object {
        fun fromJson(value: Any?): SessionLogEvent {
            val map = value.asObject()
            return SessionLogEvent(
                seq = map.optInt("seq", -1),
                time = epochMs(map.opt("time")),
                type = map.optString("type"),
                data = map.optJSONObject("data") ?: JSONObject(),
                raw = map,
            )
        }
    }
}

data class ActiveAttempt(
    val attemptId: String,
    val startedAfterSeq: Int,
    val turn: Int,
    val step: Int,
    val nextIndex: Int,
    val chunks: List<JSONObject>,
) {
    companion object {
        fun fromJson(value: Any?): ActiveAttempt? {
            val map = value as? JSONObject ?: return null
            val chunks = map.optJSONArray("chunks")?.let { array ->
                (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            }.orEmpty()
            return ActiveAttempt(
                attemptId = map.optString("attemptId"),
                startedAfterSeq = map.optInt("startedAfterSeq", -1),
                turn = map.optInt("turn"),
                step = map.optInt("step"),
                nextIndex = map.optInt("nextIndex"),
                chunks = chunks,
            )
        }
    }
}

data class SessionSnapshot(
    val sessionId: String,
    val header: SessionHeader,
    val cursor: Int,
    val events: List<SessionLogEvent>,
    val hasMore: Boolean,
    val assistantRevision: Int?,
    val activeAttempt: ActiveAttempt?,
) {
    companion object {
        fun fromJson(sessionId: String, value: Any?): SessionSnapshot {
            val map = value.asObject()
            val stream = map.optJSONObject("assistantStream")
            val records = map.optJSONArray("records")
            val events = if (records == null) emptyList() else (0 until records.length()).mapNotNull { index ->
                records.optJSONObject(index)?.optJSONObject("event")?.let(SessionLogEvent::fromJson)
            }
            return SessionSnapshot(
                sessionId = sessionId,
                header = SessionHeader.fromJson(map.opt("header")),
                cursor = map.optInt("cursor", -1),
                events = events,
                hasMore = map.optBoolean("hasMore", false),
                assistantRevision = if (stream?.has("revision") == true) stream.optInt("revision") else null,
                activeAttempt = ActiveAttempt.fromJson(stream?.opt("activeAttempt")),
            )
        }
    }
}

sealed class HostEvent {
    open val eventId: String? = null

    data class Ready(val clientId: String, val home: String) : HostEvent()
    data class SessionAdded(val summary: SessionSummary) : HostEvent()
    data class SessionRemoved(val sessionId: String) : HostEvent()
    data class SessionStatus(val sessionId: String, val running: Boolean) : HostEvent()
    data class SessionActivity(val sessionId: String, val updatedAt: Long) : HostEvent()
    data class SessionError(val sessionId: String, val message: String) : HostEvent()
    data class CredentialUpdated(val ref: String) : HostEvent()
    data class SettingsUpdated(val namespace: String, val revision: Int?) : HostEvent()
    data class ApprovalRequested(val request: ApprovalRequest) : HostEvent() {
        override val eventId: String get() = request.eventId
    }
    data class UserQuestionRequested(val request: UserQuestionRequest) : HostEvent() {
        override val eventId: String get() = request.eventId
    }
    data class Cancelled(override val eventId: String) : HostEvent()
    data class Unknown(
        val event: String,
        val raw: JSONObject,
        override val eventId: String? = null,
        val agentId: String? = null,
    ) : HostEvent()

    companion object {
        fun fromFrame(value: Any?): HostEvent {
            val frame = value.asObject()
            return when (frame.optString("type")) {
                "ready" -> Ready(frame.optString("clientId"), frame.optJSONObject("host")?.optString("home").orEmpty())
                "emit" -> parseEmit(frame.optString("event"), frame.optJSONArray("args") ?: JSONArray())
                "waterfall" -> {
                    val event = frame.optString("event")
                    val eventId = frame.optString("eventId")
                    val agentId = frame.optString("agentId")
                    when (event) {
                        "approval/request" -> ApprovalRequested(ApprovalRequest.fromWaterfall(eventId, agentId, frame.opt("request")))
                        "user-questions/request" -> UserQuestionRequested(UserQuestionRequest.fromWaterfall(eventId, agentId, frame.opt("request")))
                        else -> Unknown(event, frame, eventId.takeIf { it.isNotEmpty() }, agentId.takeIf { it.isNotEmpty() })
                    }
                }
                "cancel" -> Cancelled(frame.optString("eventId"))
                else -> Unknown(frame.optString("type"), frame)
            }
        }

        private fun parseEmit(event: String, args: JSONArray): HostEvent {
            fun arg(index: Int): Any? = args.opt(index).let { if (it == JSONObject.NULL) null else it }
            return when (event) {
                "api-session/added" -> SessionAdded(SessionSummary.fromJson(arg(0)))
                "api-session/removed" -> SessionRemoved(arg(0) as? String ?: "")
                "api-session/status" -> SessionStatus(arg(0) as? String ?: "", arg(1) == true)
                "api-session/activity" -> SessionActivity(arg(0) as? String ?: "", epochMs(arg(1)))
                "api-session/error" -> SessionError(arg(0) as? String ?: "", arg(1) as? String ?: "")
                "credentials/reference-updated" -> CredentialUpdated(arg(0) as? String ?: "")
                "settings/document-updated" -> SettingsUpdated(arg(0) as? String ?: "", (arg(1) as? Number)?.toInt())
                else -> Unknown(event, JSONObject().put("type", "emit").put("event", event).put("args", args))
            }
        }
    }
}

internal fun Any?.asObject(): JSONObject = this as? JSONObject ?: JSONObject()
internal fun Any?.asArray(): JSONArray = this as? JSONArray ?: JSONArray()
internal fun Any?.jsonString(): String? = (this as? String)?.takeIf { it.isNotEmpty() }
internal fun Any?.jsonBoolean(default: Boolean = false): Boolean = this as? Boolean ?: default
internal fun JSONObject.stringOrNull(key: String): String? = optString(key).takeIf { it.isNotEmpty() && it != "null" }
internal fun JSONObject.optNullableString(key: String): String? = if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
internal fun JSONObject.optNullableInt(key: String): Int? = if (!has(key) || isNull(key)) null else optInt(key)

internal fun epochMs(value: Any?): Long = when (value) {
    is Number -> value.toLong()
    is String -> value.toLongOrNull() ?: runCatching { Instant.parse(value).toEpochMilli() }.getOrDefault(0L)
    else -> 0L
}
