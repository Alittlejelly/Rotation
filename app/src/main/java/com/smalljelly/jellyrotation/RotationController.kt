package com.smalljelly.jellyrotation

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Surface

/**
 * 锁定状态与切换逻辑。
 *
 * 唯一的锁定手段是 [RotationAccessibilityService] 挂的 system-level 方向窗口
 * （TYPE_ACCESSIBILITY_OVERLAY + screenOrientation）：不需要 WRITE_SETTINGS、
 * 不需要 root、不需要 adb，只要无障碍服务开着就能盖住整个平板。
 *
 * 这里只关心「当前锁在哪、有没有锁」以及系统侧入口，真正的挂窗口在服务里。
 */
object RotationController {

    private const val ACTION_ACCESSIBILITY_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"
    private const val EXTRA_PACKAGE_NAME = "android.intent.extra.PACKAGE_NAME"
    private const val EXTRA_COMPONENT_NAME = "android.provider.extra.COMPONENT_NAME"

    /** 锁定状态。 */
    data class Snapshot(val lockedRotation: Int)

    private const val PREFS = "rotation"
    private const val KEY_ROTATION = "locked_rotation"

    /** 当前锁定的方向（Surface.ROTATION_*），没锁返回 null。 */
    fun lockedRotation(context: Context): Int? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val value = prefs.getInt(KEY_ROTATION, -1)
        return if (value < 0) null else value
    }

    fun snapshot(context: Context): Snapshot? = lockedRotation(context)?.let { Snapshot(it) }

    /**
     * 锁定到 [rotation] 并推进无障碍服务。
     * @return 是否真的生效（需要无障碍服务在运行）
     */
    fun lock(context: Context, rotation: Int): Boolean {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_ROTATION, rotation).apply()
        RotationAccessibilityService.push(context)
        return RotationAccessibilityService.isRunning(context)
    }

    /** 解除锁定。 */
    fun unlock(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_ROTATION).apply()
        RotationAccessibilityService.push(context)
    }

    // ---- 系统侧入口 ----

    /** 无障碍服务能否锁屏，也就是这个应用能不能用。 */
    fun isReady(context: Context): Boolean = RotationAccessibilityService.isRunning(context)

    fun accessibilityEnabled(context: Context): Boolean =
        RotationAccessibilityService.isEnabled(context)

    /**
     * 跳转到系统的无障碍开关页。
     *
     * 顺序很重要：先试「直达本服务」，再退到无障碍总列表，最后退到应用详情页。
     * 但 `startActivity` 成功不代表真的跳过去了 —— MIUI 之类会把不认识的
     * action 落到一个「不支持」提示页，仍然算启动成功。所以这里先检查
     * 目标 Activity 是否真的存在，再启动。
     */
    fun openAccessibilitySettings(context: Context): Boolean {
        for (intent in accessibilitySettingsCandidates(context)) {
            if (!hasTarget(context, intent)) continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }

    /**
     * 依次列出候选，最后一个永远是「应用详情页」。
     * 调用 [openAccessibilitySettings] 时不要直接用这个列表。
     */
    fun accessibilitySettingsCandidates(context: Context): List<Intent> {
        val out = mutableListOf<Intent>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val component = ComponentName(context, RotationAccessibilityService::class.java)
            out += Intent(ACTION_ACCESSIBILITY_DETAILS)
                .putExtra(EXTRA_COMPONENT_NAME, component.flattenToString())
                .putExtra(EXTRA_PACKAGE_NAME, context.packageName)
            out += Intent(ACTION_ACCESSIBILITY_DETAILS)
                .setData(Uri.parse("package:" + context.packageName))
        }
        out += Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        out += Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:" + context.packageName))
        return out
    }

    /**
     * 目标是否真的存在。用 queryIntentActivities 而不是 resolveActivity：
     * 前者能区分「有 Activity 声明处理」和「被设置页兜底接收」，
     * 并把明显是系统设置包的处理者列为可用。
     */
    @Suppress("DEPRECATION")
    private fun hasTarget(context: Context, intent: Intent): Boolean = try {
        context.packageManager.queryIntentActivities(intent, 0).isNotEmpty()
    } catch (_: Throwable) {
        false
    }

    fun addTileIntent(context: Context): Intent? {
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            "android.service.quicksettings.action.REQUEST_ADD_TILE"
        } else {
            "android.service.quicksettings.action.QS_TILE_PREFERENCES"
        }
        return resolvable(context, Intent(action))
    }

    fun appDetailsIntent(context: Context): Intent? = resolvable(
        context,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:" + context.packageName)),
    )

    // ---- 保活 ----

    /**
     * 是否已被排除在电池优化之外。
     *
     * 无障碍服务被杀后，「锁横屏」会静默失效、磁贴也可能显示成灰色不可点，
     * 而系统默认会在清理后台时回收它。把本应用加入电池优化白名单能明显减少
     * 这种情况（黑名单 = 不在被优化列表里 = 不被限制）。
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean = try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    } catch (_: Throwable) {
        false
    }

    /** 直接弹出「允许后台运行」的系统确认框。 */
    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(context: Context): Intent? =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            null
        } else {
            resolvable(
                context,
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:" + context.packageName)),
            )
        }

    /** 该系统的电池设置页（部分 ROM 拦掉了上面的弹窗，就用这个兜底）。 */
    fun batterySettingsIntent(context: Context): Intent? = resolvable(
        context,
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
    )

    @Suppress("DEPRECATION")
    private fun resolvable(context: Context, intent: Intent): Intent? = try {
        if (intent.resolveActivity(context.packageManager) != null) intent else null
    } catch (_: Throwable) {
        null
    }

    /** 方向按物理朝向判断时用得到的枚举值。 */
    val allRotations = listOf(
        Surface.ROTATION_0,
        Surface.ROTATION_90,
        Surface.ROTATION_180,
        Surface.ROTATION_270,
    )
}