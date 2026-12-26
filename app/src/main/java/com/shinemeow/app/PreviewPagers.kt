package com.shinemeow.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.text.TextStyle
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.shinemeow.app.ui.theme.ShineMeowTheme
import kotlinx.coroutines.Dispatchers
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


internal class PreviewZoomState {
        var scale by mutableStateOf(1f)
        var offset by mutableStateOf(Offset.Zero)
        var container by mutableStateOf(IntSize.Zero)

        fun clampOffset() {
            val maxX = (scale - 1f) * container.width / 2f
            val maxY = (scale - 1f) * container.height / 2f
            offset = Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
        }

        /** 松手吸附回 1x */
        suspend fun settle() {
            val s0 = scale
            val o0 = offset
            val anim = Animatable(0f)
            anim.animateTo(1f, tween(UiSpec.QUICK)) {
                val t = value
                scale = s0 + (1f - s0) * t
                offset = Offset(o0.x * (1f - t), o0.y * (1f - t))
            }
            scale = 1f
            offset = Offset.Zero
        }

        /** 以 tapPoint 为锚点动画缩放到目标倍率（双击定位放大/还原） */
        suspend fun zoomTo(targetScale: Float, tapPoint: Offset) {
            val s0 = scale
            val o0 = offset
            val center = Offset(container.width / 2f, container.height / 2f)
            val targetOffset = (tapPoint - center) * (1f - targetScale / s0) + o0 * (targetScale / s0)
            val anim = Animatable(0f)
            anim.animateTo(1f, tween(UiSpec.STANDARD)) {
                val t = value
                scale = s0 + (targetScale - s0) * t
                offset = Offset(
                    o0.x + (targetOffset.x - o0.x) * t,
                    o0.y + (targetOffset.y - o0.y) * t
                )
            }
            scale = targetScale
            clampOffset()
        }
    }

    /** 预览缩放手势：1x 纯滑动不消费（翻页处理）；放大后/捏合时消费（归图片），松手 ≤1.2 吸附回 1x。
     *  单击回调用于沉浸模式切换（任何缩放状态均响应）。 */
internal fun Modifier.previewZoomGestures(
        zoom: PreviewZoomState,
        onTap: () -> Unit = {}
    ): Modifier = this
        .onSizeChanged { zoom.container = it }
        .pointerInput(zoom) {
            coroutineScope {
                launch {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { tapPoint ->
                            launch {
                                if (zoom.scale > 1.01f) zoom.settle() else zoom.zoomTo(2.5f, tapPoint)
                            }
                        }
                    )
                }
                launch {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var consuming = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.any { it.pressed }
                            if (!pressed) break
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            // 放大状态或出现捏合 → 手势归图片；1x 纯滑动不消费（让翻页处理）
                            if (zoom.scale > 1.01f || zoomChange != 1f) consuming = true
                            if (consuming) {
                                val newScale = (zoom.scale * zoomChange).coerceIn(1f, 5f)
                                val centroid = event.calculateCentroid(useCurrent = false)
                                val center = Offset(zoom.container.width / 2f, zoom.container.height / 2f)
                                val ratio = if (zoom.scale > 0f) newScale / zoom.scale else 1f
                                var newOffset = (centroid - center) * (1f - ratio) +
                                    zoom.offset * ratio + panChange
                                val maxX = (newScale - 1f) * zoom.container.width / 2f
                                val maxY = (newScale - 1f) * zoom.container.height / 2f
                                newOffset = Offset(
                                    newOffset.x.coerceIn(-maxX, maxX),
                                    newOffset.y.coerceIn(-maxY, maxY)
                                )
                                zoom.scale = newScale
                                zoom.offset = newOffset
                                event.changes.forEach { it.consume() }
                            }
                        }
                        if (zoom.scale in 1.01f..1.2f) launch { zoom.settle() }
                    }
                }
            }
        }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
