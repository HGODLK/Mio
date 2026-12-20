package com.mio.data.browser

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout

/**
 * 真实 WebView 的原生宿主（FrameLayout），由 Compose AndroidView 挂载。
 *
 * 关键约束：WebView 只作为本宿主的子视图，按 [ViewportLayout.transform] 的 renderWidth×renderHeight
 * 像素布局，再用 Android 原生 View 变换（pivot=(0,0) 的 scaleX/scaleY + translationX/Y）放进卡片。
 * 触摸、鼠标拖动、悬停、滚轮等事件全部交给 ViewGroup 的原生子视图矩阵分发，系统只做一次逆变换，
 * 本类不对普通事件手动改坐标。Agent 的截图坐标点击直接派发给 WebView（渲染像素），同样只变换一次。
 */
class DesktopWebViewHost(context: Context) : FrameLayout(context) {
    /** 用户直接操作网页（真实触摸/鼠标）时回调，用于接管并停止 Agent 操作；Agent 合成事件不经过宿主，不会触发。 */
    var onUserInteraction: (() -> Unit)? = null
    var onShortcut: ((BrowserShortcut) -> Boolean)? = null
    /** ACTUAL_SIZE 平移增量：参数是 pan 偏移（内容向左上移动为正）。 */
    var onPanBy: ((Float, Float) -> Unit)? = null
    var onPlanApplied: ((ViewportLayout) -> Unit)? = null

    private var attachedView: WebView? = null
    private var appliedLayout: ViewportLayout? = null
    private var appliedInitialScale: Int? = null
    private var panning = false
    private var lastPanX = 0f
    private var lastPanY = 0f

    init {
        clipChildren = true
        clipToPadding = true
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        isFocusable = true
        isFocusableInTouchMode = true
    }

    /** 复用同一个 WebView；若它此前挂在别的宿主下，只做重新挂载，不重建、不重新加载。 */
    fun attach(view: WebView) {
        if (attachedView === view && view.parent === this) return
        (view.parent as? ViewGroup)?.removeView(view)
        attachedView = view
        appliedInitialScale = null
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun applyBackground(argb: Int) {
        setBackgroundColor(argb)
        attachedView?.setBackgroundColor(argb)
    }

    /** 应用纯逻辑算出的视口布局；窗口拖动只改尺寸/比例与偏移，不重建也不重新加载 WebView。 */
    fun apply(layout: ViewportLayout) {
        val view = attachedView ?: return
        val t = layout.transform
        val lp = view.layoutParams ?: LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        if (lp.width != t.renderWidth || lp.height != t.renderHeight) {
            lp.width = t.renderWidth
            lp.height = t.renderHeight
            view.layoutParams = lp
        }
        view.pivotX = 0f
        view.pivotY = 0f
        if (view.scaleX != t.scale || view.scaleY != t.scale) {
            view.scaleX = t.scale
            view.scaleY = t.scale
        }
        if (view.translationX != t.offsetX || view.translationY != t.offsetY) {
            view.translationX = t.offsetX
            view.translationY = t.offsetY
        }
        if (appliedInitialScale != layout.initialScalePercent) {
            // 网页缩放/桌面宽度通过初始缩放实现；调用后 WebView 只重新布局，不清 Cookie、不重建会话。
            view.setInitialScale(layout.initialScalePercent)
            appliedInitialScale = layout.initialScalePercent
        }
        appliedLayout = layout
        onPlanApplied?.invoke(layout)
    }

    /** Compose AndroidView 释放宿主时把 WebView 摘下来，但绝不销毁它；下次挂载继续复用。 */
    fun release() {
        panning = false
        attachedView?.let { view -> (view.parent as? ViewGroup)?.removeView(view) }
        attachedView = null
        appliedLayout = null
        appliedInitialScale = null
        onUserInteraction = null
        onShortcut = null
        onPanBy = null
        onPlanApplied = null
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val layout = appliedLayout
        val action = event.actionMasked
        if (event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)) {
            when (action) {
                MotionEvent.ACTION_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        if (action == MotionEvent.ACTION_DOWN) {
            onUserInteraction?.invoke()
            // 仅实际尺寸模式且存在溢出时，鼠标中键拖动平移窗口；其余事件原样交给原生分发。
            val overflow = layout != null && layout.settings.fitMode == BrowserFitMode.ACTUAL_SIZE &&
                (layout.transform.renderWidth > layout.transform.displayWidth ||
                    layout.transform.renderHeight > layout.transform.displayHeight)
            // Android 没有 BUTTON_MIDDLE：左/右/中分别对应 PRIMARY/SECONDARY/TERTIARY。
            val middlePressed = (event.buttonState and MotionEvent.BUTTON_TERTIARY) != 0 ||
                event.actionButton == MotionEvent.BUTTON_TERTIARY
            if (overflow && middlePressed) {
                panning = true
                lastPanX = event.x
                lastPanY = event.y
                return true
            }
        }
        if (panning) {
            when (action) {
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - lastPanX
                    val dy = event.y - lastPanY
                    lastPanX = event.x
                    lastPanY = event.y
                    if (dx != 0f || dy != 0f) onPanBy?.invoke(-dx, -dy)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> panning = false
                else -> Unit
            }
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val layout = appliedLayout
        if (layout != null && layout.settings.fitMode == BrowserFitMode.ACTUAL_SIZE &&
            event.actionMasked == MotionEvent.ACTION_SCROLL
        ) {
            val horizontalOverflow = layout.transform.renderWidth > layout.transform.displayWidth
            val horizontal = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            val vertical = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            // Shift+滚轮横向平移；普通纵向滚轮继续交给 WebView 滚动网页。
            val wheel = when {
                horizontal != 0f -> horizontal
                (event.metaState and KeyEvent.META_SHIFT_ON) != 0 && vertical != 0f -> vertical
                else -> 0f
            }
            if (wheel != 0f && horizontalOverflow) {
                onPanBy?.invoke(-wheel * WHEEL_PAN_PIXELS, 0f)
                return true
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val shortcut = BrowserShortcuts.resolve(
            keyCode = event.keyCode,
            ctrl = event.isCtrlPressed,
            alt = event.isAltPressed,
            shift = event.isShiftPressed,
        )
        if (shortcut != null && onShortcut != null) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val repeatable = shortcut == BrowserShortcut.ZOOM_IN ||
                    shortcut == BrowserShortcut.ZOOM_OUT || shortcut == BrowserShortcut.RESET_ZOOM
                if (repeatable || event.repeatCount == 0) onShortcut?.invoke(shortcut)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 点到 FIT_CONTAIN 的留白或 ACTUAL_SIZE 的空白处时让宿主拿到焦点，键盘快捷键仍可用。
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            requestFocus()
            return true
        }
        return super.onTouchEvent(event)
    }

    private companion object {
        /** 一个滚轮档位在 ACTUAL_SIZE 下的平移像素。 */
        const val WHEEL_PAN_PIXELS = 96f
    }
}
