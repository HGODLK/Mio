package com.deskone.dsh

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlin.random.Random

const val REMOTE_MUX_PATH = "/api/remote.mux"
const val HOST_EVENTS_ENDPOINT = "\$events"

data class MuxOptions(
    val readyTimeoutMs: Long = 15_000L,
    val pingIntervalMs: Long = 15_000L,
    val loopbackPingIntervalMs: Long? = null,
    val retryCapsMs: List<Long> = listOf(500L, 1_000L, 2_000L, 4_000L, 8_000L, 10_000L),
    val autoReconnect: Boolean = true,
    val random: Random = Random.Default,
    val onRetryScheduled: (Long) -> Unit = {},
    val retryDelay: suspend (Long) -> Unit = { delay(it) },
)

interface DshMuxLink {
    fun start(onFrame: (JSONObject) -> Unit, onLost: (DshException) -> Unit)
    fun open(streamId: String, endpoint: String, payload: JSONObject)
    fun sendItem(streamId: String, value: Any?)
    fun endUplink(streamId: String)
    fun cancel(streamId: String)
    fun close(code: Int, reason: String)
}

interface DshCarrier {
    val kind: String
    suspend fun call(endpoint: String, args: JSONObject = JSONObject(), timeoutMs: Long? = DshRpc.DEFAULT_TIMEOUT_MS): RpcResult
    suspend fun openLink(options: MuxOptions): DshMuxLink
    suspend fun close()
}

class DshHttpCarrier(
    private val connection: DshConnection,
    private val rpc: DshRpcCaller = DshRpc(connection),
) : DshCarrier {
    override val kind: String = "http"

    override suspend fun call(endpoint: String, args: JSONObject, timeoutMs: Long?): RpcResult =
        rpc.callResult(endpoint, args, timeoutMs)

    override suspend fun openLink(options: MuxOptions): DshMuxLink {
        val ping = if (connection.isDirectLoopback()) options.loopbackPingIntervalMs else options.pingIntervalMs
        val client = connection.webSocketClient(ping)
        val request = connection.webSocketRequest(REMOTE_MUX_PATH)
        return WebSocketMuxLink(client, request)
    }

    override suspend fun close() = connection.close()
}

/** 一条 /api/remote.mux WebSocket；一条消息一帧 JSON 文本。 */
class WebSocketMuxLink(
    private val client: OkHttpClient,
    private val request: Request,
) : DshMuxLink {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var lost = false
    @Volatile private var onFrameHandler: ((JSONObject) -> Unit)? = null
    @Volatile private var onLostHandler: ((DshException) -> Unit)? = null

    override fun start(onFrame: (JSONObject) -> Unit, onLost: (DshException) -> Unit) {
        onFrameHandler = onFrame
        onLostHandler = onLost
        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket = webSocket
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (lost) return
                val frame = runCatching { JSONObject(text) }.getOrNull()
                if (frame == null) {
                    protocolFailure("invalid Remote stream frame")
                    return
                }
                val streamId = frame.optString("streamId")
                val type = frame.optString("type")
                if (streamId.isEmpty() || type !in setOf("item", "end", "error")) {
                    protocolFailure("invalid Remote stream frame")
                    return
                }
                onFrameHandler?.invoke(frame)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (lost) return
                lost = true
                val status = response?.code
                val failure: DshException = if (status != null) {
                    DshHttpException(status, "WebSocket upgrade refused: ${t.message ?: "HTTP $status"}", response.body?.string().orEmpty())
                } else {
                    DshTransportException("WebSocket failed: ${t.message ?: t.javaClass.simpleName}", t)
                }
                onLostHandler?.invoke(failure)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (lost) return
                lost = true
                onLostHandler?.invoke(DshCarrierLostException("WebSocket closed ($code $reason)".trim()))
            }
        })
        socket = ws
    }

    override fun open(streamId: String, endpoint: String, payload: JSONObject) {
        send(JSONObject()
            .put("type", "open")
            .put("streamId", streamId)
            .put("endpoint", endpoint)
            .put("payload", payload))
    }

    override fun sendItem(streamId: String, value: Any?) {
        send(JSONObject().put("type", "item").put("streamId", streamId).put("value", value ?: JSONObject.NULL))
    }

    override fun endUplink(streamId: String) {
        send(JSONObject().put("type", "end").put("streamId", streamId))
    }

    override fun cancel(streamId: String) {
        send(JSONObject().put("type", "cancel").put("streamId", streamId))
    }

    override fun close(code: Int, reason: String) {
        lost = true
        socket?.close(code, reason)
    }

    private fun send(frame: JSONObject) {
        if (lost) return
        val ok = socket?.send(frame.toString()) ?: false
        if (!ok) {
            if (!lost) {
                lost = true
                onLostHandler?.invoke(DshTransportException("WebSocket send failed"))
            }
        }
    }

    private fun protocolFailure(reason: String) {
        if (lost) return
        lost = true
        onLostHandler?.invoke(DshCarrierLostException("protocol failure: $reason", DshProtocolException(reason)))
        socket?.close(4002, "invalid Remote stream frame")
    }
}

