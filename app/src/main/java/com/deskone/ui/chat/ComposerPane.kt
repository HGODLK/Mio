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
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isAltPressed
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
import com.deskone.core.model.ModelLabels
import com.deskone.core.model.NativeModelRouting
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
import com.deskone.motion.deskTween
import com.deskone.ui.components.AnchoredPopup
import com.deskone.ui.components.DeskBackdropGlass
import com.deskone.ui.components.DeskGlassDefaults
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
    onSend: (List<AgentInputImage>) -> Boolean,
    modifier: Modifier = Modifier,
    backdropLayer: GraphicsLayer? = null,
    backdropBounds: () -> Rect = { Rect.Zero },
) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val runningThreads by graph.agent.runningThreads.collectAsState()
    val streaming = thread.id in runningThreads
    val allCaps by graph.agent.threadCapabilities.collectAsState()
    val caps = allCaps[thread.id]
    val snapshot by graph.agent.snapshot.collectAsState()
    val providers by graph.providers.providers.collectAsState()
    val info = snapshot.backends.firstOrNull { it.id == thread.backend.wire }
    val activeRecord = providers.firstOrNull { thread.backend.wire in it.bindings && it.available && !it.pending }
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

    var field by remember(thread.id) {
        mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(draft, androidx.compose.ui.text.TextRange(draft.length)))
    }
    val displayField = if (field.text == draft) field else
        androidx.compose.ui.text.input.TextFieldValue(draft, androidx.compose.ui.text.TextRange(draft.length))
    androidx.compose.runtime.SideEffect { if (field != displayField) field = displayField }
    val inputFocus = remember { FocusRequester() }
    var mention by remember(thread.id) { mutableStateOf<androidx.compose.ui.text.TextRange?>(null) }
    mention?.let { range ->
        com.deskone.ui.FileChooser(graph, { mention = null; inputFocus.requestFocus() }) { path ->
            val reference = if (path.any { it.isWhitespace() }) "@\"$path\" " else "@$path "
            val updated = draft.replaceRange(range.min, range.max, reference)
            field = androidx.compose.ui.text.input.TextFieldValue(updated, androidx.compose.ui.text.TextRange(range.min + reference.length))
            onDraftChange(updated)
        }
    }
    val shell by graph.shell.state.collectAsState()
    LaunchedEffect(shell.composerFocus) {
        if (shell.composerFocus > 0) inputFocus.requestFocus()
    }
    val canSend = !streaming && !imageBusy && (draft.isNotBlank() || pendingImages.isNotEmpty()) &&
        supportsOrNoImages(pendingImages.size, supportsImages) && thread.backend != AgentBackend.NONE
    fun submit() {
        if (!canSend) return
        val images = pendingImages.map { AgentInputImage(it.image.mediaType, it.image.base64, it.image.name) }
        if (onSend(images)) {
            pendingImages.clear()
            imageMessage = null
        }
    }

    val lightSurface = palette.base.luminance() > 0.5f
    DeskBackdropGlass(
        backdropLayer = backdropLayer,
        backdropBounds = backdropBounds,
        modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp)
            .onPreviewKeyEvent { event ->
                if ((event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isShiftPressed && !event.isAltPressed && field.composition == null) {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) submit()
                    true
                } else if (event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.V) {
                    val uris = clipboardImageUris()
                    if (uris.isNotEmpty()) { addUris(uris); true } else false
                } else false
            }
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event -> !imageBusy && imageUris(event.toAndroidDragEvent().clipData).isNotEmpty() },
                target = dropTarget,
            ),
        shape = RoundedCornerShape(DeskGlassDefaults.CornerRadius),
        blurRadius = DeskGlassDefaults.BlurRadius,
        containerColor = if (lightSurface) Color.White.copy(alpha = 0.42f) else palette.container.copy(alpha = DeskGlassDefaults.DarkContainerAlpha),
        fallbackColor = if (lightSurface) Color(0xFFF6F7F8) else palette.container,
        border = BorderStroke(1.dp, if (lightSurface) Color(0xFFE0E2E6) else Color.White.copy(alpha = 0.14f)),
        shadowElevation = if (lightSurface) 6.dp else 8.dp,
        priority = 5,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 8.dp)) {
            if (pendingImages.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pendingImages.forEach { item ->
                        Box(Modifier.size(60.dp)) {
                            val bitmap = remember(item.id) {
                                runCatching {
                                    val raw = Base64.decode(item.image.base64, Base64.NO_WRAP)
                                    BitmapFactory.decodeByteArray(raw, 0, raw.size).asImageBitmap()
                                }.getOrNull()
                            }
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
                value = displayField,
                onValueChange = { next ->
                    field = next
                    if (next.text != draft) {
                        val cursor = next.selection.end
                        if (next.composition == null && next.text.length == draft.length + 1 &&
                            next.text.getOrNull(cursor - 1) == '@' && (cursor == 1 || next.text.getOrNull(cursor - 2)?.isWhitespace() == true)
                        ) mention = androidx.compose.ui.text.TextRange(cursor - 1, cursor)
                        onDraftChange(next.text)
                    }
                },
                textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.body, lineHeight = 22.sp),
                cursorBrush = SolidColor(palette.accent),
                maxLines = 8,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.focusRequester(inputFocus).fillMaxWidth().heightIn(min = 24.dp, max = 176.dp).animateContentSize(deskTween(210)),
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
                AnchoredPopup(expanded = addExpanded, onDismiss = { addExpanded = false }, anchorBounds = plusAnchor, alignEnd = false, modifier = Modifier.width(210.dp)) {
                    PopupCard {
                        PopupOption("引用文件", null, false) { mention = displayField.selection; addExpanded = false }
                        val imageDisabledReason = when {
                            !supportsImages -> "当前模型不支持图片"
                            imageBusy -> "正在处理上一张图片"
                            pendingImages.size >= maxImages -> "最多 $maxImages 张图片"
                            else -> null
                        }
                        PopupOption("选择图片", imageDisabledReason, false, enabled = imageDisabledReason == null) {
                            addExpanded = false
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        PopupOption("粘贴图片", imageDisabledReason, false, enabled = imageDisabledReason == null) {
                            addExpanded = false
                            val uris = clipboardImageUris()
                            if (uris.isEmpty()) imageMessage = "剪贴板里没有图片" else addUris(uris)
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                Box(Modifier.weight(0.42f), contentAlignment = Alignment.CenterStart) {
                    PermissionModeChip(graph, thread, caps)
                }
                Box(Modifier.weight(0.58f), contentAlignment = Alignment.CenterEnd) {
                    AgentModelPicker(graph, thread, caps, activeRecord)
                }
                Spacer(Modifier.width(6.dp))
                SendActionButton(
                    streaming = streaming,
                    enabled = streaming || canSend,
                    onStop = { graph.agent.stop(thread.id) },
                    onSend = ::submit,
                )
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

/** 发送/停止共用一个按钮：按下立即缩放与变色，状态切换短淡入，不改变输入框焦点。 */
@Composable
private fun SendActionButton(streaming: Boolean, enabled: Boolean, onStop: () -> Unit, onSend: () -> Unit) {
    val palette = LocalDeskPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) 0.88f else 1f, deskTween(if (pressed) 90 else 150), label = "发送按压")
    val background by animateColorAsState(if (!streaming && enabled) palette.sendBg else palette.high, deskTween(140), label = "发送背景")
    Box(
        modifier = Modifier.size(34.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape)
            .background(background)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) { if (streaming) onStop() else onSend() },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(targetState = streaming, animationSpec = deskTween(110), label = "发送与停止") { isStop ->
            Icon(
                imageVector = if (isStop) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                contentDescription = if (isStop) "停止" else "发送",
                tint = when { isStop -> palette.textPrimary; enabled -> palette.sendFg; else -> palette.textMuted },
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun PermissionModeChip(graph: AppGraph, thread: ChatThread, caps: AgentSessionCapabilities?) {
    val palette = LocalDeskPalette.current
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val modes = caps?.modes.orEmpty()
    val current = modes.firstOrNull { it.id == caps?.mode }
    val title = if (current != null) ModelLabels.modeTitle(current.id, current.label)
        else modes.firstOrNull()?.let { ModelLabels.modeTitle(it.id, it.label) } ?: "权限模式"
    val icon = if (caps?.mode?.contains("bypass", ignoreCase = true) == true || caps?.mode == "full-access") Icons.Rounded.LockOpen else Icons.Rounded.Shield
    val enabled = modes.isNotEmpty()

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier.height(30.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled) { expanded = true }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, contentDescription = null, tint = if (enabled) palette.textSecondary else palette.textMuted, modifier = Modifier.size(15.dp))
            Text(title, color = if (enabled) palette.textSecondary else palette.textMuted, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).widthIn(max = 170.dp))
            if (enabled) Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = palette.textMuted, modifier = Modifier.size(15.dp))
        }
    }
    AnchoredPopup(expanded = expanded, onDismiss = { expanded = false }, anchorBounds = anchor, alignEnd = false, modifier = Modifier.width(300.dp)) {
        PopupCard {
            PopupHeading("${thread.backend.label} · 权限模式")
            if (modes.isEmpty()) Text("当前会话没有报告可切换的权限模式", color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(10.dp))
            Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                modes.forEach { mode ->
                    PopupOption(title = ModelLabels.modeTitle(mode.id, mode.label), subtitle = mode.description, selected = mode.id == caps?.mode, onClick = {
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

    val options = VisualPolicy.modelOptions(activeRecord, caps?.models.orEmpty())
    val providers by graph.providers.providers.collectAsState()
    val names = remember(providers) {
        providers.flatMap { it.models }.associate { it.id.trim() to it.displayName.ifBlank { ModelLabels.pretty(it.id) } }
    }
    val modelId = ModelLabels.extractModelId(caps?.model.orEmpty())
    val modelLabel = modelId.takeIf { it.isNotBlank() }?.let { id ->
        options.firstOrNull { it.id == id }?.label?.let { label -> ModelLabels.display(id, names + (id to label)) }
            ?: ModelLabels.display(id, names)
    }
    val effortLabel = caps?.effort?.takeIf { it.isNotBlank() }?.let(::effortTitle)
    val label = if (thread.backend == AgentBackend.NONE) "选择 Agent" else listOfNotNull(thread.backend.label, modelLabel, effortLabel).joinToString(" · ")

    Box(Modifier.onGloballyPositioned { anchor = it.boundsInWindow() }) {
        Row(
            modifier = Modifier.height(30.dp).clip(RoundedCornerShape(10.dp)).clickable { expanded = true }.padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = palette.textSecondary, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).widthIn(max = 240.dp))
            val status = statusOf(thread.backend)
            if (status.isNotEmpty()) Text(" · $status", Modifier.widthIn(max = 70.dp), color = palette.approval, fontSize = DeskType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                options.takeIf { it.isNotEmpty() }?.let { list ->
                    PopupDivider()
                    PopupHeading(activeRecord?.let { "模型 · ${it.name}" } ?: "模型")
                    list.forEach { item ->
                        PopupOption(title = ModelLabels.display(item.id, names + (item.id to item.label)), subtitle = item.description, selected = item.id == modelId, onClick = {
                            val providerIds = activeRecord?.models?.map { it.id.trim() }.orEmpty()
                            val sessionModel = NativeModelRouting.sessionModelId(thread.backend, item.id, providerIds)
                            graph.agent.setModel(thread.id, sessionModel, graph.shell::showToast); expanded = false
                        })
                    }
                }
                // 优先使用当前服务商模型的推理档位；走账号登录没有模型配置时才回落到会话能力。
                val levels = VisualPolicy.reasoningLevels(activeRecord, modelId.takeIf { it.isNotBlank() }, caps?.efforts.orEmpty().map { it.id })
                if (levels.isNotEmpty()) {
                    PopupDivider()
                    PopupHeading("思考强度")
                    levels.forEach { level ->
                        PopupOption(
                            title = effortTitle(level),
                            subtitle = null,
                            selected = caps?.effort == level,
                            onClick = { graph.agent.setEffort(thread.id, level, graph.shell::showToast); expanded = false },
                        )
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
    val maxPopupHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.72f).coerceIn(220f, 560f).dp
    Surface(
        modifier = Modifier.fillMaxWidth().padding(2.dp),
        shape = RoundedCornerShape(18.dp),
        color = palette.container,
        border = BorderStroke(1.dp, palette.strong.copy(alpha = 0.55f)),
        shadowElevation = 12.dp,
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxPopupHeight).verticalScroll(rememberScrollState()).padding(6.dp)) { content() }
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
        modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(RoundedCornerShape(10.dp))
            .background(if (selected) palette.high.copy(alpha = 0.75f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) palette.textPrimary else palette.textMuted.copy(alpha = 0.55f), fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = palette.textMuted, fontSize = DeskType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(Icons.Rounded.Check, contentDescription = "已选", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
    }
}
