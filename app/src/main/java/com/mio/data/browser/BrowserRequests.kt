package com.mio.data.browser

import com.mio.AppGraph
import com.mio.state.WorkbenchTab
import com.mio.state.requestPane
import com.mio.state.permission.PermissionCenter
import com.mio.state.permission.PermissionKind
import com.mio.state.permission.PermissionSubject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption

internal data class PilotStatus(val thread: String, val title: String, val action: String, val url: String,
                                val pending: Boolean, val tab: String)

/**
 * 会话授权由 [PermissionCenter] 保存，这里只管当前 WebView 的控制权：
 * 切标签、关面板或进后台先停掉旧操作，不撤销会话授权；用户拒绝或接管则同时撤销。
 */
class BrowserRequests(
    /** 成功截图写入的 App 侧进程内存储；与 AppGraph.browserCaptures 共用同一实例。 */
    private val captureStore: BrowserCaptureStore = BrowserCaptureStore(),
    private val permissions: PermissionCenter,
) {
    private val state = MutableStateFlow<PilotStatus?>(null)
    internal val status = state.asStateFlow()
    private var pilot: BrowserPilot? = null
    private var decision: CompletableDeferred<Boolean>? = null
    private var blocked: String? = null
    private var operation: Job? = null

    private var subject: PermissionSubject? = null
    fun allowConversation() {
        if (state.value?.pending != true) return
        subject?.let(permissions::grant)
        allow()
    }

    fun allow() { decision?.complete(true) }

    /** 用户拒绝或接管：停止操作、撤销本会话授权，本轮内不再接受同一会话的请求。 */
    fun stop() {
        state.value?.let {
            blocked = it.thread
            permissions.revoke(it.thread, PermissionKind.BROWSER)
        }
        suspendControl()
    }

    /** 只收回控制权。旧请求立即失败，不会落到新页面；之后的新请求重新走授权判断。 */
    private fun suspendControl() {
        state.value = null
        decision?.complete(false)
        pilot?.stop()
        pilot = null
        operation?.cancel()
    }

    internal fun validate(graph: AppGraph) {
        val ui = graph.shell.state.value
        val active = graph.agent.runningThreads.value
        // 已从线程列表消失的会话不再保留截图字节；仍存在的会话（含归档）不受影响。
        val known = graph.threads.threads.value.mapTo(HashSet()) { it.id }
        known += active
        known += graph.threads.selectedThreadId.value
        captureStore.retainThreads(known)
        if (blocked !in active) blocked = null
        val current = state.value ?: return
        if (!ui.workbenchOpen || WorkbenchTab.BROWSER !in ui.panes ||
            current.tab != graph.browser.state.value.activeTabId ||
            current.thread != graph.threads.selectedThreadId.value ||
            current.thread !in active) suspendControl()
    }

    internal suspend fun listen(graph: AppGraph, rootfs: File) {
        val folder = withContext(Dispatchers.IO) { pilotDirectory(rootfs) }
        val pattern = Regex("[0-9a-f-]{36}\\.req")
        try {
            while (currentCoroutineContext().isActive) {
                delay(220)
                validate(graph)
                if (graph.agent.runningThreads.value.isEmpty()) continue
                val request = withContext(Dispatchers.IO) {
                    if (folder.absoluteFile != folder.canonicalFile) null
                    else folder.listFiles()?.firstOrNull { pattern.matches(it.name) &&
                        Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
                } ?: continue
                try {
                    val raw = withContext(Dispatchers.IO) {
                        require(request.length() in 1..32000)
                        Files.newInputStream(request.toPath(), LinkOption.NOFOLLOW_LINKS).bufferedReader().use { it.readText() }
                    }
                    val payload = JSONObject(raw)
                    val result = runCatching { respond(graph, request, payload) }.getOrElse {
                        currentCoroutineContext().ensureActive()
                        JSONObject().put("error", it.message?.take(180) ?: "动作已中止")
                    }
                    withContext(Dispatchers.IO) {
                        if (folder.canonicalFile == folder.absoluteFile && request.exists()) {
                            val temp = File(folder, request.nameWithoutExtension + ".writing")
                            Files.write(temp.toPath(), result.toString().toByteArray(), StandardOpenOption.CREATE_NEW)
                            temp.renameTo(File(folder, request.nameWithoutExtension + ".out"))
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    suspendControl()
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (folder.canonicalFile == folder.absoluteFile) request.delete()
                    }
                }
            }
        } finally { suspendControl() }
    }

    private suspend fun respond(graph: AppGraph, file: File, payload: JSONObject): JSONObject {
        val args = payload.getJSONObject("args")
        val action = args.getString("action")
        val key = payload.getString("key")
        val id = graph.agent.threadCapabilities.value.entries.firstOrNull { it.value.browserKey == key }?.key
            ?: error("会话已失效")
        check(id == graph.threads.selectedThreadId.value && id in graph.agent.runningThreads.value && blocked != id) {
            "仅当前前台对话可以请求浏览器，已拒绝，请勿重试"
        }
        val expires = payload.getLong("expires")
        check(expires > System.currentTimeMillis())
        if (action == "mcp_list" || action == "mcp_call") {
            val thread = graph.threads.thread(id) ?: error("会话已关闭")
            return graph.library.mcp.respond(thread, args) {
                graph.threads.selectedThreadId.value == id && id in graph.agent.runningThreads.value &&
                    graph.agent.threadCapabilities.value[id]?.browserKey == key && expires > System.currentTimeMillis()
            }
        }
        val label = BrowserPilot.labels[action] ?: error("未知浏览器操作")
        if (pilot == null) {
            val gate = CompletableDeferred<Boolean>()
            decision = gate
            if (!graph.shell.requestPane(WorkbenchTab.BROWSER, expires - System.currentTimeMillis())) {
                decision = null
                error("工作台已打开 4 个窗口，用户没有选择打开浏览器，请勿重试")
            }
            val title = graph.threads.thread(id)?.title.orEmpty()
            val tab = graph.browser.state.value.activeTabId
            val request = PermissionSubject(graph.threads.selectedProjectId.value, id, PermissionKind.BROWSER)
            subject = request
            if (permissions.allows(request)) gate.complete(true)
            state.value = PilotStatus(id, title, label, args.optString("url").take(240), !gate.isCompleted, tab)
            try {
                while (!gate.isCompleted && System.currentTimeMillis() < expires && withContext(Dispatchers.IO) { file.isFile }) {
                    delay(120)
                    validate(graph)
                    if (permissions.allows(request)) gate.complete(true)
                }
                if (!gate.isCompleted) stop()
                if (!gate.isCompleted || !gate.await() || state.value == null) {
                    suspendControl()
                    error("用户拒绝或授权超时，请勿重试")
                }
                pilot = BrowserPilot(graph.browser)
            } finally { decision = null }
        }
        validate(graph)
        val session = checkNotNull(pilot) { "用户已接管" }
        state.value = state.value?.copy(action = "正在$label", pending = false)
        return supervisorScope {
            val task = async {
                val timeout = when (action) {
                    "viewport", "screenshot", "open" -> 30000L
                    else -> 15000L
                }
                withTimeout(timeout) {
                    while (!session.visible()) delay(80)
                    session.execute(args)
                }
            }
            operation = task
            try {
                while (task.isActive) {
                    delay(100)
                    validate(graph)
                    if (!withContext(Dispatchers.IO) { file.isFile }) stop()
                }
                val reply = task.await()
                check(session.enabled)
                state.value = state.value?.copy(action = "已$label")
                if (action == "screenshot" && reply.has("image")) {
                    // 成功截图（整张或局部）同步一份给 App 侧聊天数据通路；采集失败绝不影响 Agent 收到的原回复。
                    try {
                        val toolId = runningCaptureOwner(graph.threads.thread(id)?.messages?.lastOrNull { it.toolCalls.isNotEmpty() }?.toolCalls.orEmpty())
                        withContext(Dispatchers.Default) { captureStore.recordReply(id, reply, toolId = toolId) }?.let { graph.library.artifacts.capture(id,it.png) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // 仅附加展示用途，解析/保存失败时静默忽略。
                    }
                }
                // reply 已是协议对象：普通动作 {"result": "..."}，截图 {"image": base64, "meta": {...}}。
                reply
            } finally { operation = null }
        }
    }
}

internal fun pilotDirectory(rootfs: File) = File(rootfs.canonicalFile, "tmp/deskone-browser")
