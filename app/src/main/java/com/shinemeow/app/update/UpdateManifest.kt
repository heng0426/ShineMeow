package com.shinemeow.app.update

import org.json.JSONArray
import org.json.JSONObject

/** 升级链路中的可预期失败（网络、校验、安装），文案直接面向用户 */
class UpdateException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 版本清单。字段只增不减：旧版本 App 忽略不认识的字段，新字段必须给默认值。
 */
data class UpdateManifest(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val minSdk: Int,
    val changelog: List<String>,
    val mirrors: List<String>,
    val publishedAt: String?,
    /** 经 api.github.com 解析出的资产地址；为空表示走直连通道 */
    val apiAssetUrl: String? = null,
) {

    /** 下载候选地址：API 通道优先（说明直连已被阻断），其次主源与备源，去重保序 */
    fun downloadUrls(): List<String> = buildList {
        apiAssetUrl?.takeIf { it.isNotBlank() }?.let { add(it) }
        if (apkUrl.isNotBlank() && apkUrl !in this) add(apkUrl)
        mirrors.forEach { if (it.isNotBlank() && it !in this) add(it) }
    }

    /** 序列化用于本地持久化，保留 apiAssetUrl 以便跨重启复用 */
    fun toJsonString(): String = JSONObject().apply {
        put("versionCode", versionCode)
        put("versionName", versionName)
        put("apkUrl", apkUrl)
        put("sha256", sha256)
        put("sizeBytes", sizeBytes)
        put("minSdk", minSdk)
        put("changelog", JSONArray().apply { changelog.forEach { put(it) } })
        put("mirrors", JSONArray().apply { mirrors.forEach { put(it) } })
        if (!publishedAt.isNullOrBlank()) put("publishedAt", publishedAt)
        if (!apiAssetUrl.isNullOrBlank()) put("apiAssetUrl", apiAssetUrl)
    }.toString()

    companion object {

        internal const val MAX_APK_BYTES = 512L * 1024L * 1024L
        private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
        private val VERSION_NAME_PATTERN = Regex("^[0-9A-Za-z._-]{1,32}$")

        fun parse(text: String, allowCachedApiAsset: Boolean = false): UpdateManifest {
            val json = runCatching { JSONObject(text) }
                .getOrElse { throw UpdateException("版本清单格式无效") }

            val versionCode = json.optLong("versionCode", 0L)
            val versionName = json.optString("versionName").trim()
            val apkUrl = json.optString("apkUrl").trim().ifBlank { UpdateConfig.APK_URL }
            val sha256 = json.optString("sha256").trim().lowercase()
            val sizeBytes = json.optLong("sizeBytes", 0L)
            val minSdk = json.optInt("minSdk", 0)

            if (versionCode <= 0L) throw UpdateException("版本清单缺少有效的 versionCode")
            if (!VERSION_NAME_PATTERN.matches(versionName)) throw UpdateException("版本清单 versionName 格式无效")
            if (!apkUrl.startsWith("https://", ignoreCase = true)) throw UpdateException("下载地址必须为 HTTPS")
            if (!SHA256_PATTERN.matches(sha256)) throw UpdateException("版本清单校验值格式无效")
            if (sizeBytes !in 1L..MAX_APK_BYTES) throw UpdateException("版本清单安装包大小无效")

            return UpdateManifest(
                versionCode = versionCode,
                versionName = versionName,
                apkUrl = apkUrl,
                sha256 = sha256,
                sizeBytes = sizeBytes,
                minSdk = minSdk,
                changelog = json.optJSONArray("changelog").toStringList(),
                mirrors = json.optJSONArray("mirrors").toStringList()
                    .filter { it.startsWith("https://", ignoreCase = true) },
                publishedAt = json.optString("publishedAt").trim().ifBlank { null },
                apiAssetUrl = if (allowCachedApiAsset) {
                    json.optString("apiAssetUrl").trim()
                        .takeIf { it.startsWith("https://", ignoreCase = true) }
                } else {
                    null
                },
            )
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            return (0 until length()).mapNotNull { index ->
                optString(index).trim().ifBlank { null }
            }
        }
    }
}
