package com.mio.ui.chat

import com.mio.ui.fileDrop
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.view.DragEvent as AndroidDragEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mio.AppGraph
import com.mio.core.model.AgentBackend
import com.mio.core.model.ChatThread
import com.mio.data.image.CompressedImage
import com.mio.data.image.ImageCompressor
import com.mio.dsh.AgentInputImage
import com.mio.dsh.AgentSessionCapabilities
import com.mio.motion.deskTween
import com.mio.state.SettingsSection
import com.mio.state.VisualPolicy
import com.mio.state.platformModes
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.tools.Page
import com.mio.ui.components.AnchoredPopup
import com.mio.ui.components.DeskBackdropGlass
import com.mio.ui.components.DeskGlassDefaults
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private data class PendingImage(val id: String, val image: CompressedImage)

/**
 * 输入框底部：左边是 +（文件引用、选图、粘贴图片）与当前 Agent 的真实权限模式，
 * 右边是真实模型 ID 与推理等级。所有选项来自后端确认的 capabilities；
 * 模型切换期间只让底部控制区进入加载状态，保留文字、图片和光标并禁止提交。
 */
@Composable
fun ComposerPane(
    locked: Boolean = false,
    graph: AppGraph,
    thread: ChatThread,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: (List<AgentInputImage>) -> Boolean,
    modifier: Modifier = Modifier,
    backdropLayer: GraphicsLayer? = null,
    backdropBounds: () -> Rect = { Rect.Zero },
    onCancelEdit: () -> Unit = {},
    child: com.mio.state.SubagentItem? = null,
    childSending: Boolean = false,
) {
    val palette = LocalDeskPalette.current
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val runningThreads by graph.agent.runningThreads.collectAsState()
    val streaming = thread.id in runningThreads
    // 最近一次已完成回复的模型与 Token：传给模型选择器弹窗只读展示；
    // 整轮运行中以最后一条用户消息为界，不把工具间隙里的当前轮中间消息当成完成回复。
    val replyUsage = remember(thread.id, thread.messages, streaming) { latestFinishedReplyUsage(thread.messages, streaming) }
    val allCaps by graph.agent.threadCapabilities.collectAsState()
    val caps = allCaps[thread.id]
    val snapshot by graph.agent.snapshot.collectAsState()
    val providers by graph.providers.providers.collectAsState()
    val preparingThreads by graph.agent.preparingThreads.collectAsState()
    val switchState by graph.agent.modelSwitch.state.collectAsState()
    val editSession by graph.agent.editing.collectAsState()
    val editingThis = editSession?.takeIf { child == null && it.threadId == thread.id }
    val info = snapshot.backends.firstOrNull { it.id == thread.backend.wire }
    val activeRecord = providers.firstOrNull { thread.backend.wire in it.bindings && it.available && !it.pending }
    val switching = switchState.switching && switchState.threadId == thread.id
    val preparing = thread.id in preparingThreads
    val rewinding = editingThis?.busy == true
    val hostStatus by graph.engine.status.collectAsState()
    val busyOptions = !hostStatus.ready || switching || preparing || rewinding
    val supportsImages = child == null && VisualPolicy.supportsImages(activeRecord, caps?.model, info?.authOk == true && info.activeChannel == null, caps?.images != null)
    val maxImages = (caps?.images?.maxImagesPerMessage ?: 0).takeIf { it > 0 } ?: 4
    val targetBytes = minOf(5L * 1024 * 1024, (caps?.images?.maxImageBytes ?: 0L).takeIf { it > 0 } ?: (2L * 1024 * 1024))
    val parentImages = remember(thread.id) { mutableStateListOf<PendingImage>() }
    val pendingImages = if (child == null) parentImages else remember(child.agentId) { mutableStateListOf<PendingImage>() }
    var imageBusy by remember(thread.id) { mutableStateOf(false) }
    var imageMessage by remember(thread.id) { mutableStateOf<String?>(null) }
    var addExpanded by remember(thread.id, child?.agentId) { mutableStateOf(false) }
    var plusAnchor by remember { mutableStateOf(Rect.Zero) }
    val dropHover = remember { mutableStateOf(false) }

    fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    fun addUris(uris: List<Uri>) {
        if (uris.isEmpty() || imageBusy) return
        if (!supportsImages) { imageMessage = "当前模型不支持图片"; return }
        val room = maxImages - pendingImages.size
        if (room <= 0) { imageMessage = "最多发送 $maxImages 张图片"; return }
        val total = caps?.images?.maxMessageImageBytes?.takeIf { it > 0 } ?: (2L * 1024 * 1024)
        val remaining = total - pendingImages.sumOf { it.image.byteCount.toLong() }
        val perImage = minOf(targetBytes, remaining / minOf(room, uris.size))
        if (perImage < 8192) { imageMessage = "本条消息的图片已达大小上限，请分开发送"; return }
        val edge = minOf(2048, caps?.images?.maxImageDimension?.takeIf { it > 0 } ?: 2048)
        imageBusy = true; imageMessage = null
        scope.launch {
            val results = withContext(Dispatchers.IO) {
                uris.take(room).map { uri ->
                    runCatching {
                        ImageCompressor(maxEdge = edge, maxBytes = perImage).compress({ resolver.openInputStream(uri) }, displayName(uri))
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

    var field by remember(thread.id, child?.agentId) {
        mutableStateOf(TextFieldValue(draft, androidx.compose.ui.text.TextRange(draft.length)))
    }
    val displayField = if (field.text == draft) field else TextFieldValue(draft, androidx.compose.ui.text.TextRange(draft.length))
    androidx.compose.runtime.SideEffect { if (field != displayField) field = displayField }
    val inputFocus = remember { FocusRequester() }
    val referenceLayout = remember(thread.id) { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    val inputBox = remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    val dropMark = remember { mutableStateOf<Int?>(null) }
    // 记录最近一次插入或移除引用前后的内容，只在草稿没有再变化时可撤销。
    var undo by remember(thread.id, child?.agentId) { mutableStateOf<Pair<String, TextFieldValue>?>(null) }
    fun replaceReferences(next: TextFieldValue) {
        undo = next.text to displayField
        field = next
        onDraftChange(next.text)
    }
    fun locate(point: androidx.compose.ui.geometry.Offset?): Int? {
        val box = inputBox.value?.takeIf { it.isAttached }
        val layout = referenceLayout.value
        if (point == null || box == null || layout == null) { dropMark.value = null; return null }
        val shown = layout.getOffsetForPosition(box.windowToLocal(point))
        val mapping = FileReferences(palette.accent).filter(androidx.compose.ui.text.AnnotatedString(displayField.text)).offsetMapping
        val at = mapping.transformedToOriginal(shown.coerceIn(0, mapping.originalToTransformed(displayField.text.length)))
        dropMark.value = mapping.originalToTransformed(at)
        return at
    }
    var mention by remember(thread.id, child?.agentId) { mutableStateOf<androidx.compose.ui.text.TextRange?>(null) }
    mention?.let { range ->
        com.mio.ui.FileChooser(graph, { mention = null; inputFocus.requestFocus() }) { path ->
            field = com.mio.ui.quote.insertReferences(TextFieldValue(draft, range), listOf(com.mio.ui.quote.pathToken(path)))
            onDraftChange(field.text)
        }
    }
    val shell by graph.shell.state.collectAsState()
    androidx.compose.runtime.LaunchedEffect(shell.composerFocus) {
        if (!locked && shell.composerFocus > 0) inputFocus.requestFocus()
    }
    val setupHint = when {
        thread.backend == AgentBackend.NONE -> "请在设置中选择后端"
        info != null && !info.stale && !info.installed -> "请在设置中下载所选后端"
        else -> null
    }
    val canSend = if (child != null) draft.isNotBlank() && !childSending && !busyOptions else setupHint == null && caps != null && !busyOptions && !imageBusy &&
        (draft.isNotBlank() || pendingImages.isNotEmpty() || editingThis?.imageIds?.isNotEmpty() == true) && supportsOrNoImages(pendingImages.size, supportsImages)
    val actions = remember(thread.id) { ComposerActions(graph) }
    var dismissed by remember(thread.id, draft) { mutableStateOf(false) }
    var commandIndex by remember(thread.id, draft) { mutableStateOf(0) }
    val commands = if (dismissed) emptyList() else shortcuts(graph, thread, if (child == null) draft else "")
    actions.panel?.let { p ->
        com.mio.tools.Toolkit(graph, thread, p, { onDraftChange(draft + it) }) { actions.panel = null }
    }
    fun choose(item: Shortcut) = actions.choose(item, thread, caps, setupHint, busyOptions, onDraftChange) {
        mention = androidx.compose.ui.text.TextRange(0)
    }
    fun submit() {
        if (locked) return
        if (commands.isNotEmpty()) { choose(commands.getOrNull(commandIndex) ?: commands.first()); return }
        if (!canSend) return
        val images = pendingImages.map { AgentInputImage(it.image.mediaType, it.image.base64, it.image.name) }
        if (onSend(images)) {
            pendingImages.clear()
            imageMessage = null
        }
    }

    val lightSurface = palette.base.luminance() > 0.5f
    val controlsAlpha by animateFloatAsState(if (busyOptions) 0.55f else 1f, deskTween(160), label = "输入控制区")
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .onPreviewKeyEvent { event ->
                if (commands.isNotEmpty() && field.composition == null &&
                    event.key in listOf(Key.Tab, Key.DirectionUp, Key.DirectionDown, Key.Escape)) {
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.Escape -> dismissed = true
                            Key.DirectionUp -> commandIndex = (commandIndex - 1 + commands.size) % commands.size
                            Key.DirectionDown -> commandIndex = (commandIndex + 1) % commands.size
                            Key.Tab -> {
                                val name = "/" + (commands.getOrNull(commandIndex) ?: commands.first()).name
                                field = TextFieldValue(name, androidx.compose.ui.text.TextRange(name.length))
                                onDraftChange(name)
                            }
                        }
                    }
                    true
                } else if ((event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isAltPressed && field.composition == null) {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                        if (event.isShiftPressed || (draft.isNotEmpty() && com.mio.state.Preference.Enter.value == 1 && !event.isCtrlPressed)) {
                            val next = displayField.insertLineBreak()
                            field = next
                            onDraftChange(next.text)
                        } else if (child == null && draft.isEmpty() && pendingImages.isEmpty() && editingThis == null && !event.isCtrlPressed && !event.isMetaPressed &&
                            com.mio.state.WorkbenchPreferences.enterApproval && graph.agent.approveOnlyPending(thread.id)) {
                            return@onPreviewKeyEvent true
                        } else submit()
                    }
                    true
                } else if (event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.V) {
                    val uris = clipboardImageUris()
                    if (uris.isNotEmpty()) { addUris(uris); true } else false
                } else false
            }
            .dragAndDropTarget(
                shouldStartDragAndDrop = { event -> !locked && !imageBusy && imageUris(event.toAndroidDragEvent().clipData).isNotEmpty() },
                target = dropTarget,
            ),
    ) {
        if (child == null && !locked) WaitingMessages(graph, thread.id)
        SlashMenu(commands, commandIndex, ::choose)
        // 模型切换：输入框上方 2dp 细进度条；完成或失败后底部控制区用 160ms 淡入恢复。
        AnimatedVisibility(visible = switching, enter = fadeIn(deskTween(100)), exit = fadeOut(deskTween(160))) {
            Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 4.dp)) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(99.dp)),
                    color = palette.accent,
                    trackColor = palette.high.copy(alpha = 0.6f),
                )
            }
        }
        DeskBackdropGlass(
            backdropLayer = backdropLayer,
            backdropBounds = backdropBounds,
            modifier = Modifier.fileDrop(!locked, ::locate) { tokens, at ->
                replaceReferences(com.mio.ui.quote.insertReferences(displayField, tokens, at))
                inputFocus.requestFocus()
            }.fillMaxWidth().animateContentSize(deskTween(240), alignment = Alignment.BottomCenter),
            shape = RoundedCornerShape(DeskGlassDefaults.ComposerCornerRadius),
            blurRadius = DeskGlassDefaults.BlurRadius,
            containerColor = if (lightSurface) DeskGlassDefaults.LightBase.copy(alpha = DeskGlassDefaults.ComposerLightAlpha)
                else DeskGlassDefaults.DarkBase.copy(alpha = DeskGlassDefaults.ComposerDarkAlpha),
            fallbackColor = if (lightSurface) DeskGlassDefaults.LightBase.copy(alpha = DeskGlassDefaults.FallbackLightAlpha)
                else DeskGlassDefaults.DarkBase.copy(alpha = DeskGlassDefaults.FallbackDarkAlpha),
            border = BorderStroke(
                1.dp,
                if (lightSurface) Color.Black.copy(alpha = DeskGlassDefaults.LightBorderAlpha) else Color.White.copy(alpha = DeskGlassDefaults.DarkBorderAlpha),
            ),
            shadowElevation = 0.dp,
            priority = 5,
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 8.dp)) {
                if (editingThis != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            when {
                                editingThis.busy -> "正在回退到这条消息并重新生成…"
                                editingThis.imageIds.isNotEmpty() -> "正在编辑已发送消息 · 保留原图片 ${editingThis.imageIds.size} 张"
                                else -> "正在编辑已发送消息 · 发送后在当前对话重新生成"
                            },
                            color = palette.accent,
                            fontSize = DeskType.caption,
                            modifier = Modifier.weight(1f),
                        )
                        if (!editingThis.busy) {
                            Text(
                                "取消",
                                color = palette.textSecondary,
                                fontSize = DeskType.caption,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onCancelEdit)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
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
                if (child == null && dropHover.value) Text("松开以添加图片", color = palette.accent, fontSize = DeskType.caption, modifier = Modifier.padding(bottom = 6.dp))
                if (child == null && imageBusy) Text("正在压缩图片（长边 2048）…", color = palette.accent, fontSize = DeskType.caption, modifier = Modifier.padding(bottom = 6.dp))
                if (pendingImages.isNotEmpty() && !supportsImages) Text("当前模型不支持图片，已选图片不允许发送，请先移除。", color = palette.danger, fontSize = DeskType.caption, modifier = Modifier.padding(bottom = 6.dp))
                if (child == null) imageMessage?.let { Text(it, color = palette.approval, fontSize = DeskType.caption, modifier = Modifier.padding(bottom = 6.dp)) }

                com.mio.ui.quote.QuoteStrip(draft, undo?.takeIf { it.first == draft }?.let { saved -> { undo = null; field = saved.second; onDraftChange(saved.second.text) } }) { id ->
                    val text = com.mio.ui.quote.removeQuote(draft, id)
                    replaceReferences(TextFieldValue(text, androidx.compose.ui.text.TextRange(displayField.selection.end.coerceAtMost(text.length))))
                }
                BasicTextField(
                    enabled = !locked,
                    onTextLayout = { referenceLayout.value = it },
                    value = displayField,
                    visualTransformation = remember(palette.accent) { FileReferences(palette.accent) },
                    onValueChange = { incoming ->
                        val next = atomicReferenceEdit(displayField, incoming)
                        field = next
                        if (next.text != draft) {
                            val cursor = next.selection.end
                            if (next.composition == null && next.text.length == draft.length + 1 &&
                                next.text.getOrNull(cursor - 1) == '@' && (cursor == 1 || next.text.getOrNull(cursor - 2)?.isWhitespace() == true)
                            ) mention = androidx.compose.ui.text.TextRange(cursor - 1, cursor)
                            onDraftChange(next.text)
                        }
                    },
                    textStyle = TextStyle(fontFamily = com.mio.theme.SarasaUi, color = palette.textPrimary, fontSize = DeskType.body, lineHeight = 22.sp),
                    cursorBrush = SolidColor(palette.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                    modifier = Modifier.focusRequester(inputFocus).fillMaxWidth().heightIn(min = 24.dp, max = 176.dp).animateContentSize(deskTween(210))
                        .verticalScroll(rememberScrollState()).onGloballyPositioned { inputBox.value = it }.then(referenceIcons(referenceLayout, dropMark)),
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) {
                                Text(
                                    if (child != null) "发给 ${child.displayName}" else setupHint ?: "继续说，或者让它改点什么",
                                    color = palette.textMuted, fontSize = DeskType.body,
                                )
                            }
                            inner()
                        }
                    },
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().height(34.dp).alpha(controlsAlpha), verticalAlignment = Alignment.CenterVertically) {
                    if (child != null) {
                        ChildComposerActions(graph, thread.id, child, childSending, canSend, ::submit)
                        return@Row
                    }
                    Box(Modifier.onGloballyPositioned { plusAnchor = it.boundsInWindow() }) {
                        ComposerIconButton(Icons.Rounded.Add, "添加图片或引用文件") { addExpanded = true }
                    }
                    AnchoredPopup(expanded = addExpanded, onDismiss = { addExpanded = false }, anchorBounds = plusAnchor, alignEnd = false, modifier = Modifier.width(210.dp)) {
                        PopupCard {
                            PopupOption("工具与资料库", "上下文、MCP、备份与产物", false) { actions.panel = Page.HOME; addExpanded = false }
                            PopupOption("完成条件", "达标才算完成，可自动修复", false, enabled = editingThis == null) { com.mio.ui.task.GoalEditing.thread.value = thread.id; addExpanded = false }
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
                        if (setupHint == null) PermissionModeChip(graph, thread, caps, busyOptions, actions.openPermission)
                        else Text("前往设置", Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                            graph.shell.openSettings(SettingsSection.MODELS)
                        }.padding(7.dp), color = palette.accent, fontSize = DeskType.detail, maxLines = 1)
                    }
                    Box(Modifier.weight(0.58f), contentAlignment = Alignment.CenterEnd) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (switching) {
                                CircularProgressIndicator(color = palette.accent, strokeWidth = 1.5.dp, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(5.dp))
                            }
                            AgentModelPicker(graph, thread, caps, setupHint, busyOptions, replyUsage = replyUsage, trigger = actions.openModel)
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    SendActionButton(
                        streaming = streaming && draft.isBlank(),
                        enabled = (streaming && draft.isBlank()) || canSend,
                        onStop = { graph.agent.stop(thread.id) },
                        onSend = ::submit,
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

/** 发送/停止共用一个按钮：按下立即缩放与变色，状态切换短淡入，不改变输入框焦点。 */
@Composable
internal fun SendActionButton(streaming: Boolean, enabled: Boolean, onStop: () -> Unit, onSend: () -> Unit) {
    val palette = LocalDeskPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) 0.95f else 1f, deskTween(if (pressed) 90 else 150), label = "发送按压")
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
private fun PermissionModeChip(graph: AppGraph, thread: ChatThread, caps: AgentSessionCapabilities?, busy: Boolean, trigger: Int) {
    val palette = LocalDeskPalette.current
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val modes = caps?.platformModes().orEmpty().map {
        if (thread.backend == com.mio.core.model.AgentBackend.ANTIGRAVITY) it.localizedAgyMode() else it
    }
    val current = modes.firstOrNull { it.id == caps?.mode }
    // 只显示平台真实报告的权限模式；不再出现“平台默认权限/连接会话”等临时占位。
    val title = when {
        caps == null -> return
        caps.syntheticBypass && current == null -> "主机自动确认"
        current != null -> current.label
        !caps.mode.isNullOrBlank() -> caps.mode
        modes.isEmpty() -> return
        else -> modes.first().label
    }
    val icon = if (caps.mode?.contains("bypass", ignoreCase = true) == true || caps.mode in setOf("full-access", "danger-full-access")) Icons.Rounded.LockOpen else Icons.Rounded.Shield
    val enabled = modes.isNotEmpty() && !busy
    androidx.compose.runtime.LaunchedEffect(trigger) { if (trigger > 0 && enabled) expanded = true }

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
                    PopupOption(title = mode.label, subtitle = mode.description, selected = mode.id == caps?.mode, onClick = {
                        graph.agent.setMode(thread.id, mode.id); expanded = false
                    })
                }
            }
        }
    }
}

