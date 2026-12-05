package com.smalljelly.jellyrotation

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Surface

/**
 * 强制横屏总开关 —— 让**所有 App 都服从系统当前的方向**。
 *
 * 模型（关键：root 靠一个极轻的常驻监听，方向仍然归系统）：
 *  - 磁贴是总开关，关着的时候本应用什么都不做；
 *  - 打开之后**跟随系统自己的旋转锁**：系统锁在横屏 → 所有 App 都压成横屏；
 *    系统锁在竖屏 → 全部竖屏；系统是自动旋转 → 撤掉硬锁，屏幕自由旋转；
 *  - 系统旋转设置一变，[RotationWatchService]（root）或无障碍服务立刻重新下发。
 *
 * 两套执行方式：
 *  1. [AppliedBy.ROOT]：系统锁了方向就 `fixed-to-user-rotation enabled`，
 *     `set-ignore-orientation-request true` 常开；系统没锁方向时把硬锁撤销。
 *     实测这台 ROM 上只有 `fixed-to-user-rotation` 能压住写死竖屏的 App，
 *     但它一旦开着传感器就失效 —— 所以必须随系统锁定状态来回切换，
 *     这就是常驻监听存在的原因。
 *  2. [AppliedBy.ACCESSIBILITY]：无障碍服务挂全屏透明方向窗口，窗口方向取系统锁定值。
 *
 * 注意：本类**不改** Settings.System 的旋转项 —— 方向归系统管，我们只负责让所有 App 服从。
 * 具体说，绝不发 `wm user-rotation lock/free`，那条会和用户在系统里的旋转锁定开关抢设置。
 */
object RotationController {

    /** 用户在设置页选的执行方式。 */
    enum class Backend { AUTO, ACCESSIBILITY, ROOT }

    /** 这个开关实际由谁在生效。 */
    enum class AppliedBy { ACCESSIBILITY, ROOT }

    /** 开关状态快照，设置页与磁贴都用它。 */
    data class ForceState(
        val enabled: Boolean,
        val appliedBy: AppliedBy?,
        /** 系统当前锁定的方向；null = 系统在自动旋转（我们不干预）。 */
        val systemLockedRotation: Int?,
    ) {
    }

    sealed interface ToggleResult {
        data object Success : ToggleResult
        data class Failure(val reason: Reason) : ToggleResult

        enum class Reason {
            NO_BACKEND,
            ACCESSIBILITY_NOT_READY,
            ROOT_DENIED,
            ROOT_NO_EFFECT,
        }
    }

    private const val ACTION_ACCESSIBILITY_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"
    private const val EXTRA_PACKAGE_NAME = "android.intent.extra.PACKAGE_NAME"
    private const val EXTRA_COMPONENT_NAME = "android.provider.extra.COMPONENT_NAME"

    private const val PREFS = "rotation"
    private const val KEY_FORCE_ON = "force_on"
    private const val KEY_APPLIED_BY = "applied_by"
    private const val KEY_BACKEND = "backend"

    /** 这个 ROM 上没有的 wm 子命令，按子命令名记下来不再白试。 */
    private const val KEY_WM_UNSUPPORTED_PREFIX = "wm_unsupported_"

    /** Settings.System 里两项旋转设置的键名。 */
    const val KEY_AUTO_ROTATION = "accelerometer_rotation"
    const val KEY_USER_ROTATION = "user_rotation"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 设置页要监听开关变化，所以把同一个 SharedPreferences 暴露出去。 */
    internal fun preferences(context: Context) = prefs(context)

    /**
     * 让系统重新向磁贴派发一次「开始监听」，从而立刻刷新磁贴外观。
     *
     * 磁贴不是常驻的：不在监听状态时，它显示的是 SystemUI 缓存下来的那份。
     * 应用内的开关改了状态后必须调这个，否则下拉面板里还是旧样子。
     */
    internal fun requestTileUpdate(context: Context) {
        runCatching {
            android.service.quicksettings.TileService.requestListeningState(
                context,
                ComponentName(context, RotationTileService::class.java),
            )
        }
    }

    // ---- 状态 ----

    fun forceState(context: Context): ForceState = ForceState(
        enabled = prefs(context).getBoolean(KEY_FORCE_ON, false),
        appliedBy = when (prefs(context).getString(KEY_APPLIED_BY, null)) {
            "root" -> AppliedBy.ROOT
            "accessibility" -> AppliedBy.ACCESSIBILITY
            else -> null
        },
        systemLockedRotation = systemLockedRotation(context),
    )

