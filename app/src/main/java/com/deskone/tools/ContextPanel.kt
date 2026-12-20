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

@Composable internal fun ContextPanel(graph:AppGraph,t:ChatThread,dismiss:()->Unit) {
    val lib=graph.library
    val usage by lib.usage.collectAsState()
    val items by lib.items.collectAsState()
    val workspace by graph.workspace.state.collectAsState()
    val session="t:"+t.id
    val hidden=remember { mutableStateListOf<String>() }
    val stats=usage[t.id]
    Text("上下文 "+(stats?.first?:"未知")+" / "+(stats?.second?:"未知"))
    Text("累计 Token · 输入 "+t.messages.sumOf { it.inputTokens?:0L }+"  输出 "+t.messages.sumOf { it.outputTokens?:0L })
    Action("压缩上下文"){graph.agent.sessionAction(t.id,false,graph.shell::showToast);dismiss()}
    items.filter { it.scope==session && it.kind in listOf(Kind.REFERENCE,Kind.PIN) }.forEach {
        Strip { Action("移除"){lib.remove(it)};Text(it.title) }
    }
    var query by remember { mutableStateOf("") }
    Input("搜索文件或目录以引用",query){query=it}
    if(workspace.projectId==t.projectId){
        val files by produceState(emptyList<WorkspaceFile>(),workspace.treeVersion,t.projectId){
            value=withContext(Dispatchers.IO){runCatching {lib.files.listFiles(graph.threads.project(t.projectId)!!)}.getOrDefault(emptyList())}
        }
        if(query.isNotBlank()) files.asSequence().filter { it.relativePath.contains(query,true) }.take(15).forEach { f ->
            Action("+ "+f.relativePath){
                lib.save(Entry(Kind.REFERENCE,f.relativePath,(if(f.isDirectory)"目录 " else "文件 ")+"@\""+f.relativePath+"\"",session));query=""
            }
        }
        Action("引用 Git 改动（"+workspace.git.files.size+"）",workspace.git.files.isNotEmpty()){
            lib.save(Entry(Kind.REFERENCE,"Git 改动",workspace.git.files.joinToString("\n"){ f ->
                f.path+"\n"+f.diff.lines.joinToString("\n"){ it.type.name+" "+it.text }
            }.take(32000),session))
        }
    }
    Text("取消勾选要排除的消息，原会话将保留。")
    Action("用所选消息新开会话",hidden.isNotEmpty()){
        val retained=t.messages.filterNot { it.id in hidden }.filter { it.content.isNotBlank() }
        graph.threads.cleanContext(t,retained.joinToString("\n"){it.role.name+" · "+it.content})
        dismiss()
    }
    var limit by remember { mutableIntStateOf(30) }
    t.messages.asReversed().filter { it.content.isNotBlank() }.take(limit).forEach { m ->
        val pin=items.find { it.kind==Kind.PIN && it.scope==session && it.source==m.id }
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
            Checkbox(m.id !in hidden,{if(it) hidden.remove(m.id) else hidden.add(m.id)})
            Text(m.content,Modifier.weight(1f),maxLines=3)
            Action(if(pin==null)"固定" else "取消固定"){
                if(pin==null) lib.save(Entry(Kind.PIN,m.content.take(24),m.content,session,source=m.id)) else lib.remove(pin)
            }
        }
    }
    if(t.messages.size>limit) Action("查看更多"){limit+=30}
}
