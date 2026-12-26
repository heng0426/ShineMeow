package com.shinemeow.app.update

import android.content.Context
import android.os.Build
import com.shinemeow.app.AppLog
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/**
 * 下载安装包到缓存目录；支持可取消、HTTP Range 断点续传、多源回落与公网绕行选路。
 *
 * 临时文件 `.part` 与 `.part.meta`（`sha256:sizeBytes`）成对保存：
 * - 网络中断或用户取消时保留，下次重试从断点继续；
 * - 清单版本/哈希变化时丢弃旧分片，绝不跨版本拼接。
 */
class ApkDownloader(private val context: Context) {

    suspend fun download(
        manifest: UpdateManifest,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = UpdateConfig.cacheDir(context).apply { mkdirs() }
        val target = ApkInstaller.cachedApkFile(context)
        val part = ApkInstaller.partApkFile(context)
        val meta = ApkInstaller.partMetaFile(context)

        // 清理无关残留及过期旧版本缓存包，避免旧 APK 占用空间触发误报不足
        val keepNames = setOf(target.name, part.name, meta.name)
        dir.listFiles()?.forEach { if (it.name !in keepNames) it.delete() }
        if (target.isFile && target.length() != manifest.sizeBytes) {
            target.delete()
        }

        val expectedMeta = partMetaOf(manifest)
        val metaMatches = meta.isFile && runCatching { meta.readText(Charsets.UTF_8).trim() }.getOrNull() == expectedMeta
        if (!metaMatches || part.length() >= manifest.sizeBytes) {
            clearPart(part, meta)
        }

        val resumeOffset = if (part.isFile && part.length() in 1 until manifest.sizeBytes) {
            part.length()
        } else {
            0L
        }
        val neededBytes = requiredSpaceBytes(manifest.sizeBytes, resumeOffset)
        if (dir.usableSpace < neededBytes) {
            val needMb = (neededBytes / 1024L / 1024L).coerceAtLeast(1L)
            throw UpdateException("存储空间不足，至少需要约 $needMb MB 可用空间")
        }

        val allowedMirrorHosts = UpdateHttp.extractAllowedHosts(
            UpdateConfig.MANIFEST_MIRRORS + manifest.mirrors
        )
        var lastError: Throwable? = null
        for (url in manifest.downloadUrls()) {
            try {
                AppLog.i("Update", "开始下载 APK offset=$resumeOffset size=${manifest.sizeBytes} url=$url")
                downloadOne(url, target, part, meta, expectedMeta, manifest.sizeBytes, allowedMirrorHosts, onProgress)
                AppLog.i("Update", "APK 下载完成 size=${target.length()}")
                return@withContext target
            } catch (ce: CancellationException) {
                AppLog.i("Update", "APK 下载已取消")
                throw ce
            } catch (t: Throwable) {
                AppLog.w("Update", "下载源失败 url=$url: ${t.message}")
                lastError = t
                coroutineContext.ensureActive()
            }
        }
        throw UpdateException(
            lastError?.message ?: "下载失败，请稍后重试",
            lastError,
        )
    }

