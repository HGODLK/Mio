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

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.compose.ui.graphics.asImageBitmap
import com.deskone.ui.office.*

@Composable internal fun Outputs(graph:AppGraph,t:ChatThread){
    val store=graph.library.artifacts
    val all by store.items.collectAsState()
    val projects by graph.threads.projects.collectAsState()
    var project by remember { mutableStateOf(t.projectId) }
    var type by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf("") }
    val current=all.find { it.id==selected }
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var exporting by remember { mutableStateOf<Artifact?>(null) }
    val save=rememberLauncherForActivityResult(CreateDocument("application/octet-stream")){ uri ->
        val row=exporting
        if(uri!=null && row!=null) scope.launch {
            val ok=withContext(Dispatchers.IO){runCatching {
                context.contentResolver.openOutputStream(uri,"wt")!!.use { dest -> store.file(row).inputStream().use { it.copyTo(dest) } }
            }.isSuccess}
            graph.shell.showToast(if(ok)"已导出" else "导出失败")
        }
    }
    if(current==null){
        Strip { projects.forEach { p -> Action((if(project==p.id)"✓ " else "")+p.name){project=p.id;type=""} } }
        val rows=all.filter { it.project==project }
        Strip { (listOf("")+rows.map { it.type }.distinct()).forEach { ext ->
            Action((if(ext==type)"✓ " else "")+ext.ifBlank { "全部" }){type=ext}
        } }
        Input("搜索任务、文件名或路径",search){search=it}
        val found=rows.filter { (it.task+it.name+it.path).contains(search,true) && (type=="" || it.type==type) }
            .sortedWith(compareByDescending<Artifact>{it.pinned}.thenByDescending {it.time})
        if(found.isEmpty()) Text("暂无匹配产物。任务结束后会收集工作区内新增或更新的文件。")
        var limit by remember(search,project,type){mutableIntStateOf(40)}
        found.take(limit).forEach { row ->
            Column(Modifier.fillMaxWidth().clickable { selected=row.id }.padding(10.dp)){
                Text((if(row.pinned)"★ " else "")+row.name+" · "+row.size/1024+" KB")
                Text(row.task+" · "+java.util.Date(row.time).toLocaleString(),style=MaterialTheme.typography.bodySmall,maxLines=2)
            }
        }
        if(found.size>limit) Action("更多"){limit+=40}
        return
    }
    var name by remember(current.id){mutableStateOf(current.name)}
    val previous=all.filter { it.project==current.project && it.path==current.path && it.time<current.time }.maxByOrNull {it.time}
    var compare by remember(current.id){mutableStateOf(false)}
    val file=store.file(current)
    Input("显示名称",name){name=it}
    Strip {
        Action("返回列表"){selected=""}
        Action("重命名",name.isNotBlank() && !name.contains('/')){store.update(current.copy(name=name))}
        Action(if(current.pinned)"取消固定" else "固定"){store.update(current.copy(pinned=!current.pinned))}
        Action(if(compare)"关闭对比" else "对比上版",previous!=null){compare=!compare}
    }
    Text(current.path)
    Strip {
        Action("导出"){exporting=current;save.launch(current.name)}
        Action("复制路径"){
            context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("路径",current.path))
        }
        Action("分享"){
            val uri=FileProvider.getUriForFile(context,context.packageName+".fileprovider",file)
            val send=Intent(Intent.ACTION_SEND).setType(context.contentResolver.getType(uri)?:"application/octet-stream")
                .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send,current.name))
        }
        Action("删除快照"){store.update(current,true)}
    }
    if(compare && previous!=null){
        Text("上一版 · "+java.util.Date(previous.time).toLocaleString())
        Preview(store.file(previous))
        Text("当前版 · "+java.util.Date(current.time).toLocaleString())
    }
    Preview(file)
}

@Composable private fun Preview(file:java.io.File)=key(file){
    val area=Modifier.fillMaxWidth().height(380.dp)
    when(file.extension){
        "pdf" -> PdfPreview(file,area)
        "xlsx","docx","pptx" -> LocalOfficeView(file,area)
        "jpg","png","webp","jpeg" -> {
            val bitmap by produceState<android.graphics.Bitmap?>(null,file){
                value=withContext(Dispatchers.IO){
                    val opts=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true;inSampleSize=1 }
                    android.graphics.BitmapFactory.decodeFile(file.path,opts)
                    while(maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize>2048)opts.inSampleSize*=2
                    opts.inJustDecodeBounds=false
                    android.graphics.BitmapFactory.decodeFile(file.path,opts)
                }
            }
            bitmap?.let { Image(it.asImageBitmap(),file.name,area) }
        }
        "ods","odt","odp" -> Text("可通过分享选择本机 Office 应用打开")
        else -> {
            val text by produceState("",file){
                value=withContext(Dispatchers.IO){runCatching {
                    file.bufferedReader().use { reader -> val chars=CharArray(64000); String(chars,0,reader.read(chars).coerceAtLeast(0)) }
                }.getOrDefault("文件不可用")}
            }
            Text(text,area.verticalScroll(rememberScrollState()))
        }
    }
    Unit
}
