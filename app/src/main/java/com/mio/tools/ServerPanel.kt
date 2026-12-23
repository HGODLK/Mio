package com.mio.tools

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
import com.mio.AppGraph
import com.mio.core.model.*
import com.mio.ui.components.DeskModalDialog
import kotlinx.coroutines.*

@Composable internal fun ToolApproval(graph:AppGraph){
    val pending by graph.library.mcp.gate.collectAsState()
    pending?.let { gate ->
        val allowed = remember(gate) { mutableStateOf(false) }
        DeskModalDialog({gate.answer.complete(allowed.value)},Modifier.widthIn(max=540.dp).fillMaxWidth(.92f)){ close ->
            Text("允许调用 "+gate.server.name+" / "+gate.tool+"？")
            Text(gate.args,Modifier.weight(1f,false).verticalScroll(rememberScrollState()))
            Strip {
                Action("拒绝"){allowed.value = false; close()}
                Action("允许一次"){allowed.value = true; close()}
                Action("本会话无需询问"){graph.permissions.grant(gate.subject); allowed.value = true; close()}
                Action("权限设置"){graph.shell.openSettings(com.mio.state.SettingsSection.PERMISSIONS)}
            }
        }
    }
}

@Composable internal fun Servers(graph:AppGraph,t:ChatThread){
    val registry=graph.library.mcp
    val rows by registry.servers.collectAsState()
    val status by registry.status.collectAsState()
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    Input("服务器名称",name){name=it}
    Input("Streamable HTTP 地址",url){url=it}
    OutlinedTextField(key,{key=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("Bearer 凭据（可选）")},
        visualTransformation=androidx.compose.ui.text.input.PasswordVisualTransformation())
    Action("添加并绑定当前项目和 Agent"){
        val s=Server(name.trim(),url.trim(),t.projectId,t.backend.wire)
        runCatching { registry.save(s,key) }.onSuccess {
            name="";url="";key=""
            scope.launch { registry.test(s) }
        }.onFailure { graph.shell.showToast("请检查名称、HTTPS 地址与凭据。地址不能包含账号、查询参数或片段") }
    }
    rows.sortedBy { it.name }.forEach { s ->
        HorizontalDivider()
        Text(s.name+" · "+(if(!s.enabled)"已停用" else status[s.id]?:"未测试"))
        Text(s.url)
        Strip {
            Action(if(s.enabled)"停用" else "启用"){registry.save(s.copy(enabled=!s.enabled))}
            Action("测试",s.enabled){scope.launch { registry.test(s) }}
            Action("删除"){registry.delete(s)}
        }
        Strip {
            Action(if(s.project.isBlank())"全部项目" else graph.threads.project(s.project)?.name?:"未知项目"){
                registry.save(s.copy(project=if(s.project==t.projectId)"" else t.projectId))
            }
            Action(s.agent.ifEmpty { "全部 Agent" }){
                registry.save(s.copy(agent=if(s.agent==t.backend.wire)"" else t.backend.wire))
            }
            Text(if(s.accepts(t))"可供本会话使用" else "当前不可用")
        }
        remember(s.tools){s.exposed()}.forEach { tool ->
            val id=tool.getString("name")
            Text(id+" · "+tool.optString("description"),maxLines=3)
            Strip { listOf("询问","允许","拒绝").forEach { rule ->
                Action((if((s.rules[id]?:"询问")==rule)"✓ " else "")+rule){registry.save(s.copy(rules=s.rules+(id to rule)))}
            } }
        }
    }
}
