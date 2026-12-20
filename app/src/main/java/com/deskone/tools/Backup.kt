package com.deskone.tools

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import com.deskone.AppGraph
import com.deskone.core.model.*
import com.deskone.ui.components.DeskModalDialog
import kotlinx.coroutines.*

import com.deskone.core.storage.ConversationCodec
import java.util.zip.*
import org.json.*

private enum class Group(val label:String){
    SETTINGS("外观和缩放"), HISTORY("会话文字记录"), LIBRARY("提示词、规则与目标"), TEMPLATES("模板、技能与工作流"), MEMORY("项目记忆")
}
private fun Kind.group()=when(this){
    Kind.MEMORY -> Group.MEMORY
    Kind.TEMPLATE,Kind.WORKFLOW,Kind.COMMAND,Kind.SKILL -> Group.TEMPLATES
    else -> Group.LIBRARY
}

internal fun redact(text:String)=text.replace(Regex("""(?i)\b(?:sk-[a-z0-9_-]{8,}|bearer\s+[^\s",]+)"""),"***")
    .replace(Regex("""(?i)((?:api[_-]?key|password|secret|token|authorization)["']?\s*[:=]\s*["']?)[^"'\s,}]+"""),"$1***")

private fun snapshot(context:android.content.Context,g:AppGraph,single:ChatThread?,groups:Set<Group>):JSONObject{
    val out=JSONObject().put("version",1)
    if(Group.SETTINGS in groups) out.put("settings",JSONObject().put("theme",g.settings.themeLight.value.toString())
        .put("scale",g.features.uiScalePercent.value).put("accent",com.deskone.theme.savedAccent(context)))
    if(Group.HISTORY in groups){
        val rows=single?.let {listOf(it)}?:g.threads.threads.value
        out.put("history",JSONArray(ConversationCodec.encodeThreads(rows.map { t ->
            t.copy(title=redact(t.title),remoteSessionId=null,editContext=null,prepared=false,
                messages=t.messages.map { ChatMessage(it.id,it.role,redact(it.content),createdAt=it.createdAt,inputTokens=it.inputTokens,outputTokens=it.outputTokens) })
        })))
    }
    if(Group.LIBRARY in groups){
        val p=g.features.promptInjection.value
        out.put("perTurn",redact(p.perTurnText)).put("native",redact(p.nativeText))
    }
    out.put("entries",JSONArray(g.library.items.value.filter { it.kind.group() in groups }.map {
        it.copy(title=redact(it.title),category=redact(it.category),body=redact(it.body),source=redact(it.source)).json()
    }))
    return out
}

private fun restore(context:android.content.Context,g:AppGraph,j:JSONObject,groups:Set<Group>):String {
    require(j.getInt("version")==1)
    val history=if(Group.HISTORY in groups) ConversationCodec.decodeThreads(j.optJSONArray("history")?.toString()) else emptyList()
    val existing=g.library.items.value
    val incoming=entries(j.getJSONArray("entries").toString()).distinctBy { it.id }.filter { item ->
        item.kind.group() in groups && existing.none { it.id==item.id }
    }
    val count=g.threads.threads.value.size
    g.threads.restoreHistory(history.filter { it.id.matches(Regex("[a-zA-Z0-9_-]{1,160}")) }.map { t ->
        t.copy(remoteSessionId=null,prepared=false,editContext=null,messages=t.messages.map { ChatMessage(it.id,it.role,it.content,createdAt=it.createdAt,inputTokens=it.inputTokens,outputTokens=it.outputTokens) })
    })
    if(incoming.isNotEmpty())g.library.replace(existing+incoming.map { it.copy(active=false) })
    if(Group.SETTINGS in groups)j.optJSONObject("settings")?.let {
        com.deskone.theme.restoreAccent(context,it.optString("accent"))
        g.settings.setThemeLight(it.optString("theme").toBooleanStrictOrNull())
        g.features.setUiScalePercent(it.optInt("scale",100))
    }
    if(Group.LIBRARY in groups && j.has("perTurn"))g.features.setPromptInjection(PromptInjectionSettings(false,j.getString("perTurn"),false,j.getString("native")))
    return "已恢复 "+(g.threads.threads.value.size-count)+" 个会话、"+incoming.size+" 条资料。导入的资料需手动启用。"
}

@Composable internal fun Backup(g:AppGraph,t:ChatThread,single:Boolean){
    val context=LocalContext.current
    val resolver=context.contentResolver
    val scope=rememberCoroutineScope()
    var groups by remember { mutableStateOf(if(single)setOf(Group.HISTORY) else Group.entries.toSet()) }
    var result by remember { mutableStateOf("") }
    val save=rememberLauncherForActivityResult(CreateDocument("application/zip")){ uri ->
        if(uri!=null)scope.launch {
            result=runCatching { withContext(Dispatchers.IO){
                val bytes=snapshot(context,g,t.takeIf { single },groups).toString().toByteArray()
                require(bytes.size<=32*1024*1024)
                ZipOutputStream(resolver.openOutputStream(uri,"wt")!!).use {
                    it.putNextEntry(ZipEntry("deskone.json")); it.write(bytes); it.closeEntry()
                }
                "已导出"
            }}.getOrDefault("导出失败，请检查存储空间或减少选择（上限 32 MB）")
        }
    }
    val open=rememberLauncherForActivityResult(OpenDocument()){uri ->
        if(uri!=null)scope.launch {
            result=runCatching {
                val j=withContext(Dispatchers.IO){
                    ZipInputStream(resolver.openInputStream(uri)!!).use {
                        require(it.nextEntry?.name=="deskone.json")
                        JSONObject(it.limitedText(32*1024*1024))
                    }
                }
                restore(context,g,j,groups)
            }.getOrDefault("无法读取此备份")
        }
    }
    if(!single){
        Group.entries.forEach { group ->
            Strip { Checkbox(group in groups,{groups=if(it)groups+group else groups-group});Text(group.label) }
        }
        Text("恢复会覆盖所选外观和注入设置，跳过重复记录与不存在的项目。仅导入信任的备份。")
    }
    Text("ZIP 不加密。凭据留在本机加密库，文字中手动输入的敏感信息仍需自行检查。")
    Strip {
        Action("导出 ZIP",groups.isNotEmpty()){save.launch(if(single)"DeskOne-chat.zip" else "DeskOne.zip")}
        if(!single)Action("选择备份恢复",groups.isNotEmpty()){open.launch(arrayOf("application/zip","application/octet-stream"))}
    }
    Text(result)
}
