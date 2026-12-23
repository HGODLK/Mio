package com.mio.state

import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf

// 只存应用级偏好，工作区与会话内容继续使用各自的存储。
internal enum class Preference(val title: String, val values: List<String> = emptyList(), val initial: Int = 1) {
    TaskAlerts("任务完成与失败通知"), ApprovalAlerts("审批与提问通知"),
    Blur("毛玻璃强度", listOf("弱", "标准", "强")),
    Scrollback("新终端历史行数", listOf("2000", "10000", "20000")),
    RestoreChat("恢复上次会话"), RestoreLayout("按项目记住窗口布局", initial = 0),
    Enter("发送快捷键", listOf("Enter", "Ctrl + Enter"), 0),
    Duration("显示回复耗时", initial = 0), Tokens("显示 Token 用量", initial = 0),
    Reasoning("思考过程", listOf("自动", "展开", "折叠"), 0),
    Tools("工具调用", listOf("自动", "展开", "折叠"), 0),
    Combine("合并连续工具调用"), Captures("在工具详情中显示截图"),
    Wrap("代码块自动换行", initial = 0), Follow("自动跟随回复"),
    AutoTitle("自动整理会话标题"),
    Send("回复时发送", listOf("排队", "立即引导"), 0),
    Hidden("显示隐藏文件", initial = 0), Compact("合并单一路径目录"),
    IgnoreBuild("隐藏常见构建目录", initial = 0),
    Speed("动画速度", listOf("慢", "标准", "快")),
    TextSize("正文字号", listOf("14", "15", "16", "17", "18", "20"), 3),
    LineHeight("正文行距", listOf("紧凑", "标准", "宽松")),
    TerminalSize("新终端字号", listOf("10", "11", "12", "13", "14", "16", "18"), 3),
    ;

    private var prefs: SharedPreferences? = null
    private val index = mutableIntStateOf(initial)
    var value: Int
        get() = index.intValue
        set(next) {
            index.intValue = next.coerceIn(0, values.lastIndex.coerceAtLeast(1))
            prefs?.edit()?.putInt(name, index.intValue)?.apply()
        }
    val enabled get() = value == 1
    val label get() = values[value]
    fun load(store: SharedPreferences) {
        prefs = store
        index.intValue = store.getInt(name, initial).coerceIn(0, values.lastIndex.coerceAtLeast(1))
    }
}