@Composable
internal fun PopupCard(animateSize: Boolean = true, content: @Composable () -> Unit) {
    val maxPopupHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.72f).coerceIn(220f, 560f).dp
    com.mio.ui.components.WindowGlass(
        modifier = Modifier.fillMaxWidth().padding(2.dp),
        animateSize = animateSize,
        shape = RoundedCornerShape(DeskGlassDefaults.MenuCornerRadius),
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
        modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(RoundedCornerShape(DeskGlassDefaults.MenuRowCornerRadius))
            .background(if (selected) palette.selected else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) palette.textPrimary else palette.textMuted.copy(alpha = 0.55f), fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = palette.textMuted, fontSize = DeskType.caption, lineHeight = DeskType.caption * 1.3f, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(Icons.Rounded.Check, contentDescription = "已选", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
    }
}

internal fun com.mio.dsh.AgentOption.localizedAgyMode() = when (label.lowercase()) {
    "default" -> copy(label = "默认", description = "按权限设置，在编辑文件或执行命令前询问。")
    "accept edits" -> copy(label = "自动接受编辑", description = "自动批准工作区内的文件修改。")
    "plan" -> copy(label = "计划模式", description = "先制定计划，再执行任务。")
    "bypass permissions", "跳过权限" -> copy(label = "跳过权限", description = "自动批准所有权限请求，请谨慎使用。")
    else -> this
}
