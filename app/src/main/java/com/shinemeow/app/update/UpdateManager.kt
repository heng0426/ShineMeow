package com.shinemeow.app.update

import android.app.Activity
import android.content.Context
import android.os.Build
import com.shinemeow.app.AppLog
import com.shinemeow.app.update.ApkInstaller.findActivity
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 升级界面的全部状态；Idle 表示不展示任何弹窗 */
sealed interface UpdateState {

    data object Idle : UpdateState

    data object Checking : UpdateState

    data class UpToDate(val checkedAt: Long) : UpdateState

    data class Incompatible(val manifest: UpdateManifest) : UpdateState

    data class Available(val manifest: UpdateManifest) : UpdateState

    data class Working(
        val manifest: UpdateManifest,
        val progress: Int,
        val phase: String,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = manifest.sizeBytes,
        val canCancel: Boolean = false,
    ) : UpdateState

    /** 缺"安装未知应用"授权；授权返回后自动继续 */
    data class NeedsPermission(val manifest: UpdateManifest) : UpdateState

    /** 后台下载校验已完成，等待应用回到前台再拉起系统安装器（规避 Android 10+ BAL 拦截） */
    data class ReadyToInstall(val manifest: UpdateManifest) : UpdateState

    /** 已通过前台 Activity 拉起系统安装器，等待 onResume 判定结果 */
    data class Installing(val manifest: UpdateManifest) : UpdateState

    data class Failed(
        val message: String,
        val manifest: UpdateManifest?,
        val canManualExport: Boolean = false,
    ) : UpdateState
}

/**
 * 升级流程的唯一入口：手动检查、启动静默检查、授权与安装返回都收敛到这里。
 *
 * 用 object 而非 ViewModel：下载进度与状态独立于 Activity 重建存在，
 * 且不强引用 Activity（仅用 WeakReference 记录当前前台 Activity）。
 */
object UpdateManager {

    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var repository: UpdateRepository? = null
    private var activeJob: Job? = null
    private var autoCheckJob: Job? = null
    private var currentActivityRef: WeakReference<Activity>? = null
    private val jobToken = AtomicLong(0L)
    @Volatile private var isAppForeground = true
    @Volatile private var startupMessageConsumed = false

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** 最近一次发现的新版本；跨重启从 UpdateStore 恢复 */
    private val _known = MutableStateFlow<UpdateManifest?>(null)
    val known: StateFlow<UpdateManifest?> = _known.asStateFlow()

    /** 用户明确跳过的版本号；用于立即消除主页设置入口角标 */
    private val _skippedVersion = MutableStateFlow(-1L)
    val skippedVersion: StateFlow<Long> = _skippedVersion.asStateFlow()

    /** 轻提示通道：安装未完成、导出结果等非阻断信息走这里 */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** 本地是否存在与 known 大小一致的缓存 APK，设置页据此显示手动导出入口 */
    private val _manualReady = MutableStateFlow(false)
    val manualReady: StateFlow<Boolean> = _manualReady.asStateFlow()

    /** 下载过程中用户可点「后台继续」暂时收起弹窗 */
    private val _progressHidden = MutableStateFlow(false)
    val progressHidden: StateFlow<Boolean> = _progressHidden.asStateFlow()

    private var lastManifest: UpdateManifest? = null

    /** 幂等初始化（Activity 重建时不会重置进行中的下载任务） */
    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        val repo = UpdateRepository(appContext)
        repository = repo
        _skippedVersion.value = UpdateStore.skippedVersion(appContext)

