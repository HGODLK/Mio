package com.deskone.tools

import android.content.Context
import com.deskone.core.model.*
import com.deskone.data.workspace.WorkspaceRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class Artifact(val project:String,val task:String,val path:String,val name:String,val id:String,
    val time:Long,val pinned:Boolean=false,val size:Long=0) {
    val type get() = path.substringAfterLast('.',"").lowercase()
    fun json()=JSONObject().put("project",project).put("task",task).put("path",path).put("name",name)
        .put("id",id).put("time",time).put("pinned",pinned).put("size",size)
}

internal class Artifacts(context:Context, private val files:WorkspaceRepository, private val scope:CoroutineScope) {
    private val root=File(context.filesDir,"deliveries")
    private val prefs=context.getSharedPreferences("deliveries",0)
    val items=MutableStateFlow(JSONArray(prefs.getString("list","[]")).let { a ->
        List(a.length()){ i -> val j=a.getJSONObject(i)
            Artifact(j.getString("project"),j.getString("task"),j.getString("path"),j.getString("name"),
                j.getString("id"),j.getLong("time"),j.optBoolean("pinned"),j.optLong("size")) }
    })
    private data class Task(val project:Project,val title:String,val before:Map<String,WorkspaceFile>,val patch:String)
    private val active=mutableMapOf<String,Deferred<Task?>>()
    fun file(a:Artifact)=File(root,a.id+"."+a.type)
    private fun snapshot(project:Project)=files.listFiles(project).filter {
        !it.isDirectory && it.relativePath.substringAfterLast('.').lowercase() in setOf("docx","xlsx","pptx","pdf","csv","md","txt","patch","diff","png","jpg","jpeg","webp","html","rtf","ods","odt","odp")
    }.associateBy { it.relativePath }
    private fun changes(project: Project) = runCatching {
        workspacePatch(files.root(project))
    }.getOrDefault("")
    fun begin(t:ChatThread,project:Project,text:String) {
        active[t.id]=scope.async(Dispatchers.IO) {
            runCatching { Task(project,redact(text).take(80),snapshot(project),changes(project)) }.getOrNull()
        }
    }
    fun capture(id:String,png:ByteArray){
        val pending=active[id] ?: return
        scope.launch(Dispatchers.IO) { save(pending.await() ?: return@launch,"浏览器截图.png") { it.writeBytes(png) } }
    }
    fun finish(id:String) {
        val pending=active.remove(id) ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val task=pending.await() ?: return@launch
                snapshot(task.project).forEach { (path,meta) ->
                    if(meta!=task.before[path] && meta.sizeBytes<=100_000_000)
                        save(task,path) { files.safeFile(task.project,path).copyTo(it) }
                }
                val patch=changes(task.project)
                if(patch.isNotBlank() && patch!=task.patch) save(task,"工作区改动.diff") { it.writeText(patch) }
            }
        }
    }
    private fun save(task:Task,path:String,write:(File)->Unit) {
        val row=Artifact(task.project.id,task.title,path,path.substringAfterLast('/'),UUID.randomUUID().toString(),System.currentTimeMillis())
        root.mkdirs()
        val dest=file(row)
        runCatching { write(dest); update(row.copy(size=dest.length())) }.onFailure { dest.delete() }
    }
    @Synchronized fun update(row:Artifact,delete:Boolean=false){
        val next=items.value.filterNot { it.id==row.id } + if(delete) emptyList() else listOf(row)
        prefs.edit().putString("list",JSONArray(next.map { it.json() }).toString()).apply()
        items.value=next
        if(delete) file(row).delete()
    }
}
