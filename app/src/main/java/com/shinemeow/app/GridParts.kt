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
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.foundation.layout.requiredSize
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
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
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
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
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
import androidx.compose.ui.geometry.CornerRadius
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
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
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
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


    @OptIn(ExperimentalFoundationApi::class)
    @Composable
internal fun MainActivity.PairCell(
        pair: PairRow,
        highlight: Boolean,
        pulseArmed: Boolean,
        onPulsePlayed: () -> Unit,
        onTap: () -> Unit,
        onLongPress: () -> Unit,
        // 由列表侧传入 Modifier.animateItem(...)：增删照片时的淡入淡出 + 重排位移动画
        modifier: Modifier = Modifier,
        // false = 快速滑动中：只画图片 + 选中态，跳过格式/视频/已下载/保护等角标
        chrome: Boolean = true
    ) {
        val haptic = LocalHapticFeedback.current
        val selected = pair.key in vm.pairSelection.value
        // 进入可视区兜底：位图被内存 LRU 逐出后，滑回时从磁盘缓存自动恢复。
        // onScreen 标志供 VM 判断"读回时是否触发显示重组"（滑动中滚出屏的只进缓存）。
        DisposableEffect(Unit) {
            // 代表行（JPG → NEF → 视频）：一格只需要维护一个行的可见性
            pair.only?.let { it.onScreen = true; it.enteredOnce = true }
            onDispose { pair.only?.onScreen = false }
        }
        LaunchedEffect(Unit) { pair.only?.let { vm.ensureThumb(it) } }
        // 返回指示：缩放脉冲（小-大-小-大-小，1s，精确归位）+ 持续青色描边标出刚预览的照片
        val pulse = remember { Animatable(0f) }
        LaunchedEffect(highlight, pulseArmed) {
            if (highlight && pulseArmed) {
                pulse.snapTo(0f)
                pulse.animateTo(1f, tween(UiSpec.STANDARD))
                pulse.animateTo(0f, tween(UiSpec.STANDARD))
                pulse.animateTo(1f, tween(UiSpec.STANDARD))
                pulse.animateTo(0f, tween(UiSpec.STANDARD))
                onPulsePlayed()   // 消费闸门：格子滑出屏重建后不重播
            } else pulse.snapTo(0f)
        }
        Box(
            modifier
                .then(
                    if (highlight) Modifier.border(UiSpec.SEL_BORDER_W, UiSpec.accent(vm.darkModeOn), RoundedCornerShape(UiSpec.ROUND_SMALL))
                    else Modifier
                )
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                .then(
                    // 脉冲缩放挂在 clip 之后：内容在格子圆角内呼吸放大（被自身裁剪），
                    // 不会像挂在链首缩放整格那样在边缘列溢出网格容器边界；
                    // 高亮时才挂独立渲染层（无条件挂会让每个格子常驻一个 layer，滑动多开销）
                    if (highlight) Modifier.graphicsLayer {
                        val s = 1f + 0.06f * pulse.value
                        scaleX = s
                        scaleY = s
                    } else Modifier
                )
                .combinedClickable(
                    // 短/长按反转（vm.swapPressOn.value，顶栏图标开关）：开 = 短按选中、长按进预览；
                    // 关 = 默认短按预览、长按选中。触感反馈跟随"选中"动作，两种模式一致。
                    onClick = {
                        if (vm.swapPressOn.value) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPress()
                        } else onTap()
                    },
                    onLongClick = {
                        if (vm.swapPressOn.value) onTap()
                        else {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPress()
                        }
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            val bmp = pair.previewBmp
            if (bmp != null && !vm.dbgNoImage.value) {
                Image(
                    // remember：asImageBitmap() 每次调用都新建包装对象，不缓存会让 Image
                    // 每帧比较到"新 bitmap"→ 反复重绘（快速滑动时可见格子全在重绘）
                    bitmap = remember(bmp) { bmp.asImageBitmap() },
                    contentDescription = pair.stamp,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                    if (pair.isVideo) {
                        // 视频没有内嵌缩略图（0x1014/0x100A 被拒）：播放圆标占位
                        Canvas(Modifier.size(30.dp)) {
                            val r = size.minDimension / 2f
                            drawCircle(Color.White.copy(alpha = 0.85f), radius = r * 0.9f, style = Stroke(1.6.dp.toPx()))
                            val tri = androidx.compose.ui.graphics.Path().apply {
                                moveTo(size.width * 0.41f, size.height * 0.31f)
                                lineTo(size.width * 0.72f, size.height * 0.50f)
                                lineTo(size.width * 0.41f, size.height * 0.69f)
                                close()
                            }
                            drawPath(tri, Color.White.copy(alpha = 0.85f))
                        }
                    } else {
                        Text("RAW+JPG", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (chrome) {
                // 左上格式徽章：JPG(青) + NEF(紫) 相邻
                // 内边距 = UiSpec.GRID_BADGE_PAD(4dp)：视觉间距 2.5dp + 描边内侵 1.5dp。
                // 与 GRID_BADGE_ROUND(6dp) 成对满足 PAD + ROUND = ROUND_SMALL → 角上与直边等距。
                Row(
                    Modifier.align(Alignment.TopStart).padding(UiSpec.GRID_BADGE_PAD),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (pair.hasJpg) MiniBadge("JPG", badgeColor("JPG"))
                    if (pair.hasNef) MiniBadge("NEF", badgeColor("NEF"))
                    pair.video?.let { MiniBadge(it.type, badgeColor(it.type)) }   // MOV / MP4 按实际容器
                }
                // 右下已下载标记：✓J / ✓N 各自独立点亮
                Row(
                    Modifier.align(Alignment.BottomEnd).padding(UiSpec.GRID_BADGE_PAD),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (pair.jpgDownloaded) DLBadge("J", UiSpec.JPG_BADGE)
                    if (pair.nefDownloaded) DLBadge("N", UiSpec.NEF_PURPLE)
                    if (pair.video?.downloaded?.value == true) DLBadge("V", UiSpec.MOV_ORANGE)
                }
                // 右上保护标：相机端写保护（机内删除会被拒绝；合并格任一格式受保护即亮）
                if (pair.jpg?.isProtected?.value == true || pair.nef?.isProtected?.value == true ||
                    pair.video?.isProtected?.value == true) {
                    Box(Modifier.align(Alignment.TopEnd).padding(UiSpec.GRID_BADGE_PAD)) { ProtBadge() }
                }
            }
            if (selected) {
                Box(Modifier.fillMaxSize().background(UiSpec.selOverlay(vm.darkModeOn)))
                Box(Modifier.fillMaxSize().border(UiSpec.SEL_BORDER_W, UiSpec.accent(vm.darkModeOn), RoundedCornerShape(UiSpec.ROUND_SMALL)))
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "已选择",
                    modifier = Modifier.align(Alignment.Center).size(UiSpec.CHECK_ICON),
                    tint = Color.White
                )
            }
        }
    }

    /** 轻量角标：Canvas 画圆角/圆底 + 文字，**绕开 Text 的排版管线**（2026-10-24）。
     *  动机：角标的 Text 排版占拖动跳转成本的 21-34%（ABAB 实测），而角标必须保留（用户明确要求）
     *  → 换画法不换视觉。**尺寸/形状逐像素对齐 Text 版**：
     *  - 高度 = labelSmall 的**行高 16sp** + 竖直内边距（Text 的实际高度就是行高，不是字体度量）
     *  - 形状 = **矩形加圆角**（ROUND_SMALL，与 JPG/NEF 格式角标同款；2026-10-24 用户定：
     *    椭圆/正圆都试过，用户明确要矩形加圆角）
     *  - 文字水平居中、在行高盒内垂直居中（与 Text 的行盒渲染一致）
     *  ⚠️ 别再把这里换回 Text —— 会把跳转成本加回去。 */
    @Composable
internal fun MainActivity.CanvasBadge(
        text: String,
        bg: Color,
        modifier: Modifier = Modifier,
        hPad: Dp = 5.dp,
        vPad: Dp = 2.dp
    ) {
        val density = LocalDensity.current
        val textSizePx = with(density) { 11.sp.toPx() }    // labelSmall 字号
        val lineHeightPx = with(density) { 16.sp.toPx() }  // labelSmall 行高 = Text 版的实际高度
        val hpad = with(density) { hPad.toPx() }
        val vpad = with(density) { vPad.toPx() }
        // 圆角定稿值（UiSpec.GRID_BADGE_ROUND = 6dp）：与 GRID_BADGE_PAD(4dp) 一起满足
        // PAD + ROUND = ROUND_SMALL → 角上与直边到边框的距离相等。
        // ⚠️ 别改回 ROUND_SMALL(10dp)：18dp 高的胶囊上会被 Skia clamp 成药丸（用户明确不要）。
        val radius = with(density) { UiSpec.GRID_BADGE_ROUND.toPx() }
        val paint = remember(text, textSizePx) {
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                this.textSize = textSizePx
                color = android.graphics.Color.WHITE
                fontFeatureSettings = com.shinemeow.app.ui.theme.TNUM
            }
        }
        val textW = remember(text, textSizePx) { paint.measureText(text) }
        val fm = paint.fontMetrics
        val textH = fm.descent - fm.ascent
        val wDp = with(density) { (textW + hpad * 2).toDp() }
        val hDp = with(density) { (lineHeightPx + vpad * 2).toDp() }
        Box(modifier.size(wDp, hDp)) {
            Canvas(Modifier.fillMaxSize()) {
                drawRoundRect(color = bg, cornerRadius = CornerRadius(radius, radius))
                val baseline = (size.height - textH) / 2f - fm.ascent
                drawContext.canvas.nativeCanvas.drawText(text, (size.width - textW) / 2f, baseline, paint)
            }
        }
    }

    @Composable
internal fun MainActivity.MiniBadge(text: String, bg: Color) {
        // 高度与 ✓J/✓N 一致（2026-10-24 用户要求）：vPad 同为 1dp（两版都基于 16sp 行高）
        CanvasBadge(text, bg, hPad = 4.dp, vPad = 1.dp)
    }

    /** 已下载小圆标（✓J / ✓N）：Canvas 版（同角标优化） */
    @Composable
    internal fun MainActivity.DLBadge(label: String, bg: Color) {
        CanvasBadge("✓$label", bg, hPad = 6.dp, vPad = 1.dp)
    }

    /** 保护小锁标：琥珀圆底 + 白锁（相机端写保护，机内删除会被相机拒绝）。
     *  用警示琥珀而非 error 红：红色在本 App 专属破坏性/出错语义（删除、失败），
     *  保护是"删除将被拒绝"的预警状态 —— 全局保护视觉统一琥珀（胶囊锁标同步）。
     *  锁形与置顶胶囊共用同一 LockIcon（CardsIcons）。 */
    @Composable
    internal fun MainActivity.ProtBadge() {
        Box(
            Modifier
                .size(18.dp)
                .background(UiSpec.amber(vm.darkModeOn), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            LockIcon(Color.White, Modifier.size(10.dp))
        }
    }

    /** 网格格子：预览图 + 左上格式角标 + 右下已下载标记 + 选中态。
     *  点按=进全屏预览；长按=切换选中。 */
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
internal fun MainActivity.GridCell(
        row: PhotoRow,
        highlight: Boolean,
        pulseArmed: Boolean,
        onPulsePlayed: () -> Unit,
        onTap: () -> Unit,
        onLongPress: () -> Unit,
        // 由列表侧传入 Modifier.animateItem(...)：增删照片时的淡入淡出 + 重排位移动画
        modifier: Modifier = Modifier,
        // false = 快速滑动中：只画图片 + 选中态，跳过格式角标/已下载/保护标。
        // 这些装饰肉眼在快速滑动时看不清，却是每个格子的组合 + 文字排版 + 绘制成本
        chrome: Boolean = true
    ) {
        val haptic = LocalHapticFeedback.current
        // 进入可视区兜底：位图被内存 LRU 逐出后，滑回时从磁盘缓存自动恢复。
        // onScreen 标志供 VM 判断"读回时是否触发显示重组"（滑动中滚出屏的只进缓存）。
        DisposableEffect(Unit) {
            row.onScreen = true
            row.enteredOnce = true
            onDispose { row.onScreen = false }
        }
        LaunchedEffect(Unit) { vm.ensureThumb(row) }
        // 返回指示：缩放脉冲（小-大-小-大-小，1s，精确归位）+ 持续青色描边标出刚预览的照片
        val pulse = remember { Animatable(0f) }
        LaunchedEffect(highlight, pulseArmed) {
            if (highlight && pulseArmed) {
                pulse.snapTo(0f)
                pulse.animateTo(1f, tween(UiSpec.STANDARD))
                pulse.animateTo(0f, tween(UiSpec.STANDARD))
                pulse.animateTo(1f, tween(UiSpec.STANDARD))
                pulse.animateTo(0f, tween(UiSpec.STANDARD))
                onPulsePlayed()   // 消费闸门：格子滑出屏重建后不重播
            } else pulse.snapTo(0f)
        }
        Box(
            modifier
                .then(
                    if (highlight) Modifier.border(UiSpec.SEL_BORDER_W, UiSpec.accent(vm.darkModeOn), RoundedCornerShape(UiSpec.ROUND_SMALL))
                    else Modifier
                )
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                .then(
                    // 脉冲缩放挂在 clip 之后：内容在格子圆角内呼吸放大（被自身裁剪），
                    // 不会像挂在链首缩放整格那样在边缘列溢出网格容器边界；
                    // 高亮时才挂独立渲染层（无条件挂会让每个格子常驻一个 layer，滑动多开销）
                    if (highlight) Modifier.graphicsLayer {
                        val s = 1f + 0.06f * pulse.value
                        scaleX = s
                        scaleY = s
                    } else Modifier
                )
                .combinedClickable(
                    // 短/长按反转（vm.swapPressOn.value，顶栏图标开关）：开 = 短按选中、长按进预览；
                    // 关 = 默认短按预览、长按选中。触感反馈跟随"选中"动作，两种模式一致。
                    onClick = {
                        if (vm.swapPressOn.value) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPress()
                        } else onTap()
                    },
                    onLongClick = {
                        if (vm.swapPressOn.value) onTap()
                        else {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPress()
                        }
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            val bmp = row.preview.value
            if (bmp != null && !vm.dbgNoImage.value) {
                Image(
                    // remember：同上，asImageBitmap() 不缓存会每帧被判定为"换了张图"→ 重绘
                    bitmap = remember(bmp) { bmp.asImageBitmap() },
                    contentDescription = row.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
                Text(row.type, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
            if (chrome) {
                // 左上格式角标：**尺寸与合并模式的 MiniBadge 完全一致**（hPad 4 / vPad 1）。
                // 2026-10-24 用户反馈：文件模式原来用 CanvasBadge 默认值(5/2)，比合并模式高 2dp、
                // 宽 2dp，两模式切换时胶囊会忽大忽小 → 这里显式传参对齐。
                CanvasBadge(
                    row.type, badgeColor(row.type),
                    Modifier.align(Alignment.TopStart).padding(UiSpec.GRID_BADGE_PAD),
                    hPad = 4.dp,
                    vPad = 1.dp
                )
                // 右下已下载标记：底色 = **本格式自己的徽章色**（2026-10-24 用户要求，
                // 原来是统一主题色 dlMark，看不出是哪种格式下完了）
                if (row.downloaded.value) {
                    CanvasBadge(
                        "✓",
                        badgeColor(row.type),
                        Modifier.align(Alignment.BottomEnd).padding(UiSpec.GRID_BADGE_PAD),
                        hPad = 6.dp,
                        vPad = 1.dp
                    )
                }
                // 右上保护标：相机端写保护（机内删除会被拒绝）
                if (row.isProtected.value) {
                    Box(Modifier.align(Alignment.TopEnd).padding(UiSpec.GRID_BADGE_PAD)) { ProtBadge() }
                }
            }
            // 选中态：绿色边框 + 中央勾
            if (row.selected.value) {
                Box(Modifier.fillMaxSize().background(UiSpec.selOverlay(vm.darkModeOn)))
                Box(Modifier.fillMaxSize().border(UiSpec.SEL_BORDER_W, UiSpec.accent(vm.darkModeOn), RoundedCornerShape(UiSpec.ROUND_SMALL)))
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "已选择",
                    modifier = Modifier.align(Alignment.Center).size(UiSpec.CHECK_ICON),
                    tint = Color.White
                )
            }
        }
    }

    @Composable
internal fun DateBubble(text: String) {
        // 把气泡在窗口里的实际矩形记下来：滚动条拖动层据此判断"是否按在气泡上"。
        // 直接量比按滑块位置推算靠谱（气泡由库排版，偏移量是库决定的）。
        DisposableEffect(Unit) { onDispose { ScrollbarHit.bubble = null } }
        Surface(
            shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.97f),
            shadowElevation = 4.dp,
            modifier = Modifier.onGloballyPositioned { ScrollbarHit.bubble = it.boundsInWindow() }
        ) {
            Text(
                text,
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }

    /** 日期胶囊槽位高度：只改这个数字——数字越小，胶囊下方留白越小（建议 24~30） */

    /** 折叠切换后应对齐到视口首行的网格 item index（含节头；折叠节按 1 个 item 计，
     *  与置顶胶囊 pillSec / 滚动条气泡同一套映射口径）：
     *  收起 → 下一分节节头（让"下个日期的气泡"顶到置顶槽正下方；无下一节则回落本节头）；
     *  展开 → 本分节节头。sections = (dateKey, 行数) 按显示顺序。 */
    internal fun hdrIndexAfterToggle(
        sections: List<Pair<String, Int>>,
        collapsed: Set<String>,
        key: String,
        nowCollapsed: Boolean
    ): Int {
        var acc = 0
        for ((i, s) in sections.withIndex()) {
            if (s.first == key) {
                return when {
                    !nowCollapsed -> acc                 // 展开：本节节头
                    i + 1 < sections.size -> acc + 1     // 收起：下一节节头
                    else -> acc                          // 收起末节：回落本节头
                }
            }
            acc += 1 + if (s.first in collapsed) 0 else s.second
        }
        return 0
    }

    /** 置顶信息胶囊槽（合并/文件共用）：左=当前分节日期（`10月22日 周四 · 17 张 · 6 视频`，
     *  视频数为当天数），右=总数（`共 442 张 · 6 视频`，分块开启时为已加载/总量），
     *  末尾=受保护张数胶囊（小锁+数字）。
     *  **张数不含视频**（用户 2026-10-22 定）：视频数作为同一枚胶囊里的独立一段跟在张数后，
     *  0 个时该段不出现（文案由 `vm.totalCountLabel` / `vm.dateLabel` 统一生成）。
     *  固定槽位随滚动更新，不与照片重叠。
     *  onToggle 非空时日期胶囊可点击 → 折叠/展开当前日期（与节头胶囊同视觉语言：
     *  折叠态箭头转 -90° + 胶囊变淡）。 */
    @Composable
internal fun MainActivity.PinnedPillSlot(
        dateText: String?,
        countText: String,
        protCount: Int = 0,
        collapsed: Boolean = false,
        onToggle: (() -> Unit)? = null
    ) {
        Box(Modifier.fillMaxWidth().height(UiSpec.PILL_SLOT), contentAlignment = Alignment.CenterStart) {
            if (dateText != null) {
                val arrow by animateFloatAsState(
                    if (collapsed) -90f else 0f,
                    animationSpec = tween(UiSpec.STANDARD),
                    label = "pinFoldArrow"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(UiSpec.PILL_GAP)) {
                    Surface(
                        shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
                        color = if (collapsed) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = UiSpec.PILL_DIM)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = UiSpec.PILL_SOLID),
                        modifier = if (onToggle != null)
                            Modifier.clip(RoundedCornerShape(UiSpec.ROUND_LARGE)).clickable(onClick = onToggle)
                        else Modifier
                    ) {
                        Row(
                            Modifier.padding(
                                start = UiSpec.PILL_HPAD,
                                end = if (onToggle != null) 5.dp else UiSpec.PILL_HPAD,
                                top = UiSpec.PILL_VPAD, bottom = UiSpec.PILL_VPAD
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                dateText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (onToggle != null) {
                                Icon(
                                    Icons.Filled.ArrowDropDown,
                                    contentDescription = if (collapsed) "展开当前日期照片" else "收起当前日期照片",
                                    modifier = Modifier.size(UiSpec.ICON_SM).graphicsLayer { rotationZ = arrow },
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = UiSpec.PILL_SOLID)
                    ) {
                        Text(
                            countText,
                            Modifier.padding(horizontal = UiSpec.PILL_HPAD, vertical = UiSpec.PILL_VPAD),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    // 视频数已并入 countText 文案（`共 442 张 · 6 视频`），不再单独一枚胶囊
                    if (protCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = UiSpec.PILL_SOLID)
                        ) {
                            Row(
                                Modifier.padding(
                                    start = 7.dp, end = UiSpec.PILL_HPAD,
                                    top = UiSpec.PILL_VPAD, bottom = UiSpec.PILL_VPAD
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                LockIcon(UiSpec.amber(vm.darkModeOn), Modifier.size(11.dp))
                                Text(
                                    "$protCount",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = UiSpec.amber(vm.darkModeOn)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** 快速滚动条（合并/文件共用）：**自绘**滑块 + 日期气泡，不接管手势。
     *
     *  早期用 `LazyColumnScrollbar` 库（2026-10-23 已移除）：它的位置按「首索引 + 首项内比例」算，
     *  那是**索引空间** —— 日期节头只占 1 个 item 却有一整行高，照片一行 3 个 item 才占 ~330px。
     *  跨过某个节头时索引走 1 格、画面走整整一行，滑块就会突然窜一下（用户 2026-10-23 反馈）。
     *  这里改用**像素空间**（[GridScrollGeo]）：滑块位置 = 视口顶部像素 / 可滚范围，与画面严格同步。
     *  拖动见 [rememberThumbDragModifier]，命中判定与绘制共用同一套几何。
     */
    @Composable
internal fun BoxScope.GridScrollbarOverlay(
        vm: MainViewModel,
        state: LazyGridState,
        sections: List<Pair<String, Int>>,
        collapsedDates: Set<String>,
        geo: GridScrollGeo?,
        dragging: Boolean
    ) {
        val unfolded = sections.filter { it.first !in collapsedDates }.sumOf { it.second }
        if (vm.scrollbarThreshold.value < 0 || unfolded < vm.scrollbarThreshold.value) return
        var boxH by remember { mutableIntStateOf(0) }
        // 滚动 / 拖动中显示，停下 hideDelayMillis 后淡出（沿用库的手感）
        val active = dragging || state.isScrollInProgress
        // 透明度用 Animatable 手动控时序：滚动中 90ms 淡入 → 停下等 hideDelayMillis →
        // 320ms 淡出 → **淡完才移除气泡节点**。（animateFloatAsState 会在开关翻 false 的同一帧
        // 就把节点撤掉，淡出根本播不出来，看着是硬切。）
        // 透明度只在绘制阶段读 .value，因此每帧动画不会触发重组。
        val sbAlpha = remember { Animatable(0f) }
        var bubbleOn by remember { mutableStateOf(false) }
        LaunchedEffect(active) {
            if (active) {
                bubbleOn = true
                sbAlpha.animateTo(1f, tween(90))
            } else {
                delay(UiSpec.SCROLLBAR_HIDE_DELAY)
                sbAlpha.animateTo(0f, tween(320))
                bubbleOn = false
            }
        }
        // 气泡文案：二分定位当前分节，只在跨节时更新
        val starts = remember(sections, collapsedDates) { sectionStartIndex(sections, collapsedDates) }
        val curSec by remember(starts, sections) {
            derivedStateOf { sections.getOrNull(sectionIndexAt(starts, state.firstVisibleItemIndex)) }
        }

        Box(Modifier.fillMaxSize().onSizeChanged { boxH = it.height }) {
            Canvas(Modifier.fillMaxSize()) {
                val g = geo ?: return@Canvas
                val h = size.height
                if (h <= 0f) return@Canvas
                val li = state.layoutInfo
                val vpH = (li.viewportEndOffset - li.viewportStartOffset).toFloat()
                val scrollable = g.totalH - vpH
                if (vpH <= 0f || scrollable <= 0f) return@Canvas
                val idx = state.firstVisibleItemIndex
                val top = if (idx < g.itemY.size) g.itemY[idx] + state.firstVisibleItemScrollOffset else 0f
                val thumbH = (h * vpH / g.totalH).coerceIn(h * UiSpec.SCROLLBAR_MIN_RATIO, h)
                val thumbTop = (top / scrollable).coerceIn(0f, 1f) * (h - thumbH)
                val w = UiSpec.SCROLLBAR_THICKNESS.toPx()
                val x = size.width - w - UiSpec.SCROLLBAR_PAD.toPx()
                val c = if (dragging) UiSpec.thumbSel(vm.darkModeOn) else UiSpec.accent(vm.darkModeOn)
                drawRoundRect(
                    color = c.copy(alpha = c.alpha * sbAlpha.value),
                    topLeft = Offset(x, thumbTop),
                    size = Size(w, thumbH),
                    cornerRadius = CornerRadius(w / 2f, w / 2f)
                )
            }
            // ---- 实时参数面板（2026-10-23）：`--ez dbgpanel true` 才显示，平时不挡视线 ----
            // FPS 用 withFrameNanos 统计（测得是"应用实际能画到多少帧"，主线程一卡就会掉）；
            // 网格滚动速度用相邻帧的内容像素差 / 时间，正常滑动时也能看到真实速度。
            var fps by remember { mutableFloatStateOf(0f) }
            var liveSpeed by remember { mutableFloatStateOf(0f) }
            LaunchedEffect(state, geo, DbgPerf.available) {
                if (!DbgPerf.available) return@LaunchedEffect
                var frames = 0
                var fpsT0 = 0L
                var prevT = -1L
                var prevPix = -1f
                while (true) {
                    val t = withFrameNanos { it }
                    frames++
                    val g0 = geo
                    if (g0 != null && g0.itemY.isNotEmpty()) {
                        val i = state.firstVisibleItemIndex
                        val pix = if (i < g0.itemY.size) {
                            g0.itemY[i] + state.firstVisibleItemScrollOffset
                        } else 0f
                        if (prevT > 0L && prevPix >= 0f) {
                            val dt = (t - prevT) / 1_000_000_000.0f
                            if (dt > 0f) liveSpeed = kotlin.math.abs(pix - prevPix) / dt
                        }
                        prevT = t
                        prevPix = pix
                    }
                    if (fpsT0 == 0L) fpsT0 = t
                    val span = (t - fpsT0) / 1_000_000_000.0f
                    if (span >= 0.5f) {
                        fps = frames / span
                        frames = 0
                        fpsT0 = t
                    }
                }
            }
            var diagText by remember { mutableStateOf("") }
            LaunchedEffect(DbgPerf.available) {
                if (!DbgPerf.available) return@LaunchedEffect
                val us = java.util.Locale.US
                while (true) {
                    val q = SbDiag.quantum
                    diagText = String.format(
                        us,
                        "FPS %.0f%n网格 %.0f px/s%n— 拖动 —%n手指 %.0f  px/s%n倍率 ×%.1f%n网格 %.0f px/s%n档 %s%n本帧 %.1f px%n事件间隔 %.1f ms%n累计 %.0f px",
                        fps,
                        liveSpeed,
                        SbDiag.fingerSpeed,
                        SbDiag.gain,
                        SbDiag.gridSpeed,
                        if (q > 0f) String.format(us, "%.0f px", q) else "逐像素",
                        SbDiag.step,
                        SbDiag.dtMs,
                        SbDiag.acc
                    )
                    delay(120)
                }
            }
            if (DbgPerf.available) Text(
                diagText,
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(UiSpec.ROUND_SMALL))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall
            )
            val sec = curSec
            // 滚动中 / 拖动中都显示（和库的行为一致：滑一下就会浮出当前日期），
            // bubbleOn 会一直留到淡出播完 → 气泡跟着滑块一起淡出，不是硬切。
            if (bubbleOn && sec != null) {
                // 气泡跟着滑块走：位置在 graphicsLayer（绘制阶段）算 —— 滚动/拖动过程不重组、不重布局
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = UiSpec.SCROLLBAR_THICKNESS + UiSpec.SCROLLBAR_PAD + 10.dp)
                        .graphicsLayer {
                            alpha = sbAlpha.value
                            val g = geo ?: return@graphicsLayer
                            val hh = boxH.toFloat()
                            if (hh <= 0f) return@graphicsLayer
                            val li = state.layoutInfo
                            val vpH = (li.viewportEndOffset - li.viewportStartOffset).toFloat()
                            val scrollable = g.totalH - vpH
                            if (scrollable <= 0f) return@graphicsLayer
                            val idx = state.firstVisibleItemIndex
                            val top = if (idx < g.itemY.size) g.itemY[idx] + state.firstVisibleItemScrollOffset else 0f
                            val th = (hh * vpH / g.totalH).coerceIn(hh * UiSpec.SCROLLBAR_MIN_RATIO, hh)
                            val tt = (top / scrollable).coerceIn(0f, 1f) * (hh - th)
                            translationY = tt + th / 2f - hh / 2f
                        }
                ) { DateBubble(vm.dateLabel(sec.first, sec.second)) }
            }
        }
    }

    /** 网格滚动几何（像素空间，2026-10-23）。
     *
     *  **为什么需要它**：LazyGrid 的 item 索引空间与视觉像素空间不成比例 —— 日期节头只占
     *  1 个 item 却有一整行高（~70px），而照片一行 3 个 item 才 ~330px。滑块位置 / 拖动目标
     *  如果按 `index / 总数` 换算，跨过一个节头时「索引走 1 格、画面走一整行」（或反过来），
     *  表现就是**每经过一个节头跳一下**。
     *
     *  这里把每个 item 的视觉 y 起点预先算出来，之后位置换算全部走像素，索引只是查表的副产物。
     */
    internal class GridScrollGeo(
        /** item 索引 → 该 item 的视觉 y 起点；同一行的 3 个 item 共用同一个 y */
        val itemY: FloatArray,
        /** 内容总像素高度（不含末尾间距 —— LazyGrid 的 spacedBy 不在末尾加） */
        val totalH: Float,
        /** 一行的视觉步长（行高 + 行距）：用来判断"这次位移是小增量还是大跳" */
        val rowStride: Float
    ) {
        /** 像素 y → 该处所属 item（保证 itemY[i] <= y）。越界钳到首/末项。 */
        fun indexAt(y: Float): Int {
            val n = itemY.size
            if (n == 0) return 0
            if (y <= itemY[0]) return 0
            var lo = 0
            var hi = n - 1
            var hit = 0
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (itemY[mid] <= y) { hit = mid; lo = mid + 1 } else hi = mid - 1
            }
            return hit
        }
    }

    /** 按分节结构构建像素几何表。sections = (dateKey, 该节照片 item 数)；折叠节只渲染节头 1 项。 */
    internal fun buildGridScrollGeo(
        sections: List<Pair<String, Int>>,
        collapsed: Set<String>,
        rowH: Float,
        hdrH: Float,
        gap: Float,
        rowItems: Int = 3
    ): GridScrollGeo {
        var n = 0
        for ((k, c) in sections) n += 1 + if (k in collapsed) 0 else c
        if (n == 0 || rowH <= 0f || hdrH <= 0f) return GridScrollGeo(FloatArray(0), 0f, 0f)
        val ys = FloatArray(n)
        var y = 0f
        var i = 0
        for ((k, c) in sections) {
            if (i >= n) break
            ys[i++] = y                       // 节头：独占一行
            y += hdrH + gap
            if (k in collapsed) continue
            var k2 = 0
            while (k2 < c && i < n) {
                val rowY = y                  // 同一行的几个 item 共用 y
                var j = 0
                while (j < rowItems && k2 < c && i < n) {
                    ys[i++] = rowY
                    k2++
                    j++
                }
                y += rowH + gap
            }
        }
        val lastIsHdr = sections.lastOrNull()?.let { it.first in collapsed } ?: true
        val total = if (i == 0) 0f else ys[i - 1] + (if (lastIsHdr) hdrH else rowH)
        return GridScrollGeo(ys, total, rowH + gap)
    }

    /** 实测网格几何（像素）：[0] 照片行高 / [1] 日期节头高（测不到为 0）/ [2] 行间距。 */
    internal fun measureGridGeo(state: LazyGridState): FloatArray {
        val vis = state.layoutInfo.visibleItemsInfo
        if (vis.isEmpty()) return floatArrayOf(0f, 0f, 0f)
        var rowH = 0f
        var hdrH = 0f
        val ys = sortedSetOf<Int>()
        val hByY = HashMap<Int, Int>()
        for (v in vis) {
            val ct = v.contentType
            if (ct != "photo" && ct != "hdr") continue
            if (ct == "photo" && rowH <= 0f) rowH = v.size.height.toFloat()
            if (ct == "hdr" && hdrH <= 0f) hdrH = v.size.height.toFloat()
            ys.add(v.offset.y)
            val old = hByY[v.offset.y]
            if (old == null || v.size.height > old) hByY[v.offset.y] = v.size.height
        }
        // 行间距 = 相邻视觉行 delta - 上一行高度（spacedBy 是常量，取第一个有效值即可）
        var gap = 0f
        var prev: Int? = null
        for (y in ys) {
            val p = prev
            if (p != null) {
                val d = (y - p).toFloat() - (hByY[p] ?: 0)
                if (d > 0f) { gap = d; break }
            }
            prev = y
        }
        return floatArrayOf(rowH, hdrH, gap)
    }

    /** 共享一份滚动几何：滑块绘制、拖动映射、命中判定都用它，避免三处各算一套。
     *  行高/节头高/行距都是布局常量，测到一次就够；sections 或折叠状态变化时重建表。 */
    @Composable
    internal fun rememberGridScrollGeo(
        state: LazyGridState,
        sections: List<Pair<String, Int>>,
        collapsedDates: Set<String>
    ): GridScrollGeo? {
        var geo by remember(sections, collapsedDates) { mutableStateOf<GridScrollGeo?>(null) }
        LaunchedEffect(state, sections, collapsedDates) {
            var tries = 0
            while (tries < 120) {
                val m = measureGridGeo(state)
                val hdr = if (m[1] > 0f) m[1] else ScrollbarHit.hdrH
                if (m[0] > 0f && hdr > 0f && m[2] > 0f) {
                    if (m[1] > 0f) ScrollbarHit.hdrH = m[1]
                    geo = buildGridScrollGeo(sections, collapsedDates, m[0], hdr, m[2])
                    // 诊断：输出真实几何，用来校准 SB_* 阈值（把阈值 ÷ 倍率 = 触发它的手指速度）
                    if (DbgPerf.available) {
                        val g0 = geo!!
                        AppLog.d(
                            "DbgPerf",
                            "geo totalH=${g0.totalH} rowH=${m[0]} hdrH=$hdr gap=${m[2]} " +
                                "stride=${g0.rowStride} items=${g0.itemY.size} " +
                                "vpH=${state.layoutInfo.viewportEndOffset - state.layoutInfo.viewportStartOffset}"
                        )
                    }
                    return@LaunchedEffect
                }
                delay(30)
                tries++
            }
        }
        return geo
    }

    /** 滚动条拖动诊断（2026-10-23 用户要求"把所有参数显示在窗口上"）。
     *  拖动期间由 rememberThumbDragModifier 写入，GridScrollbarOverlay 每 120ms 读一次显示。 */
    internal object SbDiag {
        @Volatile var fingerSpeed = 0f   // 手指速度 px/s
        @Volatile var gain = 0f          // 倍率（内容可滚范围 / 滑块可拖范围）
        @Volatile var gridSpeed = 0f     // 网格滚动速度 px/s
        @Volatile var quantum = 0f       // 当前档位粒度 px（0 = 逐像素）
        @Volatile var step = 0f          // 本帧实际应用的位移 px
        @Volatile var dtMs = 0f          // 相邻触摸事件间隔 ms
        @Volatile var acc = 0f           // 累计手指位移 px
        @Volatile var span = 0f          // 内容可滚范围 px
        @Volatile var events = 0         // 已处理事件数
    }

    /** 日期气泡在**窗口坐标系**里的真实矩形（DateBubble 自己量），滚动条拖动层用它做命中判定 */
    internal object ScrollbarHit {
        @Volatile var bubble: androidx.compose.ui.geometry.Rect? = null
        /** 日期节头实测高度缓存：视口里没节头时（长节滚到中间）用它构建几何表 */
        @Volatile var hdrH = 0f
    }

    /** 滚动条滑块拖动（像素映射版，2026-10-23）。
     *
     *  挂在**网格父 Box** 上：只有「按下点落在滑块上」或「落在日期气泡上」才接管手势，
     *  其它位置的触摸完全不消费，正常上下滑动一点不受影响。
     *
     *  **映射走像素而不是索引**：位移按 `可滚范围 / 滑块可拖范围` 换算成内容像素 y，再查
     *  [GridScrollGeo] 得到 (item 索引, 该 item 内偏移)，`scrollToItem(idx, off)` 一次定位。
     *  用 scrollToItem 而不是 dispatchRawDelta：前者只排布一屏（~9ms），后者按像素逐行
     *  排布（一帧几百格 → 21fps，这是之前"一平滑就卡"的原因）。
     *  中间量用像素，跨日期节头时画面位移才与手指严格成比例，不会跳。
     */
    @Composable
    internal fun rememberThumbDragModifier(
        state: LazyGridState,
        geo: GridScrollGeo?,
        onDragging: (Boolean) -> Unit,
        enabled: Boolean
    ): Modifier {
        if (!enabled) return Modifier
        // 拖动位置**在触摸事件里直接应用**，不再走 delay(8) 的后台轮询：
        // 轮询和 vsync（8.3ms）不同步，某些帧会重复、某些帧跳两倍，读起来就是"一跳一跳"。
        // 触摸事件的节奏本来就跟随 vsync，直接应用最平滑。
        // 手势只写"目标像素"，这条循环**按 vsync 逐帧**追赶：
        // 每帧只吃掉剩余距离的 50%，把"手指 1px → 内容 55px"这一整段摊到 2~3 帧上，
        // 视觉上是短距离平移，而不是一闪 55px。
        // 用 withFrameNanos 而不是 delay(8)：后者与 8.3ms 的刷新周期不同步，
        // 会出现"某帧不动、下一帧走两倍"的节奏抖动（那才是之前"一顿一顿"的来源）。
        val uiScope = rememberCoroutineScope()   // 大位移跳转用（小位移走同步 dispatchRawDelta）

        val targetPix = remember { mutableFloatStateOf(-1f) }
        LaunchedEffect(state, geo) {
            var prevCur = Float.NaN
            var stuckFrames = 0
            while (true) {
                // 空闲时挂起等待目标变化，彻底消除空闲 120Hz 空转
                if (targetPix.floatValue < 0f) {
                    prevCur = Float.NaN
                    stuckFrames = 0
                    snapshotFlow { targetPix.floatValue }.first { it >= 0f }
                }
                withFrameNanos { }
                val g = geo
                val ty = targetPix.floatValue
                if (g == null || ty < 0f || g.itemY.isEmpty()) {
                    targetPix.floatValue = -1f
                    continue
                }
                val ci = state.firstVisibleItemIndex
                if (ci >= g.itemY.size) {
                    targetPix.floatValue = -1f
                    continue
                }
                val cur = g.itemY[ci] + state.firstVisibleItemScrollOffset
                val d = ty - cur
                val ad = kotlin.math.abs(d)
                SbDiag.step = d
                if (ad < 1f) {
                    targetPix.floatValue = -1f
                    continue
                }
                if (ad <= g.rowStride * UiSpec.SCROLLBAR_PIXEL_STEP_ROWS) {
                    val consumed = state.dispatchRawDelta(d * 0.5f)
                    if (kotlin.math.abs(consumed) < 0.5f ||
                        (!prevCur.isNaN() && kotlin.math.abs(cur - prevCur) < 0.5f)
                    ) {
                        if (++stuckFrames >= 3) targetPix.floatValue = -1f
                    } else {
                        stuckFrames = 0
                    }
                    prevCur = cur
                } else {
                    val idx = g.indexAt(ty)
                    val off = (ty - g.itemY[idx]).toInt().coerceAtLeast(0)
                    stuckFrames = 0
                    prevCur = cur
                    uiScope.launch { state.scrollToItem(idx, off) }
                }
            }
        }
        val currentOnDragging by rememberUpdatedState(onDragging)
        val density = LocalDensity.current
        val origin = remember { FloatArray(2) }   // 本节点在窗口中的左上角（换算气泡坐标用）
        return remember(state, density, geo) {
            Modifier
                .onGloballyPositioned {
                    val r = it.boundsInWindow()
                    origin[0] = r.left
                    origin[1] = r.top
                }
                .pointerInput(state, geo) {
                    // 命中区只有两块：滚动条本身（细条，含 10dp 手指容错）+ 日期气泡的真实矩形。
                    // 其它位置一律让给列表，正常上下滑不受影响。
                    val stripPx = with(density) { (UiSpec.SCROLLBAR_THICKNESS + 10.dp).toPx() }
                    val tolPx = with(density) { 8.dp.toPx() }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val info = state.layoutInfo
                        val total = info.totalItemsCount
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        if (total <= 1 || w <= 0f || h <= 0f) return@awaitEachGesture
                        if (down.position.x < w - stripPx && ScrollbarHit.bubble == null) {
                            return@awaitEachGesture
                        }
                        // 滑块几何与绘制同源：都按像素进度算
                        val g = geo
                        val vpH = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
                        val scrollable = if (g != null) (g.totalH - vpH).coerceAtLeast(0f) else 0f
                        val thumbH = if (g != null && scrollable > 0f) {
                            (h * vpH / g.totalH).coerceIn(h * UiSpec.SCROLLBAR_MIN_RATIO, h)
                        } else h
                        val startIdx = state.firstVisibleItemIndex
                        val startPix = if (g != null && startIdx < g.itemY.size) {
                            g.itemY[startIdx] + state.firstVisibleItemScrollOffset
                        } else 0f
                        val thumbTop = if (scrollable > 0f) {
                            (startPix / scrollable).coerceIn(0f, 1f) * (h - thumbH)
                        } else 0f
                        val y = down.position.y
                        val inThumb = down.position.x >= w - stripPx &&
                            y >= thumbTop - tolPx && y <= thumbTop + thumbH + tolPx
                        // 气泡矩形（窗口坐标）→ 换算到本节点坐标
                        val b = ScrollbarHit.bubble
                        val inBubble = b != null &&
                            origin[0] + down.position.x >= b.left &&
                            origin[0] + down.position.x <= b.right &&
                            origin[1] + down.position.y >= b.top &&
                            origin[1] + down.position.y <= b.bottom
                        if (!inThumb && !inBubble) return@awaitEachGesture
                        currentOnDragging(true)
                        // **倍率恒定**：内容可滚范围 / 滑块可拖范围。
                        // 不限制拖动速度 —— 手指怎么拖，内容就怎么跟；拖到轨道顶，内容必到顶。
                        val dragSpan = (h - thumbH).coerceAtLeast(1f)
                        val gain = scrollable / dragSpan
                        var acc = 0f
                        var lastNs = 0L
                        try {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) {
                                    ch.consume()
                                    // 诊断：一次拖动里跳转/微移各多少次（对比两种模式看映射是否不同）
                                    break
                                }
                                val dy = ch.positionChange().y
                                acc += dy
                                ch.consume()
                                val g2 = g
                                if (scrollable > 0f && g2 != null) {
                                    // ---- 分档只看「网格滚动速度」= 手指位移 × 倍率 / 时间 ----
                                    val now = System.nanoTime()
                                    val dt = if (lastNs == 0L) 0.016f
                                    else ((now - lastNs) / 1_000_000_000.0).toFloat()
                                        .coerceIn(0.001f, 0.1f)
                                    lastNs = now
                                    val gridSpeed = kotlin.math.abs(dy * gain) / dt   // px/s
                                    SbDiag.fingerSpeed = kotlin.math.abs(dy) / dt
                                    SbDiag.gain = gain
                                    SbDiag.gridSpeed = gridSpeed
                                    SbDiag.dtMs = dt * 1000f
                                    SbDiag.acc = acc
                                    SbDiag.span = scrollable
                                    SbDiag.events++
                                    val quantum = when {
                                        gridSpeed < UiSpec.SB_SMOOTH_SPEED -> 0f   // 不量化 → 逐像素连续
                                        gridSpeed < UiSpec.SB_MID_SPEED -> UiSpec.SB_MID_STEP
                                        else -> UiSpec.SB_FAST_STEP
                                    }
                                    val raw = (startPix + acc * gain).coerceIn(0f, scrollable)
                                    // 量化到 quantum 的整数倍：网格位置只落在这些格点上 → 一次跳一个粒度
                                    val target = if (quantum > 0f) {
                                        (kotlin.math.round(raw / quantum) * quantum).coerceIn(0f, scrollable)
                                    } else raw
                                    SbDiag.quantum = quantum

                                    // 只写目标，真正的滚动交给下面按 vsync 逐帧追赶的循环
                                    targetPix.floatValue = target
                                }
                            }
                        } finally {
                            targetPix.floatValue = -1f
                            currentOnDragging(false)
                        }
                    }
                }
        }
    }

    /** 节头日期胶囊：点击折叠/展开当天照片（合并/文件模式共用）。
     *  折叠态：箭头旋转 -90° + 胶囊变淡；
     *  日期胶囊后紧跟一枚「视频 N」胶囊（琥珀色，0 个不显示）——当天视频数；
     *  当天有已选中照片时，日期胶囊旁独立显示"已选 N"计数胶囊
     *  （不用 ✓ —— 避免与已下载标记混淆）。
     *  折叠语义 = 只藏不见：totalCount 始终显示当天原始照片数（Q4=B，不含视频）。 */
    @Composable
internal fun MainActivity.DateHeaderPill(
        dateKey: String,
        totalCount: Int,
        videoCount: Int,
        collapsed: Boolean,
        selectedInDay: Int,
        onToggle: () -> Unit,
        // 由列表侧传入 Modifier.animateItem(...)：整天被删/新增时与照片同步淡入淡出 + 重排
        modifier: Modifier = Modifier
    ) {
        val arrow by animateFloatAsState(
            if (collapsed) -90f else 0f,
            animationSpec = tween(UiSpec.STANDARD),
            label = "foldArrow"
        )
        Row(
            modifier.padding(top = 8.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(UiSpec.ROUND_LARGE),
                color = if (collapsed) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = UiSpec.PILL_DIM)
                else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(UiSpec.ROUND_LARGE)).clickable(onClick = onToggle)
            ) {
                Row(
                    Modifier.padding(start = UiSpec.PILL_HPAD, end = 5.dp, top = UiSpec.PILL_VPAD, bottom = UiSpec.PILL_VPAD),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        vm.dateLabel(dateKey, totalCount, videoCount),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Icon(
                        Icons.Filled.ArrowDropDown,
                        contentDescription = if (collapsed) "展开当天照片" else "折叠当天照片",
                        modifier = Modifier.size(UiSpec.ICON_SM).graphicsLayer { rotationZ = arrow },
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            // 选中计数胶囊：与日期胶囊独立，避免挤占日期/箭头空间；"已选"前缀消除歧义
            if (collapsed && selectedInDay > 0) {
                Surface(
                    shape = RoundedCornerShape(UiSpec.ROUND_SMALL),
                    color = MaterialTheme.colorScheme.primary
                ) {
                    Text(
                        "已选 $selectedInDay",
                        Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }
    }

    /** 筛选卡片（毛玻璃底部弹层）：文件类型(单选) / 下载状态(单选：全部/未下载/已下载) / 拍摄日期(起止)。
     *  实时生效，右上角重置；样式对照用户提供的参考图（去掉连拍与保护）。
     *  玻璃面：M3 把 modifier 挂在 align(TopCenter) 的外层、下滑 offset 在其内侧，
     *  玻璃修饰器挂 modifier 参数会画到屏幕顶部 —— 故改为在弹层内容内包一层
     *  Box，玻璃底材 matchParentSize 铺在内容底下（位置随弹层，坐标正确）。 */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
internal fun MainActivity.FilterSheet(onDismiss: () -> Unit) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = Color.Transparent,
            dragHandle = null
        ) {
            Box(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .matchParentSize()
                        .then(
                            glassBackdropModifier(
                                tint = UiSpec.glassTint(vm.darkModeOn),
                                blur = UiSpec.GLASS_BLUR
                            )
                        )
                )
                Column(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 28.dp)
                ) {
                    // 自绘拖拽把手：替代 M3 dragHandle（把手区也要被毛玻璃覆盖，
                    // 否则把手条与内容区上下两截观感割裂）；包一层 fillMaxWidth
                    // 居中，还原 M3 原版把手的水平居中位（直接放 Column 会靠 start）
                    Box(
                        Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) { BottomSheetDefaults.DragHandle() }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FunnelIcon(MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "筛选",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f)
                    )
                    ActionPill("重置") { vm.resetFilter() }
                }
                Spacer(Modifier.height(6.dp))
                // 合并模式下每个格子已同时呈现 JPG+NEF，格式筛选行隐藏（①b）
                if (!vm.mergePairs.value) {
                    Text("文件类型", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterBigButton("全部", vm.filterFormat.value == "全部", Modifier.weight(1f)) {
                            vm.filterFormat.value = "全部"
                        }
                        FilterBigButton("JPG", vm.filterFormat.value == "JPG", Modifier.weight(1f)) {
                            vm.filterFormat.value = "JPG"
                        }
                        FilterBigButton("NEF", vm.filterFormat.value == "NEF", Modifier.weight(1f)) {
                            vm.filterFormat.value = "NEF"
                        }
                    }
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.padding(vertical = 14.dp)
                    )
                }
                Text("下载状态", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                // 与文件类型同款单选三按钮：全部 / 未下载 / 已下载
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterBigButton("全部", vm.filterDl.value == "全部", Modifier.weight(1f)) {
                        vm.filterDl.value = "全部"
                    }
                    FilterBigButton("未下载", vm.filterDl.value == "未下载", Modifier.weight(1f)) {
                        vm.filterDl.value = "未下载"
                    }
                    FilterBigButton("已下载", vm.filterDl.value == "已下载", Modifier.weight(1f)) {
                        vm.filterDl.value = "已下载"
                    }
                }
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.padding(vertical = 14.dp)
                )
                Text("拍摄日期", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DateField(
                        label = "开始",
                        value = vm.filterStart.value,
                        onSet = { vm.filterStart.value = it },
                        onClear = { vm.filterStart.value = null },
                        modifier = Modifier.weight(1f)
                    )
                    DateField(
                        label = "结束",
                        value = vm.filterEnd.value,
                        onSet = { vm.filterEnd.value = it },
                        onClear = { vm.filterEnd.value = null },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            }
        }
    }

    /** 带标签的勾选框（多选下载格式选择） */
    @Composable
internal fun MainActivity.LabeledCheckbox(label: String, state: androidx.compose.runtime.MutableState<Boolean>) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { state.value = !state.value }
        ) {
            Checkbox(checked = state.value, onCheckedChange = { state.value = it })
            Text(label, style = MaterialTheme.typography.bodyMedium)
        }
    }

    /** 文件类型大按钮（选中=主题色实底白字，未选=浅灰底） */
    @Composable
internal fun MainActivity.FilterBigButton(
        text: String,
        selected: Boolean,
        modifier: Modifier = Modifier,
        onClick: () -> Unit
    ) {
        Box(
            modifier
                .clip(RoundedCornerShape(UiSpec.ROUND_LARGE))
                .background(if (selected) UiSpec.accentDeep(vm.darkModeOn) else MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = onClick)
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text,
                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }

    /** 日期字段：显示标签 + 当前值（"不限"或 yyyy-MM-dd），点按弹日历，有值时带清除 */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
internal fun MainActivity.DateField(
        label: String,
        value: String?,
        onSet: (String) -> Unit,
        onClear: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        var open by remember { mutableStateOf(false) }
        Box(
            modifier
                .clip(RoundedCornerShape(UiSpec.ROUND_LARGE))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable { open = true }
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        if (value != null && value.length == 8)
                            "${value.substring(0, 4)}-${value.substring(4, 6)}-${value.substring(6, 8)}"
                        else "不限",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (value != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (value != null) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "清除$label",
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { onClear() },
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        if (open) {
            val init = value?.let { keyToMillis(it) }
            val st = rememberDatePickerState(initialSelectedDateMillis = init)
            // 用 Popup 而非 DatePickerDialog：独立 Dialog window 会被仍在前台的
            // ModalBottomSheet window 盖住下半部（window Z 序不受 Compose 树控制，
            // 两层半透明内容叠印成"内外两圈"）；Popup 是 attached window，
            // 恒在其宿主（筛选面板）之上。遮罩与玻璃卡片自己排布，效果与其他弹窗一致
            Popup(
                onDismissRequest = { open = false },
                alignment = Alignment.TopStart,
                properties = PopupProperties(
                    focusable = true,
                    usePlatformDefaultWidth = false,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = true
                )
            ) {
                // Popup 的内容测量约束不是全屏，fillMaxSize 会缩成卡片大小
                // ——用 requiredSize 强制铺满屏幕；不画遮罩（筛选面板自带
                // 暗化，再叠一层 MASK 会"整屏再暗一下"），只做点击捕获层
                val config = LocalConfiguration.current
                Box(
                    Modifier
                        .requiredSize(
                            config.screenWidthDp.dp,
                            config.screenHeightDp.dp
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { open = false }
                ) {
                    Surface(
                        Modifier
                            .align(Alignment.Center)
                            .padding(start = 24.dp, end = 24.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { }
                            .then(
                                glassBackdropModifier(
                                    shape = MaterialTheme.shapes.extraLarge,
                                    tint = UiSpec.glassTint(vm.darkModeOn),
                                    border = UiSpec.glassBorder(vm.darkModeOn),
                                    blur = UiSpec.GLASS_BLUR,
                                    shadow = UiSpec.GLASS_SHADOW
                                )
                            ),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = Color.Transparent
                    ) {
                        Column {
                            // containerColor 透明：DatePicker 内部头部/日历容器各自
                            // .background(colors.containerColor)，不传会盖住玻璃
                            DatePicker(
                                state = st,
                                colors = DatePickerDefaults.colors(containerColor = Color.Transparent)
                            )
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp, end = 6.dp),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(onClick = { open = false }) { Text("取消") }
                                TextButton(onClick = {
                                    st.selectedDateMillis?.let { onSet(millisToKey(it)) }
                                    open = false
                                }) { Text("确定") }
                            }
                        }
                    }
                }
            }
        }
    }

internal fun millisToKey(ms: Long): String {
    // Material3 DatePicker 按 UTC 00:00:00 返回/接收选中日期毫秒值，必须用 ZoneOffset.UTC 换算，
    // 否则在 UTC+8 等东时区会出现选中日期整体少一天的问题。
    val d = java.time.Instant.ofEpochMilli(ms)
        .atZone(java.time.ZoneOffset.UTC).toLocalDate()
    return "%04d%02d%02d".format(d.year, d.monthValue, d.dayOfMonth)
}

/** "YYYYMMDD" → DatePicker 毫秒（UTC 当天 0 点） */
internal fun keyToMillis(key: String): Long? = try {
    java.time.LocalDate.of(
        key.substring(0, 4).toInt(),
        key.substring(4, 6).toInt(),
        key.substring(6, 8).toInt()
    ).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
} catch (_: Exception) {
    null
}
/** 分节起始索引前缀表：`starts[i]` = 第 i 节节头的 item index，`starts[n]` = item 总数。
 *  [sections] = (dateKey, 该节格数) 按显示顺序；折叠节只渲染 1 个节头条目。
 *  置顶胶囊/滚动条气泡要在每次 layoutInfo 变化时定位"当前是哪个日期"，
 *  原实现用 for 循环逐个累加 → 快滑时每帧 O(天数)；这里预计算一次，之后二分 O(log n)。 */
internal fun sectionStartIndex(sections: List<Pair<String, Int>>, collapsed: Set<String>): IntArray {
    val starts = IntArray(sections.size + 1)
    var acc = 0
    for (i in sections.indices) {
        starts[i] = acc
        val (key, n) = sections[i]
        acc += 1 + if (key in collapsed) 0 else n
    }
    starts[sections.size] = acc
    return starts
}

/** 二分查 [firstIdx] 落在哪个分节（-1 = 越界/空表） */
internal fun sectionIndexAt(starts: IntArray, firstIdx: Int): Int {
    var lo = 0
    var hi = starts.size - 2
    var hit = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (starts[mid] <= firstIdx) { hit = mid; lo = mid + 1 } else hi = mid - 1
    }
    return hit
}


/** 诊断：只统计格子自身的布局耗时（与网格簿记分开），写进 DbgPerf.cellMeasNs */
internal fun Modifier.dbgCellMeasure(): Modifier =
    if (!DbgPerf.available) this
    else this.layout { measurable, constraints ->
        val t0 = System.nanoTime()
        val p = measurable.measure(constraints)
        DbgPerf.cellMeasNs += System.nanoTime() - t0
        layout(p.width, p.height) { p.place(0, 0) }
    }
