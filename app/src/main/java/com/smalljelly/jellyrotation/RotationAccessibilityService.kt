package com.smalljelly.jellyrotation

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.PixelFormat
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/** Surface 旋转方向 → WindowManager 需要的 screenOrientation 值。 */
fun orientationOf(rotation: Int): Int = when (rotation) {
    Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
    Surface.ROTATION_180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
    else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
}

/**
 * 真正锁住整个屏幕的那个服务。
 *
 * 原理：无障碍服务可以挂 `TYPE_ACCESSIBILITY_OVERLAY`（2032）类型的窗口，
 * 这种窗口的 `LayoutParams.screenOrientation` 直接作用到显示上，属于系统级生效。
 * 它不需要 WRITE_SETTINGS、不需要 root、不需要 adb —— 只要无障碍服务开着。
 *
 * 挂上去的是一个 0×0、不可见、不可点的 View：不占地方、不挡触摸，
 * 唯一作用就是携带那个 screenOrientation。
 *
 * 这个服务不读屏幕内容：配置里 `canRetrieveWindowContent=false`，
 * onAccessibilityEvent 也是空实现。
 */
class RotationAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var overlay: View? = null
    private var params: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        instance = this
        // 服务（重新）连上时把已保存的方向补挂上去，系统重启后不用再手动点一次
        applyLockedRotation()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 系统切窗口时顺手校验一次：方向窗口若因异常被移除，这里补挂回来。
        // 不加任何业务逻辑，只做自愈，避免状态与显示不一致。
        if (RotationController.lockedRotation(this) != null) {
            val view = overlay
            if (view == null || !view.isAttachedToWindow) applyLockedRotation()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        removeOverlay()
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** 按已保存的状态挂/摘方向窗口。应用内改方向后由磁贴调用。 */
    fun applyLockedRotation() {
        val rotation = RotationController.lockedRotation(this)
        if (rotation == null) {
            removeOverlay()
            return
        }
        val wm = windowManager
            ?: (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.also { windowManager = it }
            ?: return

        val view = overlay ?: View(this).also { overlay = it }
        val lp = params ?: WindowManager.LayoutParams(
            0,
            0,
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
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

        /**
         * 服务是否可用。
         *
         * 不能只看进程内实例：磁贴与服务可能不在同一进程，服务被回收后
         * instance 会变空，但系统里的启用状态仍然有效。所以以系统启用状态为准，
         * 进程内实例只当作「服务已连上」的快速信号。
         */
        fun isRunning(context: Context): Boolean = instance != null || isEnabled(context)

        /** 把当前保存的方向同步到正在运行的服务上。 */
        fun push(context: Context) {
            val live = instance
            if (live != null) {
                // 同一进程：直接更新窗口方向，立刻生效
                live.applyLockedRotation()
                return
            }
            // 服务不在本进程（可能被回收）：请求系统重新绑定，
            // 服务连上后 onServiceConnected 会按已保存状态补挂窗口
            runCatching {
                TileService.requestListeningState(
                    context,
                    ComponentName(context, RotationAccessibilityService::class.java),
                )
            }
        }

        /** 本应用的无障碍服务是否已在系统设置里启用。 */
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