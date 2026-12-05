package com.smalljelly.jellyrotation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * root 方案的「跟随系统旋转锁定」监听器。
 *
 * 为什么需要它：`wm fixed-to-user-rotation` 是**静态**标志，系统里那两个旋转设置一变，
 * 必须有人重新下发一次，否则屏幕会停在旧状态
 * （比如用户在系统里关掉旋转锁定，屏幕却还被钉在横屏）。
 *
 * 为什么是前台服务：HyperOS 会杀普通后台进程，只有前台服务在用户不开无障碍时靠得住。
 * 代价是一条常驻通知——通道是最低重要级别，不响不亮不弹，只在通知栏留一行。
 *
 * 无障碍方案自带 ContentObserver，用不到这个服务。
 */
class RotationWatchService : Service() {

    private var observer: ContentObserver? = null

    /** 回调里要跑 su，不能占主线程。 */
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate() {
        super.onCreate()
        running = true
        startForeground(NOTIFICATION_ID, buildNotification())
        registerRotationObserver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 被系统回收后重新拉起：重新下发一次，保证和系统当前状态一致
        worker.execute { RotationController.sync(this) }
        return START_STICKY
    }

    private fun registerRotationObserver() {
        if (observer != null) return
        val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                worker.execute { RotationController.sync(this@RotationWatchService) }
            }
        }
        try {
            val resolver = contentResolver
            resolver.registerContentObserver(
                Settings.System.getUriFor(RotationController.KEY_AUTO_ROTATION),
                false,
                contentObserver,
            )
            resolver.registerContentObserver(
                Settings.System.getUriFor(RotationController.KEY_USER_ROTATION),
                false,
                contentObserver,
            )
            observer = contentObserver
        } catch (_: Throwable) {
            // 注册失败就只靠开关动作去同步，功能降级但不崩
        }
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (manager != null &&
            manager.getNotificationChannel(CHANNEL_ID) == null
        ) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.watch_channel_name),
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = getString(R.string.watch_channel_desc)
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_rotation_title)
            .setContentTitle(getString(R.string.watch_notification_title))
            .setContentText(getString(R.string.watch_notification_text))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    override fun onDestroy() {
        running = false
        observer?.let { runCatching { contentResolver.unregisterContentObserver(it) } }
        observer = null
        // 用 shutdown 而不是 shutdownNow：onDestroy 可能正是由这个线程里的 sync() 触发的，
        // shutdownNow 会把自己打断
        worker.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "rotation_watch"
        private const val NOTIFICATION_ID = 1001

        /** 服务是否在跑。用于避免 sync → start → onStartCommand → sync 的自激循环。 */
        @Volatile
        private var running = false

        val isRunning: Boolean get() = running

        /** 幂等：已经在跑就什么都不做。 */
        fun start(context: Context) {
            if (running) return
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, RotationWatchService::class.java),
                )
            }
        }

        fun stop(context: Context) {
            if (!running) return
            runCatching { context.stopService(Intent(context, RotationWatchService::class.java)) }
        }
    }
}