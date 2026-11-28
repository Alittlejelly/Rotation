package com.smalljelly.jellyrotation

import android.app.Activity
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 极简设置页：安装后唯一的入口，做完下面几件事之后就再也用不到它。
 *  1. 开启无障碍服务（锁屏的前提）
 *  2. 添加磁贴
 *  3. 隐藏桌面图标
 *
 * 页面用代码拼出来，不依赖 AppCompat / Material，也没有布局资源。
 */
class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var hideButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(24)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply { addView(root) })

        root.addView(label(getString(R.string.app_name)).apply {
            textSize = 26f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFF1A1A1A.toInt())
        })
        root.addView(spacer(16))
        root.addView(label(getString(R.string.instructions)).apply {
            textSize = 15f
            setTextColor(0xFF3C3C3C.toInt())
            setLineSpacing(dp(6).toFloat(), 1f)
        })
        root.addView(spacer(28))
        root.addView(actionButton(getString(R.string.enable_accessibility)) { openAccessibility() })
        root.addView(spacer(12))
        root.addView(actionButton(getString(R.string.allow_background)) { allowBackground() })
        root.addView(spacer(12))
        root.addView(actionButton(getString(R.string.add_tile)) { addTile() })
        root.addView(spacer(12))
        hideButton = actionButton(getString(R.string.hide_icon)) { hideIcon() }
        root.addView(hideButton)
        root.addView(spacer(24))
        status = label("").apply {
            textSize = 13f
            setTextColor(0xFF8A8A8A.toInt())
        }
        root.addView(status)

        root.addView(spacer(32))
        root.addView(label(getString(R.string.tip)).apply {
            textSize = 12f
            setTextColor(0xFFAAAAAA.toInt())
        })

        // 参考项目：方向窗口这套机制参考了下面这个开源实现，点开可直达
        root.addView(spacer(20))
        root.addView(label(getString(R.string.credit_label)).apply {
            textSize = 12f
            setTextColor(0xFFAAAAAA.toInt())
        })
        root.addView(label(getString(R.string.credit_project)).apply {
            textSize = 13f
            setTextColor(0xFF2E6BE6.toInt())
            setPadding(0, dp(6), 0, 0)
            setOnClickListener { openCredit() }
        })
    }

    override fun onResume() {
        super.onResume()
        hideButton.isEnabled = true
        hideButton.text = getString(R.string.hide_icon)
        if (packageManager.getComponentEnabledSetting(
                ComponentName(this, MainActivity::class.java),
            ) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
        ) {
            hideButton.isEnabled = false
            hideButton.text = getString(R.string.icon_hidden)
        }
        refreshStatus()
    }

    private fun refreshStatus() {
        val ready = RotationController.accessibilityEnabled(this) && RotationController.isReady(this)
        status.text = getString(if (ready) R.string.status_ready else R.string.status_not_ready)
        status.setTextColor(if (ready) 0xFF1E8E3E.toInt() else 0xFFC53434.toInt())
    }

    // ---- 动作 ----

    private fun openCredit() {
        val intent = android.content.Intent(
            android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse(CREDIT_URL),
        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
            .onFailure { status.text = CREDIT_URL }
    }

    private fun openAccessibility() {
        if (!RotationController.openAccessibilitySettings(this)) {
            status.text = getString(R.string.tip_manual_accessibility)
        }
    }

    /** 加入电池优化白名单：清理后台时不容易把无障碍服务一起收走。 */
    private fun allowBackground() {
        if (RotationController.isIgnoringBatteryOptimizations(this)) {
            status.text = getString(R.string.already_background)
            return
        }
        val intent = RotationController.requestIgnoreBatteryOptimizations(this)
            ?: RotationController.batterySettingsIntent(this)
        if (intent == null) {
            status.text = getString(R.string.tip_manual_background)
            return
        }
        runCatching { startActivity(intent) }
            .onFailure { status.text = getString(R.string.tip_manual_background) }
    }

    private fun addTile() {
        val intent = RotationController.addTileIntent(this)
        if (intent != null) {
            runCatching { startActivity(intent) }
                .onFailure { status.text = getString(R.string.tip_manual_tile) }
        } else {
            status.text = getString(R.string.tip_manual_tile)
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
        hideButton.isEnabled = false
        hideButton.text = getString(R.string.icon_hidden)
        status.text = getString(R.string.tip_hidden)
    }

    // ---- 视图 ----

    private fun label(text: CharSequence) = TextView(this).apply { this.text = text }

    private fun actionButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 16f
        setTextColor(Color.WHITE)
        stateListAnimator = null
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(0xFF2E6BE6.toInt())
        }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        minHeight = dp(52)
        setOnClickListener { onClick() }
    }

    private fun spacer(heightDp: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(heightDp))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val CREDIT_URL = "https://github.com/WuDi-ZhanShen/RotationControler"
    }
}