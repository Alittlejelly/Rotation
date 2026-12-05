package com.smalljelly.jellyrotation

import android.content.Context
import java.util.concurrent.TimeUnit

/**
 * Root 方案的执行层：所有需要 root 的动作都走这里。
 *
 * 只做两件事：跑 `su -c <命令>`、把 `settings get/put system` 包成读写方法。
 *
 * 三档超时很关键：
 *  - 首次 `su` 会弹出 Magisk 的授权框，用户要手动点「允许」，所以探测给 20 秒；
 *  - 拿到授权后的普通命令 8 秒足够；
 *  - 没有 root 的机器上 `su` 会立刻失败，不会卡住。
 * 一次 su 可能几百毫秒，所以「有没有 root」的结论要缓存，不许每次磁贴点击都付这个开销。
 */
object RootShell {

    /** root 的三种确定状态 + 未知。 */
    enum class State {
        /** 还没探测过。 */
        UNKNOWN,

        /** su 可用且拿到 uid=0。 */
        AVAILABLE,

        /** su 存在但被拒（用户点了拒绝，或 Magisk 里已有拒绝记录）。 */
        DENIED,

        /** 机器上没有 su。 */
        NO_SU,

        /** su 存在但一直没回应（授权框没弹出来、或进程卡住），通常是 Magisk 侧的问题。 */
        TIMEOUT,
    }

    /** 首次探测要等用户点授权框。 */
    private const val PROBE_TIMEOUT_MS = 20_000L

    /** 已授权后的普通命令。 */
    private const val CMD_TIMEOUT_MS = 8_000L

    private const val PREFS = "root"
    private const val KEY_STATE = "state"

    data class Result(val exitCode: Int, val output: String) {
        val ok: Boolean get() = exitCode == 0
    }

    @Volatile
    private var cached: State? = null

    /** 读缓存（进程内 → SharedPreferences），不会阻塞。 */
    fun state(context: Context): State {
        cached?.let { return it }
        val remembered = try {
            val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_STATE, null)
            if (raw == null) State.UNKNOWN else State.valueOf(raw)
        } catch (_: Throwable) {
            State.UNKNOWN
        }
        cached = remembered
        return remembered
    }

    fun isAvailable(context: Context): Boolean = state(context) == State.AVAILABLE

    /**
     * 真的跑一次 `su -c id`。会弹授权框，可能阻塞到 20 秒 —— 别在主线程调。
     * 结论写回缓存，供磁贴这种不能慢的地方读。
     */
    fun probe(context: Context): State {
        val startedAt = System.currentTimeMillis()
        val result = exec("id", PROBE_TIMEOUT_MS)
        val elapsed = System.currentTimeMillis() - startedAt
        val newState = when {
            result == null ->
                // 没输出：要么根本没有 su（进程立刻失败），要么卡在等待授权
                if (elapsed >= PROBE_TIMEOUT_MS - 500) State.TIMEOUT else State.NO_SU
            result.ok && result.output.contains("uid=0") -> State.AVAILABLE
            else -> State.DENIED
        }
        remember(context, newState)
        return newState
    }

    fun remember(context: Context, state: State) {
        cached = state
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_STATE, state.name).apply()
    }

    /** 是否已经有探测结论（设置页用它决定要不要自动探测一次）。 */
    fun hasProbeResult(context: Context): Boolean = state(context) != State.UNKNOWN

    /** 读一个 Settings.System 的整数值，读不到返回 null。 */
    fun readSystemSetting(key: String): Int? {
        val result = exec("settings get system $key") ?: return null
        if (!result.ok) return null
        return result.output.trim().toIntOrNull()
    }

    /** 写一个 Settings.System 的整数值，并用回读确认真的写进去了。 */
    fun writeSystemSetting(key: String, value: Int): Boolean {
        val result = exec("settings put system $key $value") ?: return false
        if (!result.ok) return false
        return readSystemSetting(key) == value
    }

    /** 执行一条命令（以 root 身份），失败或超时返回 null。 */
    fun exec(command: String, timeoutMs: Long = CMD_TIMEOUT_MS): Result? = try {
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()

        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().forEachLine { output.appendLine(it) }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val exitCode = awaitExit(process, timeoutMs)
        reader.join(TimeUnit.MILLISECONDS.toMillis(300))
        if (exitCode == null) null else Result(exitCode, output.toString().trim())
    } catch (_: Throwable) {
        null
    }

    /**
     * 等进程结束并拿退出码，超时就强杀。
     *
     * 不用 `waitFor(timeout, unit)`：那是 API 26 才有的方法，本应用 minSdk 24。
     */
    private fun awaitExit(process: Process, timeoutMs: Long): Int? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            try {
                return process.exitValue()
            } catch (_: IllegalThreadStateException) {
                // 还在跑
            }
            try {
                Thread.sleep(40)
            } catch (_: InterruptedException) {
                process.destroy()
                return null
            }
        }
        process.destroy()
        runCatching { process.destroyForcibly() }
        return null
    }
}
