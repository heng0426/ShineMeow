package com.shinemeow.app.update

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.shinemeow.app.AppLog
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 把已校验的安装包导出到系统「下载/ShineMeow」（Android 10+）。
 *
 * 仅作手动兜底：同名文件（含上次中断遗留的 IS_PENDING 条目）先清理再写入，避免重复导出产生 `(1).apk`。
 */
object ApkExporter {

    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val SUB_DIR = "ShineMeow"
    private val RELATIVE_DIR = "${Environment.DIRECTORY_DOWNLOADS}/$SUB_DIR"

    /**
     * @return 成功返回可展示的保存位置（如 `下载/ShineMeow/拾影喵-v1.3.0.apk`）；
     *         Android 9 及以下或写入失败返回 null
     */
    suspend fun exportToDownloads(
        context: Context,
        apk: File,
        versionName: String?,
    ): String? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext null

        val name = if (versionName.isNullOrBlank()) "拾影喵.apk" else "拾影喵-v$versionName.apk"
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI

        // 删除本应用先前导出的同名安装包（包含上次中途杀进程残留的 IS_PENDING=1 条目）
        runCatching {
            val queryUri = MediaStore.setIncludePending(collection)
            val projection = arrayOf(MediaStore.Downloads._ID)
            val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND ${MediaStore.Downloads.RELATIVE_PATH} = ?"
            val args = arrayOf(name, "$RELATIVE_DIR/")
            resolver.query(queryUri, projection, selection, args, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    runCatching { resolver.delete(ContentUris.withAppendedId(collection, id), null, null) }
                }
            }
        }

        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, APK_MIME)
            put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_DIR)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(collection, values) }.getOrNull()
            ?: return@withContext null

        try {
            apk.inputStream().use { input ->
                resolver.openOutputStream(uri)?.use { output ->
                    input.copyTo(output, 64 * 1024)
                } ?: error("无法写入下载目录")
            }
            val updated = resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                null,
                null,
            )
            if (updated <= 0) error("无法完成导出文件解锁")
            val actualName = runCatching {
                resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: name
            val display = "下载/$SUB_DIR/$actualName"
            AppLog.i("Update", "已导出安装包至 $display")
            display
        } catch (ce: CancellationException) {
            runCatching { resolver.delete(uri, null, null) }
            throw ce
        } catch (t: Throwable) {
            AppLog.w("Update", "导出安装包失败: ${t.message}")
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }
}
