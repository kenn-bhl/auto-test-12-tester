package com.autotest.autoTest

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Reads and clicks other apps' screens for [Runner]; shows the status bar with its Stop
 * button, and the [TestPanel] while the user tests an app by hand.
 */
class AutoService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var overlay: LinearLayout? = null
    private var statusView: TextView? = null
    private var runner: Runner? = null

    private val panel by lazy { TestPanel(this, ::capture, ::blacklist) }

    /**
     * The next test app to come on screen was opened by 12 testers. Stays true across the
     * photo picker and other system screens in between.
     */
    private var expectingApp = false

    /** The app the user is testing by hand, opened from 12 testers. */
    private var tested: String? = null
    private var capturing = false

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOWS_CHANGED -> checkScreen()
        }
    }

    private val checkAgain = Runnable { checkScreen() }

    /** Starts, pauses or ends the test timer as the user moves between apps. */
    private fun checkScreen() {
        if (running) return
        main.removeCallbacks(checkAgain)
        // App windows only: not keyboards, toasts, the status bar or our own panel.
        val window = windows.find { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
        val pkg = window?.root?.packageName?.toString()
        if (pkg == null) {
            // Between two apps, or the new one hasn't drawn yet.
            main.postDelayed(checkAgain, 500)
            return
        }
        when {
            pkg == TESTERS -> {
                expectingApp = true
                tested = null
                panel.reset()
            }
            pkg == tested -> panel.show()
            expectingApp && Runner.maybeTestApp(pkg) -> {
                Log.i("AutoTest", "Testing $pkg")
                expectingApp = false
                tested = pkg
                panel.reset()
                panel.show()
            }
            else -> {
                // Home, a permission dialog, a browser…: wait for the app to come back.
                panel.hide()
                if (pkg == packageName || pkg == launcher) expectingApp = false
            }
        }
    }

    private val launcher by lazy {
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            ?.activityInfo?.packageName
    }

    /** The user's tap on the blacklist button: no more of this app, back to 12 testers. */
    private fun blacklist() {
        if (capturing || running) return
        val pkg = tested ?: return
        val store = Store.get(this)
        val record = store.byPackage(pkg) ?: AppRecord("pkg:$pkg", appName(pkg), "", pkg)
        store.put(record.copy(state = AppState.BLACKLIST, reason = "Bạn chọn khi đang test"))
        tested = null
        panel.reset()
        toast("Đã blacklist ${record.name}. Gỡ hoặc bỏ blacklist trong Auto Test")
        packageManager.getLaunchIntentForPackage(TESTERS)
            ?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun appName(pkg: String) =
        Parser.clean(packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0))).trim()

    /** The user's tap on the camera: screenshot, then hand in the report for this app. */
    private fun capture() {
        val left = TestPanel.MIN_SECONDS - panel.seconds
        if (left > 0) return toast("Dùng app thêm $left giây nữa rồi chụp")
        if (capturing || running) return
        capturing = true
        panel.setInvisible(true)
        // A moment for the screen to redraw without the panel.
        main.postDelayed({
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        capturing = false
                        val bitmap = screenshot.hardwareBuffer.use {
                            Bitmap.wrapHardwareBuffer(it, screenshot.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        }
                        if (bitmap == null) return failed("ảnh trống")
                        val pkg = tested ?: return failed("không rõ app đang test")
                        tested = null
                        panel.reset()
                        start(Job.Submit(pkg, Screenshot(bitmap, System.currentTimeMillis())))
                    }

                    override fun onFailure(errorCode: Int) {
                        capturing = false
                        failed("lỗi $errorCode")
                    }

                    private fun failed(why: String) {
                        panel.setInvisible(false)
                        toast("Không chụp được màn hình ($why)")
                    }
                },
            )
        }, 150)
    }

    /** For [Runner]'s thread: the screen without our status bar, or null. */
    fun screenshot(): Screenshot? {
        val result = CompletableFuture<Screenshot?>()
        main.post { overlay?.visibility = View.INVISIBLE }
        // A moment for the screen to redraw without the bar.
        main.postDelayed({
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val bitmap = screenshot.hardwareBuffer.use {
                        Bitmap.wrapHardwareBuffer(it, screenshot.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    }
                    result.complete(bitmap?.let { Screenshot(it, System.currentTimeMillis()) })
                }

                override fun onFailure(errorCode: Int) {
                    result.complete(null)
                }
            })
        }, 300)
        return try {
            result.get(5, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            null
        } finally {
            main.post { overlay?.visibility = View.VISIBLE }
        }
    }

    fun toast(text: String) {
        main.post { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
    }
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        runner?.requestStop()
        hideOverlay()
        panel.hide()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    val running get() = runner != null

    /** Main thread. */
    fun start(job: Job) {
        if (running) return
        panel.hide()
        showOverlay()
        runner = Runner(this, Store.get(this), job) {
            main.post {
                runner = null
                hideOverlay()
                if (job is Job.Submit) {
                    // 12 testers opens the next app by itself, maybe already has.
                    expectingApp = true
                    checkScreen()
                }
            }
        }.also { it.start() }
    }

    fun status(text: String) {
        main.post { statusView?.text = text }
    }

    private fun showOverlay() {
        val text = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            maxLines = 2
        }
        val stop = Button(this).apply {
            this.text = "Dừng"
            setOnClickListener {
                runner?.requestStop()
                status("Đang dừng…")
            }
        }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xDD202020.toInt())
            setPadding(24, 0, 12, 0)
            addView(text, LinearLayout.LayoutParams(0, -2, 1f))
            addView(stop)
        }
        val params = WindowManager.LayoutParams(
            -1, -2,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM }
        getSystemService(WindowManager::class.java).addView(row, params)
        overlay = row
        statusView = text
    }

    private fun hideOverlay() {
        overlay?.let { getSystemService(WindowManager::class.java).removeView(it) }
        overlay = null
        statusView = null
    }

    /** Roots of all windows on screen except our own. */
    fun roots(): List<AccessibilityNodeInfo> =
        windows.mapNotNull { it.root }.filter { it.packageName != packageName }

    companion object {
        @Volatile var instance: AutoService? = null
            private set
    }
}

val AccessibilityNodeInfo.label: String
    get() = Parser.clean(contentDescription?.ifEmpty { null } ?: text ?: "")

/** This node and everything below it, top to bottom. */
fun AccessibilityNodeInfo.walk(): Sequence<AccessibilityNodeInfo> = sequence {
    yield(this@walk)
    for (i in 0 until childCount) getChild(i)?.let { yieldAll(it.walk()) }
}

/** This node or its nearest clickable ancestor. */
fun AccessibilityNodeInfo.clickable(): AccessibilityNodeInfo? {
    var n: AccessibilityNodeInfo? = this
    while (n != null && !n.isClickable) n = n.parent
    return n
}

fun AccessibilityNodeInfo.click(): Boolean {
    val n = clickable()
    return n != null && n.isEnabled && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
}
