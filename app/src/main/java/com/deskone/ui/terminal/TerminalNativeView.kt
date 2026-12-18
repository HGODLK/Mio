package com.deskone.ui.terminal

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 通过 AndroidView 隔离的原生终端视图：只负责渲染输出与输入，真实命令由 TerminalController 执行。 */
class TerminalNativeView(context: Context) : LinearLayout(context) {
    private val scrollView = ScrollView(context)
    private val outputView = TextView(context)
    private val inputView = EditText(context)
    private val runView = TextView(context)
    private var commandHandler: (String) -> Unit = {}
    private var lastOutput: String? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.parseColor("#0D0E0F"))
        setPadding(0, 0, 0, 0)

        scrollView.isFillViewport = true
        scrollView.setBackgroundColor(Color.parseColor("#0D0E0F"))
        outputView.setTextColor(Color.parseColor("#D3D7DC"))
        outputView.setTypeface(Typeface.MONOSPACE)
        outputView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        outputView.setLineSpacing(0f, 1.15f)
        outputView.setPadding(dp(10), dp(8), dp(10), dp(8))
        outputView.setTextIsSelectable(true)
        scrollView.addView(outputView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(scrollView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val inputRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            setBackgroundColor(Color.parseColor("#0D0E0F"))
        }
        inputView.setTextColor(Color.parseColor("#F1F1F1"))
        inputView.setHintTextColor(Color.parseColor("#6F757C"))
        inputView.setTypeface(Typeface.MONOSPACE)
        inputView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        inputView.hint = "输入命令，例如 pwd / ls / cat README.md"
        inputView.isSingleLine = true
        inputView.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        inputView.imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        inputView.setBackgroundDrawable(rounded(Color.parseColor("#202123"), Color.parseColor("#343638"), dp(8)))
        inputView.setPadding(dp(10), 0, dp(10), 0)
        inputView.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                submit(); true
            } else false
        }
        inputRow.addView(inputView, LinearLayout.LayoutParams(0, dp(38), 1f))

        runView.text = "运行"
        runView.gravity = Gravity.CENTER
        runView.setTextColor(Color.WHITE)
        runView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        runView.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        runView.setBackgroundDrawable(rounded(Color.parseColor("#0A84FF"), Color.parseColor("#0A84FF"), dp(8)))
        runView.setOnClickListener { submit() }
        val runParams = LinearLayout.LayoutParams(dp(58), dp(38)).apply { marginStart = dp(7) }
        inputRow.addView(runView, runParams)
        addView(inputRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun render(output: String, cwd: String, running: Boolean, onCommand: (String) -> Unit) {
        commandHandler = onCommand
        if (lastOutput != output) {
            lastOutput = output
            outputView.text = output
            outputView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }
        inputView.isEnabled = !running
        runView.isEnabled = !running
        runView.text = if (running) "…" else "运行"
        runView.alpha = if (running) 0.65f else 1f
    }

    private fun submit() {
        if (!inputView.isEnabled) return
        val command = inputView.text?.toString()?.trim().orEmpty()
        if (command.isEmpty()) return
        inputView.text.clear()
        commandHandler(command)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(fill: Int, stroke: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        setStroke(maxOf(1, dp(1) / 2), stroke)
        cornerRadius = radius.toFloat()
    }
}