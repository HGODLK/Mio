package com.deskone.ui.sidebar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.AgentTask
import com.deskone.core.model.ChatThread
import com.deskone.core.model.TaskPhase
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.PhaseLabel
import com.deskone.ui.chat.PopupOption
import com.deskone.ui.components.DeskGlassDefaults
import com.deskone.ui.components.DeskIconButton
import com.deskone.motion.deskTween

/** 侧栏会话行：单击打开；长按/右键出菜单；悬停显示置顶与更多快捷；鼠标悬停时可拖到其他工作区。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SidebarThreadRow(
    thread: ChatThread,
    selected: Boolean,
    active: Boolean,
    subtitle: String?,
    indent: Boolean,
    pinned: Boolean,
    onOpen: () -> Unit,
    onMenu: (Rect) -> Unit,
    onQuickPin: () -> Unit,
    dragging: Boolean = false,
    onDragStart: ((Offset) -> Unit)? = null,
    onDrag: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    val selectionHost = LocalSidebarSelection.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var bounds by remember { mutableStateOf(Rect.Zero) }
    var dragOrigin by remember { mutableStateOf(Offset.Zero) }
    var dragDelta by remember { mutableFloatStateOf(0f) }
    var dragVisualX by remember { mutableFloatStateOf(0f) }
    var dragVisualY by remember { mutableFloatStateOf(0f) }
    val dragStartRef = rememberUpdatedState(onDragStart)
    val dragRef = rememberUpdatedState(onDrag)
    val dragEndRef = rememberUpdatedState(onDragEnd)
    val dragState = rememberDraggableState { delta ->
        dragDelta += delta
        dragVisualX = 0f
        dragVisualY = dragDelta
        dragRef.value?.invoke(bounds.topLeft + dragOrigin + Offset(0f, dragDelta))
    }
    val dragEnabled = hovered && onDragStart != null
    val menu = rememberUpdatedState(onMenu)
    val touchDrag = !hovered && onDragStart != null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (dragging) 1f else 0f)
            // 拖动行整体跟手抬起，松手后由父级迁移/落位；只在图层阶段读帧。
            .graphicsLayer {
                if (dragging) {
                    translationX = dragVisualX
                    translationY = dragVisualY
                    scaleX = 1.015f
                    scaleY = 1.015f
                    alpha = 0.94f
                }
            }
            .padding(start = if (indent) 24.dp else 0.dp, top = 1.dp, bottom = 1.dp)
            .sidebarSelectionItem(thread.id)
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .clip(RoundedCornerShape(DeskGlassDefaults.ThreadSelectedCornerRadius))
            .background(
                when {
                    // 有共享选中外壳时背景由外壳连续移动，行内只保留悬停反馈。
                    selected && selectionHost == null -> palette.accent.copy(alpha = 0.12f)
                    selected -> Color.Transparent
                    hovered -> palette.hover
                    else -> Color.Transparent
                },
            )
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(thread.id, touchDrag) {
                if (!touchDrag) return@pointerInput
                var origin = Offset.Zero
                var delta = Offset.Zero
                var moving = false
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        origin = bounds.topLeft + it
                        delta = Offset.Zero
                        dragVisualX = 0f
                        dragVisualY = 0f
                        moving = false
                    },
                    onDrag = { change, amount ->
                        delta += amount
                        if (!moving && delta.getDistance() > viewConfiguration.touchSlop) {
                            moving = true
                            dragStartRef.value?.invoke(origin)
                        }
                        if (moving) {
                            change.consume()
                            dragVisualX = delta.x
                            dragVisualY = delta.y
                            dragRef.value?.invoke(origin + delta)
                        }
                    },
                    onDragEnd = {
                        dragVisualX = 0f
                        dragVisualY = 0f
                        if (moving) dragEndRef.value?.invoke() else menu.value(bounds)
                    },
                    onDragCancel = {
                        dragVisualX = 0f
                        dragVisualY = 0f
                        if (moving) {
                            dragRef.value?.invoke(Offset(-1f, -1f))
                            dragEndRef.value?.invoke()
                        }
                    },
                )
            }
            .pointerInput(thread.id) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            event.changes.forEach { it.consume() }
                            menu.value(bounds)
                        }
                    }
                }
            }
            .combinedClickable(
                onClick = onOpen,
                onLongClick = if (touchDrag) null else ({ onMenu(bounds) }),
            )
            .draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                enabled = dragEnabled,
                onDragStarted = { local ->
                    dragOrigin = local
                    dragDelta = 0f
                    dragVisualX = 0f
                    dragVisualY = 0f
                    dragStartRef.value?.invoke(bounds.topLeft + local)
                },
                onDragStopped = {
                    dragVisualX = 0f
                    dragVisualY = 0f
                    dragEndRef.value?.invoke()
                },
            )
            .heightIn(min = 36.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = thread.title,
                color = if (selected) palette.textPrimary else palette.textSecondary,
                fontSize = DeskType.detail,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val secondary = listOfNotNull(
                subtitle,
                thread.backend.takeIf { it != AgentBackend.NONE }?.label,
            ).joinToString(" · ")
            if (secondary.isNotEmpty()) {
                Text(
                    secondary,
                    color = palette.textMuted,
                    fontSize = DeskType.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Box(Modifier.width(78.dp), contentAlignment = Alignment.CenterEnd) {
            if (hovered) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.DragIndicator,
                        contentDescription = "拖到其他工作区",
                        tint = palette.textMuted,
                        modifier = Modifier.size(14.dp),
                    )
                    DeskIconButton(
                        icon = Icons.Rounded.PushPin,
                        contentDescription = if (pinned) "取消置顶" else "置顶",
                        onClick = onQuickPin,
                        selected = pinned,
                        size = 26.dp,
                        iconSize = 14.dp,
                    )
                    DeskIconButton(
                        icon = Icons.Rounded.MoreHoriz,
                        contentDescription = "更多操作",
                        onClick = { onMenu(bounds) },
                        size = 26.dp,
                        iconSize = 14.dp,
                    )
                }
            } else {
                val phase = AgentTask.of(thread, active).phase
                val showPhase = active || phase == TaskPhase.APPROVAL || phase == TaskPhase.QUESTION ||
                    phase == TaskPhase.UNKNOWN || phase == TaskPhase.FAILED
                if (showPhase) {
                    val latest = thread.messages.lastOrNull()
                    val label = when {
                        phase != TaskPhase.RUNNING -> phase.label
                        latest?.thinkingRunning == true -> "思考中"
                        latest?.toolCalls?.any { it.status == com.deskone.core.model.ToolCallStatus.RUNNING } == true -> "执行中"
                        else -> "回复中"
                    }
                    PhaseLabel(phase, label)
                } else {
                    Text(
                        if (phase == TaskPhase.DONE) "✓ " + relativeTime(thread.updatedAt) else relativeTime(thread.updatedAt),
                        color = palette.textMuted,
                        fontSize = DeskType.caption,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 会话行与内联改名条的统一入口：改名时原地替换该行，不再弹窗。 */
