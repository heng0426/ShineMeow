package com.shinemeow.app.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * 安装前四重校验，全部通过才允许进入系统安装器：
 * 1. 文件大小与清单一致（下载完整）
 * 2. SHA-256 与清单一致（未被篡改）
 * 3. 包名与 versionCode 与当前应用及清单一致
 * 4. 签名证书摘要与当前安装一致（同证书才能覆盖升级）
 */
object ApkVerifier {

    fun verify(context: Context, file: File, manifest: UpdateManifest) {
        if (!file.isFile || file.length() <= 0) throw UpdateException("安装包不存在")
        if (file.length() != manifest.sizeBytes) throw UpdateException("安装包大小不符，请重新下载")

        val actual = sha256(file)
        if (!actual.equals(manifest.sha256, ignoreCase = true)) {
            throw UpdateException("安装包校验失败，已中止安装")
        }

        val pm = context.packageManager
        val archive = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        }.getOrNull() ?: throw UpdateException("安装包无法解析")

        if (archive.packageName != context.packageName) {
            throw UpdateException("安装包包名不符，已中止安装")
        }
        if (archive.longVersionCode != manifest.versionCode) {
            throw UpdateException("安装包版本与清单不一致，已中止安装")
        }
        if (archive.versionName?.trim() != manifest.versionName) {
            throw UpdateException("安装包版本名与清单不一致，已中止安装")
        }
        val archiveMinSdk = archive.applicationInfo?.minSdkVersion ?: 0
        if (archiveMinSdk > Build.VERSION.SDK_INT) {
            throw UpdateException("当前系统版本低于安装包最低要求，已中止安装")
        }

        val selfInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        }.getOrNull() ?: throw UpdateException("无法读取已安装应用信息")

        if (archive.longVersionCode <= selfInfo.longVersionCode) {
            throw UpdateException("安装包版本不高于当前版本，已中止降级安装")
        }

        if (!isSignatureCompatible(archive, selfInfo)) {
            throw UpdateException("签名与已安装版本不一致，无法覆盖升级")
        }
    }

    /** 完整签名摘要集合比对（多签名顺序无关），并兼容 APK Signature Scheme v3 密钥轮换 */
    private fun isSignatureCompatible(archive: PackageInfo, selfInfo: PackageInfo): Boolean {
        val targetSigning = archive.signingInfo ?: return false
        val selfSigning = selfInfo.signingInfo ?: return false
        val targetDigests = targetSigning.apkContentsSigners
            ?.map { sha256Bytes(it.toByteArray()) }?.toSet().orEmpty()
        val selfDigests = selfSigning.apkContentsSigners
            ?.map { sha256Bytes(it.toByteArray()) }?.toSet().orEmpty()
        if (targetDigests.isEmpty() || selfDigests.isEmpty()) return false
        if (targetDigests == selfDigests) return true
        if (!targetSigning.hasMultipleSigners() &&
            !selfSigning.hasMultipleSigners() &&
            targetSigning.hasPastSigningCertificates()
        ) {
            val history = targetSigning.signingCertificateHistory
                ?.map { sha256Bytes(it.toByteArray()) }?.toSet().orEmpty()
            return selfDigests.all { it in history }
        }
        return false
    }

    private fun sha256Bytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
