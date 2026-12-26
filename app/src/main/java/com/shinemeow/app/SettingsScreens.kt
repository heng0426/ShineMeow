package com.shinemeow.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.shinemeow.app.ui.theme.ShineMeowTheme
import com.shinemeow.app.ui.theme.TNUM
import com.shinemeow.app.update.ApkInstaller
import com.shinemeow.app.update.UpdateManager
import com.shinemeow.app.update.UpdateManifest
import com.shinemeow.app.update.UpdateState
import com.shinemeow.app.update.UpdateStore
import kotlinx.coroutines.Dispatchers
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


    @OptIn(ExperimentalLayoutApi::class)
    @Composable
internal fun MainActivity.SettingsScreen(
        prefs: android.content.SharedPreferences,
        // 滚动位置由调用方（MainActivity）持有：面板关闭会离开组合，内置 remember 会丢位置
        scroll: androidx.compose.foundation.ScrollState,
        onBack: () -> Unit,
        onKeepScreenOnChanged: (Boolean) -> Unit,
        onPickDir: () -> Unit,
        // 空目录清理授权（选一次相册根目录，SAF）
        onPickPurgeDir: () -> Unit
    ) {
        // 三个开关初值一次读完 SharedPreferences（原为三个独立 remember 各读一次）
        val initial = remember {
            Triple(
                prefs.getBoolean("set_keep_on", false),
                prefs.getBoolean("set_auto_connect", false),
                prefs.getBoolean("set_auto_preview", true)
            )
        }
        var keepOn by remember { mutableStateOf(initial.first) }
        var autoConnect by remember { mutableStateOf(initial.second) }
        var autoPreview by remember { mutableStateOf(initial.third) }
        var showCacheLimitDialog by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        // 缓存大小统计 = listFiles() + 逐个 length() 的目录遍历 —— 必须在 IO 线程。
        // 原实现在 LaunchedEffect 里直接调（主线程），撞在 320ms 滑入动画的首帧上
        // → 打开设置页偶现卡顿。改为后台算完再回来写状态。
        LaunchedEffect(Unit) {
            val bytes = withContext(Dispatchers.IO) { vm.computeThumbCacheBytes() }
            vm.thumbCacheBytes = bytes
            vm.refreshDownloadStats()   // 已下载统计（JPG/NEF/MP4/MOV 分类，内部自带线程）
        }

        // 顶部与主页顶栏同款公式（主页注释"顶栏高度只改这里"）：不算状态栏 inset、
        // 顶部固定 40dp —— 原 safeDrawingPadding+16dp 会比主页顶栏低状态栏差值几个 dp
        Column(
            Modifier.fillMaxSize()
                // 与主页/下载队列同款顶栏公式：safeDrawing.Top 自适应状态栏 + topBarGapDp 余量（设置·外观可调）
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(start = UiSpec.PAGE_PAD, end = UiSpec.PAGE_PAD, bottom = UiSpec.PAGE_PAD)
                .padding(top = vm.topBarGapDp.value.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 返回按钮：34dp 圆角色块容器，与顶栏按钮同款
                Box(
                    Modifier
                        .size(UiSpec.TOPBAR_BTN)
                        .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.ArrowBack,
                        contentDescription = "返回",
                        modifier = Modifier.size(UiSpec.ICON_STD),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(UiSpec.TOPBAR_BTN_GAP))
                Text("设置", style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll)
            ) {
            SettingsSection(title = "连接", icon = { SectionIcon("连接") }) {
                val (cm, cs) = if (connDetail.value.isNotEmpty()) vm.splitInfo(connDetail.value) else ("Nikon" to "?")
                val phase = connPhase.value
                val ch = connChannel.value                    // "usb" / "wifi" / ""
                // U 盘 / 读卡器是独立流程：这里同步它自己的状态，不借用相机 connPhase
                val storage = vm.storageMode.value
                val storageOff = vm.storageDisconnected.value
                val statusColor = when {
                    storage -> if (storageOff) UiSpec.error(vm.darkModeOn) else UiSpec.accent(vm.darkModeOn)
                    phase == "connected" -> UiSpec.accent(vm.darkModeOn)
                    phase == "connecting" -> UiSpec.amber(vm.darkModeOn)
                    else -> UiSpec.error(vm.darkModeOn)
                }
                // 两行结构（2026-10-24 用户要求）：第一行「通道 + 状态」，第二行机型/序列号。
                // 原来一行塞「已连接：型号 (序列号) · IP」，看不出走的 USB 还是 Wi-Fi（双通道是本 App 核心特性）
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(statusColor))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            when {
                                storage -> if (storageOff) "U 盘 / 读卡器已断开" else "U 盘 / 读卡器已连接"
                                phase == "connected" -> if (ch == "usb") "USB 已连接" else "Wi-Fi 已连接"
                                phase == "connecting" -> "正在连接相机…"
                                else -> "未连接"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = statusColor
                        )
                        Text(
                            when {
                                storage -> (vm.storageNote.value.ifEmpty { "存储卡" }) +
                                    " · ${vm.storageFileCount.value} 个文件"
                                phase == "connecting" -> "$cm · $cs"
                                phase == "connected" && ch != "usb" && connectedIp.value.isNotEmpty() ->
                                    "$cm · $cs · ${connectedIp.value}"
                                phase == "connected" -> "$cm · $cs"
                                else -> "插线自动连接，或点击下方扫描 Wi-Fi 相机"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                // 主按钮跟随状态（2026-10-24 用户要求）：一个位置顶三个用途，
                // 关键是「已连接」时能在设置页直接断开，不用退回主页顶栏。
                Button(
                    onClick = {
                        when {
                            storage -> vm.exitUsbStorage()
                            phase == "connected" -> scope.launch(Dispatchers.IO) { vm.disconnect() }
                            else -> ensureLocalNetworkPermission {
                                scope.launch {
                                    withContext(Dispatchers.IO) { vm.scanForCameras() }
                                }
                            }
                        }
                    },
                    enabled = storage || (phase != "connecting" && !scanning.value),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp)
                ) {
                    Text(
                        when {
                            storage -> "断开连接"
                            phase == "connected" -> "断开连接"
                            phase == "connecting" -> "连接中…"
                            scanning.value -> scanText.value
                            else -> "扫描相机"
                        }
                    )
                }
                for ((ip, info) in scanResults) {
                    val (model, serial) = vm.splitInfo(info)
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = !connecting) {
                                ensureLocalNetworkPermission {
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) { vm.connectToCamera(ip, info) }
                                        if (ok) {
                                            kotlinx.coroutines.delay(800)   // 显示 ✓ 已连接，随后自动返回主界面
                                            onBack()
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("$model ($serial)", style = MaterialTheme.typography.bodyLarge)
                            Text(ip, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (connected && ip == connectedIp.value)
                            Text("已连接 ✓", color = UiSpec.accent(vm.darkModeOn), style = MaterialTheme.typography.labelSmall)
                    }
                }
                // 相机专属设置项：U 盘模式隐藏，避免两套流程混在一起
                if (!storage) {
                    SettingsDivider()
                    SettingSwitch(
                        title = "未开热点提醒",
                        subtitle = "手机热点关闭时，在主页提示开启",
                        checked = vm.hotspotHintOn.value,
                        onChange = { vm.setHotspotHint(it) }
                    )
                    SettingsDivider()
                    SettingSwitch(
                        title = "启动时自动连接",
                        subtitle = "依次尝试 USB、U 盘和 Wi-Fi",
                        checked = autoConnect,
                        onChange = {
                            autoConnect = it
                            prefs.edit().putBoolean("set_auto_connect", it).apply()
                        }
                    )
                }
            }
            SettingsSection(title = "传输", icon = { SwapPressIcon(MaterialTheme.colorScheme.primary, Modifier.size(16.dp)) }) {
                SettingSwitch(
                    title = "跳过已下载文件",
                    subtitle = "批量下载时自动忽略已保存到手机的文件",
                    checked = vm.skipDownloadedOn,
                    onChange = { vm.setSkipDownloaded(it) }
                )
                SettingsDivider()
                SettingSwitch(
                    title = "自动加载缩略图",
                    subtitle = "连接后立即在后台读取照片缩略图",
                    checked = autoPreview,
                    onChange = {
                        autoPreview = it
                        prefs.edit().putBoolean("set_auto_preview", it).apply()
                    }
                )
                SettingsDivider()
                SettingSwitch(
                    title = "高清预览",
                    subtitle = "查看大图时加载相机内嵌高清图，每张约 1MB",
                    checked = vm.hiresOn,
                    onChange = { vm.setHiresPreview(it) }
                )
                SettingsDivider()
                SettingSwitch(
                    title = "保持屏幕常亮",
                    subtitle = "应用在前台时不自动息屏，防止传图中中断",
                    checked = keepOn,
                    onChange = {
                        keepOn = it
                        prefs.edit().putBoolean("set_keep_on", it).apply()
                        onKeepScreenOnChanged(it)
                    }
                )
                SettingsDivider()
                // 快速滚动条：开关承担"不显示"，展开后只选显示阈值（样式与分块加载一致）
                SettingSwitch(
                    title = "快速滚动条",
                    subtitle = "在网格右侧显示可拖动的日期滚动条",
                    checked = vm.scrollbarThreshold.value >= 0,
                    onChange = { vm.setScrollbarThreshold(if (it) 200 else -1) }
                )
                AnimatedVisibility(
                    visible = vm.scrollbarThreshold.value >= 0,
                    enter = fadeIn(tween(UiSpec.STANDARD)) + expandVertically(expandFrom = Alignment.Top),
                    exit = fadeOut(tween(UiSpec.QUICK)) + shrinkVertically(shrinkTowards = Alignment.Top)
                ) {
                    Column {
                        SettingsDivider()
                        ScrollbarThresholdPicker()
                    }
                }
            }
            // 拍摄（任务 5/6）：遥控拍摄 + 实时取景的行为开关。
            // U 盘模式整段隐藏（设置项也不留入口），相机模式原样保留。
            if (!vm.storageMode.value) {
                SettingsSection(title = "拍摄", icon = { RemoteIcon(MaterialTheme.colorScheme.primary, Modifier.size(16.dp)) }) {
                    SettingSwitch(
                        title = "拍后自动刷新",
                        subtitle = "遥控拍照后立即将新照片加入列表",
                        checked = vm.captureRefreshOn.value,
                        onChange = { vm.setCaptureRefresh(it) }
                    )
                    SettingsDivider()
                    SettingSwitch(
                        title = "拍摄结果提示",
                        subtitle = "拍照或录像后在底部弹出状态提示",
                        checked = vm.captureBubbleOn.value,
                        onChange = { vm.setCaptureBubble(it) }
                    )
                    SettingsDivider()
                    // 快门球默认关（2026-10-24 用户定）：首页无取景画面，盲拍价值低且挡缩略图。
                    // 设置项按「显示」正向表述，避免出现"关掉隐藏"这种双重否定
                    SettingSwitch(
                        title = "悬浮快门球",
                        subtitle = "主页悬浮拍照，长按调参数、拖动换位置",
                        checked = !vm.shutterBallHidden.value,
                        onChange = { vm.setShutterBallHidden(!it) }
                    )
                }
            }
            SettingsSection(title = "外观", icon = { SectionIcon("外观") }) {
                // 深浅色三选（2026-10-23 用户改自适应）：默认跟随系统，随手机深浅色实时切换
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "深色模式",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MainViewModel.THEME_MODE_LABELS.forEachIndexed { i, label ->
                            ChannelChip(label, selected = vm.themeMode == i) { vm.setAppearance(i) }
                        }
                    }
                }
                SettingsDivider()
                // 顶栏到状态栏余量：三页共用，按机型自由调整（本页即实时预览）
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("顶栏上边距", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "调整顶栏与状态栏的间距，0 为紧贴",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ActionPill("−") { vm.setTopBarGap(vm.topBarGapDp.value - 2) }
                    Text(
                        "${vm.topBarGapDp.value}dp",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                    ActionPill("+") { vm.setTopBarGap(vm.topBarGapDp.value + 2) }
                }
                SettingsDivider()
                // 配色主题：切即写 UiSpec.currentTheme，取色处自动重组 → 全 App 实时生效。
                // 色卡内三枚色点 = 该主题的主色 / USB 通道色 / JPG 徽章色（按当前深浅模式取）。
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("配色主题", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (k in ThemeKey.entries) {
                            ThemeChip(k, selected = vm.themeKey.value == k) { vm.setTheme(k) }
                        }
                    }
                }
            }
            SettingsSection(title = "存储", icon = { SectionIcon("存储") }) {
                SettingSwitch(
                    title = "按拍摄日期分文件夹",
                    subtitle = "如 2026-10-01，视频存至其中的 Video 目录",
                    checked = vm.dateFolderOn.value,
                    onChange = { vm.setDateFolder(it) }
                )
                SettingsDivider()
                // 按格式保存（2026-10-24 用户要求）：可与按日期叠加，视频不受影响（统一 Video）
                SettingSwitch(
                    title = "按文件格式分文件夹",
                    subtitle = "按 JPG、NEF 分类存放，可与按日期叠加",
                    checked = vm.formatFolderOn.value,
                    onChange = { vm.setFormatFolder(it) }
                )
                SettingsDivider()
                // 整理文件位置（2026-10-24 用户要求）：按上面两个开关搬已下载文件，只移动不复制
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("整理已下载文件", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "按当前分类规则重新归类，不修改文件名",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (vm.tidyState.value.isNotEmpty()) {
                            Text(
                                vm.tidyState.value,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    ActionPill("整理") { vm.tidyFiles() }
                }
                SettingsDivider()
                // 空目录清理授权（2026-10-24）：Android 不允许 App 删除"不是自己创建"的目录，
                // 系统也不把目录记录暴露给第三方 App → 只能走 SAF 授权一次
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("空目录清理权限", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            if (vm.purgeTreeUri.value == null)
                                "授权 Pictures 目录后，整理时可自动清理空文件夹"
                            else "已授权，整理时自动清理 ShineMeow 下的空文件夹",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ActionPill(if (vm.purgeTreeUri.value == null) "授权" else "重选") { onPickPurgeDir() }
                }
                SettingsDivider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("存储目录", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            vm.dirDisplay.value,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ActionPill("更改", onPickDir)
                    if (vm.customDirUri.value != null) {
                        ActionPill("恢复默认") { vm.setCustomDir(null) }
                    }
                }
                SettingsDivider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("已下载", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        val st = vm.dlPhotoStats.value
                        when {
                            st == null -> Text(
                                "统计中…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            st.totalCount == 0 -> Text(
                                "暂无已下载文件",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            else -> {
                                // 逐格式一行，数量为 0 的格式整行隐藏（2026-10-24 用户要求）
                                DlStatRow("JPG", UiSpec.JPG_BADGE, st.jpgCount, st.jpgBytes, "张")
                                DlStatRow("NEF", UiSpec.NEF_PURPLE, st.nefCount, st.nefBytes, "张")
                                DlStatRow("MP4", UiSpec.MOV_ORANGE, st.mp4Count, st.mp4Bytes, "个")
                                DlStatRow("MOV", UiSpec.MOV_ORANGE, st.movCount, st.movBytes, "个")
                                Text(
                                    "共 ${st.totalCount} 项 · ${humanSize(st.totalBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                    }
                    ActionPill("刷新") { vm.refreshDownloadStats() }
                }
                SettingsDivider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("缩略图缓存", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "当前 ${humanSize(vm.thumbCacheBytes)} · 上限 ${vm.thumbCacheLimitMb}MB",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ActionPill("上限") { showCacheLimitDialog = true }
                    ActionPill("清空") { vm.clearThumbCache() }
                }
                if (showCacheLimitDialog) {
                    AlertDialog(
                        onDismissRequest = { showCacheLimitDialog = false },
                        title = { Text("缩略图缓存上限") },
                        text = {
                            Column {
                                listOf(100, 200, 500, 1024).forEach { mb ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable {
                                                vm.setThumbCacheMb(mb)
                                                showCacheLimitDialog = false
                                            }
                                            .padding(vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RadioButton(
                                            selected = vm.thumbCacheLimitMb == mb,
                                            onClick = {
                                                vm.setThumbCacheMb(mb)
                                                showCacheLimitDialog = false
                                            }
                                        )
                                        Text("${mb}MB" + if (mb == 200) "（默认）" else "", style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            }
                        },
                        confirmButton = {}
                    )
                }
            }
            // 性能与诊断默认隐藏：连点「关于」里的版本号 6 次显示（2026-10-23 用户要求，防误触）
            if (vm.diagVisible.value) {
            SettingsSection(title = "性能与诊断", icon = { SectionIcon("性能") }) {
                // ── 日志 ──
                DiagGroupTitle("日志")
                // 「记录日志」总开关已删除（2026-10-24 用户要求：日志始终记录，不再可关）
                SettingSwitch(
                    title = "详细日志",
                    subtitle = "记录逐帧取景和逐块下载明细，日志文件会明显变大",
                    checked = vm.verboseLog.value,
                    onChange = { vm.setVerboseLog(it) }
                )
                SettingsDivider()
                // 日志导出（2026-10-23）：相机连着时手机没有 adb 通道，出问题只能靠现场日志。
                // 覆盖连接/设备识别/参数读写/异常/卡顿，导出 zip 里连带设备与环境快照。
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        "运行日志",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "保留最近 4 次会话，导出包附带设备与设置快照",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionPill("分享") { exportLogs() }
                        ActionPill("存到下载") { exportLogs(saveToDownloads = true) }
                    }
                }
                SettingsDivider()
                // ── 性能调优（原「传输」「拍摄」里的调优项，2026-10-23 全搬到这里） ──
                DiagGroupTitle("性能调优")
                SettingSwitch(
                    title = "分块加载列表",
                    subtitle = "滚动到底部时分批加载，减轻大量照片时的首屏卡顿",
                    checked = vm.chunkedLoad.value,
                    onChange = { vm.setChunkedLoad(it) }
                )
                SettingsDivider()
                SettingSwitch(
                    title = "USB 整文件读取",
                    subtitle = "单次读取完整文件以提速，失败时自动改用分段读取",
                    checked = vm.usbWholeTransfer.value,
                    onChange = { vm.setUsbWholeTransfer(it) }
                )
                SettingsDivider()
                // 保护状态自动扫描（0x1008）：默认关——886 个句柄会明显拖慢连接后的缩略图加载。
                // 关掉不影响删除安全：删除前仍会逐张预检，被拒后也会回写标记。
                SettingSwitch(
                    title = "USB 连接后扫描保护标记",
                    subtitle = "提前显示保护图标，会拖慢缩略图加载；关闭后删除前仍会检查",
                    checked = vm.protScanOn.value,
                    onChange = { vm.setProtScan(it) }
                )
                SettingsDivider()
                if (!vm.storageMode.value) {
                    SettingSwitch(
                        title = "取景省电模式",
                        subtitle = "降低实时取景帧率以减少发热与耗电",
                        checked = vm.lvEcoOn.value,
                        onChange = { vm.setLvEco(it) }
                    )
                    SettingsDivider()
                }
                // 滚动条分档粒度（2026-10-24 用户要求可调，实机测最优值）：50~1000、步进 50
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        "滚动条步进粒度",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "拖动快速滚动条时的单步跨度，范围 50~1000",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    SbStepRow(
                        "中段", vm.sbMidStep.value,
                        onMinus = { vm.setSbMidStep(vm.sbMidStep.value - 50) },
                        onPlus = { vm.setSbMidStep(vm.sbMidStep.value + 50) }
                    )
                    Spacer(Modifier.height(4.dp))
                    SbStepRow(
                        "快段", vm.sbFastStep.value,
                        onMinus = { vm.setSbFastStep(vm.sbFastStep.value - 50) },
                        onPlus = { vm.setSbFastStep(vm.sbFastStep.value + 50) }
                    )
                    Spacer(Modifier.height(8.dp))
                    ActionPill("恢复默认") { vm.resetSbSteps() }
                }
                SettingsDivider()
                // 角标的内边距与圆角已于 2026-10-24 定稿（UiSpec.GRID_BADGE_PAD / GRID_BADGE_ROUND），
                // 调参期的两个设置项已删除，不再暴露给用户。
                // ── 性能监测 ──
                DiagGroupTitle("性能监测")
                // 帧率显示（2026-10-24 用户要求：从"外观"移进性能诊断）。
                // 读数口径是**实时帧数差值**（每 0.5s），不是下面那个 1000 帧平均。
                SettingSwitch(
                    title = "实时帧率浮窗",
                    subtitle = "在屏幕右上角显示实时帧率与掉帧率",
                    checked = vm.showFps.value,
                    onChange = { vm.setShowFps(it) }
                )
                SettingsDivider()
                // 2Hz 轮询 PerfTrace（它刻意不持有任何 Compose 状态 —— 否则"采样"
                // 本身会引发每帧重组，把要测的东西测没了）
                var tick by remember { mutableStateOf(0) }
                LaunchedEffect(Unit) { while (true) { delay(500); tick++ } }
                val s = remember(tick) { PerfTrace.snapshot() }

                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        "帧率 ${"%.1f".format(s.fps)} fps · 掉帧 ${"%.1f".format(s.jankPct)}%",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "P50 ${"%.1f".format(s.p50Ms)}ms · P95 ${"%.1f".format(s.p95Ms)}ms · " +
                            "最长 ${"%.1f".format(s.maxMs)}ms · 样本 ${s.windowFrames}/累计 ${s.totalFrames}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionPill("重置采样") { PerfTrace.reset(); tick++ }
                    }
                }
                SettingsDivider()
                // 派生路径重算次数：优化前后对比的核心指标
                val recompute = remember(tick) {
                    listOf("filterPhotos#重算", "filterPairs#重算", "sections#重算", "pairSections#重算")
                        .map { it.removeSuffix("#重算") to PerfTrace.countOf("$it") }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        "列表重算计数",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        recompute.joinToString(" · ") { (k, v) -> "$k $v" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "滑动或勾选时保持稳定为正常，持续上涨说明缓存失效",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SettingsDivider()
                var verbose by remember { mutableStateOf(PerfTrace.verbose) }
                SettingSwitch(
                    title = "耗时打点日志",
                    subtitle = "将枚举和缩略图耗时写入日志，会影响流畅度",
                    checked = verbose,
                    onChange = { verbose = it; PerfTrace.verbose = it }
                )
                SettingsDivider()
                // 实验工具全是相机侧演练（含假拍摄/假取景），U 盘模式不留入口
                if (!vm.storageMode.value) {
                    // ── 实验工具 ──
                    DiagGroupTitle("实验工具")
                    SettingSwitch(
                        title = "离线演示模式",
                        subtitle = "无需连接相机，用模拟照片和取景体验完整流程",
                        checked = vm.demoMode.value,
                        onChange = { vm.setDemoMode(it) }
                    )
                    AnimatedVisibility(
                        visible = vm.demoMode.value,
                        enter = fadeIn(tween(UiSpec.STANDARD)) + expandVertically(expandFrom = Alignment.Top),
                        exit = fadeOut(tween(UiSpec.QUICK)) + shrinkVertically(shrinkTowards = Alignment.Top)
                    ) {
                        Column {
                            SettingsDivider()
                            DemoDownloadPanel()
                        }
                    }
                    SettingsDivider()
                }
                // R2 点按对焦标定入口：坐标映射异常时才需要打开（正常勿开）
                if (!vm.storageMode.value) {
                    SettingSwitch(
                        title = "点按对焦标定",
                        subtitle = "点按对焦偏移时开启，在对焦面板显示坐标微调",
                        checked = vm.afCalOn.value,
                        onChange = { vm.setAfCalOn(it) }
                    )
                    SettingsDivider()
                }
                // 收尾：把诊断收起来（下次想再进仍要连点版本号 6 次）
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "隐藏性能与诊断",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ActionPill("隐藏") { vm.setDiagVisible(false) }
                }
            }
            }
            SettingsSection(title = "关于", icon = { SectionIcon("关于") }) {
                Text(
                    "拾影喵 · 尼康相机伴侣\n" +
                        "支持 USB、Wi-Fi 直连与 U 盘/读卡器读图" +
                        // U 盘模式全用文件本名，这句相机侧说明不适用
                        (if (vm.storageMode.value) ""
                        else "\n部分配对模式下相机不提供原始文件名，将按拍摄时间命名"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
                SettingsDivider()
                // 版本行 = 隐藏入口：**连续点 6 次显示「性能与诊断」**（2026-10-23 用户要求）。
                // 平时不露任何提示；点到第 3 次才开始提示剩余次数（同 MIUI 版本号的手法）。
                val ctx = LocalContext.current
                var taps by remember { mutableStateOf(0) }
                var lastTapAt by remember { mutableStateOf(0L) }
                val appVer = remember {
                    runCatching {
                        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                        "${pi.versionName} (${pi.longVersionCode})"
                    }.getOrDefault("")
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            val now = System.currentTimeMillis()
                            taps = if (now - lastTapAt > 1500L) 1 else taps + 1
                            lastTapAt = now
                            if (!vm.diagVisible.value) {
                                if (taps >= 6) {
                                    taps = 0
                                    vm.setDiagVisible(true)
                                    showToast("已开启性能与诊断")
                                } else if (taps >= 3) {
                                    showToast("再点 ${6 - taps} 次开启性能与诊断")
                                }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "版本",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        appVer,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SettingsDivider()
                // 应用内检查更新：独立于「版本」行，不干扰上方连点 6 次展开诊断的彩蛋
                val updateState by UpdateManager.state.collectAsState()
                val knownUpdate by UpdateManager.known.collectAsState()
                val updateManualReady by UpdateManager.manualReady.collectAsState()
                val currentVerCode = remember { ApkInstaller.currentVersionCode(ctx) }
                val pendingUpdate = knownUpdate?.takeIf { it.versionCode > currentVerCode }
                val updateBusy = updateState is UpdateState.Checking || updateState is UpdateState.Working
                val lastCheckAt = remember(updateState) { UpdateStore.lastCheckAt(ctx) }
                var autoCheckOn by remember { mutableStateOf(UpdateStore.autoCheckEnabled(ctx)) }
                val accent = UiSpec.accent(vm.darkModeOn)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if (updateBusy) Modifier else Modifier.clickable { UpdateManager.check() })
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_ACTION_GAP),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_ACTION_GAP)
                        ) {
                            Text(
                                "软件更新",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (pendingUpdate != null) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                        .background(accent.copy(alpha = UiSpec.PILL_TINT))
                                        .padding(
                                            horizontal = UiSpec.UPDATE_TAG_HPAD,
                                            vertical = UiSpec.UPDATE_TAG_VPAD
                                        )
                                ) {
                                    Text(
                                        "新版本 ${pendingUpdate.versionName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accent
                                    )
                                }
                            }
                        }
                        val checkFailed = updateState is UpdateState.Failed &&
                            (updateState as UpdateState.Failed).manifest == null
                        Text(
                            updateStatusSummary(updateState, pendingUpdate, lastCheckAt),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (checkFailed) UiSpec.error(vm.darkModeOn)
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    when {
                        updateState is UpdateState.Working && (updateState as UpdateState.Working).canCancel -> {
                            ActionPill("查看进度") { UpdateManager.showProgress() }
                        }
                        updateState is UpdateState.Working -> {
                            ActionPill("处理中") { }
                        }
                        updateState is UpdateState.ReadyToInstall -> {
                            ActionPill("立即安装") {
                                UpdateManager.install((updateState as UpdateState.ReadyToInstall).manifest, ctx)
                            }
                        }
                        pendingUpdate != null && !updateBusy -> {
                            ActionPill("更新") { UpdateManager.openAvailable(pendingUpdate) }
                        }
                        else -> {
                            ActionPill(if (updateState is UpdateState.Checking) "检查中" else "检查更新") {
                                if (!updateBusy) UpdateManager.check()
                            }
                        }
                    }
                }
                if (pendingUpdate != null && updateManualReady && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    SettingsDivider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_ACTION_GAP),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "导出安装包",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "保存至「下载/ShineMeow」，可在文件管理中手动安装",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        ActionPill("导出") { UpdateManager.installManually() }
                    }
                }
                SettingsDivider()
                SettingSwitch(
                    title = "启动时自动检查更新",
                    subtitle = "每天最多检查一次，有新版本时仅提示，不自动下载",
                    checked = autoCheckOn,
                    onChange = {
                        autoCheckOn = it
                        UpdateStore.setAutoCheckEnabled(ctx, it)
                    }
                )
            }
            }
        }
    }

    private fun updateStatusSummary(
        state: UpdateState,
        pending: UpdateManifest?,
        lastCheckAt: Long,
    ): String {
        val last = if (lastCheckAt > 0L) {
            "上次检查 " + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(java.util.Date(lastCheckAt))
        } else {
            "尚未检查"
        }
        return when (state) {
            is UpdateState.Checking -> "正在检查更新…"
            is UpdateState.UpToDate -> "已是最新版本 · $last"
            is UpdateState.Incompatible -> "发现新版本 ${state.manifest.versionName}，需更高版本 Android"
            is UpdateState.Available -> "发现新版本 ${state.manifest.versionName}"
            is UpdateState.Working -> if (state.phase == "正在下载") "下载中 ${state.progress}%" else state.phase
            is UpdateState.NeedsPermission -> "等待授权「安装未知应用」"
            is UpdateState.ReadyToInstall -> "安装包已就绪，点击安装"
            is UpdateState.Installing -> "正在安装…"
            is UpdateState.Failed -> if (state.manifest == null) {
                state.message.ifBlank { "检查失败，点此重试" }
            } else {
                "更新未完成 · $last"
            }
            else -> if (pending != null) "发现新版本 ${pending.versionName} · $last" else last
        }
    }

    /** 设置分组：组标题（自绘小图标 + 文字）在外，内容包进圆角卡片 */
    @Composable
internal fun MainActivity.SettingsSection(
        title: String,
        icon: @Composable () -> Unit,
        content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
            ) {
                // 分组图标：28dp 圆角色块容器（主色 12% 底），与顶栏/连接卡同风格
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = UiSpec.PILL_TINT)),
                    contentAlignment = Alignment.Center
                ) { icon() }
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Column(content = content)
            }
        }
        Spacer(Modifier.height(18.dp))
    }

    /** 卡片内行分隔线（左右内缩） */
    @Composable
