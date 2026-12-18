package com.deskone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskone.AppGraph
import com.deskone.core.model.ModelProfile
import com.deskone.core.model.ModelProvider
import com.deskone.core.model.effortTitle
import com.deskone.theme.LocalDeskPalette
import com.deskone.theme.MonoFamily
import java.util.UUID
import com.deskone.theme.DeskType

@Composable
fun ModelSettingsSection(graph: AppGraph) {
    val palette = LocalDeskPalette.current
    val profiles by graph.settings.profiles.collectAsState()
    val selectedId by graph.settings.selectedModelId.collectAsState()
    var editingId by remember { mutableStateOf(selectedId) }
    var creatingNew by remember { mutableStateOf(false) }
    val editingProfile = if (creatingNew) null else profiles.firstOrNull { it.id == editingId } ?: profiles.firstOrNull()

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            profiles.forEach { profile ->
                val active = !creatingNew && profile.id == (editingProfile?.id ?: "")
                SettingsChoice(
                    label = profile.name.ifBlank { profile.modelId.ifBlank { "未命名渠道" } },
                    selected = active,
                    onClick = { creatingNew = false; editingId = profile.id; graph.settings.clearConnectionTest() },
                )
            }
            SettingsChoice(
                label = "＋ 新增渠道",
                selected = creatingNew,
                onClick = { creatingNew = true; graph.settings.clearConnectionTest() },
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(palette.subtle))
        key(if (creatingNew) "new" else editingProfile?.id ?: "none") {
            ModelChannelForm(
                graph = graph,
                profile = editingProfile,
                existingId = editingProfile?.id,
                onSaved = { saved ->
                    creatingNew = false
                    editingId = saved.id
                },
            )
        }
    }
}

