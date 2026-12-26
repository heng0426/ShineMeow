package com.shinemeow.app.update

import android.content.Context
import android.os.Build
import com.shinemeow.app.AppLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 拉取并解析版本清单；只做网络与格式，不做版本比较。
 *
 * 两条通道按上次成功结果排序（记住可用通道，避免在屏蔽 github.com 的网络下每次干等 6 秒超时）：
 * 1. 直连：`github.com/<repo>/releases/latest/download/update.json` + [UpdateConfig.MANIFEST_MIRRORS]；
 * 2. API 回落：`api.github.com/repos/<repo>/releases/latest`。
 */
object UpdateChecker {

    private class NoReleasePublishedException : Exception()

    internal const val MAX_MANIFEST_BYTES = 256 * 1024

    suspend fun fetch(context: Context): UpdateManifest? = fetch(
        context = context,
        preferredChannel = UpdateStore.preferredChannel(context),
        onChannelSuccess = { UpdateStore.setPreferredChannel(context, it) },
    )

    suspend fun fetch(
        context: Context?,
        preferredChannel: String,
        onChannelSuccess: (String) -> Unit = {},
    ): UpdateManifest? = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        var sawNon404Error = false
        for (channel in channelOrder(preferredChannel)) {
            try {
                val manifest = when (channel) {
                    UpdateStore.CHANNEL_API -> fetchViaApi(context)
                    else -> fetchDirect(context)
                }
                if (manifest == null) {
                    AppLog.i("Update", "在线仓库暂无发布版本（404），视为已是最新 channel=$channel")
                    return@withContext null
                }
                AppLog.i("Update", "清单拉取成功 channel=$channel ver=${manifest.versionName}(${manifest.versionCode})")
                onChannelSuccess(channel)
                return@withContext manifest
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: NoReleasePublishedException) {
                AppLog.i("Update", "直连通道返回 404，继续核验 API 通道 channel=$channel")
            } catch (t: Throwable) {
                coroutineContext.ensureActive()
                sawNon404Error = true
                AppLog.w("Update", "清单通道失败 channel=$channel: ${t.message}")
                lastError = t
            }
        }
        if (!sawNon404Error) {
            return@withContext null
        }
        throw UpdateException(
            (lastError as? UpdateException)?.message ?: "检查更新失败，请稍后重试",
            lastError,
        )
    }

    internal fun channelOrder(preferredChannel: String): List<String> =
        if (preferredChannel == UpdateStore.CHANNEL_API) {
            listOf(UpdateStore.CHANNEL_API, UpdateStore.CHANNEL_DIRECT)
        } else {
            listOf(UpdateStore.CHANNEL_DIRECT, UpdateStore.CHANNEL_API)
        }

    private suspend fun fetchDirect(context: Context?): UpdateManifest {
        var lastError: Throwable? = null
        var sawNon404 = false
        val mirrorHosts = UpdateHttp.extractAllowedHosts(UpdateConfig.MANIFEST_MIRRORS)
        for (url in listOf(UpdateConfig.MANIFEST_URL) + UpdateConfig.MANIFEST_MIRRORS) {
            try {
                return UpdateManifest.parse(readText(context, url, "application/json", mirrorHosts))
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: NoReleasePublishedException) {
                lastError = e
            } catch (t: Throwable) {
                coroutineContext.ensureActive()
                sawNon404 = true
                lastError = t
            }
        }
        if (!sawNon404 && lastError is NoReleasePublishedException) {
            throw lastError
        }
        throw (lastError as? UpdateException)
            ?: UpdateException(lastError?.message ?: "检查更新失败，请稍后重试", lastError)
    }

    private suspend fun fetchViaApi(context: Context?): UpdateManifest? {
        val releaseJson = try {
            readText(context, UpdateConfig.API_LATEST, "application/vnd.github+json")
        } catch (_: NoReleasePublishedException) {
            // GitHub API /releases/latest 返回 404 表示仓库尚无已发布 Release
            return null
        }
        val (manifestUrl, apkUrl) = parseApiRelease(releaseJson)
        val manifestText = try {
            readText(context, manifestUrl, "application/octet-stream")
        } catch (e: NoReleasePublishedException) {
            throw UpdateException("发布清单不可用（HTTP 404）", e)
        }
        val manifest = UpdateManifest.parse(manifestText)
        // 清单来自 API 说明 github.com 不可达，安装包也优先走 API 资产地址
        return manifest.copy(apiAssetUrl = apkUrl)
    }

    /** 解析 GitHub Release JSON，返回 (update.json 资产 URL, shinemeow.apk 资产 URL?) */
    internal fun parseApiRelease(releaseJson: String): Pair<String, String?> {
        val release = runCatching { JSONObject(releaseJson) }
            .getOrElse { throw UpdateException("版本信息格式无效") }
        val assets = release.optJSONArray("assets") ?: throw UpdateException("版本信息缺少资源列表")

        var manifestAssetUrl: String? = null
        var apkAssetUrl: String? = null
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            when (asset.optString("name")) {
                UpdateConfig.MANIFEST_ASSET_NAME -> manifestAssetUrl = asset.optString("url")
                UpdateConfig.APK_ASSET_NAME -> apkAssetUrl = asset.optString("url")
            }
        }
        val manifestUrl = manifestAssetUrl?.takeIf { it.startsWith("https://") }
            ?: throw UpdateException("发布资源缺少 ${UpdateConfig.MANIFEST_ASSET_NAME}")
        val apkUrl = apkAssetUrl?.takeIf { it.startsWith("https://") }
        return manifestUrl to apkUrl
    }

    internal fun readBoundedUtf8(input: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) throw UpdateException("版本清单过大，已中止解析")
            out.write(buffer, 0, read)
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }

    private suspend fun readText(
        context: Context?,
        url: String,
        accept: String,
        extraAllowedHosts: Set<String> = emptySet(),
    ): String {
        val connection = try {
            UpdateHttp.openGet(
                context = context,
                url = url,
                connectTimeoutMs = 6_000,
                readTimeoutMs = 15_000,
                headers = mapOf(
                    "Accept" to accept,
                    "Cache-Control" to "no-cache",
                    "User-Agent" to "${UpdateConfig.USER_AGENT}/${Build.VERSION.SDK_INT}",
                ),
                extraAllowedHosts = extraAllowedHosts,
            )
        } catch (e: UpdateException) {
            throw e
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            val msg = if (context != null && UpdateHttp.isBoundToUnvalidatedCameraNet(context)) {
                "当前无法访问外网（可能正连着相机 Wi-Fi），请切换网络后重试"
            } else {
                "网络不可用，请检查连接"
            }
            throw UpdateException(msg, e)
        }
        val cancelHandle = coroutineContext.job.invokeOnCompletion { cause ->
            if (cause != null) runCatching { connection.disconnect() }
        }
        try {
            val code = connection.responseCode
            if (code == 403 &&
                (connection.getHeaderField("X-RateLimit-Remaining") == "0" || url.contains("api.github.com"))
            ) {
                throw UpdateException("检查更新过于频繁，请稍后重试")
            }
            if (code == 404) {
                throw NoReleasePublishedException()
            }
            if (code !in 200..299) throw UpdateException("检查更新失败（HTTP $code）")
            return connection.inputStream.use { input ->
                readBoundedUtf8(input, MAX_MANIFEST_BYTES)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: NoReleasePublishedException) {
            throw e
        } catch (e: UpdateException) {
            throw e
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            throw UpdateException("网络不可用，请检查连接", e)
        } finally {
            cancelHandle.dispose()
            connection.disconnect()
        }
    }
}
