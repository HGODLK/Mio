package com.mio.state.exit

import android.app.NotificationManager
import android.content.Context
import android.os.Process
import android.system.Os
import com.mio.AppGraph
import com.mio.cdp.CdpLoopbackProxy
import com.mio.data.workspace.SyncStatus
import com.mio.engine.runtime.AgentHostService
import com.mio.state.ToolchainPhase
import com.mio.ui.chat.ChatDraftMemory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** 把退出流程接到真实组件上。停止顺序：终端 → 设备与浏览器 → 主机 → 核对残留。 */
internal class MioExit(private val context: Context, private val cdp: CdpLoopbackProxy, private val graph: () -> AppGraph) : ExitActions {
    private val draftFile = File(context.filesDir, "state/exit-drafts.json")

    override fun impact(): ExitImpact {
        val g = graph()
        val running = g.agent.runningThreads.value
        val queued = g.agent.waiting.state.value.values.flatten()
        val devices = g.agent.usb.sessions.value.size + if (g.agent.usb.radio.connected.value.isEmpty()) 0 else 1
        return ExitImpact(
            active = buildList {
                running.forEach { id -> add("正在运行：" + (g.threads.thread(id)?.title?.takeIf { it.isNotBlank() } ?: "未命名会话")) }
                val children = g.agent.subagents.states.value.filterKeys { it !in running }.values.sumOf { it.runningCount }
                if (children > 0) add("$children 个子代理")
                if (g.pty.aliveCount > 0) add("${g.pty.aliveCount} 个终端及其中的命令")
                val plans = g.tasks.store.state.value.plans.count { it.enabled }
                if (plans > 0) add("$plans 个定时计划在重新打开前不会触发")
                if (devices > 0) add("$devices 个串口或蓝牙连接")
                if (queued.isNotEmpty()) add("${queued.size} 条排队消息会转为草稿，不会发送" +
                    if (queued.any { it.images.isNotEmpty() }) "；其中的图片需重新添加" else "")
            },
            unsaved = g.workspace.unsavedDrafts().map { it.path },
        )
    }

    override fun blocking(): String? {
        val g = graph()
        val tools = g.toolchains.statuses.value.values.map { it.phase }
        return when {
            g.engine.status.value.phase == "installing" -> "正在写入运行环境，完成后继续退出"
            ToolchainPhase.INSTALLING in tools || ToolchainPhase.REMOVING in tools -> "正在安装或卸载工具链，完成后继续退出"
            g.agent.busy.value.isNotEmpty() -> "正在安装或卸载 Agent，完成后继续退出"
            g.workspaceManager.syncStates.value.values.any { it.status == SyncStatus.SYNCING } -> "正在同步工作区文件，完成后继续退出"
            else -> null
        }
    }

    override suspend fun saveAll() = graph().workspace.saveAllDrafts()

    override suspend fun keepDrafts() {
        val g = graph()
        val queued = g.agent.waiting.state.value
        val chats = (ChatDraftMemory.snapshot().keys + queued.keys).associateWith { id ->
            ExitDrafts.merge(ChatDraftMemory.get(id), queued[id].orEmpty().map { it.text })
        }.filterValues { it.isNotBlank() }
        val drafts = ExitDrafts(chats, g.workspace.unsavedDrafts(), chats.values.flatMap(com.mio.ui.quote.QuoteStore::used).distinctBy { it.id })
        withContext(Dispatchers.IO) { drafts.save(draftFile) }
        queued.keys.forEach { id ->
            g.agent.waiting.clear(id)
            ChatDraftMemory.put(id, chats[id].orEmpty())
        }
    }

    /** 启动时恢复一次；恢复后即删除，避免旧草稿反复覆盖新内容。 */
    suspend fun restoreDrafts() {
        val drafts = withContext(Dispatchers.IO) { ExitDrafts.load(draftFile) }
        com.mio.ui.quote.QuoteStore.restore(drafts.quotes)
        drafts.chats.forEach { (id, text) -> if (ChatDraftMemory.get(id).isBlank()) ChatDraftMemory.put(id, text) }
        graph().workspace.restoreDrafts(drafts.editors)
        withContext(Dispatchers.IO) { draftFile.delete() }
    }

    override fun close() {
        ExitMarker.set(true)
        graph().plans.suspendAll()
        graph().tasks.suspendAll()
        graph().initialization.shutdown()
    }

    override fun reopen() {
        ExitMarker.set(false)
        val g = graph()
        g.engine.release()
        g.pty.release()
        cdp.start()
        g.initialization.restart()
        g.agent.usb.refresh()
        g.plans.start(resumed = true)
    }

    override val steps = listOf(
        ExitStep("正在结束终端") { graph().pty.shutdown() },
        ExitStep("正在断开设备与浏览器") {
            graph().ports.clear()
            graph().browserRequests.stop()
            graph().agent.usb.shutdown()
            cdp.stop()
            emptyList()
        },
        ExitStep("正在停止 Agent") { graph().engine.shutdown() },
        ExitStep("正在确认全部停止") {
            context.getSystemService(NotificationManager::class.java)?.cancelAll()
            withTimeoutOrNull(4_000) { while (AgentHostService.active || strays().isNotEmpty()) delay(200) }
            strays() + if (AgentHostService.active) listOf("前台服务") else emptyList()
        },
    )

    /** 仍在运行的容器进程。只读取本应用 UID 下的进程，用于核对和提示，不按名称结束进程。 */
    private suspend fun strays(): List<String> = withContext(Dispatchers.IO) {
        File("/proc").listFiles().orEmpty().mapNotNull { dir ->
            val pid = dir.name.toIntOrNull()?.takeIf { it != Process.myPid() } ?: return@mapNotNull null
            runCatching {
                if (Os.stat(dir.path).st_uid != Process.myUid()) return@runCatching null
                val command = File(dir, "cmdline").readText().split('\u0000').first()
                // 已退出待回收的进程没有命令行；应用自身的附属进程以包名开头。
                command.takeIf { it.isNotBlank() && !it.startsWith(context.packageName) }
                    ?.let { it.substringAfterLast('/') + "（进程 $pid）" }
            }.getOrNull()
        }
    }
}
