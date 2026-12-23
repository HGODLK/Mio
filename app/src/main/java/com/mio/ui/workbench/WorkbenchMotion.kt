package com.mio.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.mio.motion.retainedSwitch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.mio.motion.deskTween
import com.mio.state.WorkbenchTab

/**
 * 工作台窗口与手机页签的统一过渡参数。
 * 只做位移动画与透明度过渡，不复制挂载原生页面；常量集中放置便于统一调节。
 */
internal object WorkbenchMotion {
    /** 新窗口进入时长；退出旧画面保留时长为更短的一半左右，避免拖尾。 */
    const val ENTER_MILLIS = 280
    const val EXIT_MILLIS = 180
    const val REFLOW_MILLIS = 240
    const val DROP_PREVIEW_MILLIS = 140
    const val PHONE_TAB_MILLIS = 240
    /** 窗口从工具对应方向进入的初始位移（dp）。 */
    const val ENTER_OFFSET_DP = 26f
    /** 拖动抬起时的阴影高度（dp）。 */
    const val LIFT_SHADOW_DP = 18f
    /** 松手落下时快速交换/吸附使用的弹簧刚度。 */
    const val SETTLE_SLOW_STIFFNESS = 260f
    const val SETTLE_FAST_STIFFNESS = 440f
    /** 抬手速度超过该阈值（dp/s）按快速弹簧收尾。 */
    const val FAST_RELEASE_DP_PER_SECOND = 900f
}

/**
 * 工具进入方向：-1 左侧（文件）、1 右侧（浏览器）、2 下侧（文档/终端）。
 * 会话窗固定在中央，不从侧边滑入。
 */
internal fun toolEnterDirection(tab: WorkbenchTab): Int = when (tab) {
    WorkbenchTab.CODE -> -1
    WorkbenchTab.BROWSER, WorkbenchTab.TASKS, WorkbenchTab.GIT -> 1
    WorkbenchTab.DOCUMENTS, WorkbenchTab.OFFICE -> 2
    WorkbenchTab.TERMINAL, WorkbenchTab.SERIAL, WorkbenchTab.USB, WorkbenchTab.BLUETOOTH, WorkbenchTab.NETWORK, WorkbenchTab.PORTS -> 2
    WorkbenchTab.CHAT -> 0
}

/**
 * 手机工作台页签内容过渡：页签变化时内容从切换方向轻移淡入，其余时间保持静止不重播。
 * 只组合当前页签一份内容，不保留旧页面的原生组件，避免双挂 WebView/终端。
 */
@Composable
internal fun PhoneTabContent(tab: WorkbenchTab, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val previous = remember { mutableStateOf(tab) }
    val direction = remember(tab) { tab.ordinal.compareTo(previous.value.ordinal) }
    androidx.compose.runtime.SideEffect { previous.value = tab }
    Box(modifier.fillMaxSize().retainedSwitch(tab, direction = direction)) { content() }
}