@Composable
internal fun SidebarThreadSlot(
    graph: AppGraph,
    thread: ChatThread,
    selected: Boolean,
    active: Boolean,
    subtitle: String?,
    indent: Boolean,
    pinned: Boolean,
    renaming: Boolean,
    renameValue: String,
    onRenameValue: (String) -> Unit,
    onRenameSave: () -> Unit,
    onRenameSkip: () -> Unit,
    onOpen: () -> Unit,
    onMenu: (Rect) -> Unit,
    onQuickPin: (() -> Unit)? = null,
    dragging: Boolean = false,
    onDragStart: ((Offset) -> Unit)? = null,
    onDrag: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
) {
    // 新建/迁移进入列表时一次淡入上移；改名时原位交叉淡入并平滑改高，不重播入场。
    Box(Modifier.fillMaxWidth().sidebarEnterOnce(thread.id)) {
        AnimatedContent(
            targetState = renaming,
            transitionSpec = {
                (fadeIn(deskTween(180)) + slideInVertically(deskTween(220)) { -it / 10 })
                    .togetherWith(fadeOut(deskTween(120)))
                    .using(SizeTransform(clip = false) { _, _ -> deskTween(200) })
            },
            label = "会话行原地改名",
        ) { isRenaming ->
            if (isRenaming) {
                SidebarInlineRename(
                    value = renameValue,
                    onValueChange = onRenameValue,
                    onSave = onRenameSave,
                    onSkip = onRenameSkip,
                    label = "会话名称",
                    modifier = Modifier.padding(start = if (indent) 20.dp else 0.dp),
                )
            } else {
                SidebarThreadRow(
                    thread = thread,
                    selected = selected,
                    active = active,
                    subtitle = subtitle,
                    indent = indent,
                    pinned = pinned,
                    onOpen = onOpen,
                    onMenu = onMenu,
                    onQuickPin = onQuickPin ?: { graph.threads.togglePin(thread.id) },
                    dragging = dragging,
                    onDragStart = onDragStart,
                    onDrag = onDrag,
                    onDragEnd = onDragEnd,
                )
            }
        }
    }
}

/** 会话长按/右键菜单：置顶、重命名、绑定工作区（内部页）与归档。 */
@Composable
internal fun ThreadActionsMenu(
    thread: ChatThread,
    pinned: Boolean,
    onDismiss: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onBind: () -> Unit,
    onArchive: () -> Unit,
) {
    SidebarActions(thread.title, onDismiss) {
        PopupOption(if (pinned) "取消置顶" else "置顶", null, false, onClick = onTogglePin)
        PopupOption("重命名", null, false, onClick = onRename)
        PopupOption("绑定工作区", null, false, onClick = onBind)
        PopupOption("归档", null, false, onClick = onArchive)
    }
}