    /**
     * 系统锁定的方向；返回 null 表示系统在自动旋转（没有锁），这时本应用不该干预。
     *
     * 读 Settings.System 不需要权限。
     */
    fun systemLockedRotation(context: Context): Int? = try {
        val autoRotate = Settings.System.getInt(context.contentResolver, KEY_AUTO_ROTATION) == 1
        if (autoRotate) {
            null
        } else {
            Settings.System.getInt(context.contentResolver, KEY_USER_ROTATION, Surface.ROTATION_0)
        }
    } catch (_: Throwable) {
        null
    }

    /** 总开关是不是开着（不看能不能生效）。 */
    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FORCE_ON, false)

    fun backend(context: Context): Backend = when (prefs(context).getString(KEY_BACKEND, null)) {
        "accessibility" -> Backend.ACCESSIBILITY
        "root" -> Backend.ROOT
        else -> Backend.AUTO
    }

    fun setBackend(context: Context, backend: Backend) {
        prefs(context).edit().putString(
            KEY_BACKEND,
            when (backend) {
                Backend.AUTO -> "auto"
                Backend.ACCESSIBILITY -> "accessibility"
                Backend.ROOT -> "root"
            },
        ).apply()
    }

    /**
     * 这次该用哪套执行方式；都用不了返回 null。
     * 用户明确选了 Root 就直接给它，让它在执行时去申请授权。
     */
    fun preferredBackend(context: Context): AppliedBy? = when (backend(context)) {
        Backend.ROOT -> AppliedBy.ROOT
        Backend.ACCESSIBILITY -> if (accessibilityEnabled(context)) AppliedBy.ACCESSIBILITY else null
        Backend.AUTO -> when {
            RootShell.isAvailable(context) -> AppliedBy.ROOT
            accessibilityEnabled(context) -> AppliedBy.ACCESSIBILITY
            else -> null
        }
    }

    // ---- 开关 ----

    /**
     * 打开总开关：先按当前系统锁的状态应用一次。
     *
     * @return 是否成功；系统在自动旋转时属于「已开启但暂不干预」，也算成功。
     */
    fun enable(context: Context): ToggleResult {
        val result = enableInternal(context)
        // 磁贴不常驻，改完状态要主动通知系统刷新它
        requestTileUpdate(context)
        return result
    }

    private fun enableInternal(context: Context): ToggleResult {
        prefs(context).edit().putBoolean(KEY_FORCE_ON, true).apply()
        clearWmCaches(context)

        // 系统没锁方向也照样要生效：锁了就压下所有 App，没锁就让它自由转。
        return when (preferredBackend(context)) {
            null -> ToggleResult.Failure(ToggleResult.Reason.NO_BACKEND)

            AppliedBy.ROOT -> if (applyWithRoot(context)) {
                ensureWatcher(context)
                markApplied(context, AppliedBy.ROOT)
                RotationAccessibilityService.push(context)
                ToggleResult.Success
            } else if (accessibilityEnabled(context)) {
                // 退回无障碍：root 的监听服务要停掉，否则一直白跑
                ensureWatcher(context)
                markApplied(context, AppliedBy.ACCESSIBILITY)
                RotationAccessibilityService.push(context)
                ToggleResult.Success
            } else {
                ToggleResult.Failure(ToggleResult.Reason.ROOT_DENIED)
            }

            AppliedBy.ACCESSIBILITY -> if (accessibilityEnabled(context)) {
                ensureWatcher(context)
                markApplied(context, AppliedBy.ACCESSIBILITY)
                RotationAccessibilityService.push(context)
                ToggleResult.Success
            } else {
                ToggleResult.Failure(ToggleResult.Reason.ACCESSIBILITY_NOT_READY)
            }
        }
    }

    /**
     * 只有 root 需要常驻监听：wm 的状态是静态的，系统锁屏一变化就得重新下发。
     * 无障碍方案自己的 ContentObserver 就够，不用再起服务。
     */
    private fun ensureWatcher(context: Context) {
        if (preferredBackend(context) == AppliedBy.ROOT) {
            RotationWatchService.start(context)
        } else {
            RotationWatchService.stop(context)
        }
    }

    /** 关闭总开关：撤销一切干预，回到系统原本行为。 */
    fun disable(context: Context) {
        prefs(context).edit().putBoolean(KEY_FORCE_ON, false).apply()
        release(context)
        requestTileUpdate(context)
    }

    /**
     * 按当前「开关 + 系统锁状态」重新应用。
     *
     * 系统锁屏变化时会由 [RotationWatchService]（root）或无障碍服务（fallback）调用，
     * 开关本身被点击时也会调一次。会跑 su，别在主线程调用。
     */
    fun sync(context: Context) {
        if (!prefs(context).getBoolean(KEY_FORCE_ON, false)) {
            release(context)
            return
        }
        when (preferredBackend(context)) {
            null -> release(context)

            AppliedBy.ROOT -> if (applyWithRoot(context)) {
                ensureWatcher(context)
                markApplied(context, AppliedBy.ROOT)
            } else if (accessibilityEnabled(context)) {
                ensureWatcher(context)
                markApplied(context, AppliedBy.ACCESSIBILITY)
                RotationAccessibilityService.push(context)
            } else {
                release(context)
            }

            AppliedBy.ACCESSIBILITY -> if (accessibilityEnabled(context)) {
                ensureWatcher(context)
                markApplied(context, AppliedBy.ACCESSIBILITY)
                RotationAccessibilityService.push(context)
            } else {
                release(context)
            }
        }
    }

    private fun markApplied(context: Context, appliedBy: AppliedBy) {
        prefs(context).edit().putString(
            KEY_APPLIED_BY,
            if (appliedBy == AppliedBy.ROOT) "root" else "accessibility",
        ).apply()
    }

    /** 撤销干预：wm 恢复默认、监听服务停掉、无障碍窗口摘掉。 */
    private fun release(context: Context) {
        val applied = prefs(context).getString(KEY_APPLIED_BY, null)
        prefs(context).edit().remove(KEY_APPLIED_BY).apply()

        RotationWatchService.stop(context)
        if (applied == "root") {
            // 只撤运行时标志，不动系统的那两个旋转设置（见 applyWithRoot 的注释）。
            // 用 disabled 而不是 default：这台 ROM 上 default 会落回配置默认值，撤不掉硬锁。
            wm(context, "fixed-to-user-rotation disabled")
            wm(context, "set-ignore-orientation-request reset")
        }
        // 无论之前是谁在锁，都让服务按最新状态重挂/摘窗口
        RotationAccessibilityService.push(context)
    }

    /**
     * root 执行：按系统当前**是否锁定方向**在「硬锁」和「完全放行」之间切换。
     *
     *  - 系统锁了方向：`fixed-to-user-rotation enabled` + `set-ignore-orientation-request true`。
     *    实测这台 ROM 上只有 `fixed-to-user-rotation` 能压住写死竖屏的 App，
     *    光靠 ignore-orientation-request 是不行的（App 会被 letterbox，仍然是竖的）。
     *  - 系统没锁方向（自动旋转）：两条都放开 —— `fixed-to-user-rotation disabled`
     *    + `set-ignore-orientation-request reset`。让显示彻底回到出厂行为，
     *    传感器才真的能转。（`default` 在这台 ROM 上会落回配置默认值，实测撤不掉硬锁。）
     *
     * ⚠ 刻意**不发** `wm user-rotation lock/free`：那条会反过来写 Settings.System 里的
     * `accelerometer_rotation` / `user_rotation`，和用户在下拉面板按的那个旋转锁定开关
     * 抢着改同一份设置 —— 表现就是「按了没反应」，而且会把自己的 ContentObserver 打成死循环。
     * 上面两条命令都只改 WindowManager 的运行时标志，不碰系统设置。
     */
    private fun applyWithRoot(context: Context): Boolean {
        if (RootShell.state(context) != RootShell.State.AVAILABLE) {
            if (RootShell.probe(context) != RootShell.State.AVAILABLE) return false
        }
        val locked = systemLockedRotation(context)
        if (locked == null) {
            val fixed = wm(context, "fixed-to-user-rotation disabled")
            val ignore = wm(context, "set-ignore-orientation-request reset")
            return fixed || ignore
        }
        val fixed = wm(context, "fixed-to-user-rotation enabled")
        val ignore = wm(context, "set-ignore-orientation-request true")
        return fixed || ignore
    }

    /**
     * 清掉「这个 ROM 没有该子命令」的缓存。
     *
     * 早期版本用过错的子命令名（`set-user-rotation` 之类），失败的记录会把
     * 正确名字也一起挡掉；重新开启开关时清一次，保证每次都真的去试。
     */
    private fun clearWmCaches(context: Context) {
        prefs(context).edit()
            .remove(KEY_WM_UNSUPPORTED_PREFIX + "set-ignore-orientation-request")
            .remove(KEY_WM_UNSUPPORTED_PREFIX + "fixed-to-user-rotation")
            .apply()
    }

    /**
     * 跑一条 `wm <args>`，返回是否成功。
     * ROM 不认这个子命令（exit=255 / Unknown command）时记下来，之后不再尝试。
     */
    private fun wm(context: Context, args: String): Boolean {
        val key = KEY_WM_UNSUPPORTED_PREFIX + args.substringBefore(' ')
        val sp = prefs(context)
        if (sp.getBoolean(key, false)) return false

        val result = RootShell.exec("wm $args") ?: return false
        if (!result.ok) {
            if (result.output.contains("Unknown command", ignoreCase = true) || result.exitCode == 255) {
                sp.edit().putBoolean(key, true).apply()
            }
            return false
        }
        return true
    }

    // ---- 无障碍窗口要用的信息 ----

    /**
     * 无障碍窗口该锁哪个方向；返回 null 表示不该挂窗口。
     * 只在「开关打开 + 系统锁了方向 + 走无障碍方案」时有值。
     */
    fun overlayOrientation(context: Context): Int? {
        if (!prefs(context).getBoolean(KEY_FORCE_ON, false)) return null
        val locked = systemLockedRotation(context) ?: return null
        val applied = prefs(context).getString(KEY_APPLIED_BY, null)
        return if (applied == "accessibility") locked else null
    }

    // ---- 可用性 ----

    fun accessibilityEnabled(context: Context): Boolean =
        RotationAccessibilityService.isEnabled(context)

    fun rootState(context: Context): RootShell.State = RootShell.state(context)

    /** 会弹授权框、可能阻塞到 20 秒；只能在后台线程调用。 */
    fun probeRoot(context: Context): RootShell.State = RootShell.probe(context)

    /** 当前真实显示方向（Surface.ROTATION_*）。 */
    fun currentDisplayRotation(context: Context): Int? = try {
        @Suppress("DEPRECATION")
        val display = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY)
        display?.rotation
    } catch (_: Throwable) {
        null
    }

    fun isDisplayLandscape(context: Context): Boolean? =
        currentDisplayRotation(context)?.let(::isLandscape)

    internal fun isLandscape(rotation: Int): Boolean =
        rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270

    // ---- 诊断 ----

    fun collectReport(context: Context): String = buildString {
        val state = forceState(context)
        appendLine("应用: ${context.packageName}")
        appendLine("系统: Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
        appendLine("root: ${RootShell.state(context)}")
        appendLine("总开关: ${state.enabled} / 生效方式: ${state.appliedBy}")
        appendLine("系统锁定方向: ${state.systemLockedRotation} (null=自动旋转)")
        appendLine("显示方向: ${currentDisplayRotation(context)}")
        appendLine("无障碍: ${accessibilityEnabled(context)}")
        val id = RootShell.exec("id", 20_000)
        appendLine("su -c id: " + (id?.let { "exit=${it.exitCode} ${it.output.oneLine()}" } ?: "无输出"))
        listOf(
            "settings get system $KEY_AUTO_ROTATION",
            "settings get system $KEY_USER_ROTATION",
            "wm user-rotation",
            "wm fixed-to-user-rotation",
            "wm get-ignore-orientation-request",
        ).forEach { command ->
            appendLine("$command → " + (RootShell.exec(command)?.let { it.output.oneLine() } ?: "失败"))
        }
        appendLine("前台窗口: " + (
            RootShell.exec("dumpsys window displays | grep -m1 mCurrentFocus")?.output?.oneLine()
                ?: "读取失败"
            ))
    }

    private fun String.oneLine(): String = replace("\r", " ").replace("\n", " / ").take(160)

    /** 清掉所有残留状态（开关、生效标记、wm 覆盖）。 */
    fun reset(context: Context) {
        prefs(context).edit()
            .remove(KEY_FORCE_ON)
            .remove(KEY_APPLIED_BY)
            .apply()
        clearWmCaches(context)
        release(context)
        if (RootShell.state(context) == RootShell.State.AVAILABLE) {
            wm(context, "fixed-to-user-rotation disabled")
            wm(context, "set-ignore-orientation-request reset")
        }
    }

    // ---- 系统侧入口 ----

    fun openAccessibilitySettings(context: Context): Boolean {
        for (intent in accessibilitySettingsCandidates(context)) {
            if (!hasTarget(context, intent)) continue
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }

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

    // ---- 保活 ----

    fun isIgnoringBatteryOptimizations(context: Context): Boolean = try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    } catch (_: Throwable) {
        false
    }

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
}
