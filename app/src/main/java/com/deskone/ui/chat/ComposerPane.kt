package com.deskone.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.view.DragEvent as AndroidDragEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatThread
import com.deskone.core.model.effortTitle
import com.deskone.data.image.CompressedImage
import com.deskone.data.image.ImageCompressor
import com.deskone.dsh.AgentInputImage
import com.deskone.dsh.AgentSessionCapabilities
import com.deskone.state.ProviderRecord
import com.deskone.state.SettingsSection
import com.deskone.state.VisualPolicy
import com.deskone.theme.DeskType
import com.deskone.theme.LocalDeskPalette
import com.deskone.ui.components.AnchoredPopup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private data class PendingImage(val id: String, val image: CompressedImage)

/**
 * 输入框底部：左边是 +（文件引用、选图、粘贴图片）与当前 Agent 的权限模式，
 * 右边是 Agent · 模型 · 思考强度。图片在加入时压缩，按当前模型声明判断是否允许发送。
 */
@Composable
fun ComposerPane(
    graph: AppGraph,
    thread: ChatThread,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: (List<AgentInputImage>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val agentThreadId by graph.agent.activeThreadId.collectAsState()
    val streaming = agentThreadId == thread.id || thread.messages.lastOrNull()?.streaming == true
    val allCaps by graph.agent.threadCapabilities.collectAsState()
    val caps = allCaps[thread.id]
    val snapshot by graph.agent.snapshot.collectAsState()
    val providers by graph.providers.providers.collectAsState()
    val info = snapshot.backends.firstOrNull { it.id == thread.backend.wire }
    val activeRecord = providers.firstOrNull { it.id == info?.activeChannel?.id && !it.pending }
        ?: providers.firstOrNull { thread.backend.wire in it.bindings && it.available && !it.pending }
    val loggedInAccount = info?.authOk == true && info.activeChannel == null
    val supportsImages = VisualPolicy.supportsImages(activeRecord, caps?.model, loggedInAccount, caps?.images != null)
    val maxImages = (caps?.images?.maxImagesPerMessage ?: 0).takeIf { it > 0 } ?: 4
    val targetBytes = minOf(5L * 1024 * 1024, (caps?.images?.maxImageBytes ?: 0L).takeIf { it > 0 } ?: (2L * 1024 * 1024))
    val pendingImages = remember(thread.id) { mutableStateListOf<PendingImage>() }
    var imageBusy by remember(thread.id) { mutableStateOf(false) }
    var imageMessage by remember(thread.id) { mutableStateOf<String?>(null) }
    var addExpanded by remember { mutableStateOf(false) }
    var plusAnchor by remember { mutableStateOf(Rect.Zero) }
    val dropHover = remember { mutableStateOf(false) }

    fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    fun addUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (!supportsImages) { imageMessage = "当前模型不支持图片"; return }
        val room = maxImages - pendingImages.size
        if (room <= 0) { imageMessage = "最多发送 $maxImages 张图片"; return }
        imageBusy = true; imageMessage = null
        scope.launch {
            val results = withContext(Dispatchers.IO) {
                uris.take(room).map { uri ->
                    runCatching {
                        ImageCompressor(maxEdge = 2048, maxBytes = targetBytes).compress({ resolver.openInputStream(uri) }, displayName(uri))
                    }
                }
            }
            results.forEach { result -> result.onSuccess { pendingImages += PendingImage(UUID.randomUUID().toString(), it) } }
            resultFailure(results)?.let { imageMessage = "图片处理失败：${it.message ?: "无法读取或压缩"}" }
            if (results.size < uris.size) imageMessage = "最多发送 $maxImages 张图片，多余的已忽略"
            imageBusy = false
        }
    }

    fun clipboardImageUris(): List<Uri> {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return emptyList()
        if (!cm.hasPrimaryClip()) return emptyList()
        val clip = cm.primaryClip ?: return emptyList()
        return (0 until clip.itemCount).mapNotNull { index ->
            val item = clip.getItemAt(index)
            item.uri ?: item.intent?.data
        }.filter { uri -> resolver.getType(uri)?.startsWith("image/") == true || uri.toString().contains("image", ignoreCase = true) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) addUris(listOf(uri)) }
    val addUrisNow by rememberUpdatedState<(List<Uri>) -> Unit> { uris -> addUris(uris) }
    val dropTarget = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { dropHover.value = true }
            override fun onExited(event: DragAndDropEvent) { dropHover.value = false }
            override fun onEnded(event: DragAndDropEvent) { dropHover.value = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropHover.value = false
                val uris = imageUris(event.toAndroidDragEvent().clipData)
                if (uris.isEmpty()) return false
                scope.launch { addUrisNow(uris) }
                return true
            }
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.V) {
                    val uris = clipboardImageUris()
                    if (uris.isNotEmpty()) { addUris(uris); true } else false
                } else false
            }
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event -> !imageBusy && imageUris(event.toAndroidDragEvent().clipData).isNotEmpty() },
                target = dropTarget,
            ),
        shape = RoundedCornerShape(20.dp),
        color = palette.composer,
        border = if (dropHover.value) BorderStroke(1.dp, palette.accent) else null,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 8.dp)) {
            if (pendingImages.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pendingImages.forEach { item ->
                        Box(Modifier.size(60.dp)) {
                            val bitmap = remember(item.id) { runCatching { BitmapFactory.decodeByteArray(Base64.decode(item.image.base64, Base64.NO_WRAP), 0, Base64.decode(item.image.base64, Base64.NO_WRAP).size).asImageBitmap() }.getOrNull() }
                            if (bitmap != null) Image(bitmap = bitmap, contentDescription = item.image.name ?: "待发送图片", contentScale = ContentScale.Crop, modifier = Modifier.size(60.dp).clip(RoundedCornerShape(12.dp)))
                            Box(Modifier.align(Alignment.TopEnd).size(20.dp).clip(CircleShape).background(palette.highest).clickable {
                                pendingImages.removeAll { it.id == item.id }; imageMessage = null
                            }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Close, contentDescription = "移除图片", tint = palette.textPrimary, modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                }
            }
            if (dropHover.value) Text("松开以添加图片", color = palette.accent, fontSize = DeskType.caption, modifier = Modifier.padding(bottom = 6.dp))
            if (imageBusy) Text("正在压缩图片（长边 2048）…", color = palette.accent, fontSize = DeskType.caption, modifier = Modifier.padding(bottom = 6.dp))
            if (pendingImages.isNotEmpty() && !supportsImages) Text("当前模型不支持图片，已选图片不允许发送，请先移除。", color = palette.danger, fontSize = DeskType.caption, modifier = Modifier.padding(bottom = 6.dp))
            imageMessage?.let { Text(it, color = palette.approval, fontSize = DeskType.caption, modifier = Modifier.padding(bottom = 6.dp)) }

            BasicTextField(
                value = draft,
                onValueChange = onDraftChange,
                textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.body, lineHeight = 22.sp),
                cursorBrush = SolidColor(palette.accent),
                maxLines = 8,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    if (!streaming && !imageBusy && (draft.isNotBlank() || pendingImages.isNotEmpty()) && supportsOrNoImages(pendingImages.size, supportsImages) && thread.backend != AgentBackend.NONE) {
                        val images = pendingImages.map { AgentInputImage(it.image.mediaType, it.image.base64, it.image.name) }
                        pendingImages.clear(); imageMessage = null; onSend(images)
                    }
                }),
                modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp, max = 176.dp),
                decorationBox = { inner ->
                    Box {
                        if (draft.isEmpty()) {
                            Text(
                                if (thread.backend == AgentBackend.NONE) "先选择 Agent，再输入要做的事" else if (thread.messages.isEmpty()) "说说要做什么，@ 可以引用文件" else "继续说，或者让它改点什么",
                                color = palette.textMuted, fontSize = DeskType.body,
                            )
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.onGloballyPositioned { plusAnchor = it.boundsInWindow() }) {
                    ComposerIconButton(Icons.Rounded.Add, "添加图片或引用文件") { addExpanded = true }
                }
                AnchoredPopup(expanded = addExpanded, onDismiss = { addExpanded = false }, anchorBounds = plusAnchor, alignEnd = false, modifier = Modifier.width(300.dp)) {
                    PopupCard {
                        PopupHeading("添加")
                        PopupOption("引用文件", "在输入框里插入 @", false) { onDraftChange((draft + "@").take(16_000)); addExpanded = false }
                        val reason = when { !supportsImages -> "当前模型不支持图片"; imageBusy -> "正在处理上一张图片"; pendingImages.size >= maxImages -> "最多发送 $maxImages 张图片"; else -> "从系统相册选取，自动压缩" }
                        PopupOption("选择图片", reason, false, enabled = supportsImages && !imageBusy && pendingImages.size < maxImages) {
                            addExpanded = false
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        PopupOption("粘贴图片", if (supportsImages) "从剪贴板读取图片" else "当前模型不支持图片", false, enabled = supportsImages && !imageBusy && pendingImages.size < maxImages) {
                            addExpanded = false
                            val uris = clipboardImageUris()
                            if (uris.isEmpty()) imageMessage = "剪贴板里没有图片" else addUris(uris)
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                PermissionModeChip(graph, thread, caps)
                Spacer(Modifier.weight(1f))
                AgentModelPicker(graph, thread, caps, activeRecord)
                Spacer(Modifier.width(6.dp))
                val canSend = (streaming || (!imageBusy && (draft.isNotBlank() || pendingImages.isNotEmpty()) && supportsOrNoImages(pendingImages.size, supportsImages))) && thread.backend != AgentBackend.NONE
                Box(
                    modifier = Modifier.size(32.dp).clip(CircleShape).background(if (!streaming && canSend) palette.sendBg else palette.high).clickable(enabled = streaming || canSend) {
                        if (streaming) graph.agent.stop()
                        else {
                            val images = pendingImages.map { AgentInputImage(it.image.mediaType, it.image.base64, it.image.name) }
                            pendingImages.clear(); imageMessage = null; onSend(images)
                        }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (streaming) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                        contentDescription = if (streaming) "停止" else "发送",
                        tint = when { streaming -> palette.textPrimary; canSend -> palette.sendFg; else -> palette.textMuted },
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

private fun supportsOrNoImages(count: Int, supported: Boolean): Boolean = count == 0 || supported
private fun resultFailure(results: List<Result<CompressedImage>>): Throwable? = results.firstNotNullOfOrNull { it.exceptionOrNull() }

private fun imageUris(clip: ClipData?): List<Uri> {
    if (clip == null) return emptyList()
    return (0 until clip.itemCount).mapNotNull { index -> clip.getItemAt(index).let { it.uri ?: it.intent?.data } }
}

@Composable
private fun ComposerIconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Box(modifier = Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = palette.textSecondary, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun PermissionModeChip(graph: AppGraph, thread: ChatThread, caps: AgentSessionCapabilities?) {
    val palette = LocalDeskPalette.current
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val modes = caps?.modes.orEmpty()
    val current = modes.firstOrNull { it.id == caps?.mode }
    val title = current?.label ?: modes.firstOrNull()?.label ?: "权限模式"
    val icon = if (caps?.mode?.contains("bypass", ignoreCase = true) == true || caps?.mode == "full-access") Icons.Rounded.LockOpen else Icons.Rounded.Shield
    val enabled = modes.isNotEmpty()

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier.height(30.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled) { expanded = true }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, contentDescription = null, tint = if (enabled) palette.textSecondary else palette.textMuted, modifier = Modifier.size(15.dp))
            Text(title, color = if (enabled) palette.textSecondary else palette.textMuted, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp))
            if (enabled) Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(15.dp))
        }
    }
    AnchoredPopup(expanded = expanded, onDismiss = { expanded = false }, anchorBounds = anchor, alignEnd = false, modifier = Modifier.width(300.dp)) {
        PopupCard {
            PopupHeading("${thread.backend.label} · 权限模式")
            if (modes.isEmpty()) Text("当前会话没有报告可切换的权限模式", color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(10.dp))
            Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                modes.forEach { mode ->
                    PopupOption(title = mode.label, subtitle = mode.description, selected = mode.id == caps?.mode, onClick = {
                        graph.agent.setMode(thread.id, mode.id); expanded = false
                    })
                }
            }
        }
    }
}

@Composable
private fun AgentModelPicker(graph: AppGraph, thread: ChatThread, caps: AgentSessionCapabilities?, activeRecord: ProviderRecord?) {
    val palette = LocalDeskPalette.current
    val snapshot by graph.agent.snapshot.collectAsState()
    val installProgress by graph.agent.installProgress.collectAsState()
    val busyBackends by graph.agent.busy.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }

    fun statusOf(backend: AgentBackend): String {
        if (backend == AgentBackend.NONE) return ""
        val info = snapshot.backends.firstOrNull { it.id == backend.wire }
        return when {
            backend.wire in busyBackends || installProgress[backend.wire] != null -> "安装中"
            info == null -> if (graph.engine.status.value.ready) "" else "等待运行时"
            !info.installed -> "未安装"
            info.authMissing -> "未登录"
            else -> ""
        }
    }

    val modelLabel = caps?.model?.let { id -> caps.models.firstOrNull { it.id == id }?.label ?: activeRecord?.models?.firstOrNull { it.id == id }?.displayName ?: id }
    val effortLabel = caps?.effort?.takeIf { it.isNotBlank() }?.let(::effortTitle)
    val label = if (thread.backend == AgentBackend.NONE) "选择 Agent" else listOfNotNull(thread.backend.label, modelLabel, effortLabel).joinToString(" · ")

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier.height(30.dp).clip(RoundedCornerShape(10.dp)).clickable { expanded = true }.padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = palette.textSecondary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 240.dp))
            val status = statusOf(thread.backend)
            if (status.isNotEmpty()) Text(" · $status", color = palette.approval, fontSize = DeskType.detail, maxLines = 1)
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(16.dp))
        }
    }

    AnchoredPopup(expanded = expanded, onDismiss = { expanded = false }, anchorBounds = anchor, modifier = Modifier.width(340.dp)) {
        PopupCard {
            PopupHeading("Agent")
            AgentBackend.entries.filter { it != AgentBackend.NONE }.forEach { backend ->
                PopupOption(title = backend.label, subtitle = statusOf(backend).ifEmpty { null }, selected = backend == thread.backend, onClick = {
                    graph.settings.selectAgentBackend(backend)
                    graph.threads.switchBackend(thread.id, backend)
                    expanded = false
                })
            }
            val info = snapshot.backends.firstOrNull { it.id == thread.backend.wire }
            if (thread.backend != AgentBackend.NONE && info != null && !info.installed && !info.stale) {
                val installing = thread.backend.wire in busyBackends || installProgress[thread.backend.wire] != null
                Box(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp).fillMaxWidth().height(34.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (installing) palette.high else palette.accent).clickable(enabled = !installing) { graph.agent.installBackend(thread.backend.wire) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (installing) "正在安装 ${thread.backend.label}" else "下载 ${thread.backend.label}", color = if (installing) palette.textSecondary else palette.onAccent, fontSize = DeskType.detail, fontWeight = FontWeight.SemiBold)
                }
            }
            if (thread.backend != AgentBackend.NONE) {
                caps?.models?.takeIf { it.isNotEmpty() }?.let { list ->
                    PopupDivider()
                    PopupHeading("模型")
                    Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                        list.forEach { item ->
                            PopupOption(title = item.label, subtitle = item.description, selected = item.id == caps.model, onClick = {
                                graph.agent.setModel(thread.id, item.id); expanded = false
                            })
                        }
                    }
                }
                // 优先使用当前服务商模型的推理档位；走账号登录没有模型配置时才回落到会话能力。
                val levels = VisualPolicy.reasoningLevels(activeRecord, caps?.model, caps?.efforts.orEmpty().map { it.id })
                if (levels.isNotEmpty()) {
                    PopupDivider()
                    PopupHeading("思考强度")
                    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                        levels.forEach { level ->
                            val hostOption = caps?.efforts?.firstOrNull { it.id == level }
                            val tier = activeRecord?.models?.firstOrNull { it.id == caps?.model }?.tiers?.firstOrNull { it.level == level }
                            PopupOption(
                                title = hostOption?.label?.takeIf { it.isNotBlank() } ?: effortTitle(level),
                                subtitle = tier?.apiValue?.takeIf { it.isNotBlank() }?.let { "档位 $level · API 参数 $it" } ?: hostOption?.description ?: level,
                                selected = caps?.effort == level,
                                onClick = { graph.agent.setEffort(thread.id, level); expanded = false },
                            )
                        }
                    }
                }
            }
            PopupDivider()
            PopupOption("管理模型与 Agent", null, false) { graph.shell.openSettings(SettingsSection.MODELS); expanded = false }
        }
    }
}

@Composable
internal fun PopupCard(content: @Composable () -> Unit) {
    val palette = LocalDeskPalette.current
    Surface(shape = RoundedCornerShape(16.dp), color = palette.container, border = null, shadowElevation = 16.dp) {
        Column(Modifier.fillMaxWidth().padding(6.dp)) { content() }
    }
}

@Composable
internal fun PopupHeading(text: String) {
    Text(text, color = LocalDeskPalette.current.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 2.dp))
}

@Composable
internal fun PopupDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).height(0.7.dp).background(LocalDeskPalette.current.subtle))
}

@Composable
internal fun PopupOption(title: String, subtitle: String?, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val palette = LocalDeskPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) palette.textPrimary else palette.textMuted.copy(alpha = 0.55f), fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = palette.textMuted, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(Icons.Rounded.Check, contentDescription = "已选", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
    }
}