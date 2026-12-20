package com.deskone.ui.chat

import com.deskone.core.model.ApprovalBlock
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ErrorBlock
import com.deskone.core.model.MessageContentBlock
import com.deskone.core.model.QuestionBlock
import com.deskone.core.model.ReasoningBlock
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import com.deskone.core.model.legacyMessageBlocks

/*
 * 对话阶段的纯逻辑模型：把同一条助手消息里交错的块切成“阶段”，供渲染层按阶段独立折叠、计数与入场。
 *
 * 一条助手消息对应一轮回复，但一轮里可能经过多个阶段：
 *   过程块（思考 / 连续工具组）→ 紧随的阶段汇报正文 → 过程块 → 汇报正文 …
 * 每个阶段各有自己的“思考与 x 次工具调用”头和折叠状态；审批 / 提问 / 错误卡独立显示，不随过程折叠。
 */

/** 阶段内的可渲染单元。key 在同一条消息内稳定且唯一，用来区分已有块与新块。 */
internal sealed interface ChatStageUnit {
    val key: String

    /** 独立思考行：属于过程区，随本阶段折叠。 */
    data class Reasoning(val block: ReasoningBlock) : ChatStageUnit {
        override val key: String get() = block.id
    }

    /** 连续工具调用组成的一组；key 固定为首个调用的 id，后续追加工具不会换 key、也不会重播入场。 */
    data class ToolGroup(
        val groupId: String,
        val tools: List<ToolCallState>,
        val viewedImages: Boolean,
    ) : ChatStageUnit {
        override val key: String get() = groupId
    }

    /** 阶段汇报正文：始终可见，不随过程区折叠。 */
    data class Report(val block: TextBlock) : ChatStageUnit {
        override val key: String get() = block.id
    }

    /** 审批 / 提问 / 错误卡：独立显示，不参与过程折叠与计数。 */
    data class Card(val block: MessageContentBlock) : ChatStageUnit {
        override val key: String get() = block.id
    }
}

/**
 * 一条助手消息内的一个阶段。
 *
 * @property id 稳定阶段 key：取本阶段第一个块的 id，流式追加只会在末尾产生新阶段，不会改变已有阶段的 id。
 * @property units 按原始事件顺序排列的阶段内容（过程单元、汇报正文、独立卡片）。
 */
internal data class ChatStage(
    val id: String,
    val units: List<ChatStageUnit>,
) {
    /** 本阶段思考段数量。 */
    val reasoningCount: Int get() = units.count { it is ChatStageUnit.Reasoning }

    /** 本阶段工具调用次数（按调用计，不按工具组计）。 */
    val toolCount: Int get() = units.filterIsInstance<ChatStageUnit.ToolGroup>().sumOf { it.tools.size }

    /** 过程项总数：思考段 + 工具调用，对应旧规则里的“≤1 项默认展开”。 */
    val processItemCount: Int get() = reasoningCount + toolCount

    /** 是否带过程区（有思考或工具），只有带过程区的阶段才显示折叠头。 */
    val hasProcess: Boolean get() = units.any { it is ChatStageUnit.Reasoning || it is ChatStageUnit.ToolGroup }

    /** 本阶段是否有正在运行的思考或工具。 */
    val isLive: Boolean get() = units.any { unit ->
        when (unit) {
            is ChatStageUnit.Reasoning -> unit.block.running
            is ChatStageUnit.ToolGroup -> unit.tools.any { it.status == ToolCallStatus.RUNNING }
            else -> false
        }
    }

    /** 本阶段是否有等待确认或失败的工具，需要默认展开让用户看到。 */
    val hasToolAttention: Boolean get() = units.any { unit ->
        unit is ChatStageUnit.ToolGroup && unit.tools.any {
            it.status == ToolCallStatus.WAITING_APPROVAL || it.status == ToolCallStatus.FAILED
        }
    }

    /** 本阶段是否包含子 Agent 或图片查看结果：沿用旧规则默认展开。 */
    val hasSpecialTool: Boolean get() = units.any { unit ->
        unit is ChatStageUnit.ToolGroup && unit.tools.any { it.name == "subagent" || it.isViewedImage() }
    }

    /** 阶段头（“思考与 x 次工具调用”行）的稳定入场 key，与块 key 区分开。 */
    val headerKey: String get() = "$id#header"

    /** 本阶段参与入场动画的全部稳定 key：阶段头 + 各内容单元，用于历史消息首次组合时登记为已见。 */
    val entranceKeys: List<String>
        get() = buildList {
            if (hasProcess) add(headerKey)
            units.forEach { add(it.key) }
        }
}

/**
 * 把助手消息的原始块序列切分成阶段：
 * - 思考、连续工具调用归入当前阶段；工具调用按“相邻且是否图片查看结果一致”分组，组 key 取首个调用；
 * - 正文总是并入当前阶段并标记“已有汇报”；之后再出现过程块就开下一阶段；
 * - 紧跟汇报的连续纯文本继续并入当前阶段，不另开阶段；
 * - 末尾只有过程块时仍保留为一个阶段（运行中阶段）；
 * - 审批 / 提问 / 错误卡不参与折叠与计数，留在原位置随所在阶段输出；开头没有过程或正文时单独成段，保证顺序不乱。
 */
