package com.smalljelly.jellyrotation

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Display
import android.view.Surface
import kotlin.math.abs

/**
 * 唯一的操作入口：快捷设置磁贴。
 *
 * 点一下：把屏幕锁在「平板此刻实际所处的方向」（正横 / 反横 / 正竖 / 反竖）。
 * 再点一下：还原到锁定前的状态（通常是自动旋转）。
 */
class RotationTileService : TileService() {

    private val main = Handler(Looper.getMainLooper())

    override fun onTileAdded() {
        super.onTileAdded()
        refresh()
    }

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()

        // 无障碍服务没开：锁不住全局，直接把用户带到开关页
        if (!RotationController.accessibilityEnabled(this)) {
            openAccessibilityFromTile()
            refresh(Tile.STATE_UNAVAILABLE, getString(R.string.tile_need_accessibility))
            return
        }

        if (RotationController.snapshot(this) != null) {
            RotationController.unlock(this)
            refresh()
            return
        }

        // 看到的是竖屏（ROTATION_0/180）时，平板可能是正横放并开着自动旋转，
        // 这时「当前方向」应是物理横屏而不是用户翻转过的竖屏 —— 以重力传感器为准。
        val current = displayRotation()
        if (current == null) {
            refresh(Tile.STATE_UNAVAILABLE, getString(R.string.tile_unavailable))
            return
        }
        val physical = if (current == Surface.ROTATION_0 || current == Surface.ROTATION_180) {
            samplePhysicalRotation(current)
        } else {
            current
        }

        if (RotationController.lock(this, physical)) {
            refresh()
        } else {
            // 已启用但服务还没连上（刚开机等一会儿再点一次即可）
            refresh(Tile.STATE_UNAVAILABLE, getString(R.string.tile_starting))
        }
    }

    /**
     * 把用户带到无障碍开关页。先试系统直达页；全失败就打开本应用设置页
     * （用户从那里也能进无障碍），至少不会“点了没反应”。
     */
    private fun openAccessibilityFromTile() {
        val opened = RotationController.openAccessibilitySettings(this)
        if (!opened) {
            runCatching {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    private fun refresh() {
        if (RotationController.snapshot(this) != null) {
            refresh(Tile.STATE_ACTIVE, getString(R.string.tile_locked))
        } else if (!RotationController.accessibilityEnabled(this)) {
            refresh(Tile.STATE_UNAVAILABLE, getString(R.string.tile_need_accessibility))
        } else {
            refresh(Tile.STATE_INACTIVE, getString(R.string.tile_idle))
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---- 磁贴外观 ----

    private fun refresh(state: Int, subtitle: CharSequence) {
        @Suppress("DEPRECATION")
        val tile = qsTile ?: return
        tile.state = state
        // 磁贴实例会被系统复用，副标题每次都要显式写回。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        } else {
            tile.label = getString(R.string.tile_label)
        }
        tile.updateTile()
    }

    // ---- 方向侦测 ----

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int? = try {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
    } catch (_: Throwable) {
        null
    }

    /**
     * 读一次重力方向，算出「如果开着自动旋转，屏幕会转成哪个方向」。
     * 点一下就要出结果，所以只取一次读数，不长期监听；拿不到时返回 [fallback]。
     */
    private fun samplePhysicalRotation(fallback: Int): Int {
        val sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return fallback
        val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return fallback

        var result = fallback
        var got = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (got) return
                got = true
                result = rotationFrom(event.values)
                applyLockedRotation(result)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        val registered = try {
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, main)
        } catch (_: Throwable) {
            false
        }
        if (!registered) return fallback

        main.postDelayed({
            runCatching { sm.unregisterListener(listener) }
            if (!got) {
                // 传感器无响应：退回当前屏幕方向，至少与用户所见一致。
                applyLockedRotation(fallback)
            }
        }, SENSOR_TIMEOUT_MS)
        return fallback
    }

    /**
     * 传感器读数和 [samplePhysicalRotation] 的返回值都要落到真实系统设置上，
     * 否则「点了没反应」。
     */
    private fun applyLockedRotation(rotation: Int) {
        if (RotationController.snapshot(this) == null) {
            RotationController.lock(this, rotation)
        }
        refresh()
    }

    /**
     * 重力向量 → 屏幕方向。平板竖直时 x 轴为主，横放时 y 轴为主。
     * 系统里「横屏」是 ROTATION_90（设备向左倒），「反横屏」是 ROTATION_270。
     */
    private fun rotationFrom(values: FloatArray): Int {
        val x = values.getOrElse(0) { 0f }
        val y = values.getOrElse(1) { 0f }
        return if (abs(x) > abs(y)) {
            if (x > 0) Surface.ROTATION_270 else Surface.ROTATION_90
        } else {
            if (y > 0) Surface.ROTATION_0 else Surface.ROTATION_180
        }
    }

    companion object {
        private const val SENSOR_TIMEOUT_MS = 400L
    }
}