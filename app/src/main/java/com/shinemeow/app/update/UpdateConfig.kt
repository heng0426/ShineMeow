package com.shinemeow.app.update

import android.content.Context
import com.shinemeow.app.BuildConfig
import java.io.File

/**
 * 应用内升级的固定配置。
 *
 * 分发走 GitHub Releases（公开仓库）：仓库名统一来自 `version.properties` 注入的 [BuildConfig.UPDATE_REPO]。
 * 清单主地址用 `releases/latest/download/update.json`（恒定地址，不消耗 API 配额）；
 * 清单内的 `apkUrl` 指向具体版本标签地址，避免检查与下载之间发版造成哈希错配。
 */
object UpdateConfig {

    const val REPO = BuildConfig.UPDATE_REPO
    private const val BASE = "https://github.com/$REPO/releases/latest/download"

    const val MANIFEST_ASSET_NAME = "update.json"
    const val APK_ASSET_NAME = "shinemeow.apk"

    /** 版本清单（固定资源名） */
    const val MANIFEST_URL = "$BASE/$MANIFEST_ASSET_NAME"

    /** 清单内缺省 apkUrl 时的兜底地址 */
    const val APK_URL = "$BASE/$APK_ASSET_NAME"

    /** GitHub REST API 回落地址 */
    const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"

    /** 清单本身的备源，按顺序尝试；当前为空，后续可加国内镜像 */
    val MANIFEST_MIRRORS: List<String> = emptyList()

    const val USER_AGENT = "ShineMeow-Android"

    /** 启动静默检查最小间隔（24 小时） */
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    /** 拾影喵含原生库且使用 legacy packaging，安装解包预留 32 MB 额外空间 */
    const val EXTRA_SPACE_BUFFER_BYTES = 32L * 1024L * 1024L

    const val APK_FILE_NAME = "shinemeow-update.apk"
    const val APK_PART_FILE_NAME = "shinemeow-update.apk.part"
    const val APK_PART_META_NAME = "shinemeow-update.apk.part.meta"
    private const val CACHE_DIR = "update"

    fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, CACHE_DIR)
}
