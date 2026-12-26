package com.shinemeow.app.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.shinemeow.app.AppLog
import java.io.IOException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL
import java.util.Locale

/**
 * 升级专用 HTTP 连接工具：解决拾影喵连相机 Wi-Fi AP 后的进程级网络绑定冲突。
 *
 * - 未绑定受管相机网络时（`boundNetworkForProcess == null`）：沿用系统默认路由（兼容 VPN、普通 Wi-Fi/5G 与手机热点）。
 * - 已绑定相机 Wi-Fi AP 时（`boundNetworkForProcess != null`）：若该网络无外网，自动挑选其他具备公网能力的 Network
 *   （如 5G / VPN）逐连接 `network.openConnection()`，既不打断相机 PTP 会话，也不被相机无外网 AP 堵死。
 * - 手动跟随最多 5 跳 HTTPS 重定向，保证每一跳都使用同一选定 Network 且拒绝 HTTPS→HTTP 降级。
 */
internal object UpdateHttp {

    private const val MAX_REDIRECTS = 5
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    private val TRUSTED_HOST_SUFFIXES = listOf("github.com", "githubusercontent.com")
    private val IPV4_PATTERN = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    /** 校验主机是否为允许访问的公网域名（GitHub 官方域或显式配置的 HTTPS 镜像域），拒绝内网/IP 字面量 */
    internal fun isAllowedHost(host: String?, extraAllowedHosts: Set<String> = emptySet()): Boolean {
        val h = host?.trim()?.lowercase(Locale.US)?.trimEnd('.') ?: return false
        if (h.isEmpty() || h == "localhost" || h.endsWith(".local") || h.endsWith(".localhost")) return false
        if (h.contains(':') || IPV4_PATTERN.matches(h)) return false
        if (TRUSTED_HOST_SUFFIXES.any { h == it || h.endsWith(".$it") }) return true
        return extraAllowedHosts.any { allowed ->
            val a = allowed.trim().lowercase(Locale.US).trimEnd('.')
            a.isNotEmpty() && (h == a || h.endsWith(".$a"))
        }
    }

    /** 从一组 URL 中提取合法的非内网 HTTPS 域名集合，供重定向白名单放行镜像域 */
    internal fun extractAllowedHosts(urls: Iterable<String>): Set<String> = buildSet {
        for (raw in urls) {
            val u = runCatching { URL(raw.trim()) }.getOrNull() ?: continue
            if (!u.protocol.equals("https", ignoreCase = true)) continue
            val h = u.host?.trim()?.lowercase(Locale.US)?.trimEnd('.') ?: continue
            if (h.isEmpty() || h == "localhost" || h.endsWith(".local") || h.endsWith(".localhost")) continue
            if (h.contains(':') || IPV4_PATTERN.matches(h)) continue
            add(h)
        }
    }

    /** 供启动静默检查前置判断：当前是否大概率具备公网连接 */
    fun hasLikelyInternet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val bound = cm.boundNetworkForProcess
        if (bound == null) {
            val active = cm.activeNetwork ?: return false
            return hasInternet(cm, active)
        }
        if (isValidatedInternet(cm, bound)) return true
        return pickBypassNetwork(cm, bound) != null
    }

    /** 当前进程是否绑定在一个未验证公网的网络（典型场景：相机 Wi-Fi AP） */
    fun isBoundToUnvalidatedCameraNet(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val bound = cm.boundNetworkForProcess ?: return false
        if (isValidatedInternet(cm, bound)) return false
        return pickBypassNetwork(cm, bound) == null
    }

    /**
     * 打开 GET 请求并手动跟随 HTTPS 重定向。
     * 返回的 [HttpURLConnection] 已完成响应码读取，调用方需在 finally 中 disconnect()。
     */
    @Throws(IOException::class, UpdateException::class)
    fun openGet(
        context: Context?,
        url: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        headers: Map<String, String>,
        extraAllowedHosts: Set<String> = emptySet(),
    ): HttpURLConnection {
        val network = context?.let { selectBypassNetwork(it) }
        var currentUrl = url.trim()
        repeat(MAX_REDIRECTS + 1) { hop ->
            val parsed = try {
                URL(currentUrl)
            } catch (e: MalformedURLException) {
                throw UpdateException("下载地址格式无效", e)
            }
            if (!parsed.protocol.equals("https", ignoreCase = true)) {
                throw UpdateException("仅允许 HTTPS 连接")
            }
            if (!isAllowedHost(parsed.host, extraAllowedHosts)) {
                throw UpdateException("拒绝访问未受信任的更新地址")
            }
            val connection = (
                if (network != null) network.openConnection(parsed) else parsed.openConnection()
                ) as HttpURLConnection
            connection.apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = try {
                connection.responseCode
            } catch (e: IOException) {
                connection.disconnect()
                throw e
            }
            if (code !in REDIRECT_CODES) {
                return connection
            }
            val location = connection.getHeaderField("Location")?.trim()
            connection.disconnect()
            if (location.isNullOrEmpty()) {
                throw UpdateException("重定向响应缺少目标地址（HTTP $code）")
            }
            if (hop >= MAX_REDIRECTS) {
                throw UpdateException("重定向次数过多")
            }
            currentUrl = try {
                URL(parsed, location).toString()
            } catch (e: MalformedURLException) {
                throw UpdateException("重定向目标地址无效", e)
            }
        }
        throw UpdateException("重定向次数过多")
    }

    /**
     * 仅在进程绑定到受管网络（相机 AP）且该网络无公网验证时，才返回绕行公网 Network；
     * 其余情况返回 null，交由系统默认路由（保留 VPN 等规则）。
     */
    private fun selectBypassNetwork(context: Context): Network? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val bound = cm.boundNetworkForProcess ?: return null
        if (isValidatedInternet(cm, bound)) return null
        val alt = pickBypassNetwork(cm, bound)
        if (alt != null) {
            AppLog.i("Update", "检测到进程绑定相机网段，升级请求改走公网 Network")
        }
        return alt
    }

    private fun pickBypassNetwork(cm: ConnectivityManager, bound: Network): Network? {
        @Suppress("DEPRECATION")
        val candidates = cm.allNetworks.filter { it != bound && hasInternet(cm, it) }
        if (candidates.isEmpty()) return null

        val validated = candidates.filter { isValidatedInternet(cm, it) }
        val pool = validated.ifEmpty { candidates }
        return pool.minByOrNull { transportScore(cm, it) }
    }

    private fun hasInternet(cm: ConnectivityManager, net: Network): Boolean {
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun isValidatedInternet(cm: ConnectivityManager, net: Network): Boolean {
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun transportScore(cm: ConnectivityManager, net: Network): Int {
        val caps = cm.getNetworkCapabilities(net) ?: return 99
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> 0
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 1
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 2
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 3
            else -> 10
        }
    }
}
