package com.smalljelly.jellyrotation

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/**
 * 「检测更新」：读 GitHub Releases 的最新正式版，和当前 versionName 比。
 *
 * 只用 `HttpURLConnection` + `org.json`，不额外引依赖 —— 这里需要的只是一个 tag 和一个网页地址。
 * 走 `/releases/latest`：[GitHub 会跳过 draft 与 prerelease](https://docs.github.com/rest/releases/releases#get-the-latest-release)，
 * 所以预发布版不会误报给普通用户。
 *
 * [check] 是阻塞 IO，调用方要放到工作线程（[MainActivity] 用的是自己那个单线程池）。
 */
object UpdateChecker {

    const val OWNER = "Alittlejelly"
    const val REPO = "Rotation"

    private const val API = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"
    private const val RELEASES_PAGE = "https://github.com/$OWNER/$REPO/releases/latest"
    private const val TIMEOUT_MS = 8000

    /** 一次检测的结果。 */
    sealed interface Result {
        /** 远端比当前新；[url] 是 Release 页面。 */
        data class Newer(val tag: String, val url: String) : Result

        /** 已经是最新（本地比远端还新时也走这里）。 */
        data class Latest(val tag: String) : Result

        /** 仓库还没发过正式版。 */
        data object NoRelease : Result

        /** 失败。[reason] 交给调用方映射成文案。 */
        data class Failed(val reason: Reason, val httpCode: Int? = null) : Result
    }

    /** 失败原因。文案在 `strings.xml` 里，这里只描述「哪一类」。 */
    enum class Reason { NETWORK, RATE_LIMITED, HTTP, PARSE, NO_VERSION }

    /**
     * 检测是否有新版本。
     *
     * @param currentVersion 当前安装的 versionName；取不到时传 null。
     */
    fun check(currentVersion: String?): Result {
        val local = currentVersion?.trim()?.takeIf { it.isNotEmpty() }
            ?: return Result.Failed(Reason.NO_VERSION)

        val conn = try {
            URL(API).openConnection() as HttpURLConnection
        } catch (_: IOException) {
            return Result.Failed(Reason.NETWORK)
        }

        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            // GitHub 要求带 UA，Accept 固定成 v3 JSON 免得拿到别的表示
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "$REPO/$local")

            when (val code = conn.responseCode) {
                HttpURLConnection.HTTP_OK -> parse(conn, local)
                HttpURLConnection.HTTP_NOT_FOUND -> Result.NoRelease
                // 未认证请求每小时 60 次，撞上了就是 403（也有 429）
                403, 429 -> Result.Failed(Reason.RATE_LIMITED)
                else -> Result.Failed(Reason.HTTP, httpCode = code)
            }
        } catch (_: IOException) {
            Result.Failed(Reason.NETWORK)
        } catch (_: Exception) {
            Result.Failed(Reason.PARSE)
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(conn: HttpURLConnection, local: String): Result {
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = try {
            JSONObject(body)
        } catch (_: Exception) {
            return Result.Failed(Reason.PARSE)
        }
        val tag = json.optString("tag_name").trim()
        if (tag.isEmpty()) return Result.Failed(Reason.PARSE)
        val url = json.optString("html_url").trim().ifEmpty { RELEASES_PAGE }
        return if (isNewer(tag, local)) Result.Newer(tag, url) else Result.Latest(tag)
    }

    /**
     * 把版本号拆成数字段：`v2.0.2` / `2.0.2-1208` / `2.0.2.1` 都能认。
     * `-` 之后的日期后缀与 `+` 之后的构建元数据不参与比较，解析不出的段按 0 算。
     */
    fun parseVersion(raw: String): List<Int> = raw.trim()
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('-')
        .substringBefore('+')
        .split('.')
        .map { it.toIntOrNull() ?: 0 }

    /** [remote] 是否比 [local] 新；段数不同时短的一方补 0。 */
    fun isNewer(remote: String, local: String): Boolean {
        val r = parseVersion(remote)
        val l = parseVersion(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }
}
