package com.smalljelly.jellyrotation

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.pm.ActivityInfo
import android.database.ContentObserver
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.Executors

/**
 * 无障碍方案：挂一个全屏透明的方向窗口，把所有 App 的方向压成系统锁定的那个方向。
 *
 * 为什么要全屏：现代 WindowManager 在做方向裁决时只采纳「全屏窗口」的
 * `screenOrientation`，0×0 的窗口进不了候选。窗口本身透明、不可点、不可聚焦，
 * 所以既看不见也不挡操作，唯一作用就是携带方向。
 *
 * 另外它还是「跟随系统锁屏」的监听器：系统里那两个旋转设置一变，
 * 立刻让 [RotationController.sync] 重新对齐。
 */
class RotationAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var overlay: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var observer: ContentObserver? = null

    /** 监听回调里要跑 su，不能在主线程。 */
    private val worker = Executors.newSingleThreadExecutor()

    /** 回调结束后回主线程重挂窗口。 */
    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        instance = this
        registerRotationObserver()
        // 服务（重新）连上时把方向窗口补挂上去，系统重启后不用再手动点一次
        applyOrientation()
    }

    /**
     * 盯着系统那两个旋转设置。用户在系统里切换「旋转锁定 / 自动旋转」时，
     * 这里立刻重新算一次该不该强制、强制哪个方向。
     */
    private fun registerRotationObserver() {
        if (observer != null) return
        val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                worker.execute {
                    runCatching { RotationController.sync(this@RotationAccessibilityService) }
                    main.post { applyOrientation() }
                }
            }
        }
        runCatching {
            contentResolver.registerContentObserver(
                Settings.System.getUriFor(RotationController.KEY_AUTO_ROTATION),
                false,
                contentObserver,
            )
            contentResolver.registerContentObserver(
                Settings.System.getUriFor(RotationController.KEY_USER_ROTATION),
                false,
                contentObserver,
            )
        }
        observer = contentObserver
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 系统切窗口时顺手校验一次：方向窗口若因异常被移除，这里补挂回来。
        if (RotationController.overlayOrientation(this) != null) {
            val view = overlay
            if (view == null || !view.isAttachedToWindow) applyOrientation()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        observer?.let { runCatching { contentResolver.unregisterContentObserver(it) } }
        observer = null
        worker.shutdownNow()
        removeOverlay()
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** 按「开关 + 系统锁定方向」挂/摘方向窗口。 */
    fun applyOrientation() {
        val rotation = RotationController.overlayOrientation(this)
        if (rotation == null) {
            removeOverlay()
            return
        }
        val wm = windowManager
            ?: (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.also { windowManager = it }
            ?: return

        val view = overlay ?: View(this).also { overlay = it }
        val lp = params ?: WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).also { params = it }

        lp.screenOrientation = orientationOf(rotation)

        if (view.isAttachedToWindow) {
            runCatching { wm.updateViewLayout(view, lp) }
        } else {
            runCatching { wm.addView(view, lp) }
        }
    }

    private fun removeOverlay() {
        val view = overlay ?: return
        if (view.isAttachedToWindow) runCatching { windowManager?.removeViewImmediate(view) }
        overlay = null
        params = null
    }

    companion object {
        private var instance: RotationAccessibilityService? = null

        /** Surface.ROTATION_* → ActivityInfo 的方向常量。 */
        internal fun orientationOf(rotation: Int): Int = when (rotation) {
            Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            Surface.ROTATION_180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        /**
         * 服务是否可用：以系统里的启用状态为准（磁贴与服务可能不在同一进程，
         * 服务被回收后进程内 instance 会变空，但系统仍认为它启用）。
         */
        fun isRunning(context: Context): Boolean = instance != null || isEnabled(context)

        /** 把最新状态同步到正在运行的服务上。 */
        fun push(context: Context) {
            // 服务不在本进程时什么都不用做：系统重新绑定时 onServiceConnected
            // 会按最新状态补挂窗口。（以前这里调 TileService.requestListeningState
            // 想“唤醒”无障碍服务，那是对磁贴才有效的接口，对无障碍服务没有任何作用。）
            instance?.applyOrientation()
        }

        fun isEnabled(context: Context): Boolean {
            val enabled = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                )
            }.getOrNull() ?: return false
            val target = "${context.packageName}/${RotationAccessibilityService::class.java.name}"
            return enabled.split(':').any { it.equals(target, ignoreCase = true) }
        }
    }
}