internal fun buildChatStages(blocks: List<MessageContentBlock>): List<ChatStage> {
    val stages = ArrayList<ChatStage>()
    var units = ArrayList<ChatStageUnit>()
    var stageId: String? = null
    var hasReport = false

    fun flush() {
        val id = stageId ?: return
        stages += ChatStage(id, units.toList())
        stageId = null
        units = ArrayList()
        hasReport = false
    }

    var index = 0
    while (index < blocks.size) {
        val block = blocks[index]
        when (block) {
            is ReasoningBlock -> {
                if (stageId == null || hasReport) {
                    flush()
                    stageId = "stage:${block.id}"
                }
                units += ChatStageUnit.Reasoning(block)
                index++
            }
            is ToolCallBlock -> {
                if (stageId == null || hasReport) {
                    flush()
                    stageId = "stage:${block.id}"
                }
                val viewedImages = block.tool.isViewedImage()
                val tools = ArrayList<ToolCallState>()
                while (index < blocks.size) {
                    val next = blocks[index] as? ToolCallBlock ?: break
                    if (next.tool.isViewedImage() != viewedImages) break
                    tools += next.tool
                    index++
                }
                units += ChatStageUnit.ToolGroup(
                    groupId = "tools:${tools.first().id}",
                    tools = tools,
                    viewedImages = viewedImages,
                )
            }
            is TextBlock -> {
                // 空白正文不产生可见内容，也不作为阶段分界。
                if (block.text.isNotBlank()) {
                    if (stageId == null) stageId = "stage:${block.id}"
                    units += ChatStageUnit.Report(block)
                    hasReport = true
                }
                index++
            }
            is ApprovalBlock, is QuestionBlock, is ErrorBlock -> {
                if (stageId == null) {
                    // 开头还没有过程或正文：卡片单独成段，避免后面的阶段头跑到卡片前面去。
                    stages += ChatStage("stage:${block.id}", listOf(ChatStageUnit.Card(block)))
                } else {
                    units += ChatStageUnit.Card(block)
                }
                index++
            }
        }
    }
    flush()
    return stages
}

/**
 * 单个阶段的展开判定（纯函数）：
 * - 用户手动展开/收起优先；
 * - 运行中（或运行中曾自动展开过）保持展开，完成瞬间不收起高度，避免闪跳和滚动跳动；
 * - 中断、等待确认/失败、过程项不超过 1 项、包含子 Agent / 图片查看时沿用旧规则默认展开；
 * - 其余已完成的阶段默认收起成一行阶段汇报头，正文仍照常显示。
 */
internal fun resolveStageExpanded(
    override: Boolean?,
    everLive: Boolean,
    stage: ChatStage,
    interrupted: Boolean,
): Boolean {
    if (override != null) return override
    if (!stage.hasProcess) return true
    return everLive || interrupted || stage.hasToolAttention || stage.processItemCount <= 1 || stage.hasSpecialTool
}

/**
 * 用户消息左侧的旋转加载圆：提交中与等待主机确认统一由圆表达，不再显示任何提交 / 受理文字状态。
 * 失败或未知状态不显示圆，仍保留错误说明与“重试 / 编辑后重发”。
 */
internal fun userMessageShowsPending(sendState: SendState): Boolean =
    sendState == SendState.SENDING || sendState == SendState.ACCEPTED

/** 助手消息开头“已查看 N 张图片”看图组的入场单元 key（与阶段头、块 key 区分）。 */
internal const val AssistantGalleryUnitKey: String = "gallery"

/**
 * 一条消息用于渲染的原始块序列：优先使用持久化的 blocks（旧记录走 [legacyMessageBlocks] 兼容迁移），
 * 再把尚未并入 blocks 的审批 / 提问 / 错误字段补到末尾，保持旧版展示行为。
 */
internal fun chatMessageBlocks(message: ChatMessage): List<MessageContentBlock> {
    val base = if (message.blocks.isNotEmpty()) message.blocks else legacyMessageBlocks(message)
    return buildList {
        addAll(base)
        if (base.none { it is ApprovalBlock }) message.safetyGate?.let { add(ApprovalBlock("gate:${it.id}", it)) }
        if (base.none { it is QuestionBlock }) message.questionGate?.let { add(QuestionBlock("question:${it.eventId}", it)) }
        if (base.none { it is ErrorBlock }) message.error?.let { add(ErrorBlock("error:${message.id}", it)) }
    }
}

/**
 * 助手消息首次出现时需要登记为“已见”的入场单元 key：开头看图组 + 各阶段头、思考行、工具组、正文与卡片。
 * 列表把助手消息拆成多个 item 后，不再有整行 composable 负责登记，改由列表在消息已有历史内容时统一登记。
 */
internal fun assistantPrimingKeys(message: ChatMessage): List<String> = buildList {
    add(AssistantGalleryUnitKey)
    buildChatStages(chatMessageBlocks(message)).forEach { stage -> addAll(stage.entranceKeys) }
}

internal fun restoredMotionKeys(message: ChatMessage): List<String> = buildList {
    val id = message.id
    add("u:$id")
    add("waiting")
    add(ChatItemKeys.footer(id))
    add(ChatItemKeys.captures(id))
    add(ChatItemKeys.delivery(id))
    add(ChatItemKeys.interrupted(id))
    if (message.role == com.deskone.core.model.MessageRole.ASSISTANT) {
        addAll(assistantPrimingKeys(message))
        message.toolCalls.forEach { add("tools:" + it.id) }
        message.blocks.filterIsInstance<ToolCallBlock>().forEach { add("tools:" + it.tool.id) }
        message.safetyGate?.let { add("approval:" + it.id) }
    }
}