internal fun MainActivity.PairPager(
        initialIndex: Int,
        rows: List<PairRow>,
        onClose: (Int) -> Unit,
        onFollow: (String) -> Unit,
        onDownloadJpg: (PairRow) -> Unit,
        onDownloadNef: (PairRow) -> Unit,
        onDownloadVideo: (PairRow) -> Unit,
        onDelete: (PairRow) -> Unit
    ) {
        val pagerState = rememberPagerState(initialPage = initialIndex) { rows.size }
        val currentOnClose by rememberUpdatedState(onClose)
        var closed by remember { mutableStateOf(false) }
        fun closeOnce(page: Int) {
            if (!closed) {
                closed = true
                currentOnClose(page)
            }
        }
        // 删除后列表缩短：当前页越界（删的是最后一张）→ 关闭预览；
        // 未越界时 currentPage 不变，Pager 自然落到下一张（删除后不停留空页）
        LaunchedEffect(rows.size) {
            if (pagerState.currentPage >= rows.size) {
                closeOnce(rows.lastIndex.coerceAtLeast(0))
            }
        }
        // 网格跟随预览：翻页（或删除收缩使当前页内容更换）时，把当前照片标识报给主界面，
        // 由主界面判断其在网格中是否完整可见，不可见（露出边缘也算）即跟随滚动。
        // ⚠️ 传内容标识而非页号：rows 收缩时 currentPage 数值不变但内容已换页。
        LaunchedEffect(pagerState.currentPage, rows.size) {
            rows.getOrNull(pagerState.currentPage)?.let { onFollow(it.key) }
        }
        // 高清预览：开关开启时，按「当前页优先，其次下一页、上一页」顺序预取（合并模式取显示中的那张：JPG 优先）。
        // key 包含当前项标识，删除使当前位置换图时立即触发新图加载。
        val curPairKey = rows.getOrNull(pagerState.currentPage)?.key
        LaunchedEffect(pagerState.currentPage, curPairKey, vm.hiresOn) {
            if (vm.hiresOn) {
                val idx = pagerState.currentPage
                val targets = listOf(idx, idx + 1, idx - 1).mapNotNull { pi ->
                    rows.getOrNull(pi)?.takeIf { !it.isVideo }?.only
                }
                vm.requestHires(targets)
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                vm.clearHires()
                closeOnce(pagerState.currentPage)
            }
        }
        // 沉浸模式：单击图片切换，翻页保持状态
        var immersive by remember { mutableStateOf(false) }
        Surface(Modifier.fillMaxSize(), color = UiSpec.MASK) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                // 图片层铺满整屏垫底，顶/底信息栏浮层叠加——EXIF/按钮高度变化不再挤压图片
                Column(Modifier.fillMaxWidth().zIndex(1f)) {
                AnimatedVisibility(
                    visible = !immersive,
                    enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
                    exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top)
                ) {
                // 顶部细进度条：当前页高清加载中（-1=结构解析期不定长，0..1=定向读取）。
                // 固定 3dp 占位：进度条出现/消失不改变布局高度，图片区域不被推挤跳动。
                val topKey = rows.getOrNull(pagerState.currentPage)?.let { p -> if (p.isVideo) null else p.only?.handle }
                val topProg = topKey?.let { vm.hiresProgress[it] }
                Box(Modifier.fillMaxWidth().height(3.dp)) {
                    if (vm.hiresOn && topProg != null) {
                        if (topProg < 0f) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxSize(),
                                color = UiSpec.accent(vm.darkModeOn),
                                trackColor = UiSpec.selOverlay(vm.darkModeOn)
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { topProg.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxSize(),
                                color = UiSpec.accent(vm.darkModeOn),
                                trackColor = UiSpec.selOverlay(vm.darkModeOn)
                            )
                        }
                    }
                }
                // 三栏等宽顶栏：左右各 weight(1f) 占位 → 中间计数文字绝对居中。
                // （左栏两个 IconButton 96dp vs 右栏选择框 32dp，不等宽会把文字挤歪）
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 左栏：关闭 + 垃圾桶（左对齐）
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { closeOnce(pagerState.currentPage) }) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color.White)
                        }
                        // 删除当前项：相机走 0x100B，U 盘走 SAF deleteDocument
                        IconButton(onClick = {
                            rows.getOrNull(pagerState.currentPage)?.let { onDelete(it) }
                        }) {
                            Icon(Icons.Filled.Delete, contentDescription = "删除", tint = UiSpec.error(vm.darkModeOn))
                        }
                    }
                    Text(
                        "${pagerState.currentPage + 1} / ${rows.size}",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    // 右栏：选择框（等宽占位 + 右对齐）
                    val curPair = rows.getOrNull(pagerState.currentPage)
                    val selNow = curPair != null && curPair.key in vm.pairSelection.value
                    Box(
                        Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                .background(if (selNow) UiSpec.accent(vm.darkModeOn) else Color.Transparent)
                                .border(
                                    2.dp,
                                    if (selNow) UiSpec.accent(vm.darkModeOn) else Color.White,
                                    RoundedCornerShape(UiSpec.ROUND_SMALL)
                                )
                                .clickable { curPair?.let { vm.togglePair(it.key) } },
                            contentAlignment = Alignment.Center
                        ) {
                            if (selNow) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = "已选择",
                                    tint = Color.White,
                                    modifier = Modifier.size(UiSpec.ICON_SM)
                                )
                            }
                        }
                    }
                }
                }
                }
                HorizontalPager(
                    state = pagerState,
                    // key = 照片唯一标识：删除使某页内容更换时组合重建，
                    // PreviewZoomState 归零（否则上一张的移动/放大残留到下一张）
                    key = { page -> rows.getOrNull(page)?.key ?: "gone_$page" },
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    // 删除收缩 pageCount 的瞬时窗口内 page 可能越界 → 空渲染一帧等外层关闭
                    val pair = rows.getOrNull(page) ?: return@HorizontalPager
                    val zoom = remember { PreviewZoomState() }
                    // 视频缩略图兜底：进入预览时若 LRU 已逐出 / 尚未加载，补一次（磁盘缓存命中即出图）
                    LaunchedEffect(pair.key) { pair.only?.let { vm.ensureThumb(it) } }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .onSizeChanged { zoom.container = it }
                            .previewZoomGestures(zoom, onTap = { immersive = !immersive }),
                        contentAlignment = Alignment.Center
                    ) {
                        // 视频不取高清图（MP4 无可解析的内嵌大图，相机对 0x1014/0x100A 直接拒绝）：
                        // 预览页只显示相机内嵌缩略图
                        val bmp = if (pair.isVideo) pair.previewBmp
                            else pair.only?.handle?.let { vm.hiresBitmap(it) } ?: pair.previewBmp
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = pair.stamp,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = zoom.scale
                                        scaleY = zoom.scale
                                        translationX = zoom.offset.x
                                        translationY = zoom.offset.y
                                    },
                                contentScale = ContentScale.Fit
                            )
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    if (pair.isVideo) "视频" else "RAW+JPG",
                                    color = UiSpec.GREY_TEXT,
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "缩略图加载中…",
                                    color = UiSpec.PLACEHOLDER_TEXT,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (pair.isVideo) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "暂不支持应用内播放，下载后可用系统播放器打开",
                                        color = UiSpec.PLACEHOLDER_TEXT,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
                // 底部信息 + 双格式下载（沉浸模式隐藏）
                Column(Modifier.fillMaxSize().zIndex(1f)) {
                Spacer(Modifier.weight(1f))
                AnimatedVisibility(
                    visible = !immersive,
                    enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
                    exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom)
                ) {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // 删除收缩 pageCount 的瞬时窗口内 currentPage 可能越界 → 跳过底栏一帧
                    val pair = rows.getOrNull(pagerState.currentPage) ?: return@Column
                    // 视频页 EXIF 占位高度：跟随照片页实测到的 EXIF 区高度（1 行 / 2 行都能对齐）
                    val density = LocalDensity.current
                    var lastExifH by remember { mutableStateOf(UiSpec.PREVIEW_EXIF_ROW_H) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (pair.hasJpg) MiniBadge("JPG", badgeColor("JPG"))
                        if (pair.hasNef) {
                            Spacer(Modifier.width(4.dp))
                            MiniBadge("NEF", badgeColor("NEF"))
                        }
                        pair.video?.let { MiniBadge(it.type, badgeColor(it.type)) }   // MOV / MP4
                        Spacer(Modifier.width(8.dp))
                        // 原拍摄日期位置改为显示当前图片名称
                        Text(
                            pair.only?.name ?: "",
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        // 受保护标记（合并格任一格式受保护即亮）：机内删除会被相机拒绝
                        if (pair.jpg?.isProtected?.value == true || pair.nef?.isProtected?.value == true ||
                            pair.video?.isProtected?.value == true) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "受保护",
                                color = UiSpec.error(vm.darkModeOn),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        if (pair.isVideo) {
                            if (pair.video?.downloaded?.value == true) Text(
                                "✓V",
                                color = UiSpec.accent(vm.darkModeOn),
                                style = MaterialTheme.typography.labelSmall
                            )
                        } else if (pair.jpgDownloaded || pair.nefDownloaded) {
                            val marks = buildString {
                                if (pair.jpgDownloaded) append("✓J ")
                                if (pair.nefDownloaded) append("✓N")
                            }.trim()
                            Text(marks, color = UiSpec.accent(vm.darkModeOn), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    // 拍摄日期胶囊：与 EXIF 参数同风格（原位置下移，常显）
                    Text(
                        prettyStamp(pair.stamp),
                        Modifier
                            .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                            .background(Color.White.copy(alpha = 0.12f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        color = UiSpec.PLACEHOLDER_ICON,
                        style = MaterialTheme.typography.labelSmall
                    )
                    // EXIF 参数胶囊（照片原样：日期下方、高清加载后淡入展开）。
                    // 视频没有 EXIF —— 用一行等高占位，否则底栏内容变矮、名称/日期整体下移，
                    // 照片滑到视频时会"往下闪一下"（2026-10-22 用户实测）。照片逻辑一律不动。
                    val exifParts = vm.exifLines[pair.only?.handle]
                    if (pair.isVideo) {
                        Spacer(Modifier.height(lastExifH))
                    } else {
                        AnimatedVisibility(
                            visible = exifParts != null,
                            enter = fadeIn(tween(UiSpec.STANDARD)) + expandVertically(expandFrom = Alignment.Top),
                            exit = fadeOut(tween(UiSpec.QUICK)) + shrinkVertically(shrinkTowards = Alignment.Top),
                            modifier = Modifier.onSizeChanged { sz ->
                                if (sz.height > 0) lastExifH = with(density) { sz.height.toDp() }
                            }
                        ) {
                            if (exifParts != null) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    exifParts.forEach { p ->
                                        Text(
                                            p,
                                            Modifier
                                                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                                .background(Color.White.copy(alpha = 0.12f))
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                            color = UiSpec.PLACEHOLDER_ICON,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // 高清加载失败提示（静默回退缩略图，翻回该页自动重试）。
                    // 视频不参与高清加载，自然不会有这条提示（见 requestHires 的 isVideo 过滤）
                    val hiKey = pair.only?.handle
                    if (!pair.isVideo && vm.hiresOn && hiKey != null && vm.hiresFailed.containsKey(hiKey)) {
                        Text(
                            "高清图加载失败，滑回此页后将重试",
                            color = UiSpec.PLACEHOLDER_TEXT,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    // 行高锁定 40dp：下载槽在按钮/进度胶囊间切换时信息区高度恒定不跳动
                    Row(
                        Modifier.fillMaxWidth().height(UiSpec.PREVIEW_SLOT_H),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 单格式成对：唯一按钮占满整排；双格式：各占一半
                        if (pair.hasJpg) DownloadStateSlot(
                            downloaded = pair.jpgDownloaded,
                            qItem = pair.jpg?.let { j ->
                                vm.downloadQueue.firstOrNull { it.handle == j.handle }
                            },
                            label = "下载 JPG",
                            onDownload = { onDownloadJpg(pair) },
                            onOpenInGallery = {
                                pair.jpg?.let { p -> openInGallery(p.name, p.type) }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (pair.hasNef) DownloadStateSlot(
                            downloaded = pair.nefDownloaded,
                            qItem = pair.nef?.let { n ->
                                vm.downloadQueue.firstOrNull { it.handle == n.handle }
                            },
                            label = "下载 NEF",
                            onDownload = { onDownloadNef(pair) },
                            onOpenInGallery = {
                                pair.nef?.let { n -> openInGallery(n.name, n.type) }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        // 视频行没有 JPG/NEF：单独的下载槽（整排一个按钮）
                        if (pair.isVideo) DownloadStateSlot(
                            downloaded = pair.video?.downloaded?.value == true,
                            qItem = pair.video?.let { v ->
                                vm.downloadQueue.firstOrNull { it.handle == v.handle }
                            },
                            label = "下载视频",
                            onDownload = { onDownloadVideo(pair) },
                            onOpenInGallery = {
                                pair.video?.let { v -> openInGallery(v.name, v.type) }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                }
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
internal fun MainActivity.PreviewPager(
        initialIndex: Int,
        rows: List<PhotoRow>,
        onClose: (Int) -> Unit,
        onFollow: (Int) -> Unit,
        onDownload: (PhotoRow) -> Unit,
        onDelete: (PhotoRow) -> Unit
    ) {
        val pagerState = rememberPagerState(initialPage = initialIndex) { rows.size }
        val currentOnClose by rememberUpdatedState(onClose)
        var closed by remember { mutableStateOf(false) }
        fun closeOnce(page: Int) {
            if (!closed) {
                closed = true
                currentOnClose(page)
            }
        }
        // 删除后列表缩短：当前页越界（删的是最后一张）→ 关闭预览；
        // 未越界时 currentPage 不变，Pager 自然落到下一张（删除后不停留空页）
        LaunchedEffect(rows.size) {
            if (pagerState.currentPage >= rows.size) {
                closeOnce(rows.lastIndex.coerceAtLeast(0))
            }
        }
        // 网格跟随预览：翻页（或删除收缩使当前页内容更换）时，把当前照片 handle 报给
        // 主界面，由主界面判断其在网格中是否完整可见，不可见（露出边缘也算）即跟随滚动。
        // ⚠️ 传内容标识而非页号：rows 收缩时 currentPage 数值不变但内容已换页。
        LaunchedEffect(pagerState.currentPage, rows.size) {
            rows.getOrNull(pagerState.currentPage)?.let { onFollow(it.handle) }
        }
        // 高清预览：开关开启时，按「当前页优先，其次下一页、上一页」顺序预取
        val curRowHandle = rows.getOrNull(pagerState.currentPage)?.handle
        LaunchedEffect(pagerState.currentPage, curRowHandle, vm.hiresOn) {
            if (vm.hiresOn) {
                val idx = pagerState.currentPage
                val targets = listOf(idx, idx + 1, idx - 1).mapNotNull { rows.getOrNull(it) }
                vm.requestHires(targets)
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                vm.clearHires()
                closeOnce(pagerState.currentPage)
            }
        }
        // 沉浸模式：单击图片切换，翻页保持状态
        var immersive by remember { mutableStateOf(false) }
        Surface(Modifier.fillMaxSize(), color = UiSpec.MASK) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                // 图片层铺满整屏垫底，顶/底信息栏浮层叠加——EXIF/按钮高度变化不再挤压图片
                Column(Modifier.fillMaxWidth().zIndex(1f)) {
                AnimatedVisibility(
                    visible = !immersive,
                    enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
                    exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top)
                ) {
                // 顶部细进度条：固定 3dp 占位，出现/消失不推挤图片区域（防跳动）
                val topRow = rows.getOrNull(pagerState.currentPage)
                val topProg = topRow?.let { vm.hiresProgress[it.handle] }
                Box(Modifier.fillMaxWidth().height(3.dp)) {
                    if (vm.hiresOn && topProg != null) {
                        if (topProg < 0f) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxSize(),
                                color = UiSpec.accent(vm.darkModeOn),
                                trackColor = UiSpec.selOverlay(vm.darkModeOn)
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { topProg.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxSize(),
                                color = UiSpec.accent(vm.darkModeOn),
                                trackColor = UiSpec.selOverlay(vm.darkModeOn)
                            )
                        }
                    }
                }
                // 三栏等宽顶栏：左右各 weight(1f) 占位 → 中间计数文字绝对居中。
                // （左栏两个 IconButton 96dp vs 右栏选择框 32dp，不等宽会把文字挤歪）
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 左栏：关闭 + 垃圾桶（左对齐）
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { closeOnce(pagerState.currentPage) }) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color.White)
                        }
                        // 删除当前项：相机走 0x100B，U 盘走 SAF deleteDocument
                        IconButton(onClick = {
                            rows.getOrNull(pagerState.currentPage)?.let { onDelete(it) }
                        }) {
                            Icon(Icons.Filled.Delete, contentDescription = "删除", tint = UiSpec.error(vm.darkModeOn))
                        }
                    }
                    Text(
                        "${pagerState.currentPage + 1} / ${rows.size}",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    // 右栏：选择框（等宽占位 + 右对齐）
                    val curRow = rows.getOrNull(pagerState.currentPage)
                    val selNow = curRow != null && curRow.selected.value
                    Box(
                        Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Box(
                            Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                .background(if (selNow) UiSpec.accent(vm.darkModeOn) else Color.Transparent)
                                .border(
                                    2.dp,
                                    if (selNow) UiSpec.accent(vm.darkModeOn) else Color.White,
                                    RoundedCornerShape(UiSpec.ROUND_SMALL)
                                )
                                .clickable { curRow?.let { vm.toggleRowSelected(it) } },
                            contentAlignment = Alignment.Center
                        ) {
                            if (selNow) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = "已选择",
                                    tint = Color.White,
                                    modifier = Modifier.size(UiSpec.ICON_SM)
                                )
                            }
                        }
                    }
                }
                }
                }
                HorizontalPager(
                    state = pagerState,
                    // key = 照片唯一标识：删除使某页内容更换时组合重建，
                    // PreviewZoomState 归零（否则上一张的移动/放大残留到下一张）
                    key = { page -> rows.getOrNull(page)?.handle ?: "gone_$page" },
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    // 删除收缩 pageCount 的瞬时窗口内 page 可能越界 → 空渲染一帧等外层关闭
                    val row = rows.getOrNull(page) ?: return@HorizontalPager
                    val zoom = remember { PreviewZoomState() }
                    // 缩略图兜底：LRU 已逐出 / 尚未加载时补一次（视频同样适用 —— USB GetThumb 可取）
                    LaunchedEffect(row.handle) { vm.ensureThumb(row) }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .onSizeChanged { zoom.container = it }
                            .previewZoomGestures(zoom, onTap = { immersive = !immersive }),
                        contentAlignment = Alignment.Center
                    ) {
                        // 视频不取高清图（MP4 无内嵌大图）：只显示缩略图
                        val bmp = if (row.isVideo) row.preview.value
                            else vm.hiresBitmap(row.handle) ?: row.preview.value
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = row.name,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = zoom.scale
                                        scaleY = zoom.scale
                                        translationX = zoom.offset.x
                                        translationY = zoom.offset.y
                                    },
                                contentScale = ContentScale.Fit
                            )
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    row.type,
                                    color = UiSpec.GREY_TEXT,
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "缩略图加载中…",
                                    color = UiSpec.PLACEHOLDER_TEXT,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (row.isVideo) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "暂不支持应用内播放，下载后可用系统播放器打开",
                                        color = UiSpec.PLACEHOLDER_TEXT,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
                // 底部信息 + 操作（沉浸模式隐藏）
                Column(Modifier.fillMaxSize().zIndex(1f)) {
                Spacer(Modifier.weight(1f))
                AnimatedVisibility(
                    visible = !immersive,
                    enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
                    exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom)
                ) {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // 删除收缩 pageCount 的瞬时窗口内 currentPage 可能越界 → 跳过底栏一帧
                    val row = rows.getOrNull(pagerState.currentPage) ?: return@Column
                    // 视频页 EXIF 占位高度：跟随照片页实测到的 EXIF 区高度（同 PairPager）
                    val density = LocalDensity.current
                    var lastExifH by remember { mutableStateOf(UiSpec.PREVIEW_EXIF_ROW_H) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            row.type,
                            Modifier
                                .background(badgeColor(row.type), RoundedCornerShape(UiSpec.ROUND_SMALL))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall
                        )
                        Spacer(Modifier.width(8.dp))
                        // 原拍摄日期位置改为显示当前图片名称
                        Text(
                            row.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        // 受保护标记：相机端写保护，机内删除会被拒绝
                        if (row.isProtected.value) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "受保护",
                                color = UiSpec.error(vm.darkModeOn),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        if (row.downloaded.value)
                            Text(
                                "已下载 ✓",
                                color = UiSpec.accent(vm.darkModeOn),
                                style = MaterialTheme.typography.labelSmall
                            )
                    }
                    // 拍摄日期胶囊：与 EXIF 参数同风格（原位置下移，常显）
                    Text(
                        prettyStamp(row.stamp),
                        Modifier
                            .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                            .background(Color.White.copy(alpha = 0.12f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        color = UiSpec.PLACEHOLDER_ICON,
                        style = MaterialTheme.typography.labelSmall
                    )
                    // 照片 EXIF 原样；视频用一行等高占位（同 PairPager，防止名称/日期下移）
                    val exifParts = vm.exifLines[row.handle]
                    if (row.isVideo) {
                        Spacer(Modifier.height(lastExifH))
                    } else {
                        AnimatedVisibility(
                            visible = exifParts != null,
                            enter = fadeIn(tween(UiSpec.STANDARD)) + expandVertically(expandFrom = Alignment.Top),
                            exit = fadeOut(tween(UiSpec.QUICK)) + shrinkVertically(shrinkTowards = Alignment.Top),
                            modifier = Modifier.onSizeChanged { sz ->
                                if (sz.height > 0) lastExifH = with(density) { sz.height.toDp() }
                            }
                        ) {
                            if (exifParts != null) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    exifParts.forEach { p ->
                                        Text(
                                            p,
                                            Modifier
                                                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                                                .background(Color.White.copy(alpha = 0.12f))
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                            color = UiSpec.PLACEHOLDER_ICON,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // 高清加载失败提示（静默回退缩略图，翻回该页自动重试）。视频不参与高清加载
                    if (!row.isVideo && vm.hiresOn && vm.hiresFailed.containsKey(row.handle)) {
                        Text(
                            "高清图加载失败，滑回此页后将重试",
                            color = UiSpec.PLACEHOLDER_TEXT,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    // 行高锁定 40dp：下载槽在按钮/进度胶囊间切换时信息区高度恒定不跳动
                    Row(
                        Modifier.fillMaxWidth().height(UiSpec.PREVIEW_SLOT_H),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DownloadStateSlot(
                            downloaded = row.downloaded.value,
                            qItem = vm.downloadQueue.firstOrNull { it.handle == row.handle },
                            label = if (row.isVideo) "下载视频" else "下载照片",
                            onDownload = { onDownload(row) },
                            onOpenInGallery = { openInGallery(row.name, row.type) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                }
                }
            }
        }
    }