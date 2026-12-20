package com.deskone.ui.chat

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.foundation.relocation.bringIntoViewRequester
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

import com.deskone.tools.*
import com.deskone.dsh.AgentSessionCapabilities
import com.deskone.state.platformModes
import com.deskone.theme.LocalDeskPalette

internal data class Shortcut(val group:String,val name:String,val title:String,val hint:String,val icon:String,val entry:Entry?=null)

private val defaults=listOf(
    Shortcut("添加","file","文件","引用工作区文件","＋"),
    Shortcut("添加","goal","目标","设置或查看长期任务目标","◎"),
    Shortcut("添加","plan","计划","进入或退出计划模式","☷"),
    Shortcut("指令","compact","压缩","压缩以上对话内容","↻"),
    Shortcut("指令","permission","权限","切换权限预设","◇"),
    Shortcut("指令","model","模型","选择本会话模型","◈"),
    Shortcut("指令","export","下载日志","导出会话文字为 ZIP","⇩"),
    Shortcut("指令","context","上下文","用量、固定消息与引用","≡"),
    Shortcut("指令","library","资料库","管理 MCP、模板与产物","▤")
)

@Composable internal fun shortcuts(graph:AppGraph,t:ChatThread,draft:String):List<Shortcut>{
    if(!draft.startsWith("/") || draft.any { it.isWhitespace() })return emptyList()
    val entries by graph.library.items.collectAsState()
    val query=draft.drop(1)
    return (defaults+entries.filter { it.active && it.applies(t) && it.kind in listOf(Kind.SKILL,Kind.COMMAND) }.map {
        Shortcut(it.kind.label,it.title,it.title,it.body.take(100),"✧",it)
    }).filter { it.name.startsWith(query,true) || it.title.contains(query) }.groupBy { it.group }.values.flatten()
}

@Composable internal fun SlashMenu(rows:List<Shortcut>,selected:Int,pick:(Shortcut)->Unit){
    val palette=LocalDeskPalette.current
    var retained by remember { mutableStateOf(rows) }
    SideEffect { if (rows.isNotEmpty()) retained = rows }
    val display = rows.ifEmpty { retained }
    val view = androidx.compose.ui.platform.LocalView.current
    AnimatedVisibility(rows.isNotEmpty(), enter = EnterTransition.None, exit = ExitTransition.None) {
        val progress by transition.animateFloat(
            transitionSpec = { com.deskone.motion.deskTween(if (targetState == EnterExitState.Visible) 260 else 190) },
            label = "指令候选",
        ) { if (it == EnterExitState.Visible) 1f else 0f }
        var distance by remember { mutableFloatStateOf(0f) }
        Box(Modifier.heightIn(max = 250.dp).onGloballyPositioned {
            distance = view.rootView.height - it.positionInWindow().y
        }.graphicsLayer {
            translationY = distance.coerceAtLeast(0f) * (1f - progress)
            alpha = progress
        }) {
            PopupCard {
                display.groupBy { it.group }.forEach { (group,list) ->
                    PopupHeading(group)
                    list.forEach { row ->
                        val active = row == display.getOrNull(selected)
                        val requester = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                        LaunchedEffect(active, row) { if (active) requester.bringIntoView() }
                        Row(Modifier.fillMaxWidth().bringIntoViewRequester(requester)
                            .background(if (active) palette.low else androidx.compose.ui.graphics.Color.Transparent,
                                androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).clickable(enabled = rows.isNotEmpty()) {pick(row)}.padding(9.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                            Text(row.icon+"  "+row.title,color=palette.textPrimary,modifier=Modifier.widthIn(max=148.dp),maxLines=1)
                            if(row.entry==null)Text("  "+row.name,color=palette.textMuted,style=MaterialTheme.typography.bodySmall)
                            Text(row.hint,color=palette.textMuted,modifier=Modifier.weight(1f).padding(start=10.dp),maxLines=1,
                                overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,textAlign=androidx.compose.ui.text.style.TextAlign.End,style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}



internal class ComposerActions(private val graph: AppGraph) {
    var panel by mutableStateOf<Page?>(null)
    var openModel by mutableIntStateOf(0)
    var openPermission by mutableIntStateOf(0)
    private var priorMode: String? = null

    fun choose(
        item: Shortcut, thread: ChatThread, caps: AgentSessionCapabilities?, setupHint: String?,
        busyOptions: Boolean, onDraftChange: (String) -> Unit, pickFile: () -> Unit,
    ) {
        onDraftChange("")
        if (item.entry != null) {
            onDraftChange(item.entry.body)
            return
        }
        when (item.name) {
            "library" -> panel = Page.HOME
            "context" -> panel = Page.CONTEXT
            "goal" -> panel = Page.GOAL
            "export" -> panel = Page.EXPORT
            "file" -> pickFile()
            "compact" -> graph.agent.sessionAction(thread.id, false, graph.shell::showToast)
            "permission" -> if (caps == null || setupHint != null || busyOptions) graph.shell.showToast("权限暂不可用") else openPermission++
            "model" -> if (setupHint != null || busyOptions) graph.shell.showToast("模型暂不可用") else openModel++
            "plan" -> {
                val modes = caps?.platformModes().orEmpty()
                val plan = modes.firstOrNull { it.id.equals("plan", true) }
                when {
                    plan == null || busyOptions -> graph.shell.showToast("当前会话暂不支持计划模式")
                    caps?.mode != plan.id -> { priorMode = caps?.mode; graph.agent.setMode(thread.id, plan.id) }
                    modes.any { it.id == priorMode } -> graph.agent.setMode(thread.id, priorMode!!)
                    else -> openPermission++
                }
            }
        }
    }
}