/** 一条逻辑 mux 流；socket 断开时以 DshCarrierLostException 结束，由上层重新打开。 */
class MuxStream internal constructor(
    internal val mux: DshMux,
    val streamId: String,
    val endpoint: String,
    internal val payload: JSONObject,
) {
    private val channel = Channel<Any?>(Channel.UNLIMITED)
    val items: ReceiveChannel<Any?> get() = channel
    internal var link: DshMuxLink? = null
    internal var opened: Boolean = false
    internal var terminal: Boolean = false
    private var cancelRequested: Boolean = false
    private val uplink = ArrayDeque<JSONObject>()

    fun send(value: Any?) {
        if (terminal || cancelRequested) throw DshClosedException("stream $endpoint is closed")
        val frame = JSONObject().put("type", "item").put("value", value ?: JSONObject.NULL)
        if (opened) mux.liveLink()?.sendItem(streamId, value) else uplink.addLast(frame)
    }

    fun endUplink() {
        if (terminal || cancelRequested) return
        if (opened) mux.liveLink()?.endUplink(streamId) else uplink.addLast(JSONObject().put("type", "end"))
    }

    fun cancel() {
        if (terminal || cancelRequested) return
        cancelRequested = true
        mux.removeStream(this)
        if (opened) mux.liveLink()?.cancel(streamId)
        if (!channel.isClosedForSend) channel.close()
    }

    internal fun sendOpen(link: DshMuxLink) {
        this.link = link
        link.open(streamId, endpoint, payload)
        opened = true
        while (uplink.isNotEmpty()) {
            val frame = uplink.removeFirst()
            when (frame.optString("type")) {
                "item" -> link.sendItem(streamId, frame.opt("value").let { if (it == JSONObject.NULL) null else it })
                "end" -> link.endUplink(streamId)
            }
        }
    }

    internal fun deliver(frame: JSONObject) {
        if (terminal || cancelRequested) return
        when (frame.optString("type")) {
            "item" -> channel.trySend(frame.opt("value").let { if (it == JSONObject.NULL) null else it })
            "end" -> {
                terminal = true
                mux.removeStream(this)
                if (!channel.isClosedForSend) channel.close()
            }
            "error" -> {
                terminal = true
                mux.removeStream(this)
                if (!channel.isClosedForSend) channel.close(DshRemoteException.fromJson(frame.opt("error")))
            }
        }
    }

    internal fun fail(error: DshException) {
        if (terminal || cancelRequested) return
        terminal = true
        if (!channel.isClosedForSend) channel.close(error)
    }
}

