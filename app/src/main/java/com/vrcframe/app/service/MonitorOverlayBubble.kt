package com.vrcframe.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.vrcframe.app.R
import kotlin.math.abs

/**
 * Genuine, visible 36dp draggable edge status indicator overlay (TYPE_APPLICATION_OVERLAY +
 * FLAG_NOT_FOCUSABLE) reminding the user that background monitoring is active, providing
 * one-tap expand to open VRCFrame or stop monitoring, and exposing hasOverlayUi=true to the OS.
 */
class MonitorOverlayBubble(private val context: Context) {

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var rootView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var menuContainer: LinearLayout? = null
    private var isMenuExpanded = false

    fun show(
        onOpenApp: () -> Unit,
        onStopMonitor: () -> Unit,
    ) {
        if (rootView != null) return
        if (!Settings.canDrawOverlays(context)) return
        val wm = windowManager ?: return

        val density = context.resources.displayMetrics.density
        val screenW = context.resources.displayMetrics.widthPixels
        val screenH = context.resources.displayMetrics.heightPixels

        fun dp(v: Float): Int = (v * density).toInt()

        val outerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Compact expandable action pill (hidden until user taps the 36dp badge)
        val menu = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18f).toFloat()
                setColor(0xDD1E2229.toInt())
                setStroke(dp(1f), 0x55FFFFFF)
            }
        }

        val openBtn = TextView(context).apply {
            text = "打开"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            setOnClickListener {
                collapseMenu()
                onOpenApp()
            }
        }
        val divider = View(context).apply {
            setBackgroundColor(0x44FFFFFF)
            layoutParams = LinearLayout.LayoutParams(dp(1f), dp(14f))
        }
        val stopBtn = TextView(context).apply {
            text = "停止"
            setTextColor(0xFFFF8A80.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            setOnClickListener {
                collapseMenu()
                onStopMonitor()
            }
        }
        menu.addView(openBtn)
        menu.addView(divider)
        menu.addView(stopBtn)
        menuContainer = menu

        // Visible 36dp translucent Polaroid status badge + active green dot
        val badgeSize = dp(36f)
        val badge = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(badgeSize, badgeSize).apply {
                marginStart = dp(4f)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC1E2229.toInt())
                setStroke(dp(1f), 0x66FFFFFF)
            }
            contentDescription = "VRCFrame 后台监听中"
        }

        val iconView = ImageView(context).apply {
            setImageResource(R.drawable.ic_tile_watermark)
            setColorFilter(Color.WHITE)
            val iconPx = dp(18f)
            layoutParams = FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER)
        }

        val activeDot = View(context).apply {
            val dotPx = dp(7f)
            layoutParams = FrameLayout.LayoutParams(dotPx, dotPx, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(4f)
                marginEnd = dp(4f)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF4ADE80.toInt())
            }
        }

        badge.addView(iconView)
        badge.addView(activeDot)

        outerRow.addView(menu)
        outerRow.addView(badge)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW - badgeSize - dp(6f)
            y = (screenH * 0.36f).toInt()
        }

        attachDragAndTapListener(badge, outerRow, params, wm, screenW, screenH, dp(8f))

        runCatching {
            wm.addView(outerRow, params)
            rootView = outerRow
            layoutParams = params
            Log.i("VRCFrameWatch", "MonitorOverlayBubble shown (36dp visible edge badge)")
        }.onFailure { e ->
            Log.e("VRCFrameWatch", "Failed to add MonitorOverlayBubble", e)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndTapListener(
        badge: View,
        root: View,
        params: WindowManager.LayoutParams,
        wm: WindowManager,
        screenW: Int,
        screenH: Int,
        touchSlopPx: Int,
    ) {
        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var moved = false

        badge.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > touchSlopPx || abs(dy) > touchSlopPx) {
                        moved = true
                        if (isMenuExpanded) collapseMenu()
                    }
                    if (moved) {
                        params.x = (initialX + dx).coerceIn(0, (screenW - root.width).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(80, (screenH - root.height - 120).coerceAtLeast(80))
                        runCatching { wm.updateViewLayout(root, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        toggleMenu()
                    } else {
                        // Snap to nearest horizontal screen edge
                        val centerX = params.x + root.width / 2
                        params.x = if (centerX < screenW / 2) 12 else (screenW - root.width - 12).coerceAtLeast(0)
                        runCatching { wm.updateViewLayout(root, params) }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun toggleMenu() {
        isMenuExpanded = !isMenuExpanded
        menuContainer?.visibility = if (isMenuExpanded) View.VISIBLE else View.GONE
    }

    private fun collapseMenu() {
        isMenuExpanded = false
        menuContainer?.visibility = View.GONE
    }

    fun hide() {
        val view = rootView ?: return
        rootView = null
        layoutParams = null
        menuContainer = null
        isMenuExpanded = false
        runCatching { windowManager?.removeViewImmediate(view) }
    }
}
