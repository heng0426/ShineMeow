package com.shinemeow.app.update

import android.annotation.SuppressLint
import android.content.Context

/**
 * 升级相关的轻量状态（独立 SharedPreferences，不混入业务配置 `"cfg"`）。
 *
 * 涉及安装交接（pending / clearKnown / clearSkipped）的写入使用 commit()，
 * 避免安装替换或杀进程瞬间丢失状态。
 */
object UpdateStore {

    private const val FILE = "update_prefs"

    private const val KEY_AUTO_CHECK_ENABLED = "auto_check_enabled"
    private const val KEY_SKIPPED_VERSION = "skipped_version"
    private const val KEY_LAST_CHECK_AT = "last_check_at"
    private const val KEY_KNOWN_MANIFEST = "known_manifest_json"
    private const val KEY_PENDING_INSTALL = "pending_install_version"
    private const val KEY_PREFERRED_CHANNEL = "preferred_channel"

    const val CHANNEL_DIRECT = "direct"
    const val CHANNEL_API = "api"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // ---- 启动时静默检查开关（默认开） ----

    fun autoCheckEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_CHECK_ENABLED, true)

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CHECK_ENABLED, enabled).apply()
    }

    // ---- 跳过某个版本 ----

    fun skippedVersion(context: Context): Long =
        prefs(context).getLong(KEY_SKIPPED_VERSION, -1L)

    fun skipVersion(context: Context, versionCode: Long) {
        prefs(context).edit().putLong(KEY_SKIPPED_VERSION, versionCode).apply()
    }

    @SuppressLint("ApplySharedPref")
    fun clearSkipped(context: Context) {
        prefs(context).edit().remove(KEY_SKIPPED_VERSION).commit()
    }

    // ---- 最近一次检查 ----

    fun markChecked(context: Context, at: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_LAST_CHECK_AT, at).apply()
    }

    fun lastCheckAt(context: Context): Long = prefs(context).getLong(KEY_LAST_CHECK_AT, 0L)

    // ---- 已知的新版本完整清单（跨进程重启保留） ----

    fun saveKnownManifest(context: Context, manifest: UpdateManifest) {
        prefs(context).edit()
            .putString(KEY_KNOWN_MANIFEST, manifest.toJsonString())
            .apply()
    }

    fun loadKnownManifest(context: Context): UpdateManifest? {
        val raw = prefs(context).getString(KEY_KNOWN_MANIFEST, null) ?: return null
        return runCatching { UpdateManifest.parse(raw, allowCachedApiAsset = true) }.getOrNull()
    }

    @SuppressLint("ApplySharedPref")
    fun clearKnown(context: Context) {
        prefs(context).edit().remove(KEY_KNOWN_MANIFEST).commit()
    }

    // ---- 安装交接：发起安装 → 进程被替换 → 下次启动消费 ----

    @SuppressLint("ApplySharedPref")
    fun setPendingInstall(context: Context, versionCode: Long) {
        prefs(context).edit()
            .putLong(KEY_PENDING_INSTALL, versionCode)
            .commit()
    }

    @SuppressLint("ApplySharedPref")
    fun clearPendingInstall(context: Context) {
        prefs(context).edit().remove(KEY_PENDING_INSTALL).commit()
    }

    fun pendingInstall(context: Context): Long = prefs(context).getLong(KEY_PENDING_INSTALL, -1L)

    @SuppressLint("ApplySharedPref")
    fun clearAfterUpgradeSuccess(context: Context) {
        prefs(context).edit()
            .remove(KEY_PENDING_INSTALL)
            .remove(KEY_KNOWN_MANIFEST)
            .remove(KEY_SKIPPED_VERSION)
            .commit()
    }

    // ---- 清单通道记忆（避免在屏蔽 github.com 的网络下每次干等超时） ----

    fun preferredChannel(context: Context): String =
        prefs(context).getString(KEY_PREFERRED_CHANNEL, CHANNEL_DIRECT) ?: CHANNEL_DIRECT

    fun setPreferredChannel(context: Context, channel: String) {
        prefs(context).edit().putString(KEY_PREFERRED_CHANNEL, channel).apply()
    }
}
