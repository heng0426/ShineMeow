package com.shinemeow.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.Surface
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toIntSize
import androidx.core.content.ContextCompat
import com.shinemeow.app.ui.theme.ShineMeowTheme
import com.shinemeow.app.ui.theme.TNUM
import com.shinemeow.app.update.ApkInstaller
import com.shinemeow.app.update.UpdateManager
import com.shinemeow.app.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    internal val vm: MainViewModel by viewModels()

    /** 主界面内容的离屏录制层（MainScreen 组合期赋值）：设置/下载/筛选/弹窗等
     *  玻璃面用它回绘主内容的模糊像（毛玻璃底材）。弹窗在独立窗口，也取同一层。 */
    internal var glassSource: androidx.compose.ui.graphics.layer.GraphicsLayer? = null
    /** 全屏预览页的录制层（预览在主 Column 外、不在 glassSource 里）；
     *  预览打开时弹窗玻璃底材要先画 glassSource 再叠本层，才能透出预览正后方内容 */
    internal var glassSourcePreview: androidx.compose.ui.graphics.layer.GraphicsLayer? = null

    /** 主界面根 Box 的布局坐标：玻璃面用 localPositionOf 换算含 graphicsLayer 位移的
     *  屏幕位置（AnimatedVisibility 滑入是位移动画，positionInRoot 不够）。 */
    internal var glassRootCoords: androidx.compose.ui.layout.LayoutCoordinates? = null

    /** 主窗口 decorView：判断玻璃面是否在主窗口内（弹窗/底部弹层是独立窗口） */
    internal var glassMainDecor: android.view.View? = null

    // ---- 转发到 ViewModel（Activity 重建时状态由 VM 保留）----
    internal val connected get() = vm.connected
    internal val connecting get() = vm.connecting
    internal val connPhase get() = vm.connPhase
    internal val connText get() = vm.connText
    internal val connDetail get() = vm.connDetail
    /** 当前通道："usb" / "wifi" / ""（设置页状态行与顶栏胶囊共用） */
    internal val connChannel get() = vm.connChannel
    internal val connectedIp get() = vm.connectedIp
    internal val showConnDetail get() = vm.showConnDetail
    internal val scanResults get() = vm.scanResults
    internal val scanning get() = vm.scanning
    internal val scanText get() = vm.scanText
    internal val photoRows get() = vm.photoRows
    internal val downloadProgress get() = vm.downloadProgress
    private var uiLog: String
        get() = vm.uiLog
        set(value) { vm.uiLog = value }

    /** Android 17 (API 37) 的 ACCESS_LOCAL_NETWORK 是运行时权限，先申请再连接 */
    private val localNetPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            lastPermissionGranted = granted
        }
    private var lastPermissionGranted = false
    private var pendingAction: (() -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) pendingAction?.invoke()
            else vm.uiLog = "缺少本地网络权限，无法连接相机"
        }

    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** 应用内升级：从系统「安装未知应用」授权页返回后自动继续安装 */
    private val updatePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            UpdateManager.installAfterPermission(this)
        }

    /** 空目录清理授权：选相册根目录（如 Pictures）。系统不允许 App 删除"不是自己创建"的目录，
     *  只有 SAF 授权后才能清理 MediaStore 目录树下的空文件夹（2026-10-24 实测确认）。 */
    private val purgeTreePicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Throwable) {
            }
            vm.setPurgeTree(uri.toString())
        }
    }

    /** 自定义存储目录：SAF 文件夹选择器，授权持久化后写入 VM */
    private val dirPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Throwable) {
            }
            vm.setCustomDir(uri.toString())
        }
    }

    /** U 盘 / 读卡器：SAF tree URI 只要读权限；授权后交给 VM 枚举成现有照片网格。
     *  不选独立导入页 —— 卡上文件直接进 photoRows，复用网格/预览/多选/下载队列。
     *  注意不要往 device_filter 里加 class=8 —— 插卡自动拉起会跟相机连接流程打架。 */
    private val storageTreePicker =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data
            if (result.resultCode == android.app.Activity.RESULT_OK && uri != null) {
                // 读权限必拿；写权限用于删除卡上照片（部分卷只读，拿不到仍可浏览）
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Throwable) {
                }
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (_: Throwable) {
                }
                vm.openUsbStorageTree(uri)
            }
        }

    /** 直接定位到 USB OTG 卷的 SAF 授权页，避免用户在侧栏误选手机内部存储的 Pictures。
     *  U 盘挂载点是 /mnt/media_rw/<卷 UUID>，用 StorageVolume.directory 精确识别。 */
    private fun usbVolumeTreeIntent(): Intent? {
        if (Build.VERSION.SDK_INT < 29) return null
        val sm = getSystemService(android.os.storage.StorageManager::class.java) ?: return null
        // 内部主卷 isRemovable=false，USB OTG / SD 卡为 true；只取已挂载的可移动卷，
        // 用它的 createOpenDocumentTreeIntent() 直接打开该卷，用户不会再误选内部 Pictures
        for (v in sm.storageVolumes) {
            if (!v.isRemovable ||
                v.state != android.os.Environment.MEDIA_MOUNTED
            ) continue
            return try { v.createOpenDocumentTreeIntent() } catch (_: Throwable) { null }
        }
        return null
    }

    /** 点 U 盘卡：已经授权过的可移动卷直接连，不再弹 SAF 选择器。
     *  Android 只允许首次由用户点一次「使用此文件夹」，之后靠持久授权免选；
     *  同一张卡第二次起就是一步进入，换新卡才需要再授权一次。 */
    private fun launchStorageTreePicker() {
        // 正在枚举时静默忽略：U 盘卡不显示加载态，避免重复点开第二个授权页
        if (vm.storageBusy.value) return
        Thread {
            val authorized = vm.findAuthorizedStorageTree()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (authorized != null) {
                    vm.openUsbStorageTree(authorized)
                } else {
                    val intent = usbVolumeTreeIntent()
                        ?: Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    storageTreePicker.launch(intent)
                }
            }
        }.apply { name = "storage-open"; isDaemon = true }.start()
    }

    internal fun ensureLocalNetworkPermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT < 37) { action(); return }
        val perm = Manifest.permission.ACCESS_LOCAL_NETWORK
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pendingAction = action
            localNetPermissionLauncher.launch(perm)
        }
    }

    /** Activity 已在栈顶时 am start 走的是 onNewIntent，不是 onCreate ——
     *  只处理 onCreate 会让 `--ez demo true` 静默失效（实测表现为演示数据没加载，
     *  测出来"很流畅"其实是空网格在空转）。 */
    /** 导出运行日志（2026-10-23）：后台打包 → 系统分享面板；`saveToDownloads=true` 时直接
     *  存到「下载/ShineMeow日志/」。设置页按钮与 adb 诊断入口都走这里，只有一份逻辑。 */
    internal fun exportLogs(saveToDownloads: Boolean = false) {
        Thread {
            if (saveToDownloads) {
                val path = AppLog.exportToDownloads(this)
                runOnUiThread {
                    android.widget.Toast.makeText(
                        this,
                        path?.let { "日志已保存：$it" } ?: "保存失败，详见 logcat",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
                return@Thread
            }
            val zip = AppLog.export(this)
            if (zip == null) {
                runOnUiThread {
                    android.widget.Toast.makeText(this, "日志导出失败，详见 logcat", android.widget.Toast.LENGTH_SHORT).show()
                }
                return@Thread
            }
            try {
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    this, "$packageName.fileprovider", zip
                )
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "拾影喵运行日志 ${zip.name}")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runOnUiThread {
                    startActivity(Intent.createChooser(send, "导出日志 ${zip.name}"))
                }
            } catch (t: Throwable) {
                AppLog.e("LOG", "唤起分享失败，改为保存到下载: ${t.message}", t)
                exportLogs(saveToDownloads = true)
            }
        }.apply { isDaemon = true; name = "log-export"; start() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("demo", false)) vm.setDemoMode(true)
        // 取景叠加诊断：--ez overlays true（内存态开亮度直方图 + 峰值，不写 prefs）
        if (intent.getBooleanExtra("overlays", false)) vm.debugEnableOverlays()
        // 叠加算路自检：--ez overlayprobe true（结果看 logcat「叠加自检」）
        if (intent.getBooleanExtra("overlayprobe", false)) vm.runOverlayProbe()
        // 切视图锚点自检：--ez anchorprobe true（搜「锚点自检」）
        if (intent.getBooleanExtra("anchorprobe", false)) vm.runAnchorProbe()
        // 日志导出：--ez exportlog true（存到 下载/ShineMeow日志/）
        if (intent.getBooleanExtra("exportlog", false)) exportLogs(saveToDownloads = true)
        // 详细日志开关：--ez verblog true|false
        if (intent.hasExtra("verblog")) vm.setVerboseLog(intent.getBooleanExtra("verblog", false))
        // 帧率叠加开关：--ez fps true|false
        if (intent.hasExtra("fps")) vm.setShowFps(intent.getBooleanExtra("fps", false))
        // 性能/诊断分区显隐：--ez diag true|false
        if (intent.hasExtra("diag")) vm.setDiagVisible(intent.getBooleanExtra("diag", false))
        // 滚动条分档步长：--ei sbm 300 --ei sbf 600
        intent.getIntExtra("sbm", -1).takeIf { it > 0 }?.let { vm.setSbMidStep(it) }
        intent.getIntExtra("sbf", -1).takeIf { it > 0 }?.let { vm.setSbFastStep(it) }
        if (intent.getBooleanExtra("census", false)) vm.runPropCensus()
        // 整理诊断：--ez dircensus true（只读打印 ShineMeow 目录树，看 logcat「DIRCENSUS」）
        if (intent.getBooleanExtra("dircensus", false)) vm.dumpDirCensus()
        // 自动化入口：--ez openshoot true 触发 R8 特殊拍摄 opcode 探针（结果看 logcat「R8探针」）
        if (intent.getBooleanExtra("openshoot", false)) vm.runOpenShootProbe()
        // 属性区间扫描（诊断）：--ei scanFrom 53546 --ei scanTo 53570（十进制属性码）
        val sf = intent.getIntExtra("scanFrom", -1); val st = intent.getIntExtra("scanTo", -1)
        if (sf > 0 && st >= sf) vm.runPropScan(sf, st)
        // 属性写入（诊断）：--ei setProp 53353 --ei setVal 171
        // ⚠️ 这里必须和 onCreate 一样接一遍：App 已在跑时 `am start` 走的是 onNewIntent，
        //    onCreate 里那份不会执行（2026-10-20 踩到：还原属性时静默没生效）
        val sp = intent.getIntExtra("setProp", -1); val sv = intent.getIntExtra("setVal", -1)
        if (sp > 0 && sv >= 0) vm.runPropWrite(sp, sv.toLong())
        // 模拟失联（诊断）：--ez dropsession true 验证失联后的自动重连
        if (intent.getBooleanExtra("dropsession", false)) vm.debugDropSession()
        // R16 探针：--ez toolboxprobe true（校时 0x952A / 评分 0x9804，结果看 logcat「R16探针」）
        if (intent.getBooleanExtra("toolboxprobe", false)) vm.runToolboxProbe()
        // P2 事件探针：--ez eventprobe true（60s 收集全部事件码，看相机推不推属性变更）
        if (intent.getBooleanExtra("eventprobe", false)) vm.runEventProbe()
        // R15 视频探针（只读）：--ez videoprobe true（操作码表 + 视频参数 desc + 当前档位）
        if (intent.getBooleanExtra("videoprobe", false)) vm.runVideoProbe()
        // R15 录像实测（会写卡一个 3s 短片）：--ez videorec true（仅视频档执行）
        if (intent.getBooleanExtra("videorec", false)) vm.runVideoRecTest()
        // R15 只读：--ez videodump true（句柄段直方图，确认 MOV 位段）
        if (intent.getBooleanExtra("videodump", false)) vm.runVideoDump()
        // R15 只读：--ez appmode true（0x9435 参数形态矩阵，USB 侧录像前置排查）
        if (intent.getBooleanExtra("appmode", false)) vm.runAppModeProbe()
        // R15 写入实测：--ez videowrite true（视频参数逐项试写+还原，结果看「视频写入」）
        if (intent.getBooleanExtra("videowrite", false)) vm.runVideoWriteProbe()
        // 演示/诊断：--ez checkupdate true 触发手动检查更新
        if (intent.getBooleanExtra("checkupdate", false)) UpdateManager.check()
        // 插线拉起（singleTask 复用实例）：intent 携带 USB 设备时走与 ATTACHED 广播
        // 相同的连接路径（VM 内 connecting/connected 守卫保证幂等，双触发只连一次）
        vm.handleUsbLaunchIntent(intent)
    }

    /* ---------- 自动化性能测量入口（仅 debuggable 包注册，release 零影响）----------
     * 存在的理由：手动进设置页开演示模式、再手滑，采样窗口不可控、结果不可复现，
     * 前后对比就没有意义。有了它就能用 adb 跑同一套动作：
     *   adb shell am start -n com.shinemeow.app/.MainActivity --ez demo true
     *   adb shell am broadcast -a com.shinemeow.app.PERF --es cmd reset
     *   adb shell am broadcast -a com.shinemeow.app.PERF --es cmd select --ei n 200
     *   adb shell am broadcast -a com.shinemeow.app.PERF --es cmd download --ei n 20
     *   adb shell am broadcast -a com.shinemeow.app.PERF --es cmd dump --es tag scroll
     * 读数走 logcat -s Perf。 */
    private val perfReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getStringExtra("cmd")) {
                "reset" -> { PerfTrace.reset(); AppLog.i(PerfTrace.TAG, "PERF reset") }
                "select" -> {
                    val n = i.getIntExtra("n", 100)
                    vm.setSelectedAll(vm.visiblePhotos.take(n), true)
                    AppLog.i(PerfTrace.TAG, "PERF select $n")
                }
                "clear" -> vm.clearSelection()
                "openDownloads" -> vm.requestOpenDownloads()
                "openSettings" -> vm.requestOpenSettings()
                "download" -> vm.startDemoDownloads(i.getIntExtra("n", 20))
                "enqueue" -> vm.enqueueDemoItems(i.getIntExtra("n", 20))
                "step" -> vm.demoStepKb.value = i.getIntExtra("n", 64)
                "pace" -> vm.demoFileMs.value = i.getIntExtra("n", 300).coerceIn(60, 5000)
                "tween" -> vm.progressTweenMs.value = i.getIntExtra("n", 500)
                // 三组对照：纯空转 / 写状态但无人订阅 / 写状态且 UI 订阅
                "spin" -> vm.spinOnly()
                "write" -> vm.spinWriting(false)
                "writelive" -> vm.spinWriting(true)
                "stopdl" -> vm.stopDemoDownloads()
                "stopSpin" -> vm.stopSpin()
                "hidebar" -> vm.perfHideOverallBar.value = !vm.perfHideOverallBar.value
                "hidefill" -> vm.perfHideRowFill.value = !vm.perfHideRowFill.value
                "hidethumb" -> vm.perfHideRowThumb.value = !vm.perfHideRowThumb.value
                "overscroll" -> vm.overscrollOn.value = !vm.overscrollOn.value
                "throttle" -> UiSpec.PROGRESS_THROTTLE_MS = i.getIntExtra("n", 250).toLong()
                "dump" -> dumpPerf(i.getStringExtra("tag") ?: "dump")
            }
        }
    }

    /** 一次性把帧率统计与派生路径重算次数打成一行，便于脚本抓取 */
    private fun dumpPerf(tag: String) {
        val s = PerfTrace.snapshot()
        val names = listOf(
            "filterPhotos#重算", "filterPairs#重算", "sections#重算",
            "pairSections#重算", "枚举", "thumb#加载"
        )
        val counters = names.joinToString(" | ") { n ->
            val c = PerfTrace.countOf(n)
            val a = PerfTrace.avgMs(n)
            when {
                c == 0L -> "$n=-"
                a != null && a > 0f -> "$n=${c}次/均${"%.2f".format(a)}ms"
                else -> "$n=${c}次"
            }
        }
        // rows/visible 是"网格真的渲染了"的校验位：Choreographer 即使完全空闲也按
        // 刷新率回调，fps≈120 不能证明界面在画东西。
        AppLog.i(
            PerfTrace.TAG,
            "PERF[$tag] fps=${"%.1f".format(s.fps)} jank=${"%.1f".format(s.jankPct)}% " +
                "p50=${"%.1f".format(s.p50Ms)} p95=${"%.1f".format(s.p95Ms)} " +
                "max=${"%.1f".format(s.maxMs)} frames=${s.windowFrames}/${s.totalFrames} " +
                "budget=${"%.1f".format(s.budgetMs)}ms(${s.hz.toInt()}Hz) " +
                "rows=${vm.photoRows.size} visible=${vm.visiblePhotos.size} sel=${vm.selectedCount.value} " +
                "q=${vm.downloadQueue.size} :: $counters"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 日志设施要最先起：后面的初始化（USB 扫描、VM 构造）产生的日志都要能落盘
        AppLog.init(this)
        UpdateManager.init(this)
        UpdateManager.attachActivity(this)
        enableEdgeToEdge()
        // ===== 诊断：主线程慢消息打点 =====
        // 每帧卡在哪一句话，只能靠这个：Looper 的 message logging 会给出
        // "哪个消息（Choreographer#doFrame / Input / Handler 任务）耗时多少"。
        // 阈值 32ms（两帧 @60Hz），日志 tag = MainSlow，release 包同样生效。
        // 定位完把这段删掉；开销 = 每条消息一次字符串判断，不影响帧。
        run {
            var t0 = 0L
            var what = ""
            android.os.Looper.getMainLooper().setMessageLogging { s ->
                if (s.startsWith(">>>>> Dispatching to ")) {
                    t0 = System.nanoTime()
                    what = s.substringAfter("Dispatching to ").take(140)
                } else if (s.startsWith("<<<<< Finished to ") && t0 != 0L) {
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    if (ms >= 32) AppLog.w("MainSlow", "${ms}ms | $what")
                    t0 = 0L
                }
            }
        }
        glassMainDecor = window.decorView
        // 自动化入口：adb shell am start ... --ez demo true 直接进演示模式
        if (intent?.getBooleanExtra("demo", false) == true) vm.setDemoMode(true)
        // 网格快滑 A/B 诊断开关（见 MainViewModel.dbgNo*）
        intent?.let { i ->
            vm.dbgNoScrollbar.value = i.getBooleanExtra("dbg_nosb", false)
            vm.dbgNoAnimItem.value = i.getBooleanExtra("dbg_noanim", false)
            vm.dbgNoPill.value = i.getBooleanExtra("dbg_nopill", false)
            vm.dbgNoChrome.value = i.getBooleanExtra("dbg_nochrome", false)
            vm.dbgNoImage.value = i.getBooleanExtra("dbg_noimg", false)
            // 录制开关（见 DbgPerf）：--ez dbgpanel true 显示悬浮开关，
            // 用户滑动前点开、滑完点停，只统计这段区间
            if (i.getBooleanExtra("dbgpanel", false)) {
                DbgPerf.available = true
                DbgPerf.install()
            }
            DbgPerf.autoScroll = i.getBooleanExtra("dbgscroll", false)
            // 取景叠加诊断：--ez overlays true（内存态开亮度直方图 + 峰值，不写 prefs）
            if (i.getBooleanExtra("overlays", false)) vm.debugEnableOverlays()
            // 叠加算路自检：--ez overlayprobe true（合成图跑直方图/峰值，结果看 logcat「叠加自检」）
            if (i.getBooleanExtra("overlayprobe", false)) vm.runOverlayProbe()
            // 切视图锚点自检：--ez anchorprobe true（索引↔句柄往返，搜「锚点自检」）
            if (i.getBooleanExtra("anchorprobe", false)) vm.runAnchorProbe()
            // 详细日志开关：--ez verblog true|false（V 级明细是否写文件；UI 同名开关）
            if (i.hasExtra("verblog")) vm.setVerboseLog(i.getBooleanExtra("verblog", false))
            // 帧率叠加开关：--ez fps true|false（UI 同名开关）
            if (i.hasExtra("fps")) vm.setShowFps(i.getBooleanExtra("fps", false))
            // 性能/诊断分区显隐：--ez diag true|false（等价于连点版本号 6 次）
            if (i.hasExtra("diag")) vm.setDiagVisible(i.getBooleanExtra("diag", false))
            // 滚动条分档步长：--ei sbm 300 --ei sbf 600（50~1000 步进 50，等价设置页控件）
            i.getIntExtra("sbm", -1).takeIf { it > 0 }?.let { vm.setSbMidStep(it) }
            i.getIntExtra("sbf", -1).takeIf { it > 0 }?.let { vm.setSbFastStep(it) }
            // 演示张数：--ei democount 3000（配合 sbbench 复现大列表场景）
            i.getIntExtra("democount", -1).takeIf { it > 0 }?.let { vm.setDemoCount(it) }
            // 日志开销自检：--ez logbench true（后台 5000 + 主线程 1000 条，搜「日志开销」）
            if (i.getBooleanExtra("logbench", false)) vm.runLogBench()
            // 日志导出：--ez exportlog true（保存到 下载/ShineMeow日志/，路径见 logcat「LOG」）
            if (i.getBooleanExtra("exportlog", false)) exportLogs(saveToDownloads = true)
            // 检查更新诊断：--ez checkupdate true（与设置页手动检查同链路）
            if (i.getBooleanExtra("checkupdate", false)) UpdateManager.check()
            // 崩溃捕获自检：--ez crashlog true（故意抛后台未捕获异常，验证 crash 文件与栈；会杀掉进程）
            if (i.getBooleanExtra("crashlog", false)) {
                Thread {
                    throw RuntimeException("AppLog 崩溃自检（--ez crashlog 触发，非真实 bug）")
                }.apply { name = "crash-selftest"; start() }
            }
        }
        // 自动化入口：--ez census true 触发属性普查（诊断用，结果看 logcat「普查」）
        if (intent?.getBooleanExtra("census", false) == true) vm.runPropCensus()
        // 整理诊断：--ez dircensus true（只读打印 ShineMeow 目录树，看 logcat「DIRCENSUS」）
        if (intent?.getBooleanExtra("dircensus", false) == true) vm.dumpDirCensus()
        // 自动化入口：--ez openshoot true 触发 R8 特殊拍摄 opcode 探针（0x9447 查 → 0x9445 试参 → 0x9446 收尾）
        if (intent?.getBooleanExtra("openshoot", false) == true) vm.runOpenShootProbe()
        // 属性区间扫描（诊断）：--ei scanFrom 53546 --ei scanTo 53570（十进制属性码）
        run {
            val sf = intent?.getIntExtra("scanFrom", -1) ?: -1
            val st = intent?.getIntExtra("scanTo", -1) ?: -1
            if (sf > 0 && st >= sf) vm.runPropScan(sf, st)
            // 属性写入（诊断）：--ei setProp 53353 --ei setVal 171
            val sp = intent?.getIntExtra("setProp", -1) ?: -1
            val sv = intent?.getIntExtra("setVal", -1) ?: -1
            if (sp > 0 && sv >= 0) vm.runPropWrite(sp, sv.toLong())
            // 模拟失联（诊断）：--ez dropsession true 验证失联后的自动重连
            if (intent?.getBooleanExtra("dropsession", false) == true) vm.debugDropSession()
            if (intent?.getBooleanExtra("toolboxprobe", false) == true) vm.runToolboxProbe()
            if (intent?.getBooleanExtra("eventprobe", false) == true) vm.runEventProbe()
            if (intent?.getBooleanExtra("videoprobe", false) == true) vm.runVideoProbe()
            if (intent?.getBooleanExtra("videorec", false) == true) vm.runVideoRecTest()
            if (intent?.getBooleanExtra("videodump", false) == true) vm.runVideoDump()
            if (intent?.getBooleanExtra("appmode", false) == true) vm.runAppModeProbe()
            if (intent?.getBooleanExtra("videowrite", false) == true) vm.runVideoWriteProbe()
        }
        // 冷启动插线拉起：intent 携带 USB 设备时直接走连接路径（与 onNewIntent 同款幂等），
        // 不依赖 VM init 的 800ms 扫描兜底
        vm.handleUsbLaunchIntent(intent)
        // 启动静默检查更新（24h 节流，仅亮齿轮角标不弹窗；USB 插线拉起或演示模式时让位不抢占）
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED &&
            intent?.getBooleanExtra("demo", false) != true &&
            intent?.getBooleanExtra("checkupdate", false) != true
        ) {
            UpdateManager.maybeAutoCheck()
        }
        // 请求最高刷新率：HyperOS「智能刷新率」把无帧率声明的应用归入 normal=60Hz 档，
        // 照片网格滑动会被锁 60fps（实测 framestats：janky≈0 但帧距被 vsync 节拍钉在 ~20ms）。
        // 显式投票同分辨率的最高刷新模式（120Hz），浏览照片属高频交互，值得这点功耗。
        display?.mode?.let { cur ->
            display?.supportedModes
                ?.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                ?.maxByOrNull { it.refreshRate }
                ?.takeIf { it.refreshRate > cur.refreshRate }
                ?.let { best ->
                    window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
                }
        }
        applyKeepScreenOn(
            getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("set_keep_on", false)
        )
        // FGS 通知可见性（Android 13+ 运行时权限；不授权服务照常运行）
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        // 帧率采样常驻启动（幂等）：相机连着时没有 adb 通道，只能自己采样。
        // 传入实际刷新率 —— 这台机跑 120Hz，按 60Hz 预算算掉帧率会永远 ≈0。
        val hz = if (Build.VERSION.SDK_INT >= 30) (display?.refreshRate ?: 60f) else 60f
        PerfTrace.attach(hz)
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            val f = IntentFilter("com.shinemeow.app.PERF")
            // 必须 EXPORTED：adb shell 的 uid 是 2000，NOT_EXPORTED 会把它挡在外面
            // （只放通同 UID / system）。这是 debug 包专属入口，无敏感数据。
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(perfReceiver, f, Context.RECEIVER_EXPORTED)
            else registerReceiver(perfReceiver, f)
        }
        setContent {
            ShineMeowTheme(dark = vm.darkModeOn) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        MainScreen()
                        // 诊断用录制开关：只有 --ez dbgpanel true 启动时才出现
                        if (DbgPerf.available) {
                            DbgRecordChip(
                                Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = 6.dp, top = 120.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    /** 设置项：传输时屏幕常亮 */
    private fun applyKeepScreenOn(on: Boolean) {
        if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onResume() {
        super.onResume()
        // 回前台体检：后台期间会话可能已被相机/系统掐掉（VM 状态跨重建存活，体检保证真实）
        vm.resumeHealthCheck()
        vm.refreshHotspot()   // 从热点设置页返回时立即刷新提示卡状态
        // 应用内升级：授权返回自动继续、安装返回按版本号自证成败
        UpdateManager.onAppResumed(this)
    }

    override fun onDestroy() {
        UpdateManager.detachActivity(this)
        // 仅真正退出时清理；MIUI 销毁重建 Activity 时 VM（和相机会话）继续存活
        if (isFinishing) vm.shutdown()
        super.onDestroy()
    }

    @Composable
    private fun MainScreen() {
        val prefs = LocalContext.current.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val scope = rememberCoroutineScope()
        val updateState by UpdateManager.state.collectAsState()
        val knownUpdate by UpdateManager.known.collectAsState()
        val updateProgressHidden by UpdateManager.progressHidden.collectAsState()
        val updateSkippedVer by UpdateManager.skippedVersion.collectAsState()
        val currentVerCode = remember { ApkInstaller.currentVersionCode(this@MainActivity) }
        val hasUnseenUpdate = UpdateManager.hasUnseenUpdate(knownUpdate, currentVerCode, updateSkippedVer)
        LaunchedEffect(Unit) {
            UpdateManager.consumeStartupMessage()?.let { msg ->
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            }
            UpdateManager.messages.collect { msg ->
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
        var showSettings by remember { mutableStateOf(false) }
        // 设置页滚动位置：状态提到面板之外持有（面板关闭即离开组合，内部的 rememberScrollState
        // 会随之销毁 → 原来每次进设置都回到顶部）。rememberScrollState 内部是 rememberSaveable
        // 语义，转屏/Activity 重建也能恢复。
        val settingsScroll = rememberScrollState()
        var showDownloads by remember { mutableStateOf(false) }
        // 下载队列滚动位置：同理提到面板外持有（关闭再打开回到上次位置）
        val downloadsListState = rememberLazyListState()
        // 遥控拍摄页显隐收敛到 vm.remoteOpen（2026-10-19：删除 UI 本地 showRemote 双源——
        // VM 异常路径置 remoteOpen=false 时 UI 同步退出，修「断连卡黑屏遥控页」）
        val showRemote = vm.remoteOpen.value
        // 自动化测量入口：VM 下发"打开某页"的意图（计数器变化即触发一次）
        LaunchedEffect(vm.openSettingsRequest.value) {
            if (vm.openSettingsRequest.value > 0) showSettings = true
        }
        LaunchedEffect(vm.openDownloadsRequest.value) {
            if (vm.openDownloadsRequest.value > 0) showDownloads = true
        }
        var previewIndex by remember { mutableStateOf(-1) }
        var pairPreviewIndex by remember { mutableStateOf(-1) }
        // 预览返回高亮：记住刚预览的那张（句柄/时间戳），返回网格时脉冲提示
        var highlightHandle by remember { mutableStateOf<Int?>(null) }
        // 合并模式高亮键 = PairRow.key（唯一）。不能用 stamp：连拍同秒两格会同时命中，
        // 返回指示脉冲同时跳动。单格式模式用 handle，天然唯一。
        var highlightPairKey by remember { mutableStateOf<String?>(null) }
        // 脉冲只播一次的闸门（跨格子组合销毁存活）：预览返回时武装，命中格子播完即消费——
        // 否则格子滑出屏被 LazyGrid 销毁、滑回重建时 LaunchedEffect 首跑会重播动画
        var highlightPulseArmed by remember { mutableStateOf(false) }
        val mergeGridState = rememberLazyGridState()
        val fileGridState = rememberLazyGridState()
        // 滑动感知暂停：网格滚动时通知缩略图 loader 挂起重活（停止后自动继续）
        LaunchedEffect(mergeGridState, fileGridState) {
            snapshotFlow { mergeGridState.isScrollInProgress || fileGridState.isScrollInProgress }
                .collect { vm.gridScrolling = it }
        }

        // 打开 App 自动连接（设置项，默认关）：仅未连接/未连接中时触发。
        // 优先通道固定 USB（原「自动连接优先通道」设置项已移除，2026-10-23 用户要求）：
        // pendingChannel = null 即交给总连接流程按默认顺序（USB 优先）分发
        LaunchedEffect(Unit) {
            // U 盘模式不重复自动连接（该模式 connected 恒为 false，回前台/重建会误触发重枚举）
            if (prefs.getBoolean("set_auto_connect", false) &&
                !connected && !connecting && !vm.storageMode.value &&
                connPhase.value == "disconnected"
            ) {
                vm.pendingChannel.value = null
                ensureLocalNetworkPermission {
                    scope.launch { withContext(Dispatchers.IO) { vm.connectionFlow() } }
                }
            }
        }

        // 深浅色切换时同步系统栏图标颜色（深色=白图标，浅色=黑图标）
        LaunchedEffect(vm.darkModeOn) {
            if (vm.darkModeOn) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                    navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                )
            } else {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT
                    ),
                    navigationBarStyle = SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT
                    )
                )
            }
        }

        val visible = vm.visiblePhotos
        var showFilter by remember { mutableStateOf(false) }
        var hotspotHint by remember { mutableStateOf(false) }
        val mergeOn = vm.mergePairs.value
        val pairs = vm.visiblePairs
        val pairSelCount = vm.pairSelection.value.size
        // 文件模式选中数改读 VM 计数器：旧写法 `photoRows.count { it.selected.value }`
        // 订阅了每一行的 selected —— 勾一格会让整个 MainScreen（含两个网格）重组，
        // 再叠加多选栏展开动画每帧改高度 → 网格每帧 re-measure → 勾选/滑动卡顿。
        val selCount = if (mergeOn) pairSelCount else vm.selectedCount.value

        // 返回键优先级（Compose 中先注册者优先级最低）：多选退出 → 预览关闭 → 下载页/设置页回主页。
        // 多选时点进预览，按返回先关预览回多选（多选 handler 必须最先注册，否则会抢走预览的返回键）
        BackHandler(enabled = selCount > 0 && pairPreviewIndex < 0 && previewIndex < 0) {
            vm.clearSelection()
        }
        BackHandler(enabled = pairPreviewIndex >= 0) { pairPreviewIndex = -1 }
        BackHandler(enabled = previewIndex >= 0) { previewIndex = -1 }
        BackHandler(enabled = showDownloads) { showDownloads = false }
        BackHandler(enabled = showRemote) { vm.closeRemote() }
        BackHandler(enabled = showSettings) { showSettings = false }

        // 机内删除后预览停留：rows 快照缩短 → Pager 当前页不变、自然落到下一张
        // （用户要求的行为）；删到末尾越界时由 Pager 内 LaunchedEffect(rows.size) 负责关闭

        // 毛玻璃：仅全屏预览打开时主界面内容整体模糊（API31+，低版本自动退化为半透明黑）。
        // 设置/下载/筛选/弹窗的玻璃面不走全局模糊 —— 背景保持清晰，只在玻璃面自身
        // 范围内回绘主内容的模糊像（见 glassBackdropModifier，与删除气泡同款手法）
        val previewing = (mergeOn && pairPreviewIndex >= 0) || (!mergeOn && previewIndex >= 0)

        // 网格跟随预览（预览 onFollow 回调调用）：目标 item 完整可见则不动；
        // 可见但不完整 → animateScrollBy 补差动画对齐（下方露出不足贴到底、顶部露出不足顶到顶）；
        // 完全不可见 → 平滑滚动直到目标进入视口再精确对齐。
        // **全程只用 animateScrollBy**（真正的滚动动画）：animateScrollToItem 在 LazyGrid 上
        // 会让整页闪一下（2026-10-22 用户实测；往上回翻"整片白/黑"就是它）。
        /** 上一次跟随的网格索引（合并 / 文件各一份）：只用来判断预览翻页方向，
         *  从而识别「跨日期」——跨日期要一次滚到位，而不是逐行追赶。 */
        val lastFollowIdx = remember { intArrayOf(-1, -1) }
        /** 每个网格只保留一条跟随任务：连续快速翻页时旧任务必须取消，
         *  否则多条 while 循环同时算 delta、互相抢占 animateScrollBy，
         *  收尾就会出现"最后再挪一小段"（日期内连翻的顿一下就是这个叠加）。 */
        val followJobs = remember { mutableMapOf<LazyGridState, Job>() }
        /** 实测尺寸缓存 [0]=照片行高 [1]=日期节头高。跨日期时目标常在视口外量不到，
         *  就用最近一次实测值（同一网格里行高、节头高都是常数）。 */
        /** [0]=照片行高 [1]=日期节头高 [2]=行距（px）。
         *  ⚠️ 行距不能用 `layoutInfo.mainAxisItemSpacing`——本工程实测恒为 0
         *  （`verticalArrangement = spacedBy(6.dp)` 没反映出来），于是"滚一行"永远差
         *  一个行距、循环再补一段 250ms 动画 → 日期内翻页末尾"停一下再挪一小段"
         *  （2026-10-22 打点确认：stride 352 + fit 20）。这里自己从可见格子量。 */
        val gridMetrics = remember { floatArrayOf(0f, 0f, 0f) }
        /** 跟随滚动的唯一出口：统一 250ms animateScrollBy。 */
        suspend fun glideGrid(state: LazyGridState, dy: Float, why: String = "") {
            AppLog.d("FG", "glide why=$why dy=$dy")
            // 小于半像素的补差直接忽略：省一次 250ms 动画，也不会出现"末尾再抖一下"
            if (abs(dy) > 0.5f) state.animateScrollBy(dy, tween(UiSpec.FOLLOW_SCROLL))
        }
        fun measureGrid(state: LazyGridState) {
            val vis = state.layoutInfo.visibleItemsInfo
            val cells = vis.filter { it.contentType == "photo" }
            if (cells.isEmpty()) return
            val rowH = cells.first().size.height.toFloat()
            if (rowH > 0f) gridMetrics[0] = rowH
            vis.firstOrNull { it.contentType == "hdr" }?.let { gridMetrics[1] = it.size.height.toFloat() }
            // 行距：同列上下两格的 offset 差 = 「行高 + 行距」。取**最小**有效差值：
            // 首列格子的 x 与贯穿整行的日期节头同为 0，若直接配到下方的节头会得到偏大的假值。
            var pitch = Float.MAX_VALUE
            for (a in cells) {
                for (b in cells) {
                    if (b.offset.x != a.offset.x) continue
                    val dy = (b.offset.y - a.offset.y).toFloat()
                    if (dy <= 0f || dy >= pitch) continue
                    // 中间夹了日期节头的配对明显偏大，只接受「一行 + 一点间距」的范围
                    if (dy < rowH || dy > rowH * 1.25f) continue
                    pitch = dy
                }
            }
            if (pitch != Float.MAX_VALUE) gridMetrics[2] = pitch - rowH
        }
        /** 目标行顶边（视口坐标，视口顶 = 0）。可见就直接量；不可见时按「离目标最近的已知锚点」推算。
         *  [hdrIdx] = 目标所在日期节的节头 item 索引；[secEnd] = 该节最后一个照片 item 的下一个索引
         *  （= hdrIdx + 1 + 该节格数）。节内一格一项、每行 3 格，所以节内偏移可以直接换算成行数。
         *  ⚠️ **不能只用「同列相隔 3 的倍数」外推**：跨日期时新旧两天之间那个日期节头只占 1 个 item，
         *  index 差恰好还是 3 的倍数，但几何上多出一整个节头的高度 → 少滚 ~70px，
         *  表现为「跨日期第一行没露全就停了」（2026-10-22 用户实测）。所以节内锚点优先，
         *  同列外推只在**同一节内**用（基准必须落在 (hdrIdx, secEnd) 区间）。
         *  返回 null = 估不出来（交给调用方兜底）。 */
        fun targetRowTop(state: LazyGridState, target: Int, hdrIdx: Int, secEnd: Int): Float? {
            val li = state.layoutInfo
            val vis = li.visibleItemsInfo
            if (vis.isEmpty()) return null
            val top = li.viewportStartOffset
            vis.firstOrNull { it.index == target }?.let { return (it.offset.y - top).toFloat() }
            measureGrid(state)
            val rowH = gridMetrics[0]
            val gap = gridMetrics[2]
            val hdrH = gridMetrics[1]
            if (rowH <= 0f) return null
            val stride = rowH + gap
            // 目标在节内的行号（0 起）：节内条目从 hdrIdx+1 开始、每行 3 格连续
            val rowInSec = (target - hdrIdx - 1) / 3
            // ① 节头可见 → 从节头往下推（最准；跨日期往下翻通常走这条）
            vis.firstOrNull { it.index == hdrIdx }?.let {
                return (it.offset.y - top).toFloat() + it.size.height + gap + rowInSec * stride
            }
            // 目标本身就是节头（折叠日期里的照片会定位到该天节头）
            if (target == hdrIdx) {
                vis.firstOrNull { it.index == hdrIdx - 1 }?.let {
                    return (it.offset.y + it.size.height - top).toFloat() + gap
                }
            }
            // ② 节头紧跟在最后一个可见项之后（上一天最后一行刚好可见）→ 从它下面接上节头
            val last = vis.lastOrNull()
            if (last != null && hdrH > 0f) {
                val bottom = (last.offset.y + last.size.height - top).toFloat()
                if (last.index == hdrIdx - 1)
                    return bottom + gap + hdrH + gap + rowInSec * stride
            }
            // ③ 节内同列外推：基准必须落在 (hdrIdx, secEnd) 内，跨节的一律不认
            var baseIdx = -1
            var bestAbs = Int.MAX_VALUE
            for (it in vis) {
                if (it.index <= hdrIdx || it.index >= secEnd || it.index == target) continue
                val d = target - it.index
                if (d % 3 != 0) continue
                if (abs(d) < bestAbs) { bestAbs = abs(d); baseIdx = it.index }
            }
            if (baseIdx >= 0) {
                val b = vis.first { it.index == baseIdx }
                return (b.offset.y - top).toFloat() + ((target - baseIdx) / 3) * stride
            }
            // ⑤ 往上翻时的锚点：目标节自己整个滚到视口上方了（本节无可见项），
            //    但**下一节的节头**还在视口里 → 用它的顶边倒推本节末行，再往上数到目标行。
            //    下一节节头索引就是 secEnd（本节照片条目之后紧接的那一个）。
            val nInSec = secEnd - hdrIdx - 1              // 本节照片格数
            if (nInSec > 0 && hdrH > 0f && target != hdrIdx) {
                val nextHdrTop: Float? =
                    vis.firstOrNull { it.index == secEnd }?.let { (it.offset.y - top).toFloat() }
                        // 节头刚好滚出视口顶部，但它下面的第一行还在 → 用第一行反推节头顶边
                        ?: vis.firstOrNull { it.index == secEnd + 1 }
                            ?.let { (it.offset.y - top).toFloat() - gap - hdrH }
                if (nextHdrTop != null) {
                    val lastRow = (nInSec - 1) / 3        // 本节最后一行的行号
                    // 下一节节头顶边 - gap = 本节末行底边
                    return nextHdrTop - gap - rowH - (lastRow - rowInSec) * stride
                }
            }
            return null
        }
        /** 往下翻：一次滚到「目标行完整露出」（底边贴视口底），不下压到顶。
         *  **不能"滚一整行再补差"** —— 视口高几乎不可能是行高整数倍，滚完整行后目标
         *  仍被截断，于是会再补一段 250ms 的小位移，看着就是"最后顿一下"（2026-10-22 用户实测）。
         *  返回 false = 位置估不出来，交给逐行跟随兜底。 */
        suspend fun revealRowAtBottom(state: LazyGridState, target: Int, hdrIdx: Int, secEnd: Int): Boolean {
            val li = state.layoutInfo
            measureGrid(state)
            val rowH = gridMetrics[0]
            if (rowH <= 0f) return false
            val targetTop = targetRowTop(state, target, hdrIdx, secEnd) ?: return false
            val viewH = (li.viewportEndOffset - li.viewportStartOffset).toFloat()
            glideGrid(state, targetTop + rowH - viewH, "reveal")   // >0 = 目标底边还压在视口下方
            return true
        }
        /** 往上翻：把目标行顶到视口顶部（节头紧跟在它下面）。
         *  目标已可见时返回 false —— 交给通用逻辑做最小补差，保持原来的手感。 */
        suspend fun alignRowToTop(state: LazyGridState, target: Int, hdrIdx: Int, secEnd: Int): Boolean {
            if (state.layoutInfo.visibleItemsInfo.any { it.index == target }) return false
            val targetTop = targetRowTop(state, target, hdrIdx, secEnd) ?: return false
            glideGrid(state, targetTop, "align")
            return true
        }
        /** 跟随预览翻页把网格滚到位。
         *  [hdrIdx] / [secEnd] = 目标所在日期节的节头索引 / 该节照片条目的结束索引（不含），
         *  跨日期定位要靠它区分「节内同行」和「跨过节头」——两者 index 差都可能是 3 的倍数。
         *  [down] = 本次翻页方向（null = 刚打开预览，方向未知）。
         *  目标完全不可见时**一次滚到位**（往下 = 完整露出、往上 = 贴顶），
         *  不再逐行追赶 —— 逐行是两段 tween，中间那一下停顿就是用户说的"顿一下"；
         *  日期内和跨日期现在走同一条路，观感一致。 */
        fun followGrid(
            state: LazyGridState,
            idx: Int,
            hdrIdx: Int,
            secEnd: Int,
            down: Boolean? = null
        ) {
            followJobs[state]?.cancel()   // 新目标覆盖旧目标：只留一条跟随任务
            followJobs[state] = scope.launch {
                if (down != null &&
                    state.layoutInfo.visibleItemsInfo.none { it.index == idx }
                ) {
                    if (down && revealRowAtBottom(state, idx, hdrIdx, secEnd)) return@launch
                    if (!down && alignRowToTop(state, idx, hdrIdx, secEnd)) return@launch
                }
                var guard = 0
                while (guard++ < 30) {   // 安全闸：最多滚 30 段（≈20+ 屏），防异常死循环
                    val li = state.layoutInfo
                    val item = li.visibleItemsInfo.firstOrNull { it.index == idx }
                    if (item != null) {
                        val h = item.size.height
                        if (item.offset.y >= li.viewportStartOffset &&
                            item.offset.y + h <= li.viewportEndOffset
                        ) break   // 完整可见：到位
                        // 不完整：最小距离对齐（底部露出不足 → 向下补差；顶部 → 向上补差）
                        val delta = if (item.offset.y + h > li.viewportEndOffset)
                            (item.offset.y + h - li.viewportEndOffset).toFloat()
                        else (item.offset.y - li.viewportStartOffset).toFloat()
                        glideGrid(state, delta, "fit")
                        break
                    }
                    // 完全不可见：每次只滚**一行**（行高 + 行间距）——跟随手感 =
                    // 翻一张网格跟一行；连翻数张时逐行追赶，绝不滚过头
                    val firstIdx = li.visibleItemsInfo.firstOrNull()?.index ?: break
                    val lastIdx = li.visibleItemsInfo.lastOrNull()?.index ?: break
                    val goDown = idx > lastIdx
                    // 兜底：已经到头/到尾却还找不到目标索引（目标条目根本不存在，如折叠日期里的照片），
                    // 立刻停手 —— 否则这段循环会一路滚到底，看着像网格"自己开始滑"
                    if (goDown && !state.canScrollForward) break
                    if (!goDown && !state.canScrollBackward) break
                    measureGrid(state)
                    // 一行 = 行高 + 实测行距（不能再用 mainAxisItemSpacing，它是 0）
                    val stride = (gridMetrics[0].takeIf { it > 0f }
                        ?: ((li.viewportEndOffset - li.viewportStartOffset) / 3).toFloat())
                        + gridMetrics[2]
                    glideGrid(state, if (goDown) stride else -stride, "stride")
                }
            }
        }
        // 删除成功气泡的毛玻璃底材：主内容每帧录进离屏层（contentLayer，不带模糊，
        // 正常显示走它），气泡内再把它平移回绘进 glassLayer 并施加 24dp 模糊 ——
        // 模糊只作用于气泡区域，不能设在 contentLayer 上（否则整屏跟着糊）。
        // 网格/全屏预览都在这个 Column 里 → 气泡背后无论是什么都能截到（API31+；
        // 低版本 renderEffect 不生效，气泡自动退化为纯半透明底）
        val contentLayer = rememberGraphicsLayer()
        glassSource = contentLayer
        // 预览页录制层：预览打开时玻璃面（弹窗等）底材在主内容之上再叠预览层，
        // 透出的才是弹窗正后方的预览内容；关闭时置空，玻璃底材回落到纯主内容
        val previewLayer = rememberGraphicsLayer()
        glassSourcePreview = if (previewing) previewLayer else null
        val glassLayer = rememberGraphicsLayer()
        if (Build.VERSION.SDK_INT >= 31) {
            glassLayer.renderEffect = BlurEffect(UiSpec.GLASS_BLUR_SOFT, UiSpec.GLASS_BLUR_SOFT, TileMode.Clamp)
        }
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { glassRootCoords = it }
        ) {
            Column(
                Modifier.fillMaxSize()
                    .drawWithContent {
                        contentLayer.record { this@drawWithContent.drawContent() }   // 录制本帧内容（不重复上屏）
                        drawLayer(contentLayer)                // 正常显示走离屏层（无模糊）
                    }
                    .graphicsLayer {
                        // 预览页与遥控页同款磨砂底：主内容模糊后透过 40% 黑纱
                        if ((previewing || vm.remoteOpen.value) && Build.VERSION.SDK_INT >= 31) {
                            renderEffect = android.graphics.RenderEffect
                                .createBlurEffect(UiSpec.GLASS_BLUR_SOFT, UiSpec.GLASS_BLUR_SOFT, android.graphics.Shader.TileMode.CLAMP)
                                .asComposeRenderEffect()
                        } else {
                            renderEffect = null
                        }
                    }
                    // ★ 顶栏垂直位置：safeDrawing 含状态栏实际高度（机型自适应，
                    //    刘海/挖孔一并覆盖），topBarGapDp 只是「状态栏到顶栏」的余量
                    //    （设置·外观可调，默认 UiSpec.TOPBAR_GAP）
                    //    ——数字越大越往下，越小越往上，0 = 紧贴状态栏
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(start = UiSpec.PAGE_PAD, end = UiSpec.PAGE_PAD, bottom = UiSpec.PAGE_PAD)
                    .padding(top = vm.topBarGapDp.value.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val phase = connPhase.value
                // 断开瞬间图标抖动一次提示（仅连接成功过之后断开）
                val connShake = remember { Animatable(0f) }
                LaunchedEffect(phase) {
                    if (phase == "disconnected" && vm.everConnected) {
                        connShake.snapTo(0f)
                        connShake.animateTo(
                            1f,
                            keyframes {
                                durationMillis = 450
                                -1f at 80
                                1f at 160
                                -0.7f at 240
                                0.7f at 320
                                0f at 450
                            }
                        )
                    }
                }
                // 顶部栏：双卡连接界面（无照片）只保留设置齿轮；有图片列表时恢复筛选/连接/下载
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // 设置齿轮按钮（方框圆角，同款 34dp / RoundedCornerShape(UiSpec.ROUND_SMALL)）
                    Box(
                        Modifier
                            .size(UiSpec.TOPBAR_BTN)
                            .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { showSettings = true },
                        contentAlignment = Alignment.Center
                    ) {
                        GearIcon(MaterialTheme.colorScheme.onSurfaceVariant)
                        if (hasUnseenUpdate) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(UiSpec.UPDATE_BADGE_INSET)
                                    .size(UiSpec.UPDATE_BADGE_DOT)
                                    .clip(CircleShape)
                                    .background(UiSpec.updateBadge(vm.darkModeOn))
                            )
                        }
                    }
                    // U 盘入口回到主页连接区卡片，不在顶栏占位置
                    if (photoRows.isNotEmpty()) {
                        // 筛选按钮（logo 右侧，同款圆角外框）：有筛选生效时漏斗变色
                        Box(
                            Modifier
                                .padding(start = UiSpec.TOPBAR_BTN_GAP)
                                .size(UiSpec.TOPBAR_BTN)
                                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { showFilter = true },
                            contentAlignment = Alignment.Center
                        ) {
                            FunnelIcon(if (vm.filterActive) UiSpec.accent(vm.darkModeOn) else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        // 相机连接指示只属于相机流程；U 盘模式顶栏不额外显示卷名/文件数
                        if (!vm.storageMode.value) {
                            val red = phase == "disconnected"
                            val amber = phase == "connecting"
                            val isUsbConn = vm.lastConnChannel.value == "usb"
                            Box(
                                Modifier
                                    .padding(start = UiSpec.TOPBAR_BTN_GAP)
                                    .graphicsLayer { translationX = connShake.value * 6.dp.toPx() }
                                    .size(UiSpec.TOPBAR_BTN)
                                    .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .then(
                                        if (phase == "connected") Modifier.clickable {
                                            vm.showConnDetail.value = !vm.showConnDetail.value
                                        } else Modifier
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                val iconColor by animateColorAsState(
                                    when {
                                        red -> UiSpec.error(vm.darkModeOn)
                                        amber -> UiSpec.amber(vm.darkModeOn)
                                        isUsbConn -> UiSpec.usbBlue(vm.darkModeOn)
                                        else -> UiSpec.accent(vm.darkModeOn)
                                    },
                                    animationSpec = tween(UiSpec.STANDARD),
                                    label = "connIconColor"
                                )
                                if (isUsbConn) {
                                    UsbIcon(iconColor, Modifier.size(UiSpec.ICON_STD))
                                } else {
                                    WifiIcon(iconColor, Modifier.size(UiSpec.ICON_STD))
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        // 短/长按反转快捷开关（JPG/NEF 合并按钮旁，D 方案文字徽章）：
                        // 短按选中/长按预览反转开关（setSwapPress 持久化）：网格上方的图标，合并图标左边那个。
                        // 开 = 短按选中/长按预览（accent 绿），关 = 默认短按预览/长按选中（灰）
                        val swapIconColor by animateColorAsState(
                            if (vm.swapPressOn.value) UiSpec.accent(vm.darkModeOn)
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            animationSpec = tween(UiSpec.STANDARD),
                            label = "swapPressIconColor"
                        )
                        Box(
                            Modifier
                                .padding(start = UiSpec.TOPBAR_BTN_GAP)
                                .size(UiSpec.TOPBAR_BTN)
                                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { vm.setSwapPress(!vm.swapPressOn.value) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "短⇆长",
                                color = swapIconColor,
                                fontSize = UiSpec.BADGE_FONT,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                        // 合并 RAW/JPG 快捷开关（下载队列左侧）：两枚类型小徽章
                        // （JPG 青 / NEF 紫 = 队列行类型徽章同色，白字缩写）——
                        // 合并态徽章斜向贴合叠成一摞，文件态上下完全分开，动画过渡；
                        // 与设置页"合并展示"同一开关（setMergePairs 持久化 + 清空多选）
                        // 合并态：徽章斜向贴合叠成一摞（±3dp/2dp 重叠）；
                        // 文件态：上下两枚完全分离（±7dp 垂直，水平归零不重叠）
                        val offX by animateDpAsState(
                            if (mergeOn) 3.dp else 0.dp,
                            tween(UiSpec.STANDARD), label = "mergeBadgeX"
                        )
                        val offY by animateDpAsState(
                            if (mergeOn) 2.dp else 7.dp,
                            tween(UiSpec.STANDARD), label = "mergeBadgeY"
                        )
                        Box(
                            Modifier
                                .padding(start = UiSpec.TOPBAR_BTN_GAP)
                                .size(UiSpec.TOPBAR_BTN)
                                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable {
                                    // 切视图前记下"视口第一格"的照片句柄：两套网格状态各自独立，
                                    // 不带走锚点就会停在另一模式很久以前的位置（用户 2026-10-23 反馈）
                                    val st = if (mergeOn) mergeGridState else fileGridState
                                    val firstCell = st.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.contentType != "hdr" }
                                    vm.pendingGridAnchorHandle =
                                        firstCell?.let { vm.gridAnchorHandleAt(mergeOn, it.index) } ?: 0
                                    vm.setMergePairs(!mergeOn)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            TypeBadge("NEF", badgeColor("NEF"), Modifier.offset(x = offX, y = -offY))
                            TypeBadge("JPG", badgeColor("JPG"), Modifier.offset(x = -offX, y = offY))
                        }
                        // 遥控拍摄入口：U 盘模式整个隐藏（不是置灰、不留入口）
                        if (!vm.storageMode.value) {
                            Spacer(Modifier.width(UiSpec.TOPBAR_BTN_GAP))
                            Box(
                                Modifier
                                    .size(UiSpec.TOPBAR_BTN)
                                    .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { vm.openRemote() },
                                contentAlignment = Alignment.Center
                            ) { RemoteIcon(MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        Spacer(Modifier.width(UiSpec.TOPBAR_BTN_GAP))
                        // 下载队列按钮：无任务=下载图标；有任务=数字直接替换图标（青绿底白字，99+ 封顶）
                        TopBarDownloadButton(onClick = { showDownloads = true })
                    }
                }
                // 详情浮层 + 状态条收纳进内层 Column（无 spacedBy：卡片移除时不会带走间距导致下方跳动）
                Column {
                // 详情浮层 3 秒自动收起（再次点击图标可提前关闭；离开组合自动取消）
                LaunchedEffect(showConnDetail.value) {
                    if (showConnDetail.value) {
                        kotlinx.coroutines.delay(3000)
                        vm.showConnDetail.value = false
                    }
                }
                // 连接详情浮层：点击顶栏连接图标后显示 3 秒（展开+淡入 / 收起+淡出）
                AnimatedVisibility(
                    visible = showConnDetail.value && phase == "connected",
                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(tween(UiSpec.STANDARD)),
                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(tween(UiSpec.QUICK))
                ) {
                    val (cm, cs) = if (connDetail.value.isNotEmpty()) vm.splitInfo(connDetail.value)
                    else ("Nikon" to "?")
                    val isUsb = vm.connChannel.value == "usb"
                    Surface(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        shape = MaterialTheme.shapes.medium,
                        color = UiSpec.connChipBg(vm.darkModeOn, isUsb)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "已连接：$cm ($cs) · ${if (isUsb) "USB" else connectedIp.value}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = UiSpec.connChipText(vm.darkModeOn, isUsb)
                                )
                                // 存储容量（0x1005 GetStorageInfo；相机不报/读取失败时隐藏该行）
                                val st = vm.camStorage.value
                                if (st != null) {
                                    Text(
                                        "存储：剩余 ${humanSize(st.free)} / ${humanSize(st.capacity)}" +
                                            if (st.freeImages >= 0) "（约 ${st.freeImages} 张）" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = UiSpec.connChipText(vm.darkModeOn, isUsb)
                                            .copy(alpha = 0.75f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                // 受保护张数已上移到置顶胶囊槽（小锁+数字，0 张不显示），
                                // 浮层只保留连接信息与容量两行
                            }
                            // 与全局操作按钮同风格（描边胶囊 ActionPill），不再是裸 TextButton
                            ActionPill("断开") {
                                scope.launch { withContext(Dispatchers.IO) { vm.disconnect() } }
                            }
                        }
                    }
                }
                // 相机时间偏差提醒（0x5011 只读属性，Wi-Fi/USB 都能读；差 >3 分钟才出）
                // 不做校时/自动改时间 —— 相机侧写不进去（见 AI_CONTEXT §6.16），这里只提醒用户去机身改。
                AnimatedVisibility(
                    visible = phase == "connected" && !vm.clockNoteDismissed.value &&
                        vm.clockSkewNote() != null,
                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(tween(UiSpec.STANDARD)),
                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(tween(UiSpec.QUICK))
                ) {
                    Surface(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Row(
                            Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                vm.clockSkewNote() ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = UiSpec.amber(vm.darkModeOn),
                                modifier = Modifier.weight(1f)
                            )
                            ActionPill("知道了") { vm.dismissClockNote() }
                        }
                    }
                }
                // 连接状态：无照片（冷启动/连接中/连接成功枚举中/断开回退）= 全屏双卡；
                // 有照片（断开/连接中）= 顶部紧凑选择条内动画
                if (photoRows.isEmpty()) {
                    // 全屏双卡选择（枚举中双卡保持显示，进度在下方信息卡片）
                    val isUsbActive = phase == "connecting" &&
                        (vm.pendingChannel.value == "usb" || vm.connChannel.value == "usb")
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.height(48.dp))
                        Text(
                            when {
                                vm.storageBusy.value -> "正在读取 U 盘…"
                                phase == "connecting" -> "正在连接相机…"
                                phase == "connected" -> "正在读取照片列表…"
                                else -> "选择连接方式"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(bottom = 16.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        // USB 卡（蓝色系）
                        UsbChannelCard(
                            onClick = {
                                scope.launch { withContext(Dispatchers.IO) { vm.startConnect("usb") } }
                            },
                            active = isUsbActive,
                            dimmed = phase == "connecting" && !isUsbActive
                        )
                        Spacer(Modifier.height(12.dp))
                        // Wi-Fi 卡（绿色系）
                        WifiChannelCard(
                            onClick = {
                                ensureLocalNetworkPermission {
                                    scope.launch { withContext(Dispatchers.IO) { vm.startConnect("wifi") } }
                                }
                            },
                            onWifiCancel = { vm.cancelWifiConnect() },
                            active = phase == "connecting" && !isUsbActive,
                            dimmed = phase == "connecting" && isUsbActive,
                            hotspotOn = vm.hotspotOnState
                        )
                        Spacer(Modifier.height(12.dp))
                        // U 盘 / 读卡器：主页 Wi-Fi 卡下边的独立卡片
                        StorageChannelCard(
                            onClick = { launchStorageTreePicker() },
                            dimmed = phase == "connecting"
                        )
                        // 热点未开提示卡：仅未连接时展开（USB 连接中不干扰），点按跳系统热点设置
                        HotspotHintCard(
                            visible = vm.hotspotHintOn.value && !vm.hotspotOnState && phase == "disconnected" && !vm.storageMode.value,
                            topGap = 12.dp,
                            onClick = { openHotspotSettings() }
                        )
                        // 连接中=探测/扫描进度；连接成功=正在读取列表；断开=失败原因/取消提示/失联信息
                        // 文案统一由 vm.connCardText() 给出（2026-10-24）：两处卡片共用一套规则，
                        // 避免"该显示时空白 / 显示上一次旧原因"。
                        // U 盘流程复用同一张卡片：读取中 / 选错卷时优先显示它自己的文案。
                        val storageCardText = when {
                            vm.storageBusy.value -> vm.storageNote.value
                            !vm.storageMode.value && vm.storageNote.value.isNotEmpty() ->
                                vm.storageNote.value
                            else -> ""
                        }
                        ConnInfoCard(
                            text = if (storageCardText.isNotEmpty()) storageCardText
                            else vm.connCardText(),
                            loading = if (storageCardText.isNotEmpty()) vm.storageBusy.value
                            else phase != "disconnected",
                            // 自动重连的倒计时/阶段（2026-10-23）：断联时副行显示"X 秒后自动重连（第 N/3 次）"
                            secondary = if (storageCardText.isNotEmpty()) null
                            else vm.reconnStatusText()
                        )
                        if (phase != "connecting" && vm.scanResults.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "发现 ${vm.scanResults.size} 台相机，请选择：",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Column {
                                vm.scanResults.forEach { (ip, info) ->
                                    val (m, s) = vm.splitInfo(info)
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .clickable {
                                                scope.launch {
                                                    withContext(Dispatchers.IO) { vm.connectToCamera(ip, info) }
                                                }
                                            }
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text("$m ($s)", style = MaterialTheme.typography.bodyMedium)
                                            Text(ip, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text("连接", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(48.dp))
                    }
                } else if (photoRows.isNotEmpty()) {
                    // U 盘断开：与相机断联共用同一张 ConnInfoCard —— 网格保留、从顶部展开，
                    // 点卡片回到主页；重插卡后 storageDisconnected=false，卡片自动收起。
                    ConnInfoCard(
                        text = if (vm.storageDisconnected.value) "U 盘已断开 · 点此回到主页" else "",
                        onClick = { vm.exitUsbStorage() }
                    )
                    // 有照片：顶部紧凑重连条——断开时弹出（淡入+向下展开），连接成功后淡出收起。
                    // 点选通道 → 该卡动画展开成整条（带进度），另一张动画收起；失败 → 双卡动画恢复。
                    AnimatedVisibility(
                        // U 盘独立流程：相机状态恒为未连接，这里绝不能弹出紧凑双卡/热点/重连
                        visible = phase != "connected" && !vm.storageMode.value,
                        enter = fadeIn(tween(UiSpec.STANDARD)) + expandVertically(expandFrom = Alignment.Top),
                        exit = fadeOut(tween(UiSpec.QUICK)) + shrinkVertically(shrinkTowards = Alignment.Top)
                    ) {
                        Column {
                            val connectingNow = phase == "connecting"
                    val usbFull = connectingNow &&
                        (vm.pendingChannel.value == "usb" || vm.connChannel.value == "usb")
                    val wifiFull = connectingNow && !usbFull
                    val expandSpec = tween<Float>(UiSpec.EMPHASIS)
                    val usbW by animateFloatAsState(
                        when { usbFull -> 2.4f; connectingNow -> 0f; else -> 1f },
                        animationSpec = expandSpec, label = "usbW"
                    )
                    val wifiW by animateFloatAsState(
                        when { wifiFull -> 2.4f; connectingNow -> 0f; else -> 1f },
                        animationSpec = expandSpec, label = "wifiW"
                    )
                    Row(Modifier.fillMaxWidth()) {
                        Box(
                            Modifier.weight(usbW.coerceAtLeast(0.001f))
                                .graphicsLayer { alpha = usbW.coerceIn(0f, 1f) }
                                .clipToBounds()
                                .padding(end = (8f * wifiW.coerceIn(0f, 1f)).dp)
                        ) {
                            UsbChannelCard(
                                compact = true,
                                onClick = {
                                    scope.launch { withContext(Dispatchers.IO) { vm.startConnect("usb") } }
                                },
                                active = usbFull,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Box(
                            Modifier.weight(wifiW.coerceAtLeast(0.001f))
                                .graphicsLayer { alpha = wifiW.coerceIn(0f, 1f) }
                                .clipToBounds()
                        ) {
                            WifiChannelCard(
                                compact = true,
                                onClick = {
                                    ensureLocalNetworkPermission {
                                        scope.launch { withContext(Dispatchers.IO) { vm.startConnect("wifi") } }
                                    }
                                },
                                onWifiCancel = { vm.cancelWifiConnect() },
                                hotspotOn = vm.hotspotOnState,
                                active = wifiFull,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    // U 盘 / 读卡器：在左右双卡下边单独一行，不并入双入口布局
                    Spacer(Modifier.height(8.dp))
                    StorageChannelCard(
                        onClick = { launchStorageTreePicker() },
                        dimmed = phase == "connecting"
                    )
                    // 热点未开提示卡（同全屏双卡）：仅断开时展开
                    HotspotHintCard(
                        visible = vm.hotspotHintOn.value && !vm.hotspotOnState && phase == "disconnected" && !vm.storageMode.value,
                        topGap = 8.dp,
                        onClick = { openHotspotSettings() }
                    )
                    // 连接中=探测/扫描进度（带转圈）；断开=失败原因/取消提示/失联信息
                    // 副行（2026-10-23）：自动重连倒计时与阶段 —— 别再"后台静默重连"
                    // 主行统一走 vm.connCardText()（2026-10-24），与全屏断连页同一套规则
                    ConnInfoCard(
                        text = vm.connCardText(),
                        loading = phase != "disconnected",
                        secondary = vm.reconnStatusText()
                    )
                    if (vm.scanResults.isNotEmpty()) {
                        Column(Modifier.padding(top = 4.dp)) {
                            vm.scanResults.forEach { (ip, info) ->
                                val (m, s) = vm.splitInfo(info)
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable {
                                            scope.launch { withContext(Dispatchers.IO) { vm.connectToCamera(ip, info) } }
                                        }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text("$m ($s)", style = MaterialTheme.typography.bodyMedium)
                                        Text(ip, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text("连接", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                        }
                    }
                }
                }
                val emptyByFilter = if (mergeOn) photoRows.isNotEmpty() && pairs.isEmpty()
                                    else photoRows.isNotEmpty() && visible.isEmpty()
                if (emptyByFilter) {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "没有符合条件的照片",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        ActionPill("清除筛选") { vm.resetFilter() }
                    }
                }
                // 快速滚动条：>50 张启用。拖块与日期气泡均为**自绘**（见 GridParts.GridScrollbarOverlay），
                // 位置按像素进度算 —— 早期那个库按 item 索引算位置，节头 1 个 item 占一整行、
                // 照片 3 个 item 才一行，跨节头必然跳一下（2026-10-23 移除库依赖）。
                var sbDragging by remember { mutableStateOf(false) }
                // 分块加载：滚动接近已加载区域末尾（24 项 ≈ 8 行）时自动追加下一块；
                // 设置里关闭分块时 loadMoreChunks 内部直接忽略。仅活动网格的状态被读取。
                LaunchedEffect(mergeOn) {
                    val state = if (mergeOn) mergeGridState else fileGridState
                    if (DbgPerf.available) DbgPerf.gridState = state   // 诊断：录制器读 layoutInfo

                    snapshotFlow {
                        val info = state.layoutInfo
                        Triple(
                            info.visibleItemsInfo.maxOfOrNull { it.index } ?: -1,
                            info.totalItemsCount,
                            // 顺带缓存日期节头实测高度：跨日期跟随要算距离，而那时节头通常已滚出
                            // 视口、量不到。App 启动时网格在顶部，第一节头必然可见 → 进预览前就有值。
                            info.visibleItemsInfo.firstOrNull { it.contentType == "hdr" }?.size?.height ?: 0
                        )
                    }.collect { (last, total, hdrH) ->
                        if (hdrH > 0) gridMetrics[1] = hdrH.toFloat()
                        if (total > 0 && last >= total - UiSpec.CHUNK_TRIGGER) {
                            val _ct0 = System.nanoTime()
                            vm.loadMoreChunks()
                            DbgPerf.addChunk(System.nanoTime() - _ct0)
                        }
                    }
                }
                // 照片网格：按日期分节（节头占满一行），组内从新到旧；合并模式一格=一对
                if (mergeOn) {
                    // 切视图锚点：把切换前视口第一张照片滚回顶部（合并 ⇄ 文件位置互不延续，
                    // 见 vm.pendingGridAnchorHandle）。分支新进入组合时跑一次。
                    LaunchedEffect(Unit) {
                        val h = vm.pendingGridAnchorHandle
                        if (h == 0) return@LaunchedEffect
                        vm.pendingGridAnchorHandle = 0
                        val i = vm.gridItemIndexForHandle(merge = true, h)
                        if (i >= 0) mergeGridState.scrollToItem(i)
                    }
                    // 置顶日期胶囊：**必须抽成独立 composable**（2026-10-23）。
                    // 它每帧都要读 layoutInfo 才能算出"当前是哪一天"，如果和网格写在同一个作用域，
                    // 每跨一天就让整段作用域重组一次 → LazyGrid 的内容 lambda 重建 →
                    // 2000+ 项的条目表每帧重算（实测 598ms/22s，卡在 55fps）。
                    // 现在 layoutInfo 只在 PinnedDatePill 内部读，网格作用域不再随滚动重组。
                    val pillStarts = remember(vm.pairSections, vm.collapsedDates.value) {
                        sectionStartIndex(
                            vm.pairSections.map { it.dateKey to it.rows.size },
                            vm.collapsedDates.value
                        )
                    }
                    val pillKeys = remember(vm.pairSections) { vm.pairSections.map { it.dateKey } }
                    val pillLabels = remember(vm.pairSections) {
                        vm.pairSections.map { sec ->
                            vm.dateLabel(
                                sec.dateKey,
                                sec.rows.count { !it.isVideo },
                                sec.rows.count { it.isVideo }
                            )
                        }
                    }
                    // 张数口径不含视频，视频数作为同一枚胶囊的后半段（`共 442 张 · 6 视频`）
                    val photoCount = remember(pairs) { pairs.count { !it.isVideo } }
                    val videoCount = remember(pairs) { pairs.size - photoCount }
                    val countText = remember(photoCount, videoCount, vm.chunkedLoad.value) {
                        vm.totalCountLabel(
                            photoCount, videoCount, vm.chunkedLoad.value, vm.fullVisiblePhotoCount()
                        )
                    }
                    if (!vm.dbgNoPill.value) PinnedDatePill(
                        state = mergeGridState,
                        starts = pillStarts,
                        dateKeys = pillKeys,
                        labels = pillLabels,
                        collapsedDates = vm.collapsedDates.value,
                        countText = countText,
                        protCount = vm.protectedCount.value,
                        onToggle = { dateKey ->
                            val wasCollapsed = dateKey in vm.collapsedDates.value
                            vm.toggleDateCollapsed(dateKey)
                            // 收起 → 下个日期节头对齐到置顶槽正下方（置顶气泡随滚动同步为该日期）；
                            // 展开 → 回到本节节头；收起末节回落本节头
                            val target = hdrIndexAfterToggle(
                                vm.pairSections.map { it.dateKey to it.rows.size },
                                vm.collapsedDates.value, dateKey, !wasCollapsed
                            )
                            scope.launch { mergeGridState.animateScrollToItem(target) }
                        }
                    )
                    // 免疫无障碍扫描：GKD/记账类服务监听 CONTENT_CHANGED 且全树遍历坐标，
                    // 网格几百节点 × 每帧滚动 = 主线程每帧 6-17ms 语义计算（实测 trace 热点）。
                    // 清空网格子树语义后对外只剩 1 个空节点，服务扫描成本归零（工具类 app 可接受）。
                    // 网格区圆角 = 图片格圆角（ROUND_SMALL，2026-10-24 用户定；多选卡片仍是 ROUND_LARGE），
                    // 消除卡片旁网格的直角突兀感
                    // 滚动条像素几何（像素 → item 索引表）：滑块绘制、拖动映射、命中判定共用一份。
                    // sections / 折叠状态一变就重建 —— 整张表的像素高度都要重算。
                    val sbSections = remember(vm.pairSections, vm.collapsedDates.value) {
                        vm.pairSections.map { it.dateKey to it.rows.size }
                    }
                    val sbCollapsed = vm.collapsedDates.value
                    val sbGeo = rememberGridScrollGeo(mergeGridState, sbSections, sbCollapsed)
                    // 新增条目的淡入白名单（见 rememberRecentKeys）
                    val recentPairKeys = rememberRecentKeys(
                        remember(vm.pairSections) {
                            vm.pairSections.flatMap { sec ->
                                buildList {
                                    add("phdr_${sec.dateKey}")
                                    sec.rows.forEach { add(it.key) }
                                }
                            }
                        }
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                            .then(rememberThumbDragModifier(mergeGridState, sbGeo, { sbDragging = it }, !vm.dbgNoScrollbar.value))
                            .clearAndSetSemantics { }
                    ) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize().dbgCountMeasure().dbgCountEvents(),
                        state = mergeGridState,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (DbgPerf.on) DbgPerf.gridN++
                        vm.pairSections.forEach { sec ->
                            val dayCollapsed = sec.dateKey in vm.collapsedDates.value
                            item(key = "phdr_${sec.dateKey}", span = { GridItemSpan(maxLineSpan) }, contentType = "hdr") {
                                DateHeaderPill(
                                    dateKey = sec.dateKey,
                                    totalCount = sec.rows.count { !it.isVideo },
                                    videoCount = sec.rows.count { it.isVideo },
                                    collapsed = dayCollapsed,
                                    selectedInDay = sec.rows.count { it.key in vm.pairSelection.value },
                                    onToggle = { vm.toggleDateCollapsed(sec.dateKey) },
                                    // 节头与照片同一份增删动画：整天删空/新日期出现时一起淡入淡出
                                    modifier = gridItemAnim(
                                        !vm.dbgNoAnimItem.value,
                                        "phdr_${sec.dateKey}" in recentPairKeys
                                    )
                                )
                            }
                            if (!dayCollapsed) {
                                items(sec.rows, key = { it.key }, contentType = { "photo" }) { pair ->
                                    val _ct = if (DbgPerf.on) System.nanoTime() else 0L
                                    PairCell(
                                        pair = pair,
                                        highlight = pair.key == highlightPairKey,
                                        pulseArmed = highlightPulseArmed,
                                        onPulsePlayed = { highlightPulseArmed = false },
                                        onTap = {
                                            highlightHandle = null
                                            highlightPairKey = null
                                            pairPreviewIndex = pairs.indexOf(pair)
                                        },
                                        onLongPress = { vm.togglePair(pair.key) },
                                        // 快速上下滑时只画图与选中态：角标/已下载/保护标全部跳过
                                        // （每格少 3~5 个文字排版与绘制，快速滑动肉眼也看不清）
                                        chrome = !vm.dbgNoChrome.value,   // 角标常显（2026-10-23 用户要求：滑动时不要消失）
                                        // 增删动画：同上（合并模式同一份规格）
                                        modifier = gridItemAnim(
                                            !vm.dbgNoAnimItem.value,
                                            pair.key in recentPairKeys
                                        )
                                    )
                                    DbgPerf.cell(_ct, pair.key)
                                }
                            }
                        }
                    }
                    // 快速滚动条覆盖层（合并/文件共用）：阈值判断 + 显示层 + 拖动层
                    val _st0 = System.nanoTime()
                    if (!vm.dbgNoScrollbar.value) GridScrollbarOverlay(
                        vm = vm,
                        state = mergeGridState,
                        sections = sbSections,
                        collapsedDates = sbCollapsed,
                        geo = sbGeo,
                        dragging = sbDragging
                    )
                    DbgPerf.addSb(System.nanoTime() - _st0)
                    }
                } else {
                    // 切视图锚点（文件模式侧）：同上，把切换前那张照片滚回顶部
                    LaunchedEffect(Unit) {
                        val h = vm.pendingGridAnchorHandle
                        if (h == 0) return@LaunchedEffect
                        vm.pendingGridAnchorHandle = 0
                        val i = vm.gridItemIndexForHandle(merge = false, h)
                        if (i >= 0) fileGridState.scrollToItem(i)
                    }
                    // 置顶日期胶囊（同合并模式：独立 composable，避免网格作用域随滚动重组）
                    val pillStarts = remember(vm.visibleSections, vm.collapsedDates.value) {
                        sectionStartIndex(
                            vm.visibleSections.map { it.dateKey to it.rows.size },
                            vm.collapsedDates.value
                        )
                    }
                    val pillKeys = remember(vm.visibleSections) { vm.visibleSections.map { it.dateKey } }
                    val pillLabels = remember(vm.visibleSections) {
                        vm.visibleSections.map { sec ->
                            vm.dateLabel(
                                sec.dateKey,
                                sec.rows.count { !it.isVideo },
                                sec.rows.count { it.isVideo }
                            )
                        }
                    }
                    // 张数口径不含视频，视频数并入同一枚胶囊（`共 442 张 · 6 视频`）
                    val photoCount = remember(visible) { visible.count { !it.isVideo } }
                    val videoCount = remember(visible) { visible.size - photoCount }
                    val countText = remember(photoCount, videoCount, vm.chunkedLoad.value) {
                        vm.totalCountLabel(
                            photoCount, videoCount, vm.chunkedLoad.value, vm.fullVisiblePhotoCount()
                        )
                    }
                    if (!vm.dbgNoPill.value) PinnedDatePill(
                        state = fileGridState,
                        starts = pillStarts,
                        dateKeys = pillKeys,
                        labels = pillLabels,
                        collapsedDates = vm.collapsedDates.value,
                        countText = countText,
                        protCount = vm.protectedCount.value,
                        onToggle = { dateKey ->
                            val wasCollapsed = dateKey in vm.collapsedDates.value
                            vm.toggleDateCollapsed(dateKey)
                            val target = hdrIndexAfterToggle(
                                vm.visibleSections.map { it.dateKey to it.rows.size },
                                vm.collapsedDates.value, dateKey, !wasCollapsed
                            )
                            scope.launch { fileGridState.animateScrollToItem(target) }
                        }
                    )
                    // 免疫无障碍扫描（同合并模式）：语义子树清空，服务扫描成本归零
                    // 网格区圆角 = 图片格圆角（ROUND_SMALL，2026-10-24 用户定；多选卡片仍是 ROUND_LARGE），
                    // 消除卡片旁网格的直角突兀感
                    // 滚动条像素几何：同合并模式（文件模式每格 1 张，一行仍是 3 格）
                    val sbSections = remember(vm.visibleSections, vm.collapsedDates.value) {
                        vm.visibleSections.map { it.dateKey to it.rows.size }
                    }
                    val sbCollapsed = vm.collapsedDates.value
                    val sbGeo = rememberGridScrollGeo(fileGridState, sbSections, sbCollapsed)
                    val recentFileKeys = rememberRecentKeys(
                        remember(vm.visibleSections) {
                            vm.visibleSections.flatMap { sec ->
                                buildList {
                                    add("hdr_${sec.dateKey}")
                                    sec.rows.forEach { add(it.handle.toString()) }
                                }
                            }
                        }
                    )
                    Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                        .then(rememberThumbDragModifier(fileGridState, sbGeo, { sbDragging = it }, !vm.dbgNoScrollbar.value))
                        .clearAndSetSemantics { }
                ) {
                    LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize().dbgCountMeasure().dbgCountEvents(),
                    state = fileGridState,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (DbgPerf.on) DbgPerf.gridN++
                    vm.visibleSections.forEach { sec ->
                        val dayCollapsed = sec.dateKey in vm.collapsedDates.value
                        item(key = "hdr_${sec.dateKey}", span = { GridItemSpan(maxLineSpan) }, contentType = "hdr") {
                            DateHeaderPill(
                                dateKey = sec.dateKey,
                                totalCount = sec.rows.count { !it.isVideo },
                                videoCount = sec.rows.count { it.isVideo },
                                collapsed = dayCollapsed,
                                // 2026-10-24：原来 `sec.rows.count { it.selected.value }` 每次重组
                                // 逐行读状态（一天上百次），是文件模式拖动比合并慢的主因；
                                // 改读 VM 预先维护的按日计数（与合并模式只读一次 pairSelection 对齐）
                                selectedInDay = vm.selectedByDay.value[sec.dateKey] ?: 0,
                                onToggle = { vm.toggleDateCollapsed(sec.dateKey) },
                                // 节头与照片同一份增删动画（文件模式）
                                modifier = gridItemAnim(
                                    !vm.dbgNoAnimItem.value,
                                    "hdr_${sec.dateKey}" in recentFileKeys
                                )
                            )
                        }
                        if (!dayCollapsed) {
                            items(sec.rows, key = { it.handle }, contentType = { "photo" }) { row ->
                                val _ct = if (DbgPerf.on) System.nanoTime() else 0L
                                GridCell(
                                    row = row,
                                    highlight = row.handle == highlightHandle,
                                    pulseArmed = highlightPulseArmed,
                                    onPulsePlayed = { highlightPulseArmed = false },
                                    onTap = {
                                        highlightHandle = null
                                        highlightPairKey = null
                                        previewIndex = visible.indexOf(row)
                                    },
                                    onLongPress = { vm.toggleRowSelected(row) },
                                    // 快速滑动中只画图与选中态（同合并模式）
                                    chrome = !vm.dbgNoChrome.value,   // 角标常显（同上）
                                    // 增删动画：新照片淡入 / 删除淡出 / 其余格子弹簧重排
                                    // （animateItem 是 LazyGridItemScope 的成员，只能挂在条目最外层）
                                    modifier = gridItemAnim(
                                        !vm.dbgNoAnimItem.value,
                                        row.handle.toString() in recentFileKeys
                                    )
                                )
                                DbgPerf.cell(_ct, row.handle.toString())
                            }
                        }
                    }
                }
                    // 快速滚动条覆盖层（合并/文件共用）：阈值判断 + 显示层 + 拖动层
                    val _st0 = System.nanoTime()
                    if (!vm.dbgNoScrollbar.value) GridScrollbarOverlay(
                        vm = vm,
                        state = fileGridState,
                        sections = sbSections,
                        collapsedDates = sbCollapsed,
                        geo = sbGeo,
                        dragging = sbDragging
                    )
                    DbgPerf.addSb(System.nanoTime() - _st0)
                    }
                } // else: 文件模式网格结束
            }
            // 多选操作条：浮层玻璃卡片（有选中弹出/无选中消失，交互逻辑不变），
            // 效果与其他弹窗一致（40dp 模糊+同款着色/描边），底材=网格主内容；
            // 预览打开时收起（避免遮挡预览底部照片信息），退出预览自动弹回
            AnimatedVisibility(
                visible = selCount > 0 && !previewing,
                // slide+fade：expandVertically 会裁剪内容（阴影在边缘外被裁掉，
                // 动画结束瞬间阴影才出现，非常割裂）；slide 位移不裁剪，阴影全程跟随
                enter = slideInVertically(tween(UiSpec.STANDARD)) { it } + fadeIn(tween(UiSpec.STANDARD)),
                exit = slideOutVertically(tween(UiSpec.QUICK)) { it } + fadeOut(tween(UiSpec.QUICK)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // 左右/底部比网格区（主 Column 的 PAGE_PAD 内缩）外扩
                    // SEL_CARD_OVERHANG：与网格边缘完全对齐显得过于"焊死"，
                    // 微微外扩更有浮层感；量在 UiSpec 统一调
                    .padding(
                        start = UiSpec.PAGE_PAD - UiSpec.SEL_CARD_OVERHANG,
                        end = UiSpec.PAGE_PAD - UiSpec.SEL_CARD_OVERHANG
                    )
                    .navigationBarsPadding()
                    .padding(bottom = UiSpec.PAGE_PAD - UiSpec.SEL_CARD_OVERHANG)
            ) {
                Surface(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            glassBackdropModifier(
                                shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
                                tint = UiSpec.glassTint(vm.darkModeOn),
                                border = UiSpec.glassBorder(vm.darkModeOn),
                                blur = UiSpec.GLASS_BLUR
                            )
                        ),
                    shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
                    color = Color.Transparent
                ) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        // 分格式计数（已应用"跳过已下载"过滤；格式勾掉时其标签变灰）
                        val skip = vm.skipDownloadedOn
                        val jpgCount: Int
                        val nefCount: Int
                        val videoCount: Int
                        if (mergeOn) {
                            val selPairs = pairs.filter { it.key in vm.pairSelection.value }
                            jpgCount = selPairs.count { it.jpg != null && !(skip && it.jpgDownloaded) }
                            nefCount = selPairs.count { it.nef != null && !(skip && it.nefDownloaded) }
                            videoCount = selPairs.count {
                                it.video != null && !(skip && it.video?.downloaded?.value == true)
                            }
                        } else {
                            val selRows = photoRows.filter { it.selected.value }
                            jpgCount = selRows.count { it.type.equals("JPG", true) && !(skip && it.downloaded.value) }
                            nefCount = selRows.count { it.type.equals("NEF", true) && !(skip && it.downloaded.value) }
                            videoCount = selRows.count { it.isVideo && !(skip && it.downloaded.value) }
                        }
                        val rawTotal = jpgCount + nefCount + videoCount
                        // 视频不参与 JPG/NEF 的格式勾选：选中即计入
                        val total = if (mergeOn)
                            (if (vm.batchFmtJpg.value) jpgCount else 0) +
                                (if (vm.batchFmtNef.value) nefCount else 0) + videoCount
                        else rawTotal
                        val allDownloaded = rawTotal == 0 && selCount > 0 && skip
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // 全选：勾上=全选可见项；再点一次=清空（部分选中显示未勾）
                            val totalVisible = if (mergeOn) pairs.size else visible.size
                            val allSel = selCount > 0 && selCount == totalVisible
                            Row(
                                Modifier.clickable {
                                    if (allSel) vm.clearSelection()
                                    else if (mergeOn) vm.pairSelection.value = pairs.map { it.key }.toSet()
                                    else vm.setSelectedAll(visible, true)
                                },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(checked = allSel, onCheckedChange = null)
                                Text("全选", style = MaterialTheme.typography.bodyMedium)
                            }
                            // 选当天：勾上=选中"当前日期"（顶部置顶胶囊所示分节）的全部可见照片；
                            // 再点一次=取消该天。折叠天照片同样参与（只藏不见语义）。
                            val curDayKey by remember(mergeOn) {
                                derivedStateOf {
                                    val state = if (mergeOn) mergeGridState else fileGridState
                                    val firstIdx = state.layoutInfo.visibleItemsInfo.minOfOrNull { it.index }
                                        ?: return@derivedStateOf null
                                    // 统一投影为 (dateKey, 行数)：PairSection 与 DateSection 是两个类
                                    val sections: List<Pair<String, Int>> =
                                        if (mergeOn) vm.pairSections.map { it.dateKey to it.rows.size }
                                        else vm.visibleSections.map { it.dateKey to it.rows.size }
                                    var acc = 0
                                    var key: String? = null
                                    for ((d, n) in sections) {
                                        // 折叠节只渲染节头 1 个 item，索引映射需同步
                                        val cnt = 1 + if (d in vm.collapsedDates.value) 0 else n
                                        if (firstIdx >= acc && firstIdx <= acc + cnt - 1) { key = d; break }
                                        acc += cnt
                                    }
                                    key
                                }
                            }
                            val dk = curDayKey   // 委托属性无法 smart cast，先固化局部值
                            if (dk != null) {
                                val dayAllOn = if (mergeOn) {
                                    val rows = pairs.filter { it.stamp.startsWith(dk) }
                                    rows.isNotEmpty() && rows.all { it.key in vm.pairSelection.value }
                                } else {
                                    val rows = visible.filter { it.stamp.startsWith(dk) }
                                    rows.isNotEmpty() && rows.all { it.selected.value }
                                }
                                Row(
                                    Modifier.clickable {
                                        if (mergeOn) {
                                            val keys = pairs.filter { it.stamp.startsWith(dk) }.map { it.key }
                                            val allOn = keys.isNotEmpty() && keys.all { it in vm.pairSelection.value }
                                            vm.pairSelection.value =
                                                if (allOn) vm.pairSelection.value - keys.toSet()
                                                else vm.pairSelection.value + keys.toSet()
                                        } else {
                                            val rows = visible.filter { it.stamp.startsWith(dk) }
                                            val allOn = rows.all { it.selected.value }
                                            vm.setSelectedAll(rows, !allOn)
                                        }
                                    }.padding(start = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(checked = dayAllOn, onCheckedChange = null)
                                    Text("选当天", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            if (mergeOn) {
                                Row(
                                    Modifier.clickable { vm.batchFmtJpg.value = !vm.batchFmtJpg.value }
                                        .alpha(if (vm.batchFmtJpg.value) 1f else 0.45f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(checked = vm.batchFmtJpg.value, onCheckedChange = null)
                                    Text("JPG $jpgCount", style = MaterialTheme.typography.bodyMedium)
                                }
                                Row(
                                    Modifier.clickable { vm.batchFmtNef.value = !vm.batchFmtNef.value }
                                        .alpha(if (vm.batchFmtNef.value) 1f else 0.45f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(checked = vm.batchFmtNef.value, onCheckedChange = null)
                                    Text("NEF $nefCount", style = MaterialTheme.typography.bodyMedium)
                                }
                            } else {
                                Text(
                                    "JPG $jpgCount · NEF $nefCount",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Button(
                            onClick = { scope.launch { withContext(Dispatchers.IO) { vm.downloadSelected() } } },
                            enabled = total > 0,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (allDownloaded) "所选照片均已下载" else "下载所选（$total）") }
                        // 删除所选：相机走 0x100B，U 盘走 SAF deleteDocument，共用这一枚按钮
                        OutlinedButton(
                            onClick = { scope.launch { withContext(Dispatchers.IO) { vm.requestDelete() } } },
                            enabled = selCount > 0 && !vm.deleteBusy.value,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = UiSpec.error(vm.darkModeOn)
                            )
                        ) { Text(if (vm.deleteBusy.value) "删除预检中…" else "删除所选（$selCount）") }
                        }
                    }
                }
            // 全屏预览（横向滑动翻页，只在筛选结果内翻；合并模式翻合并对）
            // 包录制 Box：预览内容录进 previewLayer 供弹窗玻璃底材回绘——
            // 预览在主 Column 外、不在 contentLayer 里，不录则玻璃透出的是网格
            if (mergeOn && pairPreviewIndex >= 0 && pairs.isNotEmpty()) {
                Box(Modifier.fillMaxSize().drawWithContent {
                    previewLayer.record { this@drawWithContent.drawContent() }
                    drawLayer(previewLayer)   // 正常显示走录制层（无模糊）
                }) {
                PairPager(
                    initialIndex = pairPreviewIndex,
                    rows = pairs.toList(),
                    // 网格跟随预览：预览翻到哪，网格跟到哪（最小距离 + 动画）
                    onFollow = { pairKey ->
                        // ⚠️ 折叠的日期在网格里**只有节头、没有照片条目**，索引必须跳过它的照片；
                        // 否则算出来的 idx 指向不存在的条目 → followGrid 会一路往下空转，
                        // 表现为"折叠过某天，点开预览网格就自己开始滑"（2026-10-22 用户报的 bug）。
                        val collapsed = vm.collapsedDates.value
                        var idx = 0
                        var found = false
                        var hdrIdx = 0          // 目标所在日期节的节头 item 索引
                        var secEnd = 0          // 该节照片条目的结束索引（不含）
                        for (sec in vm.pairSections) {
                            if (found) break
                            val h = idx             // 本节节头的 item 索引
                            idx++                   // 跳过节头
                            val pos = sec.rows.indexOfFirst { it.key == pairKey }
                            if (pos >= 0) {
                                if (sec.dateKey in collapsed) {
                                    // 目标照片在折叠的日期里（预览还能滑到它）：定位到该天节头
                                    idx = h
                                } else {
                                    idx += pos
                                    secEnd = h + 1 + sec.rows.size
                                }
                                hdrIdx = h
                                found = true
                            } else if (sec.dateKey !in collapsed) {
                                idx += sec.rows.size
                            }
                        }
                        if (found) {
                            // 方向只用来判断"往上还是往下"：翻页时 idx 变大 = 往下翻
                            val prev = lastFollowIdx[0]
                            lastFollowIdx[0] = idx
                            followGrid(
                                mergeGridState, idx, hdrIdx, secEnd,
                                down = if (prev >= 0) idx > prev else null
                            )
                        }
                    },
                    onClose = { page ->
                        highlightHandle = null
                        highlightPairKey = pairs.getOrNull(page)?.key
                        highlightPulseArmed = true
                        pairPreviewIndex = -1
                    },
                    onDownloadJpg = { row ->
                        row.jpg?.let { p ->
                            scope.launch { withContext(Dispatchers.IO) { vm.downloadOne(p) } }
                        }
                    },
                    onDownloadNef = { row ->
                        row.nef?.let { n ->
                            scope.launch { withContext(Dispatchers.IO) { vm.downloadOne(n) } }
                        }
                    },
                    onDownloadVideo = { row ->
                        row.video?.let { v ->
                            scope.launch { withContext(Dispatchers.IO) { vm.downloadOne(v) } }
                        }
                    },
                    onDelete = { pair ->
                        // 合并对删除 = 该张 JPG+NEF 一并删（确认框标注总张数）
                        val targets = listOfNotNull(pair.jpg, pair.nef, pair.video)
                        if (targets.isNotEmpty()) {
                            scope.launch { withContext(Dispatchers.IO) { vm.requestDelete(targets) } }
                        }
                    }
                )
                }
            } else if (!mergeOn && previewIndex >= 0 && visible.isNotEmpty()) {
                Box(Modifier.fillMaxSize().drawWithContent {
                    previewLayer.record { this@drawWithContent.drawContent() }
                    drawLayer(previewLayer)
                }) {
                PreviewPager(
                    initialIndex = previewIndex,
                    rows = visible.toList(),
                    // 网格跟随预览：预览翻到哪，网格跟到哪（最小距离 + 动画）
                    onFollow = { handle ->
                        // 同上：折叠日期只贡献 1 个节头条目
                        val collapsed = vm.collapsedDates.value
                        var idx = 0
                        var found = false
                        var hdrIdx = 0          // 目标所在日期节的节头 item 索引
                        var secEnd = 0          // 该节照片条目的结束索引（不含）
                        for (sec in vm.visibleSections) {
                            if (found) break
                            val h = idx             // 本节节头的 item 索引
                            idx++                   // 跳过节头
                            val pos = sec.rows.indexOfFirst { it.handle == handle }
                            if (pos >= 0) {
                                if (sec.dateKey in collapsed) {
                                    idx = h
                                } else {
                                    idx += pos
                                    secEnd = h + 1 + sec.rows.size
                                }
                                hdrIdx = h
                                found = true
                            } else if (sec.dateKey !in collapsed) {
                                idx += sec.rows.size
                            }
                        }
                        if (found) {
                            val prev = lastFollowIdx[1]
                            lastFollowIdx[1] = idx
                            followGrid(
                                fileGridState, idx, hdrIdx, secEnd,
                                down = if (prev >= 0) idx > prev else null
                            )
                        }
                    },
                    onClose = { page ->
                        highlightPairKey = null
                        highlightHandle = visible.getOrNull(page)?.handle
                        highlightPulseArmed = true
                        previewIndex = -1
                    },
                    onDownload = { row ->
                        scope.launch { withContext(Dispatchers.IO) { vm.downloadOne(row) } }
                    },
                    onDelete = { row ->
                        scope.launch { withContext(Dispatchers.IO) { vm.requestDeleteOne(row) } }
                    }
                )
                }
            }
            // 筛选卡片（底部弹出，实时生效）
            if (showFilter) FilterSheet(onDismiss = { showFilter = false })
            // 机内删除确认框（VM 预检完成后弹出）：
            //   全部受保护 → 阻断式告知（无删除按钮，引导去机身取消保护）；
            //   部分受保护 → 正常确认 + 标注将被跳过的张数；
            //   无保护     → 正常确认。
            vm.deletePlan.value?.let { plan ->
                val allProt = plan.protectedCount > 0 && plan.protectedCount >= plan.total
                // 视频没有"张"的量词：选中的里面有视频就统一用"个文件"
                val hasVideo = plan.rows.any { it.isVideo }
                val unit = if (hasVideo) "个文件" else "张照片"
                val countUnit = if (hasVideo) "个" else "张"
                AlertDialog(
                    // 全屏 edge-to-edge 弹窗窗口：内容坐标与主窗口对齐，毛玻璃底材可精确回绘
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false
                    ),
                    modifier = glassBackdropModifier(
                        shape = MaterialTheme.shapes.extraLarge,
                        tint = UiSpec.glassTint(vm.darkModeOn),
                        border = UiSpec.glassBorder(vm.darkModeOn),
                        blur = UiSpec.GLASS_BLUR,
                        shadow = UiSpec.GLASS_SHADOW
                    ),
                    containerColor = Color.Transparent,
                    onDismissRequest = { vm.cancelDeletePlan() },
                    title = { Text(if (allProt) "无法删除" else "删除相机中的 ${plan.total} $unit？") },
                    text = {
                        Text(
                            buildString {
                                if (allProt) {
                                    append("所选 ").append(plan.total).append(" ").append(unit)
                                        .append("在相机中设了保护，相机拒绝删除。\n")
                                    append("请先在相机上取消保护（播放/菜单里的「保护」），再回本 App 删除。")
                                } else {
                                    append(unit).append("将从相机存储卡中永久删除，此操作不可恢复。\n")
                                    append("已下载到手机的副本不受影响。")
                                    if (plan.protectedCount > 0) {
                                        append("\n\n其中 ").append(plan.protectedCount).append(" ")
                                            .append(countUnit).append("在相机中设了保护，将被跳过。")
                                    }
                                    // 预检有预算上限（0x1008 每对象一次往返）：没轮到的按"未知"，
                                    // 删除时相机自己会用 0x200D 拒，结果框里如实汇总
                                    if (plan.unchecked > 0) {
                                        if (plan.protectedCount > 0) append("\n")
                                        else append("\n\n")
                                        if (plan.unchecked < plan.total) {
                                            append("另有 ").append(plan.unchecked).append(" ")
                                                .append(countUnit).append("未逐个预检，")
                                        }
                                        append("受保护的文件会由相机自动跳过。")
                                    }
                                }
                            }
                        )
                    },
                    confirmButton = {
                        if (allProt) {
                            TextButton(onClick = { vm.cancelDeletePlan() }) { Text("好") }
                        } else {
                            TextButton(onClick = {
                                scope.launch { withContext(Dispatchers.IO) { vm.confirmDelete() } }
                            }) { Text("删除", color = UiSpec.error(vm.darkModeOn)) }
                        }
                    },
                    dismissButton = if (allProt) null else {
                        { TextButton(onClick = { vm.cancelDeletePlan() }) { Text("取消") } }
                    }
                )
            }
            // 机内删除结果汇总（仅受保护/失败/中断时弹出；全部成功静默不弹）
            vm.deleteResult.value?.let { msg ->
                AlertDialog(
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false
                    ),
                    modifier = glassBackdropModifier(
                        shape = MaterialTheme.shapes.extraLarge,
                        tint = UiSpec.glassTint(vm.darkModeOn),
                        border = UiSpec.glassBorder(vm.darkModeOn),
                        blur = UiSpec.GLASS_BLUR,
                        shadow = UiSpec.GLASS_SHADOW
                    ),
                    containerColor = Color.Transparent,
                    onDismissRequest = { vm.dismissDeleteResult() },
                    title = { Text(vm.deleteResultTitle.value ?: "删除结果") },
                    text = { Text(msg) },
                    confirmButton = {
                        TextButton(onClick = { vm.dismissDeleteResult() }) { Text("好") }
                    }
                )
            }
            // 热点未开启提醒（本 App 主拓扑 = 相机连手机热点）
            if (hotspotHint) {
                AlertDialog(
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false
                    ),
                    modifier = glassBackdropModifier(
                        shape = MaterialTheme.shapes.extraLarge,
                        tint = UiSpec.glassTint(vm.darkModeOn),
                        border = UiSpec.glassBorder(vm.darkModeOn),
                        blur = UiSpec.GLASS_BLUR,
                        shadow = UiSpec.GLASS_SHADOW
                    ),
                    containerColor = Color.Transparent,
                    onDismissRequest = { hotspotHint = false },
                    title = { Text("手机热点未开启") },
                    text = {
                        Text(
                            "传输照片需要相机连接到手机热点。\n\n" +
                                "请先打开手机热点，然后在相机菜单中执行「连接至 PC（Wi-Fi）」并选择本热点，完成后返回点击「仍然连接」。\n\n" +
                                "如果相机已通过其他方式组网（如相机热点），可点击「仍然连接」继续。"
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            hotspotHint = false
                            openHotspotSettings()
                        }) { Text("打开热点设置") }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            hotspotHint = false
                            ensureLocalNetworkPermission {
                                scope.launch { withContext(Dispatchers.IO) { vm.connectionFlow() } }
                            }
                        }) { Text("仍然连接") }
                    }
                )
            }
            // 应用内升级弹窗：发现新版本 / 下载校验进度 / 安装授权引导 / 失败重试与导出
            val showWorkingUpdate = updateState is UpdateState.Working && !updateProgressHidden
            if (updateState is UpdateState.Available ||
                showWorkingUpdate ||
                updateState is UpdateState.NeedsPermission ||
                updateState is UpdateState.Failed
            ) {
                UpdateDialog(
                    state = updateState,
                    hasActiveTask = vm.downloads.activeCount > 0 || vm.movieRecording.value,
                    onInstall = { UpdateManager.install(it, this@MainActivity) },
                    onLater = { UpdateManager.dismiss() },
                    onSkip = { UpdateManager.skip() },
                    onCancel = { UpdateManager.cancelDownload() },
                    onHideProgress = { UpdateManager.hideProgress() },
                    onRetry = {
                        val manifest = (updateState as? UpdateState.Failed)?.manifest
                        if (manifest != null) UpdateManager.install(manifest, this@MainActivity)
                        else UpdateManager.check()
                    },
                    onManualInstall = { UpdateManager.installManually() },
                    onOpenPermission = {
                        updatePermissionLauncher.launch(ApkInstaller.permissionIntent(this@MainActivity))
                    },
                    onClose = { UpdateManager.dismiss() },
                )
            }
            // 设置：从左侧滑出的卡片式玻璃面板（蒙层点击关闭，主界面保持清晰，
            // 仅面板自身范围内透出主内容的模糊像）
            AnimatedVisibility(
                visible = showSettings,
                enter = fadeIn(tween(UiSpec.QUICK)),
                exit = fadeOut(tween(UiSpec.QUICK)),
                modifier = Modifier.matchParentSize()
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(UiSpec.MASK)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showSettings = false }
                )
            }
            AnimatedVisibility(
                visible = showSettings,
                enter = slideInHorizontally(tween(UiSpec.EMPHASIS)) { -it } + fadeIn(tween(UiSpec.QUICK)),
                exit = slideOutHorizontally(tween(UiSpec.EMPHASIS)) { -it } + fadeOut(tween(UiSpec.QUICK)),
                modifier = Modifier.matchParentSize()
            ) {
                Box(Modifier.fillMaxSize()) {
                    Surface(
                        Modifier
                            .then(glassBackdropModifier())
                            .align(Alignment.CenterStart)
                            .fillMaxHeight()
                            .fillMaxWidth(0.88f),
                        shape = RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp),
                        // 毛玻璃面板：半透明 surface 让模糊后的主界面透出
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.84f),
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
                        ),
                        shadowElevation = 8.dp
                    ) {
                        SettingsScreen(
                            prefs = prefs,
                            scroll = settingsScroll,
                            onBack = { showSettings = false },
                            onKeepScreenOnChanged = { applyKeepScreenOn(it) },
                            onPickDir = { dirPicker.launch(null) },
                            onPickPurgeDir = { purgeTreePicker.launch(null) }
                        )
                    }
                }
            }
            // 下载队列：从右侧滑出的卡片玻璃面板（样式同设置侧板）
            AnimatedVisibility(
                visible = showDownloads,
                enter = fadeIn(tween(UiSpec.QUICK)),
                exit = fadeOut(tween(UiSpec.QUICK)),
                modifier = Modifier.matchParentSize()
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(UiSpec.MASK)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showDownloads = false }
                )
            }
            AnimatedVisibility(
                visible = showDownloads,
                enter = slideInHorizontally(tween(UiSpec.EMPHASIS)) { it } + fadeIn(tween(UiSpec.QUICK)),
                exit = slideOutHorizontally(tween(UiSpec.EMPHASIS)) { it } + fadeOut(tween(UiSpec.QUICK)),
                modifier = Modifier.matchParentSize()
            ) {
                Box(Modifier.fillMaxSize()) {
                    Surface(
                        Modifier
                            .then(glassBackdropModifier())
                            .align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .fillMaxWidth(0.88f),
                        shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.84f),
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
                        ),
                        shadowElevation = 8.dp
                    ) {
                        DownloadsScreen(listState = downloadsListState, onBack = { showDownloads = false })
                    }
                }
            }
            // 删除成功气泡：底部深色小条（✓ 删除成功 N 张），滑入 1.6s 后滑出，替代成功结果弹窗。
            // 声明在根 Box 末尾 → z 序高于全屏预览，预览页单张删除同样可见。
            val okEv = vm.deleteOkEvent.value
            val okShow = remember { mutableStateOf(false) }
            // 气泡在根坐标系的布局位置（滑入/滑出用 graphicsLayer 位移，不影响布局位置）
            var bubblePos by remember { mutableStateOf(Offset.Zero) }
            LaunchedEffect(okEv?.first) {
                if (okEv != null) {
                    okShow.value = true
                    delay(1600)
                    okShow.value = false
                    vm.consumeDeleteOk()
                }
            }
            AnimatedVisibility(
                visible = okShow.value,
                enter = slideInVertically(tween(UiSpec.STANDARD)) { it } + fadeIn(tween(UiSpec.QUICK)),
                exit = slideOutVertically(tween(UiSpec.QUICK)) { it } + fadeOut(tween(UiSpec.QUICK)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 36.dp)
            ) {
                okEv?.let { ev ->
                    // 毛玻璃配色随明暗模式：深色压黑提亮边、浅色罩白压深边；
                    // 模糊底材 = bubbleGlass（主内容实时模糊回绘），API<31 自动退化为纯半透明
                    val dark = vm.darkModeOn
                    val glassTint = UiSpec.bubbleTint(dark)
                    val glassBorder = UiSpec.glassBorder(dark)
                    val fg = if (dark) Color.White else Color(0xFF1C1C1E)
                    Row(
                        Modifier
                            .shadow(8.dp, RoundedCornerShape(UiSpec.ROUND_LARGE))
                            .clip(RoundedCornerShape(UiSpec.ROUND_LARGE))
                            .onGloballyPositioned { bubblePos = it.positionInRoot() }
                            .drawBehind {
                                // 毛玻璃底材：主内容层按气泡位置反向平移录进 glassLayer
                                //（renderEffect 模糊挂在该层上），再回绘 —— 模糊仅限气泡区域
                                // record 画布不自动裁剪：clipRect 显式裁到气泡范围防溢出
                                glassLayer.record {
                                    clipRect(0f, 0f, size.width, size.height) {
                                        translate(-bubblePos.x, -bubblePos.y) {
                                            drawLayer(contentLayer)
                                        }
                                    }
                                }
                                drawLayer(glassLayer)
                            }
                            .background(glassTint)
                            .border(1.dp, glassBorder, RoundedCornerShape(UiSpec.ROUND_LARGE))
                            .padding(horizontal = 18.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            tint = UiSpec.accent(dark),
                            modifier = Modifier.size(UiSpec.ICON_STD)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "删除成功 ${ev.second} ${if (ev.third) "个文件" else "张"}",
                            color = fg,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            /* ---------- 遥控拍摄页（任务 6 / 2026-10-19 重排）：全屏取景 + 互斥悬浮面板 ---------- */
            if (showRemote) {
                RemoteScreen(vm = vm, contentLayer = contentLayer, glassLayer = glassLayer,
                    onBack = { vm.closeRemote() })
            }

            /* ---------- 实时帧率叠加（2026-10-23 用户要求）：2Hz 读 PerfTrace，不吃触摸 ---------- */
            FpsHud(vm, Modifier.align(Alignment.TopEnd))

            /* ---------- 拍照控制（任务 5）：悬浮快门球 + 长按参数面板 ---------- */
            if (vm.connPhase.value == "connected" && selCount == 0 && !showDownloads && !showSettings && !showRemote && !vm.storageMode.value) {
                if (vm.paramsPanelOpen.value) {
                    // 全屏点击捕获层：点空白收起参数面板
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { vm.paramsPanelOpen.value = false }
                    )
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(end = 16.dp, bottom = 108.dp)
                    ) { ShutterParamPanel(vm) }
                }
                if (!vm.shutterBallHidden.value) ShutterBallLayer(vm)
            }

            // 拍摄结果气泡（主页锚定）：遥控页打开时由遥控页取景区内的实例负责（不重复显示）
            if (!showRemote) {
                CaptureBubble(
                    vm, contentLayer, glassLayer,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 36.dp)
                )
            }
        }
    }

    /** 拍摄结果气泡（毛玻璃，样式与删除成功气泡一致；1.8s 自动消失）。
     *  主页锚定屏幕底部（快门球吸边不占中），遥控页锚定取景区内底部——
     *  同一份代码两处复用，captureEvent 消费幂等（只有组合中的实例生效）。 */
    @Composable
    internal fun MainActivity.CaptureBubble(
        vm: MainViewModel,
        contentLayer: androidx.compose.ui.graphics.layer.GraphicsLayer,
        glassLayer: androidx.compose.ui.graphics.layer.GraphicsLayer,
        modifier: Modifier = Modifier
    ) {
        val capEv = vm.captureEvent.value
        val capShow = remember { mutableStateOf(false) }
        var capPos by remember { mutableStateOf(Offset.Zero) }
        LaunchedEffect(capEv?.first) {
            if (capEv != null) {
                capShow.value = true
                delay(1800)
                capShow.value = false
                vm.consumeCapture()
            }
        }
        AnimatedVisibility(
            visible = capShow.value,
            enter = slideInVertically(tween(UiSpec.STANDARD)) { it } + fadeIn(tween(UiSpec.QUICK)),
            exit = slideOutVertically(tween(UiSpec.QUICK)) { it } + fadeOut(tween(UiSpec.QUICK)),
            modifier = modifier
        ) {
            capEv?.let { ev ->
                val dark = vm.darkModeOn
                val capTint = UiSpec.bubbleTint(dark)
                val capBorder = UiSpec.glassBorder(dark)
                val capFg = if (dark) Color.White else Color(0xFF1C1C1E)
                Row(
                    Modifier
                        .shadow(8.dp, RoundedCornerShape(UiSpec.ROUND_LARGE))
                        .clip(RoundedCornerShape(UiSpec.ROUND_LARGE))
                        .onGloballyPositioned { capPos = it.positionInRoot() }
                        .drawBehind {
                            glassLayer.record {
                                clipRect(0f, 0f, size.width, size.height) {
                                    translate(-capPos.x, -capPos.y) {
                                        drawLayer(contentLayer)
                                    }
                                }
                            }
                            drawLayer(glassLayer)   // 模糊像必须画出（record 只录制不上屏）
                        }
                        .background(capTint)
                        .border(1.dp, capBorder, RoundedCornerShape(UiSpec.ROUND_LARGE))
                        .padding(horizontal = 18.dp, vertical = 11.dp)
                ) {
                    Text(ev.second, color = capFg, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    /** 悬浮快门球层（任务 6 体验优化）：可拖动吸边（位置持久化）、球上方 AF/直拍
     *  模式胶囊、首次长按提示气泡。拖动超过 UiSpec.BALL_SLOP 才算拖动（保存位置 +
     *  吸边），否则视为点击/长按（拍照/展开面板）。 */
    @Composable
    private fun ShutterBallLayer(vm: MainViewModel) {
        var hostSize by remember { mutableStateOf(IntSize.Zero) }
        val density = LocalDensity.current
        val ballPx = with(density) { UiSpec.SHUTTER_BALL.roundToPx() }
        val edgePx = with(density) { UiSpec.BALL_EDGE.roundToPx() }
        var off by remember { mutableStateOf<IntOffset?>(null) }     // null = 按持久化位置初始化
        var dragging by remember { mutableStateOf(false) }
        var moved by remember { mutableStateOf(false) }              // 本次手势是否超过 slop
        var dragDist by remember { mutableStateOf(0f) }              // 手势累计位移（slop 按总量判）
        // 吸边动画：松手后球从当前位置滑向目标边（x/y 并行 tween；拖动期间动画被取消）
        val scope = rememberCoroutineScope()
        val snapX = remember { Animatable(0f) }
        val snapY = remember { Animatable(0f) }
        var snapping by remember { mutableStateOf(false) }
        var snapJob by remember { mutableStateOf<Job?>(null) }

        Box(Modifier.fillMaxSize().onSizeChanged { hostSize = it }) {
            val size = hostSize
            if (size == IntSize.Zero) return@Box
            val ballH = ballPx + with(density) { 30.dp.roundToPx() } // 含模式胶囊高度
            val yMax = size.height - ballPx - edgePx
            val cur = off ?: IntOffset(
                if (vm.ballSide == 0) edgePx else size.width - ballPx - edgePx,
                ((yMax - edgePx) * vm.ballYFrac).toInt().coerceIn(edgePx, yMax)
            )
            val display = if (snapping) {
                IntOffset(snapX.value.roundToInt(), snapY.value.roundToInt())
            } else cur
            // 首次长按提示（显示 3.5s 一次，已示不再出）
            if (!vm.ballHintShown.value) LaunchedEffect(Unit) {
                delay(800)
                delay(2700)
                vm.markBallHintShown()
            }
            Column(Modifier.offset { display }) {
                // AF/直拍模式胶囊（随球拖动；与遥控页底条模式同状态）
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 4.dp)
                        .shadow(4.dp, RoundedCornerShape(12.dp))
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (vm.shootAf.value) Color.White.copy(alpha = 0.85f) else UiSpec.accent(vm.darkModeOn))
                        .clickable { vm.shootAf.value = !vm.shootAf.value }
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(
                        if (vm.shootAf.value) "AF" else "直拍",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (vm.shootAf.value) Color(0xFF1C1C1E) else Color.White
                    )
                }
                ShutterBall(
                    vm,
                    onDrag = { dx, dy ->
                        // ⚠️ 位置必须读 off state（pointerInput(Unit) 的回调闭包捕获的
                        // cur 是首次组合的旧值——按 cur 算 = 每帧从旧位加单帧位移，球不动）
                        // 吸边动画途中被抓住：先定格在当前动画位置，再转拖动跟手
                        if (snapping) {
                            snapJob?.cancel()
                            off = IntOffset(snapX.value.roundToInt(), snapY.value.roundToInt())
                            snapping = false
                        }
                        dragDist += abs(dx) + abs(dy)
                        moved = dragDist > with(density) { UiSpec.BALL_SLOP.roundToPx() }
                        dragging = moved
                        val o = off ?: cur
                        val nx = (o.x + dx).roundToInt().coerceIn(edgePx, size.width - ballPx - edgePx)
                        val ny = (o.y + dy).roundToInt().coerceIn(edgePx, yMax)
                        off = IntOffset(nx, ny)
                    },
                    onDragEnd = {
                        if (moved) {
                            val o = off
                            if (o != null) {
                                val side = if (o.x < size.width / 2) 0 else 1
                                val nx = if (side == 0) edgePx else size.width - ballPx - edgePx
                                val target = IntOffset(nx, o.y)
                                snapJob = scope.launch {
                                    snapping = true
                                    snapX.snapTo(o.x.toFloat())
                                    snapY.snapTo(o.y.toFloat())
                                    coroutineScope {
                                        launch { snapX.animateTo(target.x.toFloat(), tween(UiSpec.BALL_SNAP)) }
                                        launch { snapY.animateTo(target.y.toFloat(), tween(UiSpec.BALL_SNAP)) }
                                    }
                                    snapping = false
                                    off = target
                                }
                                vm.saveBallPos(side, o.y.toFloat() / yMax)
                            }
                        }
                        dragging = false; moved = false; dragDist = 0f
                    }
                )
            }
            // 首次提示气泡（球左侧）
            if (!vm.ballHintShown.value) {
                Surface(
                    Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 40.dp),
                    shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
                    color = UiSpec.bubbleTint(vm.darkModeOn)
                ) {
                    Text(
                        "长按快门球可调节拍摄参数\n拖动球可移动位置",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (vm.darkModeOn) Color.White else Color(0xFF1C1C1E),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                    )
                }
            }
        }
    }

    /** 悬浮快门球（任务 5，体验优化后）：拖动吸边 + 点击拍照 + 长按参数面板。拍摄中转圈。 */
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun ShutterBall(
        vm: MainViewModel,
        onDrag: (Float, Float) -> Unit,
        onDragEnd: () -> Unit
    ) {
        Box(
            Modifier
                .size(UiSpec.SHUTTER_BALL)
                .shadow(10.dp, CircleShape)
                .clip(CircleShape)
                .background(UiSpec.accent(vm.darkModeOn))
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = { onDragEnd() },
                        onDragCancel = { onDragEnd() }
                    ) { change, amt ->
                        change.consume()
                        onDrag(amt.x, amt.y)
                    }
                }
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { vm.capturePhoto() },
                    onLongClick = {
                        vm.paramsPanelOpen.value = true
                        vm.refreshCamParams()
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (vm.shutterBusy.value) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(UiSpec.ICON_STD)
                )
            } else {
                Canvas(Modifier.size(34.dp)) {
                    val r = size.minDimension / 2f
                    drawCircle(Color.White, radius = r * 0.88f, style = Stroke(3.dp.toPx()))
                    drawCircle(Color.White, radius = r * 0.32f)
                }
            }
        }
    }

    /** 拍摄参数面板：三行步进（ISO/光圈/快门）。打开时拉一次真值，之后靠**事件驱动**
     *  （0x4006 → 白名单回读）跟随机身转盘；原来 2s 轮询是纯重复读，已去掉。
     *  保留 10s 兜底：万一某类属性不推事件，面板也不至于一直停在旧值（主页无取景流，不卡帧）。 */
    @Composable
    private fun ShutterParamPanel(vm: MainViewModel) {
        val dark = vm.darkModeOn
        LaunchedEffect(Unit) {
            vm.refreshCamParams()
            while (true) {
                delay(10_000)
                vm.refreshCamParams()
            }
        }
        Surface(
            Modifier
                .width(UiSpec.PARAMS_PANEL_W)
                .then(
                    glassBackdropModifier(
                        shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
                        tint = UiSpec.glassTint(dark),
                        border = UiSpec.glassBorder(dark),
                        blur = UiSpec.GLASS_BLUR,
                        shadow = UiSpec.GLASS_SHADOW
                    )
                ),
            shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
            color = Color.Transparent
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "拍摄参数",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (dark) Color.White.copy(alpha = 0.65f) else Color.Black.copy(alpha = 0.55f)
                )
                when (vm.paramsSupported.value) {
                    null -> Text(
                        "参数读取中…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (dark) Color.White else Color(0xFF1C1C1E),
                        modifier = Modifier.padding(vertical = 18.dp)
                    )
                    false -> Text(
                        "当前连接通道不支持参数读写",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (dark) Color.White else Color(0xFF1C1C1E),
                        modifier = Modifier.padding(vertical = 18.dp)
                    )
                    else -> {
                        val pfg = if (dark) Color.White else Color(0xFF1C1C1E)
                        val pdim = if (dark) Color.White.copy(alpha = 0.5f) else Color.Black.copy(alpha = 0.45f)
                        val ro = vm.paramsReadOnly.value
                        // 摄影参数条：三大数字横排；按住拖动滚值 / 单击弹滚轮（松手/确认写挡）
                        ParamNumbersBar(vm, pfg, pdim, !ro)
                        // 提示行：步进失败原因 / Wi-Fi 只读说明
                        val hint = vm.paramHint.value
                            ?: if (ro) "Wi-Fi 连接下相机参数只读，请用 USB 连接调节" else null
                        if (hint != null) {
                            Text(
                                hint,
                                style = MaterialTheme.typography.labelSmall,
                                color = UiSpec.error(dark),
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    /** 按文件名在 MediaStore 查找并用系统相册打开 */
    internal fun openInGallery(name: String, type: String) {
        try {
            // 视频走 Video 集合（与 Files 同属 files 表，_ID 一致）：部分机型上 Files uri
            // 交给播放器取流会被拒，Video 集合的分类权限更稳
            val uri = if (isVideoType(type))
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Files.getContentUri("external_primary")
            contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                arrayOf(name),
                null
            )?.use { c ->
                if (!c.moveToFirst()) {
                    Toast.makeText(this, "本地文件未找到（可能已删除）", Toast.LENGTH_SHORT).show()
                    return
                }
                val viewUri = ContentUris.withAppendedId(uri, c.getLong(0))
                val mime = when {
                    type.equals("NEF", true) -> "image/x-nikon-nef"
                    type.equals("MOV", true) -> "video/quicktime"
                    type.equals("MP4", true) -> "video/mp4"
                    else -> "image/jpeg"
                }
                startActivity(
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(viewUri, mime)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                )
            }
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    /** 直达系统热点设置：先试 TetherSettings 页（多数机型可用），失败逐级退到系统面板 */
    private fun openHotspotSettings() {
        try {
            startActivity(
                Intent().setComponent(
                    android.content.ComponentName("com.android.settings", "com.android.settings.TetherSettings")
                )
            )
        } catch (e: Throwable) {
            try {
                startActivity(Intent(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
            } catch (e2: Throwable) {
                startActivity(Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS))
            }
        }
    }

    /** 顶栏下载队列按钮（独立函数：缩小 MainScreen 巨型方法体，规避 d8 超大方法 dex 优化 bug）。
     *  无任务=下载图标；有任务=数字直接替换图标（同款 34dp 方框圆角，青绿底白字，99+ 封顶）。 */
    @Composable
    private fun TopBarDownloadButton(onClick: () -> Unit) {
        val active = vm.activeDownloadCount
        Box(
            Modifier
                .size(UiSpec.TOPBAR_BTN)
                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                .background(
                    if (active > 0)
                        UiSpec.accentDeep(vm.darkModeOn)
                    else MaterialTheme.colorScheme.surfaceVariant
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            if (active > 0) {
                RollingText(
                    if (active > 99) "99+" else "$active",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
            } else {
                DownloadIcon(MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    /** 类型小徽章（合并开关内）：JPG 青 / NEF 紫 = 队列行类型徽章同色，白字缩写 */
    @Composable
    private fun TypeBadge(text: String, color: Color, modifier: Modifier = Modifier) {
        Surface(shape = RoundedCornerShape(4.dp), color = color, modifier = modifier) {
            Text(
                text,
                Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                color = Color.White,
                style = TextStyle(
                    fontSize = UiSpec.TYPE_BADGE_FONT,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 8.sp,
                    // 徽章绕过 Typography 自建样式，等宽数字得显式带（见 Type.kt 说明）
                    fontFeatureSettings = TNUM
                )
            )
        }
    }

    /** 连接状态/错误信息卡片：双卡下方统一承载——连接中显示探测/扫描进度（带转圈），
     *  断开时显示失败原因/取消提示/失联信息。出现 = 淡入+向下展开；消失 = 淡出收起。
     *  U 盘 / 读卡器的读取中、选错卷、断开也走这一张（`onClick` 用于断开时点回主页）。 */
    @Composable
    private fun ConnInfoCard(
        text: String,
        loading: Boolean = false,
        secondary: String? = null,
        onClick: (() -> Unit)? = null
    ) {
        AnimatedVisibility(
            visible = text.isNotEmpty() || secondary != null,
            enter = fadeIn(tween(UiSpec.STANDARD)) + expandVertically(expandFrom = Alignment.Top),
            exit = fadeOut(tween(UiSpec.QUICK)) + shrinkVertically(shrinkTowards = Alignment.Top)
        ) {
            Column {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(UiSpec.ROUND_SMALL),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f),
                    modifier = Modifier.fillMaxWidth().then(
                        if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
                    )
                ) {
                    // 高度锁定 48dp（容两行）：转圈/文字都在其中居中，连接中↔断开切换卡片位置恒定
                    Row(
                        Modifier.fillMaxWidth().height(UiSpec.CONN_INFO_H).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (loading) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        if (secondary == null) {
                            Text(
                                text,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (loading) MaterialTheme.colorScheme.onSurfaceVariant
                                else UiSpec.error(vm.darkModeOn),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            // 主行=断联原因（红）/连接进度；副行=自动重连倒计时与阶段（琥珀）。
                            // 2026-10-23 用户：「现在是后台静默重连」→ 把倒计时摆到卡片上。
                            Column(
                                Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Text(
                                    text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (loading) MaterialTheme.colorScheme.onSurfaceVariant
                                    else UiSpec.error(vm.darkModeOn),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    secondary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiSpec.amber(vm.darkModeOn),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** 毛玻璃面修饰（设置/下载侧板、FilterSheet、各弹窗共用）：在本面自身范围内
     *  回绘主内容离屏层的模糊像 —— 背景保持清晰，只有透过玻璃面才是模糊的
     *  （与删除成功气泡同款手法）。挂到玻璃面根 modifier 的最外层；
     *  API<31 无模糊，仅剩调用方自己的半透明底。
     *  ⚠️ record 的画布不会自动裁剪到图层尺寸，必须 clipRect 显式裁到本面范围，
     *  否则主内容会溢出到玻璃面之外（边缘外的模糊竖条/半屏模糊就是这么来的）。
     *  shape：玻璃面有圆角轮廓时传入（如弹窗的 extraLarge）——底材按轮廓裁剪，
     *  否则方形底材会从圆角外露出一角模糊。
     *  tint：毛玻璃着色（在模糊像上叠加一层半透明 surface 色，统一明暗观感）。
     *  位置换算：玻璃面可能被 graphicsLayer 动画（侧板滑入）或放在独立窗口
     *  （弹窗/底部弹层）—— positionInRoot 前者不含 graphicsLayer 位移、后者是
     *  窗口内相对坐标，都不能直接用。统一换算成屏幕坐标：
     *    主窗口内 → 根 Box 的 localPositionOf（含 graphicsLayer）；
     *    独立窗口 → positionInRoot + 本窗口 decorView 的屏幕位置。
     *  并用每帧循环持续重算（ drawBehind 只在读到的状态变化时才重绘）。 */
    internal fun glassBackdropModifier(
        shape: Shape? = null,
        tint: Color? = null,
        border: Color? = null,
        blur: Float = UiSpec.GLASS_BLUR,
        shadow: Dp? = null
    ): Modifier =
        Modifier.composed {
        // ⚠️ 必须 composed：LocalView 要在「modifier 被应用处的组合」里读——
        // AlertDialog 的 modifier 参数在主窗口组合求值，直接读 LocalView 拿到的是
        // 主窗口 view，窗口判断恒走主窗分支 → localPositionOf 跨层级抛 "not part
        // of the same hierarchy" → fallback positionInRoot 只是弹窗窗口内坐标（小
        // 值）→ 玻璃透出 src 顶部（顶栏/置顶栏）而非正后方内容。composed 后在弹窗
        // 组合里求值，LocalView 才是弹窗自己的 view（FilterSheet 在 content lambda
        // 里调用所以一直正确）。主窗口玻璃面应用处即主组合，行为不变。
        val glass = rememberGraphicsLayer()
        if (Build.VERSION.SDK_INT >= 31) {
            glass.renderEffect = BlurEffect(blur, blur, TileMode.Clamp)
        }
        val view = LocalView.current
        val coords = remember { mutableStateOf<LayoutCoordinates?>(null) }
        val pos = remember { mutableStateOf(Offset.Zero) }
        LaunchedEffect(view) {
            while (true) {
                withFrameNanos { }
                val c = coords.value ?: continue
                pos.value = glassPosOnScreen(view, c)
            }
        }
        Modifier
            .then(
                if (shadow != null && shape != null) {
                    Modifier.shadow(shadow, shape, clip = false)
                } else Modifier
            )
            .onGloballyPositioned {
                coords.value = it
                pos.value = glassPosOnScreen(view, it)
            }
            .drawBehind {
                val src = glassSource ?: return@drawBehind
                val outline = shape?.createOutline(size, layoutDirection, this)
                // ⚠️ record 必须显式传 Density：无参 record 走 DrawScope companion 扩展，
                // 会把 drawBehind 的 DrawScope 本身当作 Density 传给 layer——块内一旦
                // 访问 density（shape.createOutline 的 dp→px 换算就会），CanvasDrawScope
                // .getDensity 调自身无限递归 → StackOverflowError（弹窗即闪退的根因）。
                // 旧版块内只有 clipRect/translate/drawLayer（纯 float 参数）从不碰
                // density 才侥幸没炸。显式传干净 Density 后块内环境与 drawBehind 一致。
                glass.record(
                    Density(density, fontScale),
                    layoutDirection,
                    size.toIntSize()
                ) {
                    clipOutline(outline) {
                        translate(-pos.value.x, -pos.value.y) {
                            drawLayer(src)
                            // 预览打开时叠预览录制层（预览在主 Column 外，不叠的话
                            // 玻璃透出的是网格而非弹窗正后方的预览内容）
                            glassSourcePreview?.let { drawLayer(it) }
                        }
                    }
                }
                clipOutline(outline) {
                    // 模糊像：record 录好的离屏层（挂 blur renderEffect），必须画出来——
                    // 镜像栈回退时曾把本行连带删掉，玻璃只剩 tint 薄纱、透出锐利背景
                    drawLayer(glass)
                    // tint 必须与模糊像同受轮廓裁剪：裸 drawRect 是方形，
                    // 会在弹窗四角轮廓外突出着色块，视觉上"圆角变方角"
                    tint?.let { drawRect(it) }
                }
                // 轮廓描边：沿玻璃面边缘一圈，画在裁剪之外（描边本身贴边）
                if (border != null && outline != null) {
                    drawOutline(outline, border, style = Stroke(1.dp.toPx()))
                }
            }
        }

    /** 毛玻璃底材的裁剪：有轮廓（圆角等）按轮廓裁，无则按矩形边界裁 */
    private fun DrawScope.clipOutline(outline: Outline?, block: DrawScope.() -> Unit) {
        if (outline == null) {
            clipRect(0f, 0f, size.width, size.height, block = block)
        } else {
            clipPath(Path().apply { addOutline(outline) }, block = block)
        }
    }

    /** 玻璃面节点在屏幕坐标系中的位置（与 contentLayer 录制坐标系对齐） */
    private fun glassPosOnScreen(view: android.view.View, c: LayoutCoordinates): Offset {
        val root = glassRootCoords
        return if (mainWindowDecor(view) && root != null) {
            try { root.localPositionOf(c, Offset.Zero) } catch (_: Throwable) {
                // 跨窗口层级兜底（理论上 composed 修正后不会走到）
                c.positionInRoot()
            }
        } else {
            // 独立窗口（弹窗/底部弹层）：窗口内相对坐标 + 窗口在屏幕上的位置
            val loc = IntArray(2)
            view.rootView.getLocationOnScreen(loc)
            c.positionInRoot() + Offset(loc[0].toFloat(), loc[1].toFloat())
        }
    }

    /** 该 view 是否属于主窗口（弹窗/底部弹层有自己的 decorView） */
    private fun mainWindowDecor(view: android.view.View): Boolean =
        view.rootView === glassMainDecor

    /** 数字滚动文本：内容变化时旧值上滑淡出、新值自下滑入（队列计数、顶栏角标等微交互） */
    @Composable
    internal fun RollingText(
        text: String,
        modifier: Modifier = Modifier,
        color: Color = Color.Unspecified,
        style: TextStyle = MaterialTheme.typography.labelSmall
    ) {
        AnimatedContent(
            targetState = text,
            transitionSpec = {
                (slideInVertically(tween(UiSpec.QUICK)) { it } + fadeIn(tween(UiSpec.QUICK))) togetherWith
                    (slideOutVertically(tween(UiSpec.QUICK)) { -it } + fadeOut(tween(UiSpec.QUICK)))
            },
            modifier = modifier,
            label = "rollingNum"
        ) { t ->
            Text(t, color = color, style = style, maxLines = 1)
        }
    }

}
/** 网格条目增删动画（2026-10-23 恢复）：
 *  - 删除 → `fadeOutSpec` 淡出
 *  - 其余条目重排 → `placementSpec` 弹簧
 *  - 新增 → `fadeInSpec` 淡入，但**只对 [fadeIn] 为 true 的条目**（即最近新增的 key）
 *
 *  为什么淡入要按 key 控制：`animateItem` 的 fadeIn 对"滚动进入视口"的旧条目同样生效，
 *  快滑/滚动条跳转时整屏新露出的格子一起淡入 → 看起来是白屏闪一下（用户 2026-10-23 反馈）。
 *  用「最近新增 key 集合」把它限制在真正新增的条目上，两个需求就能同时满足。
 *
 *  `--ez dbg_noanim true` 仍可整体退化，用于单独量它的每帧成本。 */
private fun androidx.compose.foundation.lazy.grid.LazyGridItemScope.gridItemAnim(
    on: Boolean,
    fadeIn: Boolean
): Modifier =
    if (!on) Modifier else Modifier.animateItem(
        fadeInSpec = if (fadeIn) tween(UiSpec.GRID_ITEM_FADE_IN) else null,
        placementSpec = spring(
            dampingRatio = UiSpec.GRID_ITEM_DAMPING,
            stiffness = Spring.StiffnessMediumLow
        ),
        fadeOutSpec = tween(UiSpec.GRID_ITEM_FADE_OUT)
    )

/** 追踪"最近新增"的 key（700ms 窗口）。新增的条目在这段时间内播淡入，其余一律不播。 */
@Composable
private fun rememberRecentKeys(keys: List<String>): Set<String> {
    val seen = remember { HashSet<String>() }
    var recent by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(keys.size, keys.firstOrNull(), keys.lastOrNull()) {
        val added = keys.filter { it !in seen }
        if (added.isEmpty()) return@LaunchedEffect
        seen.addAll(added)
        recent = recent + added
        delay(700)
        recent = recent - added.toSet()
    }
    return recent
}

/** 诊断用悬浮录制开关（2026-10-23）。
 *  `--ez dbgpanel true` 启动时出现，点一下开始记，再点一下停止并把结果打 logcat。
 *  只有播放/停止两种状态，UI 尽量小、尽量靠边，避免挡到网格与手势。 */
@Composable
private fun DbgRecordChip(modifier: Modifier = Modifier) {
    val armed = DbgPerf.armed.value
    val text = DbgPerf.liveText.value
    Row(
        modifier
            .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
            .background(if (armed) Color(0xE6D32F2F) else Color(0xCC000000))
            .clickable {
                if (armed) DbgPerf.stop() else DbgPerf.arm()
            }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (armed) "■ 停止" else "● 录制",
            color = Color.White,
            style = MaterialTheme.typography.labelMedium
        )
        if (text.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(text, color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}


/** 诊断：统计网格每帧被测量几次、耗时多少（`--ez dbgpanel` 时生效，否则是 this） */
private fun Modifier.dbgCountMeasure(): Modifier =
    if (!DbgPerf.available) this
    else this.layout { measurable, constraints ->
        val t0 = System.nanoTime()
        val placeable = measurable.measure(constraints)
        DbgPerf.measN++
        DbgPerf.measNs += System.nanoTime() - t0
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

/** 诊断：统计每帧收到多少条指针事件（只计数、不消费，不改变手势） */
private fun Modifier.dbgCountEvents(): Modifier =
    if (!DbgPerf.available) this
    else this.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                DbgPerf.evN++
            }
        }
    }


/** 置顶日期胶囊（2026-10-23 抽出）。
 *
 *  **为什么要单独一层**：它依赖 `layoutInfo` 才知道"当前是哪一节"，而 layoutInfo 每帧都变。
 *  如果把它和 LazyVerticalGrid 写在同一个作用域里，每次跨节都会让整段作用域重组，
 *  LazyGrid 的内容 lambda 随之重建 → 两千多项的条目表每帧重算（实测胶囊 598ms/22s，
 *  帧率卡在 55fps）。抽出来之后，滚动只重组这一个小组件。
 *
 *  [labels] / [starts] / [dateKeys] 都由调用方在数据变化时预算好，避免每次重组做 O(天数) 的循环。 */
@Composable
private fun MainActivity.PinnedDatePill(
    state: LazyGridState,
    starts: IntArray,
    dateKeys: List<String>,
    labels: List<String>,
    collapsedDates: Set<String>,
    countText: String,
    protCount: Int,
    onToggle: (String) -> Unit
) {
    val secIdx by remember(starts, dateKeys) {
        derivedStateOf {
            val firstIdx = state.layoutInfo.visibleItemsInfo.minOfOrNull { it.index }
                ?: return@derivedStateOf -1
            sectionIndexAt(starts, firstIdx)
        }
    }
    val i = secIdx
    val _pt0 = System.nanoTime()
    PinnedPillSlot(
        dateText = labels.getOrNull(i),
        countText = countText,
        protCount = protCount,
        collapsed = i >= 0 && dateKeys.getOrNull(i) in collapsedDates,
        onToggle = if (i >= 0) ({ dateKeys.getOrNull(i)?.let(onToggle) }) else null
    )
    DbgPerf.addPill(System.nanoTime() - _pt0)
}

/** 实时帧率叠加（2026-10-23 用户要求：**要实时帧数，不是 1000 样本平均**）。
 *  - 取 `PerfTrace.frameCounters()` 两次差值 ÷ 实际间隔 —— 0.5s 窗口的真实帧率，
 *    掉帧率同理（这段窗口内 慢帧数 / 总帧数），不受 `snapshot()` 的千帧平均拖累。
 *  - 纯展示层：没有 pointerInput，不吃触摸；开关关闭时直接 return（零组合开销）。 */
@Composable
private fun FpsHud(vm: MainViewModel, modifier: Modifier = Modifier) {
    if (!vm.showFps.value) return
    var fps by remember { mutableStateOf(0f) }
    var jank by remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) {
        var lastF = -1L
        var lastJ = 0L
        var lastT = 0L
        var loggedOnce = false
        while (true) {
            val c = PerfTrace.frameCounters()
            val now = android.os.SystemClock.elapsedRealtime()
            if (lastF < 0) {
                lastF = c[0]; lastJ = c[1]; lastT = now
            } else {
                val dt = (now - lastT).coerceAtLeast(1)
                val df = c[0] - lastF
                val dj = c[1] - lastJ
                fps = df * 1000f / dt
                jank = if (df > 0) dj * 100f / df else 0f
                lastF = c[0]; lastJ = c[1]; lastT = now
                if (!loggedOnce && df > 0) {
                    loggedOnce = true
                    AppLog.i("LOG", "帧率叠加 实测 %.0f fps（%.0fms 窗口 %d 帧）".format(fps, dt.toFloat(), df))
                }
            }
            delay(500)
        }
    }
    val hz = PerfTrace.hz
    val color = when {
        fps >= hz * 0.9f -> Color(0xFF34C759)
        fps >= hz * 0.7f -> Color(0xFFFF9500)
        else -> Color(0xFFFF3B30)
    }
    Box(
        modifier
            .statusBarsPadding()
            .padding(top = vm.topBarGapDp.value.dp + 44.dp, end = 8.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.60f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            "%d fps · %.0f%%".format(fps.toInt(), jank),
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold
        )
    }
}
