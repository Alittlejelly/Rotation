package com.smalljelly.jellyrotation

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.Executors

/**
 * 唯一的操作入口：快捷设置磁贴 —— 强制横屏的**总开关**。
 *
 * 打开后跟随系统自己的旋转锁：系统锁横屏 → 所有 App 都被压成横屏；
 * 系统锁竖屏 → 全部竖屏；系统自动旋转 → 跟随传感器。
 * 关闭后一切恢复原样。
 *
 * root 方案靠 `wm` 的两个运行时标志（`fixed-to-user-rotation` + `set-ignore-orientation-request`）
 * 在「压下所有 App」和「完全放行」之间切换，这两个标志是静态的，所以有一个极轻的
 * 前台服务（[RotationWatchService]）盯着系统的旋转锁定状态，一变就重新下发。
 * 无障碍方案才需要方向窗口和它自己的监听，所以只在没有 root 时使用。
 */
class RotationTileService : TileService() {

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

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

        val enabled = RotationController.forceState(this).enabled
        worker.execute {
            if (enabled) {
                RotationController.disable(this)
                main.post { refresh() }
            } else {
                val result = RotationController.enable(this)
                main.post { render(result) }
            }
        }
    }

    private fun render(result: RotationController.ToggleResult) {
        when (result) {
            RotationController.ToggleResult.Success -> refresh()
            is RotationController.ToggleResult.Failure -> refresh(
                Tile.STATE_UNAVAILABLE,
                failureSubtitle(result.reason),
            )
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        super.onDestroy()
    }

    // ---- 磁贴外观 ----

    private fun refresh() {
        val state = RotationController.forceState(this)
        refresh(
            if (state.enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
            subtitle(state),
        )
    }

    /**
     * 副标题说明「开关状态 + 现在实际在强制什么方向」：
     *   强制横屏中 / 强制竖屏中 / 跟随自动旋转 / 已关闭 / 当前 App 仍是竖屏
     */
    private fun subtitle(state: RotationController.ForceState): CharSequence {
        if (!state.enabled) return getString(R.string.tile_off)

        val locked = state.systemLockedRotation ?: return getString(R.string.tile_following_sensor)

        // 开关开着、系统也锁了方向，但屏幕没照做 —— 说明当前这个 App 压不住
        val landscape = RotationController.isDisplayLandscape(this)
        if (landscape != null && landscape != RotationController.isLandscape(locked)) {
            return getString(R.string.tile_locked_app_refuses)
        }

        return getString(
            if (RotationController.isLandscape(locked)) R.string.tile_forced_landscape
            else R.string.tile_forced_portrait,
        )
    }

    private fun failureSubtitle(reason: RotationController.ToggleResult.Reason): CharSequence =
        getString(
            when (reason) {
                RotationController.ToggleResult.Reason.NO_BACKEND -> R.string.tile_need_backend
                RotationController.ToggleResult.Reason.ACCESSIBILITY_NOT_READY ->
                    R.string.tile_need_accessibility
                RotationController.ToggleResult.Reason.ROOT_DENIED -> R.string.tile_root_denied
                RotationController.ToggleResult.Reason.ROOT_NO_EFFECT -> R.string.tile_root_no_effect
            },
        )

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
}
