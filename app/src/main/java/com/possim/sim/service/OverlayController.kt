package com.possim.sim.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.possim.sim.PosSimApp
import com.possim.sim.core.SimMode
import com.possim.sim.engine.EngineState
import com.possim.sim.engine.SimController
import com.possim.sim.ui.Fmt
import com.possim.sim.ui.MainActivity
import kotlin.math.abs

/**
 * Floating mini controller drawn over the navigation app under test (needs "Display over other
 * apps"). Plain Views keep it light and independent of the Compose UI lifecycle.
 */
class OverlayController(private val context: Context, private val controller: SimController) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var status: TextView
    private lateinit var pauseBtn: Button
    private lateinit var bar: LinearLayout
    private lateinit var bubble: TextView
    private var collapsed = false

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    private fun bg(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        stroke?.let { setStroke(dp(1), it) }
    }

    private fun button(text: String, warn: Boolean = false, onClick: () -> Unit) = Button(context).apply {
        this.text = text
        isAllCaps = false
        setTextColor(if (warn) Color.parseColor("#FFC98A") else Color.parseColor("#F2F5F8"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        background = bg(if (warn) Color.parseColor("#1D232C") else Color.parseColor("#2A313D"), 10, if (warn) Color.parseColor("#7A5426") else null)
        minWidth = dp(56)
        minHeight = dp(52)
        setPadding(dp(12), 0, dp(12), 0)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(52)).apply { marginStart = dp(8) }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (root != null) return
        status = TextView(context).apply {
            setTextColor(Color.parseColor("#F2F5F8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            minWidth = dp(150)
            text = "PosSim"
        }
        pauseBtn = button("Pause") { controller.togglePause() }
        bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(8), dp(8))
            background = bg(Color.parseColor("#F20E1116"), 18, Color.parseColor("#3A4452"))
            addView(status)
            addView(pauseBtn)
            addView(button("Stop") { controller.stopDrive() })
            addView(button("−×") { controller.setMultiplier(stepMultiplier(-1)) })
            addView(button("+×") { controller.setMultiplier(stepMultiplier(1)) })
            addView(button("Deviate", true) { controller.deviate() })
            addView(button("Tunnel", true) { controller.tunnel(20.0) })
            addView(button("Jump", true) { controller.jump(500.0) })
            addView(button("Open") {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            })
            addView(button("—") { setCollapsed(true) })
        }
        bubble = TextView(context).apply {
            setTextColor(Color.parseColor("#F2F5F8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#0E1116")); setStroke(dp(3), Color.parseColor("#5BD68A")) }
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            visibility = View.GONE
            contentDescription = "PosSim, tap to expand"
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(bar)
            addView(bubble)
        }
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(480)
            y = dp(16)
        }
        // Drag from the status label or the bubble; a tap on the bubble expands.
        val drag = object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var px = 0; var py = 0; var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; px = params.x; py = params.y; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - sx; val dy = e.rawY - sy
                        if (abs(dx) + abs(dy) > dp(6)) moved = true
                        params.x = px + dx.toInt(); params.y = py + dy.toInt()
                        root?.let { wm.updateViewLayout(it, params) }
                    }
                    MotionEvent.ACTION_UP -> if (!moved && v === bubble) setCollapsed(false)
                }
                return true
            }
        }
        status.setOnTouchListener(drag)
        bubble.setOnTouchListener(drag)
        root = container
        try { wm.addView(container, params) } catch (e: Exception) { root = null }
    }

    private fun setCollapsed(c: Boolean) {
        collapsed = c
        bar.visibility = if (c) View.GONE else View.VISIBLE
        bubble.visibility = if (c) View.VISIBLE else View.GONE
    }

    private fun stepMultiplier(dir: Int): Double {
        val steps = listOf(0.5, 1.0, 2.0, 5.0, 10.0)
        val cur = controller.snapshot().multiplier
        val idx = steps.indexOfFirst { it >= cur - 1e-6 }.let { if (it < 0) steps.size - 1 else it }
        return steps[(idx + dir).coerceIn(0, steps.size - 1)]
    }

    fun update(st: EngineState) {
        val r = root ?: return
        r.post {
            val v = st.vehicle
            val units = PosSimApp.instance.settings.value.units
            val speed = Fmt.speed(v.speedMps, units)
            status.text = when (v.mode) {
                SimMode.STATIC -> if (st.streaming) "● Static" else "○ Idle"
                else -> "● $speed ×${Fmt.mult(st.multiplier)}"
            }
            pauseBtn.text = if (v.paused) "Play" else "Pause"
            pauseBtn.isEnabled = v.mode != SimMode.STATIC
            bubble.text = if (v.mode == SimMode.STATIC) "P" else (if (units == com.possim.sim.data.Units.METRIC) v.speedMps * 3.6 else v.speedMps * 2.23694).toInt().toString()
        }
    }

    fun hide() {
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null
    }
}
