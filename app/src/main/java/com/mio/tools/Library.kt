package com.mio.tools

import android.content.Context
import com.mio.core.model.*
import com.mio.core.storage.SecretVault
import com.mio.data.workspace.WorkspaceRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal enum class Kind(val label: String) {
    RULE("规则"), PROMPT("提示词"), TEMPLATE("模板"), WORKFLOW("工作流"), SKILL("技能"), COMMAND("命令"),
    MEMORY("记忆"), GOAL("目标"), PIN("固定消息"), REFERENCE("引用")
}

internal data class Entry(
    val kind: Kind, val title: String, val body: String, val scope: String,
    val category: String = "", val source: String = "手动添加",
    val active: Boolean = true, val id: String = UUID.randomUUID().toString(),
    val time: Long = System.currentTimeMillis()
) {
    fun applies(t: ChatThread) = scope in listOf("*", "p:"+t.projectId, "t:"+t.id)
    fun json() = JSONObject().put("id",id).put("kind",kind.name).put("title",title).put("body",body)
        .put("scope",scope).put("category",category).put("source",source).put("active",active).put("time",time)
    companion object {
        fun read(j: JSONObject) = Entry(Kind.valueOf(j.getString("kind")),j.getString("title"),j.getString("body"),
            j.getString("scope"),j.optString("category"),j.optString("source"),j.getBoolean("active"),j.getString("id"),j.getLong("time"))
    }
}

internal fun variables(body: String) = Regex("""\{\{([^{}\n]+)}}""").findAll(body).map { it.groupValues[1] }.distinct().toList()
internal fun fill(body: String, values: Map<String,String>) = Regex("""\{\{([^{}\n]+)}}""").replace(body) { values[it.groupValues[1]] ?: it.value }
internal fun entries(raw: String): List<Entry> {
    val a = JSONArray(raw)
    return List(a.length()) { Entry.read(a.getJSONObject(it)) }
}

class Library internal constructor(context: Context, vault: SecretVault, internal val files: WorkspaceRepository, scope: CoroutineScope,
    permissions: com.mio.state.permission.PermissionCenter) {
    private val prefs = context.getSharedPreferences("deskone_library",0)
    internal val items = MutableStateFlow(runCatching { entries(prefs.getString("items","[]")!!) }.getOrDefault(emptyList()))
    init {
        if (!prefs.getBoolean("officeSkills165", false)) {
            replace((items.value + builtInOfficeSkills()).distinctBy { it.id })
            prefs.edit().putBoolean("officeSkills165", true).apply()
        }
    }
    internal val auto = MutableStateFlow(prefs.getBoolean("auto",false))
    internal val mcp = ToolRegistry(context,vault,permissions)
    internal val artifacts = Artifacts(context, files, scope)
    internal val usage = MutableStateFlow<Map<String,Pair<Int?,Int?>>>(emptyMap())
    internal fun automate(enabled: Boolean) {
        auto.value = enabled
        prefs.edit().putBoolean("auto",enabled).apply()
    }
    internal fun replace(next: List<Entry>) {
        items.value = next
        prefs.edit().putString("items",JSONArray(next.map { it.json() }).toString()).apply()
    }
    internal fun save(e: Entry) = replace(items.value.filterNot { it.id == e.id } + e)
    internal fun remove(e: Entry) = replace(items.value - e)
    internal fun rememberRequest(t: ChatThread, text: String) {
        if (!auto.value) return
        val value = Regex("""^(?:请)?(?:记住|以后请|请牢记)[：:，, ]*(.+)$""").find(text.trim())?.groupValues?.get(1) ?: return
        if (items.value.none { it.kind == Kind.MEMORY && it.body == value && it.scope == "p:"+t.projectId })
            save(Entry(Kind.MEMORY,value.take(32),value,"p:"+t.projectId,source = t.title+" · "+t.id,active = false))
    }
    internal fun injection(t: ChatThread): String = items.value.filter {
        it.active && it.applies(t) && it.kind in setOf(Kind.RULE,Kind.PROMPT,Kind.GOAL,Kind.PIN,Kind.REFERENCE,Kind.MEMORY)
    }.sortedBy { if (it.scope == "*") 0 else if (it.scope.startsWith("p:")) 1 else 2 }
        .joinToString("\n") { "[${it.kind.label} · ${it.title}] ${it.body}" }
}
