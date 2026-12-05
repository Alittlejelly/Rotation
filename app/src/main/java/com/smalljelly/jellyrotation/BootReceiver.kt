package com.smalljelly.jellyrotation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机后把 root 方案的监听服务拉起来。
 *
 * wm 的标志位是持久化的，重启后仍然生效；但重启期间系统的旋转锁定状态可能不同
 * （比如关机前锁横屏、开机后是自动旋转），所以开机时补一次同步。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!RotationController.isEnabled(context)) return
        if (RotationController.preferredBackend(context) != RotationController.AppliedBy.ROOT) return
        RotationWatchService.start(context)
    }
}