internal fun MainActivity.SettingsDivider() {
        HorizontalDivider(
            thickness = 0.8.dp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f),
            modifier = Modifier.padding(horizontal = 14.dp)
        )
    }

    /** 诊断分区内部的小分组标题（叠加显示 / 日志 / 性能取舍 / 性能数据 / 实验工具）。
     *  比 `SettingsSection` 轻一档：只是卡片里的一行小字，不占一个独立卡片。 */
    @Composable
internal fun MainActivity.DiagGroupTitle(text: String) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 2.dp)
        )
    }

    /** 一行「标签 —— 值 —— −/+」步进控件（滚动条分档粒度用；与「顶栏上边距」同款手感） */
    @Composable
internal fun MainActivity.SbStepRow(
        label: String,
        value: Int,
        onMinus: () -> Unit,
        onPlus: () -> Unit
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ActionPill("−", onMinus)
                Text(
                    "$value",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
                ActionPill("+", onPlus)
            }
        }
    }

    /** 分组小图标（16dp 自绘，与主界面漏斗/WiFi/下载同风格） */
    @Composable
internal fun MainActivity.SectionIcon(kind: String) {
        val color = MaterialTheme.colorScheme.primary
        Canvas(Modifier.size(16.dp)) {
            val w = size.width
            val h = size.height
            when (kind) {
                "连接" -> {
                    val style = Stroke(width = w * 0.11f, cap = StrokeCap.Round)
                    val cx = w / 2f
                    val cy = h * 0.74f
                    listOf(0.27f, 0.47f).forEach { r ->
                        drawArc(
                            color,
                            -135f, 90f, false,
                            topLeft = Offset(cx - w * r, cy - h * r),
                            size = Size(w * r * 2f, h * r * 2f),
                            style = style
                        )
                    }
                    drawCircle(color, radius = w * 0.10f, center = Offset(cx, cy))
                }
                "外观" -> {
                    // 月牙：外圆减去右上偏移圆（Path 布尔差集，真轮廓填充）。
                    // 旧实现用一枚表面色圆盖在主圆上"裁"月牙——卡片底色与
                    // surface 有出入时遮挡圆轮廓会露馅；差集结果与背景无关。
                    val outer = Path().apply {
                        addOval(Rect(w * 0.03f, h * 0.10f, w * 0.87f, h * 0.94f))
                    }
                    val inner = Path().apply {
                        addOval(Rect(w * 0.30f, h * 0.02f, w * 1.02f, h * 0.74f))
                    }
                    drawPath(Path.combine(PathOperation.Difference, outer, inner), color)
                }
                "存储" -> {
                    val folder = Path().apply {
                        moveTo(w * 0.06f, h * 0.2f)
                        lineTo(w * 0.38f, h * 0.2f)
                        lineTo(w * 0.46f, h * 0.32f)
                        lineTo(w * 0.94f, h * 0.32f)
                        lineTo(w * 0.94f, h * 0.8f)
                        lineTo(w * 0.06f, h * 0.8f)
                        close()
                    }
                    drawPath(folder, color)
                }
                "性能" -> {
                    // 三根柱状条（自绘）：帧时间分布
                    val style = Stroke(width = w * 0.14f, cap = StrokeCap.Round)
                    listOf(0.38f to 0.55f, 0.62f to 0.85f, 0.86f to 0.35f).forEach { (x, top) ->
                        drawLine(
                            color,
                            Offset(w * x, h * 0.92f),
                            Offset(w * x, h * (0.92f - top)),
                            strokeWidth = style.width,
                            cap = StrokeCap.Round
                        )
                    }
                    drawLine(
                        color,
                        Offset(w * 0.1f, h * 0.92f),
                        Offset(w * 0.95f, h * 0.92f),
                        strokeWidth = w * 0.08f,
                        cap = StrokeCap.Round
                    )
                }
                "关于" -> {
                    drawCircle(
                        color,
                        radius = w * 0.44f,
                        center = Offset(w / 2f, h / 2f),
                        style = Stroke(width = w * 0.1f, cap = StrokeCap.Round)
                    )
                    drawCircle(color, radius = w * 0.06f, center = Offset(w / 2f, h * 0.3f))
                    drawLine(
                        color,
                        start = Offset(w / 2f, h * 0.44f),
                        end = Offset(w / 2f, h * 0.7f),
                        strokeWidth = w * 0.11f,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }

    @Composable
internal fun MainActivity.SettingSwitch(title: String, subtitle: String = "", checked: Boolean, onChange: (Boolean) -> Unit) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_ACTION_GAP),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                // 开启 = 正常字色；关闭 = 灰字（快速扫出哪些功能在用）
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (checked) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }

    /** 快速滚动条显示阈值选择器（100/200/500/1000；"不显示"由上方开关承担，写入 set_scrollbar_threshold_v2） */
    @Composable
internal fun MainActivity.ScrollbarThresholdPicker() {
        val t = vm.scrollbarThreshold.value
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text("显示阈值", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "照片数达到设定值时显示滚动条",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChannelChip("100", selected = t == 100) { vm.setScrollbarThreshold(100) }
                ChannelChip("200", selected = t == 200) { vm.setScrollbarThreshold(200) }
                ChannelChip("500", selected = t == 500) { vm.setScrollbarThreshold(500) }
                ChannelChip("1000", selected = t == 1000) { vm.setScrollbarThreshold(1000) }
            }
        }
    }

    /** 演示模式的假下载面板：复刻两种真实回调粒度，用来压下载列表 */
    @Composable
internal fun MainActivity.DemoDownloadPanel() {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                "模拟照片数量",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "切换后立即重载演示列表，包含受保护样本",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(200, 886, 3000).forEach { n ->
                    ChannelChip("$n", selected = vm.demoCount.value == n) { vm.setDemoCount(n) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "模拟下载压测",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "64KB 模拟 USB 高频回调，1MB 模拟分段传输",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChannelChip("64KB", selected = vm.demoStepKb.value == 64) { vm.demoStepKb.value = 64 }
                ChannelChip("1MB", selected = vm.demoStepKb.value == 1024) { vm.demoStepKb.value = 1024 }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionPill("开始 20 个") { vm.startDemoDownloads(20) }
                if (vm.demoDownloadRunning.value) ActionPill("停止") { vm.stopDemoDownloads() }
            }
        }
    }

    /** 存储统计的类型小徽章：JPG 青 / RAW 紫（与队列行/合并开关的类型徽章同色系） */
    @Composable
    internal fun MainActivity.DlTypeBadge(text: String, color: Color) {
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = color,
            modifier = Modifier.padding(end = 4.dp)
        ) {
            Text(
                text,
                Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                color = Color.White,
                style = TextStyle(
                    fontSize = UiSpec.BADGE_FONT,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 9.sp,
                    // 徽章绕过 Typography 自建样式，等宽数字得显式带（见 Type.kt 说明）
                    fontFeatureSettings = TNUM
                )
            )
        }
    }

    /** 已下载明细的一行：格式徽章 +「N 张/个 · 大小」。
     *  数量为 0 时**整行不渲染**（2026-10-24 用户要求：不存在的格式隐藏该行）。 */
    @Composable
    internal fun MainActivity.DlStatRow(label: String, color: Color, count: Int, bytes: Long, unit: String) {
        if (count <= 0) return
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            DlTypeBadge(label, color)
            Text(
                "$count $unit · ${humanSize(bytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    /** 设置页动作胶囊：可点击文字统一包裹（描边胶囊，与 Wi-Fi 卡"扫描相机"同风格） */
    @Composable
internal fun MainActivity.ActionPill(text: String, onClick: () -> Unit) {
        Box(
            Modifier
                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.primary.copy(alpha = UiSpec.OUTLINE_ALPHA),
                    RoundedCornerShape(UiSpec.ROUND_SMALL)
                )
                .clickable(onClick = onClick)
                .padding(horizontal = UiSpec.ACTION_HPAD, vertical = UiSpec.ACTION_VPAD),
            contentAlignment = Alignment.Center
        ) {
            Text(text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
        }
    }

    /** 配色主题色卡：三枚色点（主色 / USB 通道 / JPG 徽章）+ 主题名；
     *  选中态 = 主色描边 + 主色淡底，未选中 = 中性描边。 */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    internal fun MainActivity.ThemeChip(key: ThemeKey, selected: Boolean, onClick: () -> Unit) {
        val t = UI_THEMES[key] ?: return
        val dark = vm.darkModeOn
        val main = if (dark) t.accentD else t.accentL
        val usb = if (dark) t.usbD else t.usbL
        Box(
            Modifier
                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                .background(if (selected) main.copy(alpha = 0.14f) else Color.Transparent)
                .border(
                    if (selected) 2.dp else 1.dp,
                    if (selected) main else MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(UiSpec.ROUND_SMALL)
                )
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ThemeColorDot(main)
                    ThemeColorDot(usb)
                    ThemeColorDot(t.jpg)
                }
                Text(
                    key.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) main else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }

    @Composable
    private fun ThemeColorDot(color: Color) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
    }

    @Composable
internal fun MainActivity.ChannelChip(text: String, selected: Boolean, onClick: () -> Unit) {
        Box(
            Modifier
                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                .then(
                    if (selected) Modifier.background(
                        UiSpec.accentDeep(vm.darkModeOn)
                    )
                    // 未选中：透明底 + 中性描边，保证在卡片底色上有清晰胶囊轮廓
                    else Modifier.border(
                        1.dp,
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        RoundedCornerShape(UiSpec.ROUND_SMALL)
                    )
                )
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text,
                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }