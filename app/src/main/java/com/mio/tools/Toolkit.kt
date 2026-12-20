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

internal enum class Page(val title:String){
    HOME("工具与资料库"), LIB("提示词、规则与工作流"), MCP("MCP 服务器"), CONTEXT("上下文"),
    MEMORY("项目记忆"), GOAL("会话目标"), OUTPUT("任务产物"), BACKUP("备份与恢复"), EXPORT("导出会话")
}

@Composable internal fun Strip(content:@Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,content=content)
}

@Composable internal fun Action(label:String, enabled:Boolean=true, run:()->Unit) {
    TextButton(onClick=run,enabled=enabled){ Text(label) }
}

@Composable internal fun Input(label:String,value:String,lines:Int=1,change:(String)->Unit) {
    OutlinedTextField(value,change,Modifier.fillMaxWidth(),label={ Text(label) },singleLine=lines==1,maxLines=lines)
}

@Composable internal fun Toolkit(graph:AppGraph,t:ChatThread,start:Page,use:(String)->Unit,close:()->Unit) {
    var page by remember { mutableStateOf(start) }
    DeskModalDialog(close,Modifier.widthIn(max=680.dp).fillMaxWidth(.94f)) { dismiss ->
        Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            if(page!=Page.HOME) Action("返回"){page=Page.HOME}
            Text(page.title,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            Action("完成",run=dismiss)
        }
        AnimatedContent(page,Modifier.weight(1f,false),transitionSpec={
            val sign=if(targetState==Page.HOME) -1 else 1
            (slideInVertically { sign*it/6 }+fadeIn()) togetherWith (slideOutVertically { -sign*it/6 }+fadeOut())
        },label="资料库导航") { p ->
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                when(p){
                    Page.HOME -> Page.entries.filter { it!=Page.HOME }.forEach {
                        Row(Modifier.fillMaxWidth().clickable { page=it }.padding(14.dp)){
                            Text(it.title,Modifier.weight(1f)); Text("›")
                        }
                    }
                    Page.MCP -> Servers(graph,t)
                    Page.CONTEXT -> ContextPanel(graph,t,dismiss)
                    Page.OUTPUT -> Outputs(graph,t)
                    Page.BACKUP,Page.EXPORT -> Backup(graph,t,p==Page.EXPORT)
                    else -> Editor(graph,t,p,{ use(it);dismiss() },dismiss)
                }
            }
        }
    }
}

@Composable internal fun Editor(graph:AppGraph,t:ChatThread,page:Page,use:(String)->Unit,dismiss:()->Unit, manage: List<Kind>? = null) {
    val lib=graph.library
    val all by lib.items.collectAsState()
    val kinds=manage ?: when(page){
        Page.MEMORY -> listOf(Kind.MEMORY)
        Page.GOAL -> listOf(Kind.GOAL)
        else -> listOf(Kind.RULE,Kind.PROMPT,Kind.TEMPLATE,Kind.WORKFLOW,Kind.SKILL,Kind.COMMAND)
    }
    val project="p:"+t.projectId
    val session="t:"+t.id
    val scopes=mapOf("*" to "全局",project to "当前项目",session to "当前会话")
    var kind by remember { mutableStateOf(kinds.first()) }
    var edit by remember { mutableStateOf<Entry?>(null) }
    var run by remember { mutableStateOf<Entry?>(null) }
    var filter by remember { mutableStateOf("") }
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val pick=rememberLauncherForActivityResult(OpenDocument()){ uri ->
        if(uri!=null) scope.launch {
            runCatching { withContext(Dispatchers.IO){context.contentResolver.openInputStream(uri)!!.use { it.limitedText(256*1024) }} }
                .onSuccess { edit=Entry(kind,uri.lastPathSegment.orEmpty().substringAfterLast('/').substringBeforeLast('.'),it,project,source="文件导入") }
                .onFailure { graph.shell.showToast("请选择 256 KB 以内的文本文件") }
        }
    }
    if(page==Page.MEMORY){
        val auto by lib.auto.collectAsState()
        Strip { Switch(auto,lib::automate);Text("  自动提取“记住”“以后请”，确认后生效") }
    }
    if(kinds.size>1) Strip { kinds.forEach { k -> Action((if(k==kind)"✓ " else "")+k.label){kind=k; edit=null;run=null} } }
    val current=edit
    val chosen=run
    if(current!=null){
        Input("名称",current.title){edit=current.copy(title=it)}
        Input("分类",current.category){edit=current.copy(category=it)}
        Input("内容，可使用 {{变量}}",current.body,9){edit=current.copy(body=it)}
        if(kinds.size>1) Strip { scopes.forEach { (id,label) -> Action((if(current.scope==id)"✓ " else "")+label){edit=current.copy(scope=id)} } }
        Strip {
            Action("取消"){edit=null}
            Action("保存并启用",current.title.isNotBlank() && current.body.isNotBlank()){
                lib.save(current.copy(active=true));edit=null
            }
        }
    }else if(chosen!=null){
        val values=remember(chosen){ mutableStateMapOf<String,String>() }
        val vars=variables(chosen.body)
        vars.forEach { key -> Input(key,values[key].orEmpty(),3){values[key]=it} }
        Text(fill(chosen.body,values))
        Strip {
            Action("取消"){run=null}
            Action("填入输入框",vars.all { !values[it].isNullOrBlank() }){use(fill(chosen.body,values))}
            Action("运行",vars.all { !values[it].isNullOrBlank() }){
                if(graph.agent.send(t.id,fill(chosen.body,values))) dismiss()
            }
        }
    }else{
        Strip {
            Action("＋ 新增"+kind.label){edit=Entry(kind,"","",if(page==Page.GOAL) session else project)}
            if(kinds.size>1 || kind == Kind.SKILL || kind == Kind.COMMAND) Action("从文件安装"){pick.launch(arrayOf("text/*","application/octet-stream"))}
            if(manage==null && kind==Kind.WORKFLOW) Action("运行改动审查"){
                if(graph.agent.send(t.id,"依次执行以下工作流，每步报告结果。1. 审查当前 Git 改动。2. 运行相关测试。3. 汇总风险和未验证项。")) dismiss()
            }
        }
        Input("筛选名称或分类",filter){filter=it}
        all.filter { it.applies(t) && it.kind==kind && (it.title+it.category).contains(filter,true) }.sortedBy { it.category }.forEach { e ->
            HorizontalDivider()
            Text(listOfNotNull(e.category.takeIf(String::isNotEmpty),e.title,scopes[e.scope]).joinToString(" · "))
            Text(e.body,maxLines=5)
            Text(e.source+" · "+java.util.Date(e.time).toLocaleString(),style=MaterialTheme.typography.bodySmall)
            Strip {
                Action(if(e.active)"停用" else "确认启用"){lib.save(e.copy(active=!e.active))}
                Action("编辑"){edit=e}
                if(manage==null) Action("使用",e.active){
                    if(kind==Kind.WORKFLOW && variables(e.body).isEmpty()){
                        if(graph.agent.send(t.id,e.body))dismiss()
                    } else run=e
                }
                Action("删除"){lib.remove(e)}
            }
        }
    }
}

internal fun java.io.InputStream.limitedText(max:Int):String {
    val out=java.io.ByteArrayOutputStream()
    val buf=ByteArray(8192)
    while(true){
        val n=read(buf)
        if(n<0) break
        require(out.size()+n<=max)
        out.write(buf,0,n)
    }
    return out.toString("UTF-8")
}
