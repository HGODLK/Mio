package com.mio.tools

import android.content.Context
import com.mio.core.model.ChatThread
import com.mio.core.storage.SecretVault
import com.mio.state.permission.PermissionCenter
import com.mio.state.permission.PermissionKind
import com.mio.state.permission.PermissionSubject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class Server(val name:String, val url:String, val project:String="", val agent:String="",
    val enabled:Boolean=true, val tools:String="[]", val rules:Map<String,String> = emptyMap(),
    val id:String=UUID.randomUUID().toString()) {
    fun accepts(t:ChatThread) = enabled && (project.isEmpty() || project==t.projectId) && (agent.isEmpty() || agent==t.backend.wire)
    fun exposed() = JSONArray(tools).let { a -> List(a.length()) { a.getJSONObject(it) } }
    fun json() = JSONObject().put("name",name).put("url",url).put("project",project).put("agent",agent)
        .put("enabled",enabled).put("tools",tools).put("rules",JSONObject(rules)).put("id",id)
}

internal class ToolGate(val server:Server,val tool:String,val args:String,val subject:PermissionSubject,val answer:CompletableDeferred<Boolean> = CompletableDeferred())
internal class ToolRegistry(context:Context, private val vault:SecretVault, private val permissions:PermissionCenter) {
    private val prefs=context.getSharedPreferences("deskone_mcp",0)
    val servers=MutableStateFlow(JSONArray(prefs.getString("servers","[]")).let { a ->
        List(a.length()) { i ->
            val j=a.getJSONObject(i)
            val rules=j.getJSONObject("rules")
            Server(j.getString("name"),j.getString("url"),j.getString("project"),j.getString("agent"),
                j.getBoolean("enabled"),j.getString("tools"),rules.keys().asSequence().associateWith { rules.getString(it) },j.getString("id"))
        }
    })
    val gate=MutableStateFlow<ToolGate?>(null)
    val status=MutableStateFlow<Map<String,String>>(emptyMap())
    fun save(s:Server, secret:String="") {
        val url=s.url.toHttpUrl()
        require(s.name.isNotBlank() && url.username.isEmpty() && url.password.isEmpty() && url.query==null && url.fragment==null)
        require(url.isHttps || (url.host in setOf("localhost","127.0.0.1","::1") && secret.isBlank()))
        if(secret.isNotBlank()) vault.put("mcp:"+s.id,secret.trim())
        replace(servers.value.filterNot { it.id==s.id } + s)
        if(!s.enabled) status.value=status.value-s.id
    }
    private fun replace(rows:List<Server>){
        prefs.edit().putString("servers",JSONArray(rows.map { it.json() }).toString()).apply()
        servers.value=rows
    }
    fun delete(s:Server){
        replace(servers.value.filterNot { it.id==s.id })
        vault.remove("mcp:"+s.id)
    }
    suspend fun test(s:Server) {
        status.value=status.value+(s.id to "连接中…")
        val result=runCatching { withContext(Dispatchers.IO) { StreamClient(s.url,vault.get("mcp:"+s.id)).list() } }
        if(s !in servers.value) return
        result.getOrNull()?.let { save(s.copy(tools=it)) }
        status.value=status.value+(s.id to if(result.isSuccess) "上次连接成功" else "连接失败")
    }
    suspend fun respond(t:ChatThread,args:JSONObject, valid:()->Boolean): JSONObject {
        val bound=servers.value.filter { it.accepts(t) }
        if(args.getString("action")=="mcp_list") return JSONObject().put("result",JSONArray(bound.map { server ->
            JSONObject().put("id",server.id).put("name",server.name).put("tools",JSONArray(server.exposed().filter {
                server.rules[it.getString("name")]!="拒绝"
            }))
        }))
        val server=bound.singleOrNull { it.id==args.getString("server") } ?: error("工具集未绑定")
        val tool=args.getString("tool")
        check(server.exposed().any { it.getString("name")==tool }) { "工具不存在" }
        val params=args.optJSONObject("arguments") ?: JSONObject()
        when(server.rules[tool]){
            "拒绝" -> error("工具已禁用")
            "允许" -> Unit
            else -> if(!permissions.allows(PermissionSubject(t.projectId,t.id,PermissionKind.MCP))) {
                val subject=PermissionSubject(t.projectId,t.id,PermissionKind.MCP)
                val prompt=ToolGate(server,tool,redact(params.toString(2)),subject)
                check(gate.compareAndSet(null,prompt))
                try {
                    check(withTimeoutOrNull(45000) {
                        while(valid() && !prompt.answer.isCompleted) delay(160)
                        valid() && prompt.answer.await()
                    }==true) { "工具调用未获批准" }
                } finally { gate.compareAndSet(prompt,null) }
            }
        }
        check(valid() && server in servers.value) { "审批或绑定已失效" }
        val result=withContext(Dispatchers.IO) {
            runCatching { StreamClient(server.url,vault.get("mcp:"+server.id)).invoke(tool,params) }
                .getOrElse { error("MCP 调用失败，请检查服务器") }
        }
        return JSONObject().put("result",result)
    }
}