        val saved = UpdateStore.loadKnownManifest(appContext)
        if (saved != null &&
            saved.versionCode > repo.currentVersionCode() &&
            saved.minSdk <= Build.VERSION.SDK_INT
        ) {
            _known.value = saved
            lastManifest = saved
            val cached = ApkInstaller.cachedApkFile(appContext)
            _manualReady.value = cached.isFile && cached.length() == saved.sizeBytes
        } else if (saved != null) {
            UpdateStore.clearKnown(appContext)
            _known.value = null
            _manualReady.value = false
        }
    }

    fun attachActivity(activity: Activity) {
        currentActivityRef = WeakReference(activity)
    }

    fun detachActivity(activity: Activity) {
        if (currentActivityRef?.get() === activity) {
            currentActivityRef = null
        }
    }

    fun onAppForegroundChanged(foreground: Boolean) {
        isAppForeground = foreground
    }

    // ---- 启动静默检查（24h 节流，仅点亮角标，不弹窗打断） ----

    fun maybeAutoCheck() {
        if (!::appContext.isInitialized) return
        val repo = repository ?: return
        if (_state.value != UpdateState.Idle) return
        if (autoCheckJob?.isActive == true) return
        val now = System.currentTimeMillis()
        if (!shouldAutoCheck(UpdateStore.autoCheckEnabled(appContext), UpdateStore.lastCheckAt(appContext), now)) {
            return
        }
        if (!UpdateHttp.hasLikelyInternet(appContext)) {
            AppLog.d("Update", "跳过启动静默检查：当前无可用公网")
            return
        }

        autoCheckJob = scope.launch {
            try {
                when (val result = repo.check()) {
                    is UpdateRepository.CheckResult.UpToDate -> {
                        UpdateStore.markChecked(appContext)
                        UpdateStore.clearKnown(appContext)
                        _known.value = null
                        _manualReady.value = false
                    }

                    is UpdateRepository.CheckResult.Incompatible -> {
                        UpdateStore.markChecked(appContext)
                        UpdateStore.clearKnown(appContext)
                        _known.value = null
                        _manualReady.value = false
                    }

                    is UpdateRepository.CheckResult.Available -> {
                        UpdateStore.markChecked(appContext)
                        val manifest = result.manifest
                        UpdateStore.saveKnownManifest(appContext, manifest)
                        _known.value = manifest
                        lastManifest = manifest
                        val cached = ApkInstaller.cachedApkFile(appContext)
                        _manualReady.value = cached.isFile && cached.length() == manifest.sizeBytes
                        AppLog.i("Update", "启动静默检查发现新版本 ${manifest.versionName}(${manifest.versionCode})")
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                AppLog.w("Update", "启动静默检查失败（静默忽略）: ${t.message}")
            }
        }
    }

    // ---- 手动检查 ----

    fun check() {
        val current = _state.value
        if (current is UpdateState.Checking || current is UpdateState.Working) return
        val repo = repository ?: return

        autoCheckJob?.cancel()
        val prevJob = activeJob
        val token = jobToken.incrementAndGet()
        _state.value = UpdateState.Checking
        activeJob = scope.launch {
            prevJob?.cancelAndJoin()
            if (token != jobToken.get()) return@launch
            try {
                val result = repo.check()
                if (token != jobToken.get()) return@launch
                UpdateStore.markChecked(appContext)
                when (result) {
                    is UpdateRepository.CheckResult.UpToDate -> {
                        UpdateStore.clearKnown(appContext)
                        _known.value = null
                        _manualReady.value = false
                        _state.value = UpdateState.UpToDate(System.currentTimeMillis())
                    }

                    is UpdateRepository.CheckResult.Incompatible -> {
                        UpdateStore.clearKnown(appContext)
                        _known.value = null
                        _manualReady.value = false
                        _state.value = UpdateState.Incompatible(result.manifest)
                    }

                    is UpdateRepository.CheckResult.Available -> {
                        val manifest = result.manifest
                        UpdateStore.saveKnownManifest(appContext, manifest)
                        _known.value = manifest
                        lastManifest = manifest
                        val cached = withContext(Dispatchers.IO) {
                            ApkInstaller.cachedApkFile(appContext).let { it.isFile && it.length() == manifest.sizeBytes }
                        }
                        if (token != jobToken.get()) return@launch
                        _manualReady.value = cached
                        _progressHidden.value = false
                        _state.value = UpdateState.Available(manifest)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (token != jobToken.get()) return@launch
                AppLog.w("Update", "手动检查更新失败: ${t.message}")
                _state.value = UpdateState.Failed(
                    t.message ?: "检查更新失败，请稍后重试",
                    null,
                )
            }
        }
    }

    /** 已有已知新版本时直接弹出详情确认框（供设置页「更新」按钮用） */
    fun openAvailable(manifest: UpdateManifest) {
        val current = _state.value
        if (current is UpdateState.Working || current is UpdateState.Checking) return
        autoCheckJob?.cancel()
        lastManifest = manifest
        _progressHidden.value = false
        _state.value = UpdateState.Available(manifest)
    }

    // ---- 下载与安装 ----

    fun install(manifest: UpdateManifest, activityContext: Context) {
        if (_state.value is UpdateState.Working || _state.value is UpdateState.Checking) return
        startUpdateFlow(manifest, activityContext)
    }

    /**
     * 从系统设置授权返回后继续安装。
     * 加 NeedsPermission 状态守卫，防止 onResume 与 ActivityResult 回调双触发。
     */
    fun installAfterPermission(activityContext: Context) {
        val current = _state.value
        if (current !is UpdateState.NeedsPermission) return
        if (!ApkInstaller.canInstall(appContext)) return
        startUpdateFlow(current.manifest, activityContext)
    }

    private fun startUpdateFlow(manifest: UpdateManifest, activityContext: Context) {
        val repo = repository ?: return
        lastManifest = manifest
        _progressHidden.value = false

        // 先检查授权，避免慢网下等完下载才跳去系统设置
        if (!ApkInstaller.canInstall(appContext)) {
            _state.value = UpdateState.NeedsPermission(manifest)
            return
        }

        // 同步切状态，保证并发回调立刻被拦截
        _state.value = UpdateState.Working(
            manifest = manifest,
            progress = 0,
            phase = "正在检查本地安装包",
            downloadedBytes = 0L,
            totalBytes = manifest.sizeBytes,
            canCancel = false,
        )

        autoCheckJob?.cancel()
        val prevJob = activeJob
        val token = jobToken.incrementAndGet()
        activeJob = scope.launch {
            // 等待上一个下载/导出任务彻底退出并关闭文件句柄后再动 .part，杜绝双任务并发写坏文件
            prevJob?.cancelAndJoin()
            if (token != jobToken.get()) return@launch
            try {
                // 复用任何本地包前都重跑完整四重校验（绝不只信文件大小）
                val cached = repo.verifyCached(manifest)
                if (token != jobToken.get()) return@launch
                val apk = if (cached != null) {
                    AppLog.i("Update", "复用本地已校验安装包 ${cached.name}")
                    cached
                } else {
                    _state.value = UpdateState.Working(
                        manifest = manifest,
                        progress = 0,
                        phase = "正在下载",
                        downloadedBytes = 0L,
                        totalBytes = manifest.sizeBytes,
                        canCancel = true,
                    )
                    repo.downloadAndVerify(
                        manifest = manifest,
                        onProgress = { percent, downloaded, total ->
                            if (token == jobToken.get()) {
                                _state.value = UpdateState.Working(
                                    manifest = manifest,
                                    progress = percent,
                                    phase = "正在下载",
                                    downloadedBytes = downloaded,
                                    totalBytes = total,
                                    canCancel = true,
                                )
                            }
                        },
                        onVerify = {
                            if (token == jobToken.get()) {
                                _progressHidden.value = false
                                _state.value = UpdateState.Working(
                                    manifest = manifest,
                                    progress = 100,
                                    phase = "正在校验",
                                    downloadedBytes = manifest.sizeBytes,
                                    totalBytes = manifest.sizeBytes,
                                    canCancel = false,
                                )
                            }
                        },
                    )
                }

                if (token != jobToken.get()) return@launch
                _manualReady.value = true
                _progressHidden.value = false

                // 下载期间用户若撤销了权限，停在授权页
                if (!ApkInstaller.canInstall(appContext)) {
                    _state.value = UpdateState.NeedsPermission(manifest)
                    return@launch
                }

                val launchContext = resolveLaunchContext(activityContext)
                // Android 10+ 后台 startActivity 会被 BAL 静默丢弃且不抛异常；
                // 应用不在前台时暂驻 ReadyToInstall，待回到前台在 onAppResumed 中立刻拉起安装器。
                if (!isAppForeground || launchContext !is Activity) {
                    AppLog.i("Update", "安装包已在后台就绪，等待切回前台后拉起系统安装器")
                    _state.value = UpdateState.ReadyToInstall(manifest)
                    return@launch
                }

                withContext(Dispatchers.IO) { UpdateStore.setPendingInstall(appContext, manifest.versionCode) }
                if (token != jobToken.get()) return@launch
                _state.value = UpdateState.Installing(manifest)
                ApkInstaller.openWithSystemInstaller(launchContext, apk)
            } catch (ce: CancellationException) {
                if (token == jobToken.get() && _state.value is UpdateState.Working) {
                    _state.value = UpdateState.Idle
                    _progressHidden.value = false
                }
                throw ce
            } catch (t: Throwable) {
                if (token != jobToken.get()) return@launch
                _progressHidden.value = false
                val canExport = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    runCatching { repo.verifyCached(manifest) != null }.getOrDefault(false)
                if (token != jobToken.get()) return@launch
                _manualReady.value = canExport
                _state.value = UpdateState.Failed(
                    message = t.message ?: "更新失败，请重试",
                    manifest = manifest,
                    canManualExport = canExport,
                )
            }
        }
    }

    fun cancelDownload() {
        jobToken.incrementAndGet()
        val job = activeJob
        activeJob = null
        job?.cancel()
        _progressHidden.value = false
        if (_state.value is UpdateState.Working || _state.value is UpdateState.Checking) {
            _state.value = UpdateState.Idle
        }
    }

    fun hideProgress() {
        if (_state.value is UpdateState.Working) {
            _progressHidden.value = true
        }
    }

    fun showProgress() {
        _progressHidden.value = false
    }

    /**
     * 回到前台时统一收口：
     * 1. NeedsPermission → 授权已给则自动继续；
     * 2. ReadyToInstall → 后台下载校验已完成，现在已在前台，直接拉起系统安装器；
     * 3. Installing → 以版本号自证成败。
     */
    fun onAppResumed(activity: Activity) {
        if (!::appContext.isInitialized) return
        isAppForeground = true
        attachActivity(activity)
        when (val current = _state.value) {
            is UpdateState.NeedsPermission -> {
                if (ApkInstaller.canInstall(appContext)) {
                    installAfterPermission(activity)
                }
            }

            is UpdateState.ReadyToInstall -> {
                startUpdateFlow(current.manifest, activity)
            }

            is UpdateState.Installing -> {
                if (currentVersionCode() >= current.manifest.versionCode) {
                    finishSuccessInPlace()
                } else {
                    // 保留 pendingInstall：若系统稍后异步完成替换，下次启动仍可提示已更新
                    _state.value = UpdateState.Idle
                    _messages.tryEmit("安装未完成，可在「设置 → 关于」中重试或导出安装包")
                }
            }

            else -> Unit
        }
    }

    /**
     * 手动导出到公共「下载/ShineMeow」（Android 10+ 兜底）。
     * 成功后直接关闭弹窗并发轻提示，避免重复弹窗死循环。
     */
    fun installManually() {
        if (!::appContext.isInitialized) return
        val repo = repository ?: return
        val current = _state.value
        if (current is UpdateState.Working || current is UpdateState.Checking || current is UpdateState.Installing) return
        val manifest = lastManifest ?: _known.value
        if (manifest == null) {
            check()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            _state.value = UpdateState.Idle
            _messages.tryEmit("Android 9 不支持导出安装包，请直接点击「立即更新」")
            return
        }

        val prevJob = activeJob
        val token = jobToken.incrementAndGet()
        _progressHidden.value = false
        _state.value = UpdateState.Working(
            manifest = manifest,
            progress = 100,
            phase = "正在导出安装包",
            downloadedBytes = manifest.sizeBytes,
            totalBytes = manifest.sizeBytes,
            canCancel = false,
        )
        activeJob = scope.launch {
            prevJob?.cancelAndJoin()
            if (token != jobToken.get()) return@launch
            try {
                val apk = repo.verifyCached(manifest)
                if (token != jobToken.get()) return@launch
                if (apk == null) {
                    _manualReady.value = false
                    _state.value = UpdateState.Failed("本地安装包已失效，请重新下载", manifest)
                    return@launch
                }
                val saved = ApkExporter.exportToDownloads(appContext, apk, manifest.versionName)
                if (token != jobToken.get()) return@launch
                if (saved != null) {
                    withContext(Dispatchers.IO) { UpdateStore.setPendingInstall(appContext, manifest.versionCode) }
                    if (token != jobToken.get()) return@launch
                    _state.value = UpdateState.Idle
                    _messages.tryEmit("已保存到 $saved，请在文件管理中点击安装")
                } else {
                    _state.value = UpdateState.Failed("导出安装包失败，请检查存储空间后重试", manifest)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (token != jobToken.get()) return@launch
                _state.value = UpdateState.Failed(t.message ?: "导出失败，请重试", manifest)
            }
        }
    }

    fun skip() {
        val manifest = when (val current = _state.value) {
            is UpdateState.Available -> current.manifest
            is UpdateState.NeedsPermission -> current.manifest
            else -> _known.value
        } ?: return
        UpdateStore.skipVersion(appContext, manifest.versionCode)
        _skippedVersion.value = manifest.versionCode
        _state.value = UpdateState.Idle
    }

    fun dismiss() {
        if (_state.value is UpdateState.Working) {
            hideProgress()
            return
        }
        _progressHidden.value = false
        _state.value = UpdateState.Idle
    }

    // ---- 与安装结果的交接 ----

    /** 进程启动时消费一次升级结果（加一次性守卫，避免 Activity 配置变更重建误清 pendingInstall） */
    suspend fun consumeStartupMessage(): String? {
        if (startupMessageConsumed) return null
        startupMessageConsumed = true
        val repo = repository ?: return null
        val pending = UpdateStore.pendingInstall(appContext)
        if (pending <= 0L) return null
        val current = repo.currentVersionCode()
        if (current >= pending) {
            withContext(Dispatchers.IO) {
                UpdateStore.clearAfterUpgradeSuccess(appContext)
                repo.clearDownloadCache()
            }
            _skippedVersion.value = -1L
            _known.value = null
            _manualReady.value = false
            val name = repo.currentVersionName()
            AppLog.i("Update", "覆盖升级完成 current=$name($current)")
            return if (name.isNotBlank()) "已更新到 $name" else "应用更新完成"
        }
        withContext(Dispatchers.IO) { UpdateStore.clearPendingInstall(appContext) }
        return null
    }

    private fun finishSuccessInPlace() {
        val repo = repository ?: return
        _skippedVersion.value = -1L
        _known.value = null
        _manualReady.value = false
        _state.value = UpdateState.Idle
        scope.launch(Dispatchers.IO) {
            UpdateStore.clearAfterUpgradeSuccess(appContext)
            repo.clearDownloadCache()
        }
        val name = repo.currentVersionName()
        AppLog.i("Update", "前台返回确认覆盖升级完成 current=$name")
        _messages.tryEmit(if (name.isNotBlank()) "已更新到 $name" else "应用更新完成")
    }

    private fun resolveLaunchContext(fallback: Context): Context {
        val live = currentActivityRef?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
        if (live != null) return live
        val fallbackActivity = fallback.findActivity()?.takeUnless { it.isFinishing || it.isDestroyed }
        return fallbackActivity ?: appContext
    }

    private fun currentVersionCode(): Long = repository?.currentVersionCode() ?: 0L

    internal fun shouldAutoCheck(
        enabled: Boolean,
        lastCheckAt: Long,
        nowMs: Long,
        intervalMs: Long = UpdateConfig.AUTO_CHECK_INTERVAL_MS,
    ): Boolean {
        if (!enabled) return false
        if (lastCheckAt <= 0L) return true
        return nowMs < lastCheckAt || nowMs - lastCheckAt >= intervalMs
    }

    internal fun hasUnseenUpdate(
        known: UpdateManifest?,
        installedVersionCode: Long,
        skippedVersion: Long,
    ): Boolean {
        if (known == null) return false
        return known.versionCode > installedVersionCode && known.versionCode != skippedVersion
    }

    /**
     * 是否弹出升级模态框：
     * - 无更新（UpToDate / Incompatible）与检查阶段失败（Failed 且 manifest == null）均不弹窗，
     *   在「设置 → 关于」行内就地提示即可；
     * - 仅发现新版本、下载校验中（未隐藏）、缺安装授权及安装链路失败时弹窗。
     */
    internal fun shouldShowDialog(state: UpdateState, progressHidden: Boolean): Boolean = when (state) {
        is UpdateState.Available -> true
        is UpdateState.Working -> !progressHidden
        is UpdateState.NeedsPermission -> true
        is UpdateState.ReadyToInstall -> true
        is UpdateState.Failed -> state.manifest != null
        else -> false
    }
}

internal fun formatUpdateSize(bytes: Long): String {
    if (bytes <= 0L) return "未知大小"
    val mb = bytes / 1024.0 / 1024.0
    return String.format(Locale.CHINA, "%.1f MB", mb)
}

/** 进度条已下载字节格式化：0 字节显示 `0.0 MB`，避免初始出现「未知大小 / 22.0 MB · 0%」 */
internal fun formatUpdateProgressBytes(bytes: Long): String {
    val mb = bytes.coerceAtLeast(0L) / 1024.0 / 1024.0
    return String.format(Locale.CHINA, "%.1f MB", mb)
}