/** mux、ready 握手、代次、退避重连、未决 waterfall 记录。 */
class DshMux(
    private val carrier: DshCarrier,
    val options: MuxOptions = MuxOptions(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val lock = Any()
    private val streams = ConcurrentHashMap<String, MuxStream>()
    private val pendingOpens = LinkedHashSet<MuxStream>()
    private val pendingRequests = LinkedHashMap<String, HostEvent>()
    private val readyWaiters = ArrayList<CompletableDeferred<MuxGeneration>>()

    private val _state = MutableStateFlow(DshConnectionState.IDLE)
    val state: StateFlow<DshConnectionState> = _state.asStateFlow()
    private val _hostEvents = MutableSharedFlow<HostEvent>(extraBufferCapacity = 256)
    val hostEvents: SharedFlow<HostEvent> = _hostEvents.asSharedFlow()
    private val _generations = MutableSharedFlow<MuxGeneration>(extraBufferCapacity = 32)
    val generations: SharedFlow<MuxGeneration> = _generations.asSharedFlow()

    @Volatile private var currentLink: DshMuxLink? = null
    @Volatile private var eventsStreamId: String? = null
    @Volatile private var currentGeneration: MuxGeneration? = null
    @Volatile private var lossSignal: CompletableDeferred<DshException>? = null
    @Volatile private var readySignal: CompletableDeferred<Boolean>? = null
    @Volatile private var connectJob: Job? = null
    @Volatile private var running: Boolean = false
    @Volatile private var closed: Boolean = false
    @Volatile private var everConnected: Boolean = false
    private var attempt: Int = 0
    private var generationCounter: Int = 0
    @Volatile private var lastErrorValue: DshException? = null

    val generation: MuxGeneration? get() = synchronized(lock) { if (_state.value == DshConnectionState.CONNECTED) currentGeneration else null }
    val lastError: DshException? get() = lastErrorValue
    val pendingRequestList: List<HostEvent> get() = synchronized(lock) { pendingRequests.values.toList() }

    fun start() {
        ensureRunning()
    }

    suspend fun ready(timeoutMs: Long? = null): MuxGeneration {
        if (closed) throw DshClosedException("mux closed")
        if (_state.value == DshConnectionState.UNAUTHORIZED) throw DshHttpException(401, "mux is unauthorized")
        val waiter = CompletableDeferred<MuxGeneration>()
        val existing = synchronized(lock) {
            if (_state.value == DshConnectionState.CONNECTED) currentGeneration else {
                readyWaiters += waiter
                null
            }
        }
        if (existing != null) return existing
        ensureRunning()
        if (timeoutMs == null) return waiter.await()
        return withTimeoutOrNull(timeoutMs) { waiter.await() } ?: run {
            synchronized(lock) { readyWaiters.remove(waiter) }
            throw DshTransportException("mux ready timed out")
        }
    }

    fun open(endpoint: String, args: JSONObject = JSONObject()): MuxStream {
        if (closed) throw DshClosedException("mux closed")
        val payload = JSONObject().put("args", args)
        val stream = MuxStream(this, UUID.randomUUID().toString(), endpoint, payload)
        val link = synchronized(lock) {
            if (_state.value == DshConnectionState.CONNECTED && currentLink != null) {
                streams[stream.streamId] = stream
                currentLink
            } else {
                pendingOpens += stream
                null
            }
        }
        if (link != null) stream.sendOpen(link)
        ensureRunning()
        return stream
    }

    fun liveLink(): DshMuxLink? = synchronized(lock) { if (_state.value == DshConnectionState.CONNECTED) currentLink else null }

    internal fun removeStream(stream: MuxStream) {
        synchronized(lock) {
            streams.remove(stream.streamId)
            pendingOpens.remove(stream)
        }
    }

    fun resolvePendingRequest(eventId: String) {
        val removed = synchronized(lock) { pendingRequests.remove(eventId) }
        if (removed != null) _hostEvents.tryEmit(HostEvent.Cancelled(eventId))
    }

    fun close() {
        if (closed) return
        closed = true
        running = false
        connectJob?.cancel()
        connectJob = null
        val link = synchronized(lock) { currentLink.also { currentLink = null } }
        val streamsSnapshot = synchronized(lock) {
            val list = streams.values.toList() + pendingOpens
            streams.clear()
            pendingOpens.clear()
            pendingRequests.clear()
            list
        }
        streamsSnapshot.forEach { it.fail(DshClosedException("mux closed")) }
        failWaiters(DshClosedException("mux closed"))
        link?.close(1000, "client closed")
        _state.value = DshConnectionState.CLOSED
    }

    private fun ensureRunning() {
        if (closed) return
        synchronized(lock) {
            if (connectJob?.isActive == true) return
            running = true
            connectJob = scope.launch { runLoop() }
        }
    }

    private suspend fun runLoop() {
        while (!closed && running) {
            _state.value = if (everConnected) DshConnectionState.RECONNECTING else DshConnectionState.CONNECTING
            try {
                val connected = connectOnce()
                if (!connected && closed) break
            } catch (error: DshHttpException) {
                lastErrorValue = error
                if (error.statusCode == 401 || error.statusCode == 403) {
                    running = false
                    _state.value = DshConnectionState.UNAUTHORIZED
                    failWaiters(error)
                    break
                }
            } catch (error: DshCarrierRefusedException) {
                lastErrorValue = error
                running = false
                _state.value = DshConnectionState.UNAUTHORIZED
                failWaiters(error)
                break
            } catch (error: DshException) {
                lastErrorValue = error
            } catch (error: Throwable) {
                lastErrorValue = DshTransportException("mux connection failed: ${error.message}", error)
            }
            if (closed || !running) break
            if (!options.autoReconnect) {
                running = false
                _state.value = DshConnectionState.IDLE
                failWaiters(lastErrorValue ?: DshCarrierLostException("not connected"))
                break
            }
            val caps = options.retryCapsMs
            val cap = caps[min(attempt, caps.lastIndex)]
            val delayMs = (cap * (0.5 + options.random.nextDouble() * 0.5)).toLong().coerceIn(cap / 2, cap)
            attempt++
            _state.value = DshConnectionState.RECONNECTING
            options.onRetryScheduled(delayMs)
            options.retryDelay(delayMs)
        }
        if (!closed && !running) _state.value = DshConnectionState.IDLE
    }

    /** 返回 true 表示至少完成过一次 ready；之后阻塞到该 link 断开。 */
    private suspend fun connectOnce(): Boolean {
        val link = carrier.openLink(options)
        val loss = CompletableDeferred<DshException>()
        val ready = CompletableDeferred<Boolean>()
        val eventsId = UUID.randomUUID().toString()
        synchronized(lock) {
            currentLink = link
            eventsStreamId = eventsId
            currentGeneration = null
            lossSignal = loss
            readySignal = ready
            pendingRequests.clear()
        }
        link.start(
            onFrame = { frame -> onLinkFrame(link, frame) },
            onLost = { error -> if (!loss.isCompleted) loss.complete(error) },
        )
        link.open(eventsId, HOST_EVENTS_ENDPOINT, JSONObject().put("args", JSONObject()))
        val outcome = withTimeoutOrNull(options.readyTimeoutMs) {
            select<HandshakeOutcome> {
                ready.onAwait { if (it) HandshakeOutcome.Ready else HandshakeOutcome.Failed }
                loss.onAwait { HandshakeOutcome.Lost(it) }
            }
        } ?: HandshakeOutcome.Timeout
        when (outcome) {
            HandshakeOutcome.Ready -> {
                val error = loss.await()
                lastErrorValue = error as? DshException ?: DshCarrierLostException("link lost")
                detachLink(link, lastErrorValue!!)
                if (error is DshHttpException && (error.statusCode == 401 || error.statusCode == 403)) throw error
                return true
            }
            is HandshakeOutcome.Lost -> {
                lastErrorValue = outcome.error as? DshException ?: DshCarrierLostException("link lost")
                link.close(4002, "handshake lost")
                detachLink(link, lastErrorValue!!)
                if (outcome.error is DshHttpException && (outcome.error.statusCode == 401 || outcome.error.statusCode == 403)) throw outcome.error
                return false
            }
            HandshakeOutcome.Timeout -> {
                lastErrorValue = DshTransportException("Host did not send ready on \$events in time")
                link.close(4001, "ready timeout")
                detachLink(link, lastErrorValue!!)
                return false
            }
            HandshakeOutcome.Failed -> {
                lastErrorValue = DshProtocolException("\$events opened without ready")
                link.close(4002, "invalid Remote stream frame")
                detachLink(link, lastErrorValue!!)
                return false
            }
        }
    }

    private fun onLinkFrame(link: DshMuxLink, frame: JSONObject) {
        synchronized(lock) { if (currentLink !== link) return }
        val streamId = frame.optString("streamId")
        if (streamId == eventsStreamId) {
            onEventsFrame(link, frame)
            return
        }
        synchronized(lock) { streams[streamId] }?.deliver(frame)
    }

    private fun onEventsFrame(link: DshMuxLink, frame: JSONObject) {
        val type = frame.optString("type")
        if (type != "item") {
            val error: DshException = if (type == "error") DshRemoteException.fromJson(frame.opt("error"))
            else DshCarrierLostException("\$events ended")
            failHandshakeOrLink(link, error)
            return
        }
        val event = HostEvent.fromFrame(frame.opt("value"))
        val current = synchronized(lock) { currentGeneration }
        if (current == null) {
            if (event !is HostEvent.Ready) {
                val error = DshCarrierLostException("protocol failure: \$events opened without ready", DshProtocolException("\$events opened without ready"))
                failHandshakeOrLink(link, error)
                return
            }
            acceptReady(link, event)
            return
        }
        synchronized(lock) {
            when (event) {
                is HostEvent.ApprovalRequested -> event.eventId?.let { pendingRequests[it] = event }
                is HostEvent.UserQuestionRequested -> event.eventId?.let { pendingRequests[it] = event }
                is HostEvent.Unknown -> event.eventId?.let { pendingRequests[it] = event }
                is HostEvent.Cancelled -> pendingRequests.remove(event.eventId)
                else -> Unit
            }
        }
        _hostEvents.tryEmit(event)
    }

    private fun acceptReady(link: DshMuxLink, event: HostEvent.Ready) {
        val generation: MuxGeneration
        val waiters: List<CompletableDeferred<MuxGeneration>>
        val pending: List<MuxStream>
        synchronized(lock) {
            if (currentLink !== link || currentGeneration != null) return
            generationCounter++
            generation = MuxGeneration(generationCounter, event.clientId, event.home)
            currentGeneration = generation
            attempt = 0
            everConnected = true
            pendingRequests.clear()
            _state.value = DshConnectionState.CONNECTED
            waiters = readyWaiters.toList()
            readyWaiters.clear()
            pending = pendingOpens.toList()
            pendingOpens.clear()
            for (stream in pending) {
                if (!stream.terminal) streams[stream.streamId] = stream
            }
            readySignal?.complete(true)
        }
        waiters.forEach { if (!it.isCompleted) it.complete(generation) }
        _generations.tryEmit(generation)
        pending.forEach { if (!it.terminal) it.sendOpen(link) }
        _hostEvents.tryEmit(event)
    }

    private fun failHandshakeOrLink(link: DshMuxLink, error: DshException) {
        lastErrorValue = error
        synchronized(lock) { if (currentLink === link) lossSignal?.complete(error) }
        link.close(4003, "\$events closed")
    }

    private fun detachLink(link: DshMuxLink, error: DshException) {
        val streamsSnapshot: List<MuxStream>
        synchronized(lock) {
            if (currentLink !== link) return
            currentLink = null
            eventsStreamId = null
            currentGeneration = null
            lossSignal = null
            readySignal = null
            pendingRequests.clear()
            streamsSnapshot = streams.values.toList()
            streams.clear()
            pendingOpens.removeAll { it.terminal }
        }
        streamsSnapshot.forEach { it.fail(DshCarrierLostException("carrier lost: ${error.message}", error)) }
    }

    private fun failWaiters(error: DshException) {
        val waiters = synchronized(lock) {
            val list = readyWaiters.toList()
            readyWaiters.clear()
            list
        }
        waiters.forEach { if (!it.isCompleted) it.completeExceptionally(error) }
        val pending = synchronized(lock) {
            val list = pendingOpens.toList()
            pendingOpens.clear()
            list
        }
        pending.forEach { it.fail(error) }
    }

    private sealed interface HandshakeOutcome {
        data object Ready : HandshakeOutcome
        data object Failed : HandshakeOutcome
        data object Timeout : HandshakeOutcome
        data class Lost(val error: Throwable) : HandshakeOutcome
    }
}