internal class StreamClient(private val url:String,private val token:String?) {
    private var session:String?=null
    private var version="2025-03-26"
    private var seq=0
    private fun rpc(method:String, params:JSONObject, notify:Boolean=false):JSONObject {
        val request=JSONObject().put("jsonrpc","2.0").put("method",method).put("params",params)
        if(!notify) request.put("id",++seq)
        val builder=Request.Builder().url(url).header("Accept","application/json, text/event-stream")
            .post(request.toString().toRequestBody("application/json".toMediaType()))
        token?.let { builder.header("Authorization","Bearer $it") }
        session?.let { builder.header("Mcp-Session-Id",it) }
        if(seq>1 || notify) builder.header("MCP-Protocol-Version",version)
        http.newCall(builder.build()).execute().use { response ->
            check(response.isSuccessful)
            if(method=="initialize") session=response.header("Mcp-Session-Id")
            if(notify) return JSONObject()
            val source=response.body!!.source()
            val event=response.header("Content-Type").orEmpty().startsWith("text/event-stream")
            fun read():String {
                if(!event) {
                    check(!source.request(2_000_001))
                    return source.readUtf8()
                }
                while(true) {
                    val line=source.readUtf8LineStrict(2_000_000)
                    if(line.startsWith("data:") && JSONObject(line.substring(5)).optInt("id",-1)==seq) return line.substring(5)
                }
            }
            val raw=read()
            val message=JSONObject(if(token.isNullOrEmpty()) raw else raw.replace(token,"***"))
            check(message.getInt("id")==seq)
            return message.getJSONObject("result")
        }
    }
    private fun connect(){
        version=rpc("initialize",JSONObject().put("protocolVersion",version).put("capabilities",JSONObject())
            .put("clientInfo",JSONObject().put("name","DeskOne").put("version","1"))).getString("protocolVersion")
        rpc("notifications/initialized",JSONObject(),true)
    }
    fun list():String {
        connect()
        val tools=JSONArray()
        val params=JSONObject()
        repeat(20) {
            val page=rpc("tools/list",params)
            val a=page.getJSONArray("tools")
            for(i in 0 until a.length()) {
                val tool=a.getJSONObject(i)
                require(tool.getString("name").isNotBlank())
                tools.put(tool)
            }
            require(tools.toString().length<=500000)
            val next=page.optString("nextCursor")
            if(next.isBlank()) return tools.toString()
            params.put("cursor",next)
        }
        error("工具清单过大")
    }
    fun invoke(tool:String,args:JSONObject):String {
        connect()
        return rpc("tools/call",JSONObject().put("name",tool).put("arguments",args)).toString()
    }
    companion object {
        private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(12,TimeUnit.SECONDS).build()
    }
}
