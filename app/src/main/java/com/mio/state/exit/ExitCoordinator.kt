package com.mio.state.exit

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ExitImpact(
    /** 会被停止的活动，每项一行。 */
    val active: List<String> = emptyList(),
    /** 编辑器里尚未写入磁盘的文件。 */
    val unsaved: List<String> = emptyList(),
) {
    val empty get() = active.isEmpty() && unsaved.isEmpty()
}

sealed interface ExitStage {
    data object Idle : ExitStage
    data class Confirm(val impact: ExitImpact) : ExitStage
    /** 安装、重装或迁移正在写入，不能打断；此时还没有停止任何东西，可以取消。 */
    data class Waiting(val reason: String) : ExitStage
    data class Stopping(val step: String) : ExitStage
    /** 有对象没有按时退出，界面保留并允许重试。 */
    data class Failed(val remaining: List<String>) : ExitStage
    data object Done : ExitStage
}

class ExitStep(val label: String, val run: suspend () -> List<String>)

/** 退出流程需要的外部能力。各步骤返回仍未停止的对象，空列表表示已确认停止。 */
interface ExitActions {
    fun impact(): ExitImpact
    /** 正在进行的不可中断写入；没有则为 null。 */
    fun blocking(): String?
    /** 保存全部编辑，返回未能保存的文件。 */
    suspend fun saveAll(): List<String>
    suspend fun keepDrafts()
    /** 落盘退出标记并挡住新的启动、重连与调度。 */
    fun close()
    /** 退出未完成而用户选择留下时，恢复正常入口。 */
    fun reopen()
    val steps: List<ExitStep>
}

/** 串行执行主动退出。重复点击不会启动第二次流程。 */
class ExitCoordinator(
    private val scope: CoroutineScope,
    private val actions: ExitActions,
    private val pollMs: Long = 250,
) {
    private val _stage = MutableStateFlow<ExitStage>(ExitStage.Idle)
    val stage: StateFlow<ExitStage> = _stage.asStateFlow()
    private var job: Job? = null
    private var closed = false

    fun request() {
        if (_stage.value != ExitStage.Idle) return
        val impact = actions.impact()
        if (impact.empty) begin(save = false) else _stage.value = ExitStage.Confirm(impact)
    }

    /** [save] 为 true 时先写回全部编辑，写不进去的文件会留在确认页；false 则保留为草稿。 */
    fun confirm(save: Boolean) {
        if (_stage.value is ExitStage.Confirm) begin(save)
    }

    fun retry() {
        if (_stage.value is ExitStage.Failed) launchStop()
    }

    /** 只能在真正开始停止之前取消；停止失败后选择留下则恢复入口。 */
    fun cancel() {
        when (_stage.value) {
            is ExitStage.Confirm, is ExitStage.Waiting -> {
                job?.cancel()
                _stage.value = ExitStage.Idle
            }
            is ExitStage.Failed -> {
                _stage.value = ExitStage.Idle
                closed = false
                actions.reopen()
            }
            else -> Unit
        }
    }

    /** 用户重新打开应用；进程被系统复用时同样恢复。 */
    fun onReopened() {
        if (_stage.value != ExitStage.Done) return
        _stage.value = ExitStage.Idle
        closed = false
        actions.reopen()
    }

    private fun begin(save: Boolean) {
        if (job?.isActive == true) return
        _stage.value = ExitStage.Waiting("正在准备退出")
        job = scope.launch {
            if (save) {
                val failed = actions.saveAll()
                if (failed.isNotEmpty()) {
                    _stage.value = ExitStage.Confirm(actions.impact())
                    return@launch
                }
            }
            while (true) {
                val reason = actions.blocking() ?: break
                _stage.value = ExitStage.Waiting(reason)
                delay(pollMs)
            }
            stopAll()
        }
    }

    private fun launchStop() {
        if (job?.isActive == true) return
        job = scope.launch { stopAll() }
    }

    private suspend fun stopAll() {
        _stage.value = ExitStage.Stopping("正在保存当前状态")
        if (!closed) {
            try {
                actions.keepDrafts()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // 草稿没有落盘就停止，未保存内容会丢失，因此在这里停下。
                _stage.value = ExitStage.Failed(listOf("草稿保存失败：${error.message ?: "写入错误"}"))
                return
            }
            actions.close()
            closed = true
        }
        val remaining = ArrayList<String>()
        for (step in actions.steps) {
            _stage.value = ExitStage.Stopping(step.label)
            remaining += try {
                step.run()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                listOf("${step.label}失败：${error.message ?: error.javaClass.simpleName}")
            }
        }
        _stage.value = if (remaining.isEmpty()) ExitStage.Done else ExitStage.Failed(remaining)
    }
}