@Composable
private fun ModelChannelForm(
    graph: AppGraph,
    profile: ModelProfile?,
    existingId: String?,
    onSaved: (ModelProfile) -> Unit,
) {
    val palette = LocalDeskPalette.current
    val newId = remember { "channel-${UUID.randomUUID()}" }
    var name by remember { mutableStateOf(profile?.name.orEmpty()) }
    var modelId by remember { mutableStateOf(profile?.modelId.orEmpty()) }
    var provider by remember { mutableStateOf(profile?.provider ?: ModelProvider.OPENAI_COMPATIBLE) }
    var baseUrl by remember { mutableStateOf(profile?.baseUrl.orEmpty()) }
    var contextWindow by remember { mutableStateOf((profile?.contextWindow ?: 128_000).toString()) }
    var levels by remember { mutableStateOf((profile?.reasoningLevels ?: listOf("low", "high", "max")).joinToString(", ")) }
    var apiKey by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var clearSavedKey by remember { mutableStateOf(false) }
    var validation by remember { mutableStateOf<String?>(null) }
    val test by graph.settings.connectionTest.collectAsState()
    val statusMessage by graph.settings.statusMessage.collectAsState()

    fun parsedProfile(): ModelProfile {
        val parsedContext = contextWindow.filter { it.isDigit() }.toIntOrNull()?.coerceAtLeast(1024) ?: 128_000
        val parsedLevels = levels.split(',', '，', ' ', ';').map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
            .ifEmpty { listOf("low", "high", "max") }
        return ModelProfile(
            id = existingId ?: newId,
            name = name.trim(),
            modelId = modelId.trim(),
            provider = provider,
            baseUrl = baseUrl.trim(),
            contextWindow = parsedContext,
            reasoningLevels = parsedLevels,
            hasApiKey = profile?.hasApiKey == true && !clearSavedKey,
        )
    }

    fun validate(draft: ModelProfile): String? = when {
        draft.name.isBlank() -> "请填写渠道名称"
        draft.modelId.isBlank() -> "请填写模型 ID"
        !draft.baseUrl.startsWith("http://") && !draft.baseUrl.startsWith("https://") -> "Base URL 必须以 http:// 或 https:// 开头"
        draft.reasoningLevels.isEmpty() -> "至少填写一个思考等级"
        else -> null
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Text("模型渠道", color = palette.textPrimary, fontSize = DeskType.body, fontWeight = FontWeight.SemiBold)
        Text(
            "直接支持 OpenAI / Anthropic 兼容协议流式对话，也支持本机 DSH 能力探测与 Agent 通道 WebSocket 验证。Key 仅保存到本机密钥库，不进入源码与 Git。",
            color = palette.textMuted,
            fontSize = DeskType.caption,
            lineHeight = 18.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            ModelProvider.entries.forEach { item ->
                SettingsChoice(
                    label = item.shortLabel,
                    selected = provider == item,
                    onClick = { provider = item; graph.settings.clearConnectionTest() },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        SettingsField("渠道名称", name, { name = it }, placeholder = "例如 测试渠道", modifier = Modifier.fillMaxWidth())
        SettingsField("模型 ID", modelId, { modelId = it }, placeholder = "例如 your-model-id", mono = true, modifier = Modifier.fillMaxWidth())
        SettingsField(
            label = if (provider == ModelProvider.DSH) "DSH 地址" else "Base URL",
            value = baseUrl,
            onValueChange = { baseUrl = it },
            placeholder = when (provider) {
                ModelProvider.DSH -> "http://127.0.0.1:3080"
                ModelProvider.OPENAI_COMPATIBLE -> "https://your-endpoint/compatible-mode/v1"
                ModelProvider.ANTHROPIC_COMPATIBLE -> "https://your-endpoint/apps/anthropic"
            },
            mono = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SettingsField(
            label = if (provider == ModelProvider.DSH) "启动 Token / API Key（可选）" else "API Key",
            value = apiKey,
            onValueChange = { apiKey = it; clearSavedKey = false },
            placeholder = if (profile?.hasApiKey == true && !clearSavedKey) "已保存，留空则沿用原 Key" else if (provider == ModelProvider.DSH) "可留空" else "输入仅用于本机验证的 Key",
            password = !showKey,
            trailing = {
                Text(
                    if (showKey) "隐藏" else "显示",
                    color = palette.accent,
                    fontSize = DeskType.caption,
                    modifier = Modifier.clickable { showKey = !showKey }.padding(6.dp),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (profile?.hasApiKey == true) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (clearSavedKey) "保存后将清除设备密钥库中的旧 Key" else "设备密钥库中已保存 Key（留空沿用）",
                    color = if (clearSavedKey) palette.danger else palette.cdp,
                    fontSize = DeskType.caption,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (clearSavedKey) "取消清除" else "清除旧 Key",
                    color = palette.accent,
                    fontSize = DeskType.caption,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { clearSavedKey = !clearSavedKey }.padding(horizontal = 7.dp, vertical = 4.dp),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            SettingsField(
                "上下文窗口",
                contextWindow,
                { contextWindow = it.filter { ch -> ch.isDigit() } },
                mono = true,
                keyboardType = KeyboardType.Number,
                modifier = Modifier.weight(0.42f),
            )
            SettingsField(
                "思考等级（逗号分隔）",
                levels,
                { levels = it },
                mono = true,
                placeholder = "low, high, max",
                modifier = Modifier.weight(0.58f),
            )
        }
        val draft = parsedProfile()
        Text(
            "当前映射：${draft.reasoningLevels.joinToString(" / ") { "$it（${effortTitle(it)}）" }}",
            color = palette.textMuted,
            fontSize = DeskType.caption,
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val busy = test.running
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.low)
                    .clickable(enabled = !busy) {
                        val error = validate(draft)
                        if (error != null) validation = error else {
                            validation = null
                            graph.settings.testConnection(draft, apiKey.ifBlank { null }, existingId = existingId)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(14.dp), color = palette.accent, strokeWidth = 2.dp)
                    Text(if (busy) "测试中…" else "测试连接", color = palette.textPrimary, fontSize = DeskType.detail, fontWeight = FontWeight.Medium)
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.accent)
                    .clickable {
                        val error = validate(draft)
                        if (error != null) validation = error else {
                            validation = null
                            val saved = graph.settings.saveProfile(draft, apiKey.ifBlank { null }, clearKey = clearSavedKey)
                            if (saved != null) {
                                apiKey = ""
                                clearSavedKey = false
                                onSaved(saved)
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("保存并设为当前", color = palette.onAccent, fontSize = DeskType.detail, fontWeight = FontWeight.SemiBold)
            }
        }
        validation?.let { Text(it, color = palette.danger, fontSize = DeskType.caption) }
        test.success?.let { ok ->
            val color = if (ok) palette.cdp else palette.danger
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.12f)).border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).padding(horizontal = 11.dp, vertical = 9.dp),
            ) {
                Text(if (ok) "测试通过" else "测试失败", color = color, fontSize = DeskType.detail, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
                Text(test.message, color = palette.textSecondary, fontSize = DeskType.caption, lineHeight = 18.sp)
                test.latencyMs?.let { Text("耗时 ${it} ms", color = palette.textMuted, fontSize = DeskType.caption, modifier = Modifier.padding(top = 3.dp)) }
            }
        }
        statusMessage?.let { message ->
            Text(message, color = palette.textMuted, fontSize = DeskType.caption)
        }
        Text(
            "模型列表与思考强度会立即同步到输入框右下角弹出卡；敏感值仅经 SecretStore 加密。",
            color = palette.textMuted,
            fontSize = DeskType.caption,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal fun SettingsField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    mono: Boolean = false,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = LocalDeskPalette.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = true,
        label = { Text(label, fontSize = DeskType.caption) },
        placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder, fontSize = DeskType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
        textStyle = TextStyle(color = palette.textPrimary, fontSize = DeskType.detail, fontFamily = if (mono) MonoFamily else androidx.compose.ui.text.font.FontFamily.Default),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        trailingIcon = trailing,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = palette.textPrimary,
            unfocusedTextColor = palette.textPrimary,
            focusedContainerColor = palette.low,
            unfocusedContainerColor = palette.low,
            focusedBorderColor = palette.accent,
            unfocusedBorderColor = palette.strong,
            cursorColor = palette.accent,
            focusedLabelColor = palette.accent,
            unfocusedLabelColor = palette.textMuted,
            focusedPlaceholderColor = palette.textMuted,
            unfocusedPlaceholderColor = palette.textMuted,
        ),
    )
}

@Composable
internal fun SettingsChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalDeskPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) palette.accentSoft else palette.low)
            .border(1.dp, if (selected) palette.accent.copy(alpha = 0.65f) else palette.subtle, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) palette.accent else palette.textSecondary,
            fontSize = DeskType.caption,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}