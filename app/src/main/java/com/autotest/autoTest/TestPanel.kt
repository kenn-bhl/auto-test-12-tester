package com.autotest.autoTest

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Floating timer, screenshot button and blacklist button, shown while the user tries an app opened from
 * 12 testers. Counts only the time that app is on screen.
 */
class TestPanel(
    private val service: AutoService,
    private val onCapture: () -> Unit,
    private val onBlacklist: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val density = service.resources.displayMetrics.density
    private var view: View? = null
    private var timer: TextView? = null
    private var countedMs = 0L
    private var resumedAt = 0L
    private var rang = false
    private var alarm: Ringtone? = null
    private val stopAlarm = Runnable {
        alarm?.stop()
        alarm = null
    }

    private val params = WindowManager.LayoutParams(
        -2, -2,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.END
        x = dp(16)
        y = dp(96)
    }

    private val tick = object : Runnable {
        override fun run() {
            showTime()
            if (!rang && seconds >= MIN_SECONDS) {
                rang = true
                ring()
            }
            main.postDelayed(this, 250)
        }
    }

    val seconds get() = ((countedMs + if (view != null) SystemClock.elapsedRealtime() - resumedAt else 0) / 1000).toInt()

    private fun dp(n: Int) = (n * density).toInt()

    fun reset() {
        hide()
        countedMs = 0
        rang = false
    }

    fun show() {
        if (view != null) return
        val time = TextView(service).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = 12 * density
                setColor(0xDD202020.toInt())
            }
        }
        val camera = ImageView(service).apply {
            setImageResource(android.R.drawable.ic_menu_camera)
            setColorFilter(Color.WHITE)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC2E7D32.toInt())
                setStroke(dp(2), 0xCCFFFFFF.toInt())
            }
            contentDescription = "Chụp và nộp báo cáo"
        }
        val ban = ImageView(service).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(Color.WHITE)
            setPadding(dp(9), dp(9), dp(9), dp(9))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCCC62828.toInt())
                setStroke(dp(2), 0xCCFFFFFF.toInt())
            }
            contentDescription = "Blacklist app này"
        }
        val column = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(time, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(6) })
            addView(camera, LinearLayout.LayoutParams(dp(56), dp(56)))
            // Some distance, so it isn't pressed instead of the camera.
            addView(ban, LinearLayout.LayoutParams(dp(40), dp(40)).apply { topMargin = dp(18) })
        }
        makeDraggable(column, camera, ban)
        service.getSystemService(WindowManager::class.java).addView(column, params)
        view = column
        timer = time
        resumedAt = SystemClock.elapsedRealtime()
        tick.run()
    }

    fun hide() {
        val v = view ?: return
        countedMs += SystemClock.elapsedRealtime() - resumedAt
        main.removeCallbacks(tick)
        main.removeCallbacks(stopAlarm)
        stopAlarm.run()
        service.getSystemService(WindowManager::class.java).removeView(v)
        view = null
        timer = null
    }

    /** Keeps counting, but out of the screenshot. */
    fun setInvisible(invisible: Boolean) {
        view?.visibility = if (invisible) View.INVISIBLE else View.VISIBLE
    }

    /** The phone's own alarm sound, at alarm volume so it is heard in silent mode too. */
    private fun ring() {
        val uri = RingtoneManager.getActualDefaultRingtoneUri(service, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        alarm = RingtoneManager.getRingtone(service, uri)?.apply {
            audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            play()
        }
        main.postDelayed(stopAlarm, ALARM_MS)
    }

    private fun showTime() {
        val s = seconds
        timer?.text = if (s < 60) "${s}s" else "%d:%02d".format(s / 60, s % 60)
        timer?.setTextColor(if (s < MIN_SECONDS) 0xFFFFB74D.toInt() else 0xFF81C784.toInt())
    }

    /** Drag anywhere on the panel to move it; a touch that barely moves is a tap. */
    @SuppressLint("ClickableViewAccessibility")
    private fun makeDraggable(v: View, camera: View, ban: View) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (dragging || abs(dx) > 10 * density || abs(dy) > 10 * density) {
                        dragging = true
                        // Gravity END/BOTTOM: x/y grow towards the left/top.
                        params.x = (startX - dx).toInt()
                        params.y = (startY - dy).toInt()
                        service.getSystemService(WindowManager::class.java).updateViewLayout(v, params)
                    }
                }
                MotionEvent.ACTION_UP -> when {
                    dragging -> Unit
                    e.y >= ban.top -> onBlacklist()
                    e.y <= camera.bottom -> onCapture()
                }
            }
            true
        }
    }

    companion object {
        /** The community's rule: at least 30 seconds in each app. */
        const val MIN_SECONDS = 30

        private const val ALARM_MS = 3_000L
    }
}