    private suspend fun downloadOne(
        url: String,
        target: File,
        part: File,
        meta: File,
        expectedMeta: String,
        expectedSize: Long,
        extraAllowedHosts: Set<String>,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit,
        allowRangeResetRetry: Boolean = true,
    ) {
        val currentMetaMatches = meta.isFile && runCatching { meta.readText(Charsets.UTF_8).trim() }.getOrNull() == expectedMeta
        val resumeOffset = if (currentMetaMatches && part.isFile && part.length() in 1 until expectedSize) {
            part.length()
        } else {
            0L
        }

        val headers = buildMap {
            put("Accept", "application/octet-stream")
            put("User-Agent", "${UpdateConfig.USER_AGENT}/${Build.VERSION.SDK_INT}")
            if (resumeOffset > 0L) {
                put("Range", "bytes=$resumeOffset-")
            }
        }
        val connection = try {
            UpdateHttp.openGet(
                context = context,
                url = url,
                connectTimeoutMs = 8_000,
                readTimeoutMs = 30_000,
                headers = headers,
                extraAllowedHosts = extraAllowedHosts,
            )
        } catch (e: UpdateException) {
            throw e
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            val msg = if (UpdateHttp.isBoundToUnvalidatedCameraNet(context)) {
                "当前无法访问外网（可能正连着相机 Wi-Fi），请切换网络后重试"
            } else {
                "下载中断，请检查网络"
            }
            throw UpdateException(msg, e)
        }

        val cancelHandle = coroutineContext.job.invokeOnCompletion { cause ->
            if (cause != null) runCatching { connection.disconnect() }
        }
        try {
            val code = connection.responseCode
            if (code == 416 && resumeOffset > 0L && allowRangeResetRetry) {
                clearPart(part, meta)
                cancelHandle.dispose()
                connection.disconnect()
                downloadOne(url, target, part, meta, expectedMeta, expectedSize, extraAllowedHosts, onProgress, allowRangeResetRetry = false)
                return
            }
            if (code == 403 && url.contains("api.github.com")) {
                throw UpdateException("下载过于频繁，请稍后重试")
            }
            if (code !in 200..299) throw UpdateException("下载失败（HTTP $code）")

            val append = if (code == 206 && resumeOffset > 0L) {
                if (isValidContentRange(connection.getHeaderField("Content-Range"), resumeOffset, expectedSize)) {
                    true
                } else {
                    if (allowRangeResetRetry) {
                        clearPart(part, meta)
                        cancelHandle.dispose()
                        connection.disconnect()
                        downloadOne(url, target, part, meta, expectedMeta, expectedSize, extraAllowedHosts, onProgress, allowRangeResetRetry = false)
                        return
                    }
                    throw UpdateException("断点续传响应异常，请重试")
                }
            } else {
                val contentLen = connection.contentLengthLong
                if (contentLen > 0L && contentLen != expectedSize) {
                    throw UpdateException("安装包大小与清单不一致，已中止下载")
                }
                false
            }

            if (!append) clearPart(part, meta)
            meta.writeText(expectedMeta, Charsets.UTF_8)

            var written = if (append) resumeOffset else 0L
            var lastPercent = -1
            var lastUiTick = 0L
            if (written > 0L) {
                val initPct = ((written * 100L) / expectedSize).toInt().coerceIn(0, 100)
                lastPercent = initPct
                onProgress(initPct, written, expectedSize)
            }

            connection.inputStream.use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        written += read
                        if (written > expectedSize) {
                            clearPart(part, meta)
                            throw UpdateException("下载文件超出预期大小，已中止")
                        }
                        output.write(buffer, 0, read)
                        val percent = ((written * 100L) / expectedSize).toInt().coerceIn(0, 100)
                        val now = System.currentTimeMillis()
                        if (percent != lastPercent && (percent == 100 || now - lastUiTick >= 80L)) {
                            lastPercent = percent
                            lastUiTick = now
                            onProgress(percent, written, expectedSize)
                        }
                    }
                    output.flush()
                }
            }

            if (part.length() != expectedSize) {
                clearPart(part, meta)
                throw UpdateException("下载不完整，请重试")
            }
            target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            meta.delete()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: UpdateException) {
            throw e
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            throw UpdateException("下载中断，请检查网络", e)
        } finally {
            cancelHandle.dispose()
            connection.disconnect()
        }
    }

    private fun clearPart(part: File, meta: File) {
        part.delete()
        meta.delete()
    }

    companion object {
        internal fun partMetaOf(manifest: UpdateManifest): String =
            "${manifest.sha256}:${manifest.sizeBytes}"

        internal fun requiredSpaceBytes(expectedSize: Long, resumeOffset: Long): Long {
            val remaining = (expectedSize - resumeOffset).coerceAtLeast(0L)
            return if (remaining > Long.MAX_VALUE - UpdateConfig.EXTRA_SPACE_BUFFER_BYTES) {
                Long.MAX_VALUE
            } else {
                remaining + UpdateConfig.EXTRA_SPACE_BUFFER_BYTES
            }
        }

        internal fun isValidContentRange(
            header: String?,
            expectedStart: Long,
            expectedSize: Long = -1L,
        ): Boolean {
            if (header.isNullOrBlank()) return false
            val match = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)
                .matchEntire(header.trim()) ?: return false
            val start = match.groupValues[1].toLongOrNull() ?: return false
            val end = match.groupValues[2].toLongOrNull() ?: return false
            if (start != expectedStart || end < start) return false
            if (expectedSize > 0L) {
                if (end != expectedSize - 1L) return false
                val totalRaw = match.groupValues[3]
                if (totalRaw != "*") {
                    val total = totalRaw.toLongOrNull() ?: return false
                    if (total != expectedSize) return false
                }
            }
            return true
        }
    }
}
