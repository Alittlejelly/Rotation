package com.smalljelly.jellyrotation

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import com.haooz.nexioui.theme.NexioDarkColorScheme
import com.haooz.nexioui.theme.NexioLightColorScheme
import com.haooz.nexioui.theme.NexioTheme

/**
 * 设置页：强制横屏总开关 + 执行方式 + 一次性配置。
 *
 * 界面用 NexioUI（Compose）写；状态集中放在 [SettingsState] 里，
 * 由这里在 onResume 和每次操作后重算，Composable 只负责显示。
 */
class MainActivity : ComponentActivity() {

    private var ui by mutableStateOf(SettingsState())

    /** su 探测、wm 命令都要离开主线程。 */
    private val worker = Executors.newSingleThreadExecutor()

    /** 磁贴改了开关时，设置页要立刻跟上（下拉面板不一定触发 onResume）。 */
    private val prefListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            runOnUiThread { ui = snapshot() }
        }

    /** 前台服务通知的授权回调（Android 13+）；不关心结果。 */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 系统栏交给内容自绘：NexioUI 顶栏自己处理 status bar inset
        enableEdgeToEdge()
        setContent {
            AppTheme {
                SettingsScreen(state = ui, onAction = ::handle)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        RotationController.preferences(this)
            .registerOnSharedPreferenceChangeListener(prefListener)
        refresh()
        if (RotationController.rootState(this) == RootShell.State.UNKNOWN) probeRoot()
        // 后台服务可能被系统杀掉：每次回到前台补一次同步，把 wm 标志拉回和系统一致
        if (RotationController.isEnabled(this)) {
            worker.execute {
                RotationController.sync(this)
                runOnUiThread { refresh() }
            }
        }
    }

    override fun onPause() {
        RotationController.preferences(this)
            .unregisterOnSharedPreferenceChangeListener(prefListener)
        super.onPause()
    }

    /** 从状态栏回来时也重算一次，避免显示成旧状态。 */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refresh()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    // ---- 状态 ----

    private fun snapshot(): SettingsState {
        val hidden = packageManager.getComponentEnabledSetting(
            ComponentName(this, MainActivity::class.java),
        ) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
        return SettingsState(
            force = RotationController.forceState(this),
            backend = RotationController.backend(this),
            accessibilityEnabled = RotationController.accessibilityEnabled(this),
            rootState = RotationController.rootState(this),
            rootProbing = ui.rootProbing,
            batteryWhitelisted = RotationController.isIgnoringBatteryOptimizations(this),
            iconHidden = hidden,
            message = ui.message,
            currentVersion = appVersionName(),
            // 检测更新的结果不属于「系统状态」，重算时原样带过去
            checkingUpdate = ui.checkingUpdate,
            updateText = ui.updateText,
            updateUrl = ui.updateUrl,
        )
    }

    /** 包里声明的 versionName；取不到时给空串，界面上退化成「当前版本未知」。 */
    private fun appVersionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull().orEmpty()

    private fun refresh() {
        ui = snapshot()
    }

    private fun probeRoot() {
        ui = ui.copy(rootProbing = true, message = getString(R.string.root_probing))
        worker.execute {
            val state = RotationController.probeRoot(this)
            runOnUiThread {
                ui = snapshot().copy(
                    rootState = state,
                    rootProbing = false,
                    message = getString(
                        when (state) {
                            RootShell.State.AVAILABLE -> R.string.root_probe_ok
                            RootShell.State.DENIED -> R.string.root_probe_denied
                            RootShell.State.NO_SU -> R.string.root_probe_no_su
                            RootShell.State.TIMEOUT -> R.string.root_probe_failed
                            RootShell.State.UNKNOWN -> R.string.root_probe_failed
                        },
                    ),
                )
            }
        }
    }

    private fun say(resId: Int) {
        ui = snapshot().copy(message = getString(resId))
    }

    // ---- 动作 ----

    private fun handle(action: SettingsAction) {
        when (action) {
            is SettingsAction.ToggleForce -> {
                ui = ui.copy(message = null)
                if (action.enabled) requestNotificationPermissionIfNeeded()
                worker.execute {
                    if (action.enabled) {
                        val result = RotationController.enable(this)
                        runOnUiThread {
                            ui = snapshot().copy(
                                message = when {
                                    result is RotationController.ToggleResult.Failure ->
                                        getString(failureText(result.reason))
                                    else -> null
                                },
                            )
                        }
                    } else {
                        RotationController.disable(this)
                        runOnUiThread { refresh() }
                    }
                }
            }

            is SettingsAction.SelectBackend -> {
                RotationController.setBackend(this, action.backend)
                refresh()
                if (action.backend == RotationController.Backend.ROOT &&
                    RotationController.rootState(this) != RootShell.State.AVAILABLE
                ) {
                    probeRoot()
                }
            }

            SettingsAction.CheckRoot -> probeRoot()

            SettingsAction.ResetAll -> {
                ui = ui.copy(message = getString(R.string.diag_resetting))
                worker.execute {
                    val rooted = RotationController.rootState(this) == RootShell.State.AVAILABLE
                    RotationController.reset(this)
                    runOnUiThread {
                        ui = snapshot().copy(
                            message = getString(
                                if (rooted) R.string.diag_reset_done else R.string.diag_reset_no_root,
                            ),
                        )
                    }
                }
            }

            SettingsAction.OpenAccessibility -> {
                if (!RotationController.openAccessibilitySettings(this)) {
                    say(R.string.tip_manual_accessibility)
                }
            }

            SettingsAction.AllowBackground -> allowBackground()

            SettingsAction.AddTile -> addTile()


            SettingsAction.HideIcon -> hideIcon()

            SettingsAction.OpenCredit -> openCredit()

            SettingsAction.OpenNexioSchedule -> openUrl(NEXIO_SCHEDULE_URL)

            SettingsAction.CheckUpdate -> checkUpdate()

            // 已经查到新版本时按钮直接变成「打开下载页」，没得开就什么也不做
            SettingsAction.OpenUpdatePage -> ui.updateUrl?.let(::openUrl)
        }
    }

    /**
     * root 方案会在后台常驻一个前台服务（[RotationWatchService]）盯系统旋转锁定，
     * Android 13 起它的通知要用户授权；拒绝也照样能跑，只是通知栏看不到那一行。
     */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return
        runCatching { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }

    private fun failureText(reason: RotationController.ToggleResult.Reason): Int = when (reason) {
        RotationController.ToggleResult.Reason.NO_BACKEND -> R.string.tile_need_backend
        RotationController.ToggleResult.Reason.ACCESSIBILITY_NOT_READY -> R.string.tile_need_accessibility
        RotationController.ToggleResult.Reason.ROOT_DENIED -> R.string.tile_root_denied
        RotationController.ToggleResult.Reason.ROOT_NO_EFFECT -> R.string.tile_root_no_effect
    }

    /**
     * 「检测更新」：取 GitHub Releases 的最新正式版，和本地 versionName 比。
     *
     * 请求走 [worker]，结果回主线程写进 [ui]：有新版本就把 Release 页面存进
     * `updateUrl`，页脚按钮随之变成「打开下载页」。
     */
    private fun checkUpdate() {
        if (ui.checkingUpdate) return
        ui = ui.copy(checkingUpdate = true, updateText = null, updateUrl = null)
        val version = appVersionName()
        worker.execute {
            val result = UpdateChecker.check(version)
            runOnUiThread {
                ui = ui.copy(
                    checkingUpdate = false,
                    updateText = updateMessage(result, version),
                    updateUrl = (result as? UpdateChecker.Result.Newer)?.url,
                )
            }
        }
    }

    /** 把检测结果翻成一行文案。 */
    private fun updateMessage(result: UpdateChecker.Result, version: String): String = when (result) {
        is UpdateChecker.Result.Newer -> getString(R.string.update_available, result.tag, version)
        is UpdateChecker.Result.Latest -> getString(R.string.update_latest, result.tag)
        UpdateChecker.Result.NoRelease -> getString(R.string.update_no_release)
        is UpdateChecker.Result.Failed -> when (result.reason) {
            UpdateChecker.Reason.NETWORK -> getString(R.string.update_failed_network)
            UpdateChecker.Reason.RATE_LIMITED -> getString(R.string.update_failed_rate)
            UpdateChecker.Reason.HTTP ->
                getString(R.string.update_failed_http, result.httpCode ?: 0)
            UpdateChecker.Reason.PARSE -> getString(R.string.update_failed_parse)
            UpdateChecker.Reason.NO_VERSION -> getString(R.string.update_failed_no_version)
        }
    }

    /** 用系统浏览器 / 浏览器类应用打开一个网页。 */
    private fun openUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }.onFailure { say(R.string.open_link_failed) }
    }

    private fun openCredit() = openUrl(CREDIT_URL)

    private fun allowBackground() {
        if (RotationController.isIgnoringBatteryOptimizations(this)) {
            say(R.string.already_background)
            return
        }
        val intent = RotationController.requestIgnoreBatteryOptimizations(this)
            ?: RotationController.batterySettingsIntent(this)
        if (intent == null) {
            say(R.string.tip_manual_background)
            return
        }
        runCatching { startActivity(intent) }.onFailure { say(R.string.tip_manual_background) }
    }

    private fun addTile() {
        val intent = RotationController.addTileIntent(this)
        if (intent != null) {
            runCatching { startActivity(intent) }.onFailure { say(R.string.tip_manual_tile) }
        } else {
            say(R.string.tip_manual_tile)
        }
    }

    /**
     * 隐藏桌面图标：用系统的组件禁用状态实现，对用户来说就是摘掉了启动器入口。
     * 想恢复就在「设置 → 应用 → 果冻横屏 → 启用」或重装一次。
     */
    private fun hideIcon() {
        runCatching {
            packageManager.setComponentEnabledSetting(
                ComponentName(this, MainActivity::class.java),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                PackageManager.DONT_KILL_APP,
            )
        }
        say(R.string.tip_hidden)
    }

    companion object {
        private const val CREDIT_URL = "https://github.com/WuDi-ZhanShen/RotationControler"
        private const val NEXIO_SCHEDULE_URL = "https://github.com/HaoZai000/NexioSchedule"
    }
}

/**
 * NexioUI 主题：跟随系统深浅色。
 *
 * 库默认的 `background` 是纯白，而 MIUI 的页面底色是灰的（卡片才是白）——
 * 这里把 `background` / `surface` 换成和 batterydata 同一组颜色，
 * 卡片走 `surfaceContainer`（白），所以不用改任何组件。
 */
@Composable
private fun AppTheme(content: @Composable () -> Unit) {
    val isDark = isSystemInDarkTheme()
    val scheme = remember(isDark) {
        val base = if (isDark) NexioDarkColorScheme else NexioLightColorScheme
        val page = if (isDark) Color(0xFF000000) else Color(0xFFF1F2F4)
        base.copy(background = page, surface = page)
    }
    NexioTheme(isDark = isDark, colorScheme = scheme, content = content)
}


