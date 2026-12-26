package com.shinemeow.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/* =====================================================================
 *  遥控拍摄页（2026-10-19 二次重排，用户口述定稿）
 *  ---------------------------------------------------------------------
 *  布局：顶条（关闭/状态/电池 + 右上角「取景开关」「构图」）→ 取景区（宽度撑满，
 *  比例跟随相机取景帧，已持久化 + 变化动画）→ 面板区（参数/构图/对焦互斥直出，不遮取景）→
 *  底行（参数 / 对焦胶囊 / 大快门）。整页背景 = 磨砂半透（UiSpec.MASK 纱 +
 *  主内容模糊，与全屏预览同款），不再是纯黑。
 *  ===================================================================== */

/** 遥控页互斥面板（NONE=全收起） */
enum class RemoteSheet { NONE, PARAMS, GRID, FOCUS, HIST, PEAK }

@Composable
internal fun MainActivity.RemoteScreen(
    vm: MainViewModel,
    contentLayer: GraphicsLayer,
    glassLayer: GraphicsLayer,
    onBack: () -> Unit
) {
    // 磨砂半透：白纱提亮（深色主题）+ 背后主内容模糊，比预览页的暗纱更白（用户定）
    Surface(Modifier.fillMaxSize(), color = UiSpec.remoteVeil(vm.darkModeOn)) {
            Column(Modifier.fillMaxSize()) {
                RemoteTopBar(vm, onBack)
                Spacer(Modifier.height(12.dp))   // 顶栏与取景框之间的呼吸空间
            // 取景框比例 = VM 里记录的**最近一帧实测比例**（持久化）：第一帧到达前就按正确比例铺框，
            // 不再"开页先 4:3、首帧到了跳一下"（2026-10-22 用户定）。换画幅/切 DX/改取景尺寸
            // 导致比例变化时用动画过渡；首帧不动画（animateFloatAsState 初值即目标值）。
            val bmp = vm.lvFrame.value
            val finderAspect by animateFloatAsState(
                targetValue = vm.lvFrameAspect.value,
                animationSpec = tween(UiSpec.EMPHASIS, easing = FastOutSlowInEasing),
                label = "finderAspect"
            )
            // 大圆角胶囊框：描边 + 裁切（占位黑框/降级文案/气泡一并收进框内）
            val finderShape = RoundedCornerShape(UiSpec.REMOTE_FINDER_RADIUS)
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = UiSpec.REMOTE_SHEET_HPAD)
                    .aspectRatio(finderAspect)
                    .clip(finderShape)
                    .border(1.5.dp, UiSpec.REMOTE_FINDER_BORDER, finderShape),
                contentAlignment = Alignment.Center
            ) {
                when {
                    !vm.lvEnabled.value -> LvOffPlaceholder(vm, Modifier.fillMaxSize())
                    vm.lvSupported.value == false -> Text(
                        vm.lvText.value.ifEmpty { "当前连接方式不支持实时取景" },
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(horizontal = 30.dp)
                    )
                    bmp != null -> FrameBox(vm, bmp)
                    else -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            vm.lvText.value,
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                // 拍摄结果气泡：锚定取景区内底部
                CaptureBubble(
                    vm, contentLayer, glassLayer,
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                )
                // 取景框左上角：曝光档位（M/P/A/S/AUTO）+ 拍摄模式标志（相机/摄影机）。
                // 2026-10-22 用户要求：一眼能看出当前是拍照还是录像，做成极简线条小图标。
                Row(
                    Modifier.align(Alignment.TopStart).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    vm.expMode.value?.let { FinderBadge(vm.expModeLabel()) }
                    ModeGlyphBadge(vm.camVideoMode.value == true)
                }
                // 实测取景帧率：右上角（2s 统计窗口；停流后 lvFrame 为空自然消失）
                if (vm.lvFrame.value != null) {
                    vm.lvFps.value?.let { fps ->
                        FinderBadge(
                            "%.0f fps".format(fps),
                            Modifier.align(Alignment.TopEnd).padding(8.dp)
                        )
                    }
                }
            }
            // 面板区：互斥面板直出（占取景区与底行之间的全部空间，不遮取景、不推挤底行）
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.BottomCenter
            ) {
                // ⚠️ 面板高于槽位时必须限高（R9 参数变多后实测：底部对齐 + 超高 = 顶部
                // 「相机参数」标题被裁掉，且看不出可滚动）——限高后 SheetPanel 内部滚动。
                val sheetMaxH = (maxHeight - UiSpec.REMOTE_SHEET_VPAD * 2).coerceAtLeast(0.dp)
                val sheet = vm.remoteSheet.value
                var lastSheet by remember { mutableStateOf(RemoteSheet.PARAMS) }
                if (sheet != RemoteSheet.NONE) lastSheet = sheet
                // ⚠️ 全限定调用：面板区在 Column 内的 Box 中，裸名会被隐式解析成
                // ColumnScope.AnimatedVisibility 扩展（Kotlin 拒绝隐式跨接收者调用）
                androidx.compose.animation.AnimatedVisibility(
                    visible = sheet != RemoteSheet.NONE,
                    enter = slideInVertically(tween(UiSpec.STANDARD)) { it / 2 } +
                        fadeIn(tween(UiSpec.QUICK)),
                    exit = slideOutVertically(tween(UiSpec.QUICK)) { it / 2 } +
                        fadeOut(tween(UiSpec.QUICK)),
                    modifier = Modifier.padding(
                        horizontal = UiSpec.REMOTE_SHEET_HPAD,
                        vertical = UiSpec.REMOTE_SHEET_VPAD
                    )
                ) {
                    AnimatedContent(
                        targetState = lastSheet,
                        transitionSpec = { fadeIn(tween(UiSpec.QUICK)) togetherWith fadeOut(tween(UiSpec.QUICK)) },
                        modifier = Modifier.heightIn(max = sheetMaxH),
                        label = "remoteSheet"
                    ) { s ->
                        when (s) {
                            RemoteSheet.PARAMS -> ParamSheet(vm)
                            RemoteSheet.GRID -> GridSheet(vm)
                            RemoteSheet.FOCUS -> FocusSheet(vm)
                            RemoteSheet.HIST -> HistSheet(vm)
                            RemoteSheet.PEAK -> PeakSheet(vm)
                            RemoteSheet.NONE -> {}
                        }
                    }
                }

            }
            RemoteBottomRow(vm)
        }
    }
}

/* ---------- 顶条：关闭 + 电池图标 + 右上角「取景开关」「构图」（自绘图标，同主页顶栏规格） ---------- */

@Composable
private fun RemoteTopBar(vm: MainViewModel, onBack: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            // 上边距绑定首页设置（设置·外观「顶栏上边距」）；行高与首页顶栏对齐：
            // 同为 34dp 按钮行、无额外垂直 padding（M3 IconButton 48dp 会让顶栏偏高，弃用）
            .padding(top = vm.topBarGapDp.value.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 关闭按钮：与首页顶栏同规格的 34dp 方钮
        Box(
            Modifier
                .size(UiSpec.TOPBAR_BTN)
                .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
                .background(UiSpec.REMOTE_PILL_BG)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Close,
                contentDescription = "关闭",
                tint = Color.White,
                modifier = Modifier.size(UiSpec.ICON_STD)
            )
        }
        Spacer(Modifier.weight(1f))
        // 电池徽标：躺倒电池壳内嵌电量数字，颜色随电量变化（≥50 主色 / 20~49 琥珀 / <20 红）
        BatteryBadge(vm)
        Spacer(Modifier.width(10.dp))
        // 右上角：取景开关 + 构图入口（自绘图标，与主页顶栏按钮同外观规格）
        RemoteTopIconButton(
            on = vm.lvEnabled.value, enabled = true, dark = vm.darkModeOn,
            icon = { LvFinderIcon(it, Modifier) }
        ) { vm.setLvEnabled(!vm.lvEnabled.value) }
        Spacer(Modifier.width(8.dp))
        // 构图：仅在取景开启时可点（关闭取景变灰禁点，VM 侧同时收起已弹出的构图卡片）；
        // 选中色 = 卡片弹出中（不再绑定 remoteGrid，修「恒选中」bug）
        RemoteTopIconButton(
            on = vm.remoteSheet.value == RemoteSheet.GRID,
            enabled = vm.lvEnabled.value,
            dark = vm.darkModeOn,
            icon = { GridIcon(it, Modifier) }
        ) { vm.setRemoteSheet(RemoteSheet.GRID) }
        Spacer(Modifier.width(8.dp))
        // 直方图：选中色 = 已开启（关/亮度/RGB 三态），点开面板切换
        RemoteTopIconButton(
            on = vm.histMode.value != 0,
            enabled = vm.lvEnabled.value,
            dark = vm.darkModeOn,
            icon = { HistIcon(it, Modifier) }
        ) { vm.setRemoteSheet(RemoteSheet.HIST) }
        Spacer(Modifier.width(8.dp))
        // 峰值对焦：选中色 = 已开启；点开面板调颜色/灵敏度
        RemoteTopIconButton(
            on = vm.peakOn.value,
            enabled = vm.lvEnabled.value,
            dark = vm.darkModeOn,
            icon = { PeakIcon(it, Modifier) }
        ) { vm.setRemoteSheet(RemoteSheet.PEAK) }
    }
}

/** 躺倒电池徽标：壳内嵌当前电量数字；填充比例 = 电量。
 *  颜色固定不随主题（2026-10-19 用户定）：>70 绿 / 36~70 琥珀 / ≤35 红 */
@Composable
private fun BatteryBadge(vm: MainViewModel) {
    val pct = vm.batteryPct.value ?: return
    val fill = when {
        pct > 70 -> UiSpec.BATT_GREEN
        pct > 35 -> UiSpec.BATT_AMBER
        else -> UiSpec.BATT_RED
    }
    val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    Canvas(Modifier.size(width = 40.dp, height = 20.dp)) {
        val stroke = 1.5.dp.toPx()
        val bodyH = size.height
        val nubW = 3.dp.toPx()
        val bodyW = size.width - nubW - 2.dp.toPx()
        // 电池壳
        drawRoundRect(
            Color.White.copy(alpha = 0.8f),
            topLeft = Offset.Zero, size = Size(bodyW, bodyH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
            style = Stroke(stroke)
        )
        // 正极凸头
        drawRoundRect(
            Color.White.copy(alpha = 0.8f),
            topLeft = Offset(bodyW + 1.dp.toPx(), bodyH * 0.28f),
            size = Size(nubW, bodyH * 0.44f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx())
        )
        // 电量填充（比例 = 电量；贴边大填充）
        val pad = stroke + 0.5.dp.toPx()
        val fw = (bodyW - pad * 2) * (pct / 100f)
        if (fw > 0f) {
            drawRoundRect(
                fill,
                topLeft = Offset(pad, pad),
                size = Size(fw, bodyH - pad * 2),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
            )
        }
        // 电量数字（居中，带黑影保证浅色填充/浅背景上可读）
        // 这里绕开 Typography 自己量文字，tnum 得显式带：9→88 也等宽，居中度不抖
        val tl = textMeasurer.measure(
            "$pct",
            androidx.compose.ui.text.TextStyle(
                fontSize = 12.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                color = Color.White,
                fontFeatureSettings = com.shinemeow.app.ui.theme.TNUM,
                shadow = androidx.compose.ui.graphics.Shadow(
                    Color(0x99000000), Offset(0f, 1f), blurRadius = 3f
                )
            )
        )
        drawText(
            tl,
            topLeft = Offset((bodyW - tl.size.width) / 2f, (bodyH - tl.size.height) / 2f)
        )
    }
}

/** 顶栏 34dp 图标按钮（与主页顶栏同外观规格）：选中 = 主色底，禁用 = 图标淡化 */
@Composable
private fun RemoteTopIconButton(
    on: Boolean,
    enabled: Boolean,
    dark: Boolean,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit
) {
    val active = on && enabled
    Box(
        Modifier
            .size(UiSpec.TOPBAR_BTN)
            .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
            .background(if (active) UiSpec.accent(dark) else UiSpec.REMOTE_PILL_BG)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        icon(
            when {
                !enabled -> Color.White.copy(alpha = 0.35f)
                active -> Color.White
                else -> Color.White.copy(alpha = 0.85f)
            }
        )
    }
}

/** 取景图标：四角取景括号 + 中心对焦点（自绘，与主页顶栏图标同风格） */
@Composable
private fun LvFinderIcon(color: Color, modifier: Modifier) {
    Canvas(modifier.size(18.dp)) {
        val w = size.width; val h = size.height
        val inset = w * 0.10f; val len = w * 0.30f
        val s = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round)
        // 四角括号
        drawLine(color, Offset(inset, inset + len), Offset(inset, inset), s.width, cap = s.cap)
        drawLine(color, Offset(inset, inset), Offset(inset + len, inset), s.width, cap = s.cap)
        drawLine(color, Offset(w - inset - len, inset), Offset(w - inset, inset), s.width, cap = s.cap)
        drawLine(color, Offset(w - inset, inset), Offset(w - inset, inset + len), s.width, cap = s.cap)
        drawLine(color, Offset(w - inset, h - inset - len), Offset(w - inset, h - inset), s.width, cap = s.cap)
        drawLine(color, Offset(w - inset, h - inset), Offset(w - inset - len, h - inset), s.width, cap = s.cap)
        drawLine(color, Offset(inset + len, h - inset), Offset(inset, h - inset), s.width, cap = s.cap)
        drawLine(color, Offset(inset, h - inset), Offset(inset, h - inset - len), s.width, cap = s.cap)
        // 中心对焦点
        drawCircle(color, radius = w * 0.09f, center = Offset(w / 2f, h / 2f))
    }
}

/** 构图图标：3×3 构图网格（自绘） */
@Composable
private fun GridIcon(color: Color, modifier: Modifier) {
    Canvas(modifier.size(18.dp)) {
        val w = size.width; val h = size.height
        val inset = w * 0.08f
        val s = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round)
        drawRoundRect(
            color,
            topLeft = Offset(inset, inset),
            size = Size(w - inset * 2, h - inset * 2),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()),
            style = s
        )
        val x1 = inset + (w - inset * 2) / 3f
        val x2 = inset + (w - inset * 2) * 2f / 3f
        drawLine(color, Offset(x1, inset), Offset(x1, h - inset), s.width, cap = s.cap)
        drawLine(color, Offset(x2, inset), Offset(x2, h - inset), s.width, cap = s.cap)
        val y1 = inset + (h - inset * 2) / 3f
        val y2 = inset + (h - inset * 2) * 2f / 3f
        drawLine(color, Offset(inset, y1), Offset(w - inset, y1), s.width, cap = s.cap)
        drawLine(color, Offset(inset, y2), Offset(w - inset, y2), s.width, cap = s.cap)
    }
}

/** 直方图图标：小方框 + 四根柱条（自绘，与取景/构图图标同风格） */
@Composable
private fun HistIcon(color: Color, modifier: Modifier) {
    Canvas(modifier.size(18.dp)) {
        val w = size.width; val h = size.height
        val inset = w * 0.10f
        val s = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round)
        drawRoundRect(
            color,
            topLeft = Offset(inset, inset),
            size = Size(w - inset * 2, h - inset * 2),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()),
            style = s
        )
        // 柱条：内部起止留 22% 边距，四条高度错落，像直方图轮廓
        val innerW = (w - inset * 2) * 0.72f
        val left = inset + (w - inset * 2) * 0.14f
        val base = h - inset - (h - inset * 2) * 0.18f
        val maxH = (h - inset * 2) * 0.56f
        val hs = floatArrayOf(0.28f, 0.62f, 0.44f, 0.20f)
        val barW = 1.6.dp.toPx()
        hs.forEachIndexed { i, v ->
            val x = left + innerW * i / 3f
            drawLine(color, Offset(x, base), Offset(x, base - maxH * v), barW, cap = StrokeCap.Round)
        }
    }
}

/** 峰值对焦图标：山峰轮廓 + 山尖高亮短线（表示"边缘被描出来"） */
@Composable
private fun PeakIcon(color: Color, modifier: Modifier) {
    Canvas(modifier.size(18.dp)) {
        val w = size.width; val h = size.height
        val s = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path()
        p.moveTo(w * 0.08f, h * 0.78f)
        p.lineTo(w * 0.36f, h * 0.40f)
        p.lineTo(w * 0.54f, h * 0.62f)
        p.lineTo(w * 0.70f, h * 0.48f)
        p.lineTo(w * 0.92f, h * 0.78f)
        drawPath(p, color, style = s)
        // 主峰尖上的高亮短线
        drawLine(
            color, Offset(w * 0.28f, h * 0.30f), Offset(w * 0.44f, h * 0.30f),
            1.5.dp.toPx(), cap = StrokeCap.Round
        )
    }
}

/* ---------- 取景区：Fit 帧 + 叠加层 + 点按对焦 ---------- */
@Composable
private fun FrameBox(vm: MainViewModel, bmp: android.graphics.Bitmap) {
    // 直接铺满取景容器（容器比例 = 相机帧比例，见 RemoteScreen 顶部 lvFrameAspect）：
    // FillBounds 保持"整帧→显示区"的归一化映射，点按对焦坐标不失真；
    // 比例变化动画的 300ms 内会有轻微拉伸，属过渡态（静止时零变形）
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { off ->
                    if (size.width <= 0 || size.height <= 0) return@detectTapGestures
                    vm.tapFocus(off.x / size.width, off.y / size.height)
                }
            }
    ) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )
        // 峰值对焦叠加：App 端 Sobel 结果，与画面同比例铺满（不吃手势）
        if (vm.peakOn.value) vm.lvPeak.value?.let { pb ->
            PeakingOverlay(pb, Modifier.fillMaxSize())
        }
        CompositionGrid(
            GridType.fromOrdinal(vm.remoteGrid.value),
            Modifier.fillMaxSize()
        )
        if (vm.lvLevelOn.value) vm.lvLevelDeg.value?.let { deg ->
            CameraLevelOverlay(deg, Modifier.fillMaxSize())
        }
        vm.afBox.value?.let { box ->
            Canvas(Modifier.fillMaxSize()) {
                val sz = size.minDimension * UiSpec.AF_BOX_SCALE
                val cx = box.nx * size.width
                val cy = box.ny * size.height
                val color = if (box.green) UiSpec.AF_BOX_GREEN else UiSpec.AF_BOX_RED
                drawRect(
                    color,
                    topLeft = Offset(cx - sz / 2f, cy - sz / 2f),
                    size = Size(sz, sz),
                    style = Stroke(2.dp.toPx())
                )
                drawCircle(color, radius = 1.5.dp.toPx(), center = Offset(cx, cy))
            }
        }
        // 直方图小窗：左下角（关=不组合；数据未到只画空窗）
        HistogramOverlay(
            vm.lvHist.value, vm.histMode.value,
            Modifier.align(Alignment.BottomStart).padding(UiSpec.HIST_PAD)
        )
    }
}

/** 参数面板里的组内说明行（灰置原因 / USB 通道限制 / 取景说明）：
 *  **出现与消失都带淡入 + 高度展开动画**——说明行一出现会占走一行高度，硬跳会让整块面板往下弹。
 *  text 为 null 时收起（内容保留一份，避免消失动画中途文字变空）。 */
@Composable
private fun ParamNote(text: String?, color: Color) {
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(tween(160)) + expandVertically(tween(160)),
        exit = fadeOut(tween(120)) + shrinkVertically(tween(120))
    ) {
        Text(
            text ?: "",
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
        )
    }
}

/** 取景框信息胶囊（2026-10-19）：小胶囊包裹、长度随内容自适应。
 *  统一挂载取景框内叠加信息（当前 = 曝光档位；后续 AF 框信息/直方图等走同款） */
@Composable
private fun FinderBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .heightIn(min = UiSpec.REMOTE_BADGE_H)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .border(0.8.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
        )
    }
}

/** 取景内拍摄模式标志：拍照 = 小相机，录像 = 小摄影机。
 *  纯 Canvas 线条（material-icons-core 没这两个图），外框与 FinderBadge 同款胶囊。 */
@Composable
private fun ModeGlyphBadge(video: Boolean) {
    Box(
        Modifier
            .height(UiSpec.REMOTE_BADGE_H)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .border(0.8.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(width = 15.dp, height = 13.dp)) {
            val w = size.width
            val h = size.height
            val stroke = 1.2.dp.toPx()
            val white = Color.White
            if (video) {
                // 摄影机：机身 + 右侧梯形镜头
                drawRoundRect(
                    white,
                    topLeft = Offset(w * 0.02f, h * 0.22f),
                    size = Size(w * 0.64f, h * 0.58f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.08f),
                    style = Stroke(stroke)
                )
                val lens = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.68f, h * 0.40f)
                    lineTo(w * 0.98f, h * 0.16f)
                    lineTo(w * 0.98f, h * 0.86f)
                    lineTo(w * 0.68f, h * 0.62f)
                    close()
                }
                drawPath(lens, white, style = Stroke(stroke))
            } else {
                // 相机：机身 + 顶部取景凸起 + 镜头
                drawRoundRect(
                    white,
                    topLeft = Offset(w * 0.02f, h * 0.28f),
                    size = Size(w * 0.96f, h * 0.60f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.10f),
                    style = Stroke(stroke)
                )
                // 顶部取景凸起：水平居中（0.37 + 0.26/2 = 0.50w）
                drawRoundRect(
                    white,
                    topLeft = Offset(w * 0.37f, h * 0.08f),
                    size = Size(w * 0.26f, h * 0.20f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.04f),
                    style = Stroke(stroke)
                )
                drawCircle(
                    white,
                    radius = h * 0.17f,
                    center = Offset(w * 0.5f, h * 0.58f),
                    style = Stroke(stroke)
                )
            }
        }
    }
}

/** 取景关闭占位（覆盖整个取景区，比例同相机帧）：一键重新起流 */
@Composable
private fun LvOffPlaceholder(vm: MainViewModel, modifier: Modifier) {
    Box(modifier.background(Color.Black.copy(alpha = 0.75f)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(56.dp)) {
                val w = size.width; val h = size.height
                drawRoundRect(
                    Color.White.copy(alpha = 0.35f),
                    topLeft = Offset(w * 0.15f, h * 0.3f),
                    size = Size(w * 0.7f, h * 0.45f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.08f),
                    style = Stroke(2.dp.toPx())
                )
                drawLine(
                    Color.White.copy(alpha = 0.55f),
                    Offset(w * 0.2f, h * 0.2f), Offset(w * 0.8f, h * 0.8f),
                    strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "取景已关闭",
                color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(14.dp))
            RemoteToolPill("开启取景", on = false, dark = vm.darkModeOn) {
                vm.setLvEnabled(true)
            }
        }
    }
}

/* ---------- 底行：参数 / 对焦胶囊 / 大快门 ---------- */

/** 录制计时文案：mm:ss（满 1 小时转 h:mm:ss） */
private fun movieTimeText(sec: Int): String =
    if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60)
    else "%02d:%02d".format(sec / 60, sec % 60)

@Composable
private fun RemoteBottomRow(vm: MainViewModel) {
    val dark = vm.darkModeOn
    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 参数入口：点开直接弹出参数调整面板（无摘要态）
        Box(
            Modifier
                .height(UiSpec.REMOTE_MODE_H)
                .widthIn(min = UiSpec.REMOTE_MODE_MINW)
                .clip(RoundedCornerShape(UiSpec.REMOTE_MODE_H / 2))
                .background(
                    if (vm.remoteSheet.value == RemoteSheet.PARAMS) UiSpec.accent(dark)
                    else UiSpec.REMOTE_PILL_BG
                )
                .clickable { vm.setRemoteSheet(RemoteSheet.PARAMS) }
                .padding(horizontal = UiSpec.REMOTE_MODE_HPAD),
            contentAlignment = Alignment.Center
        ) {
            Text("参数", color = Color.White, style = MaterialTheme.typography.titleSmall)
        }
        // 对焦模式胶囊（T4/R1）：双段文本「AF-S · 单点」/「MF」，点开对焦面板。
        // 文案长度随对焦模式/AF 区域变化（「MF」↔「AF-C · 自动·动物」），
        // 内边距保证不顶边，animateContentSize 让宽度增长/收缩有过渡而不是硬跳。
        Box(
            Modifier
                .height(UiSpec.REMOTE_MODE_H)
                .widthIn(min = UiSpec.REMOTE_MODE_MINW)
                .clip(RoundedCornerShape(UiSpec.REMOTE_MODE_H / 2))
                .background(
                    if (vm.remoteSheet.value == RemoteSheet.FOCUS) UiSpec.accent(dark)
                    else UiSpec.REMOTE_PILL_BG
                )
                .clickable { vm.setRemoteSheet(RemoteSheet.FOCUS) }
                .animateContentSize(tween(UiSpec.STANDARD))
                .padding(horizontal = UiSpec.REMOTE_MODE_HPAD),
            contentAlignment = Alignment.Center
        ) {
            Text(
                vm.focusCapsuleLabel(),
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                softWrap = false,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
        // R15：档位决定大按钮形态——照片档=连拍快门（按下即发、松手停），
        // 视频档=REC（点按起录/停录，录制中显示计时）。USB 通道 0x9435 恒被拒 → 录像不可用，灰置。
        val videoMode = vm.camVideoMode.value == true
        val recording = vm.movieRecording.value
        if (videoMode) {
            val usb = vm.connChannel.value == "usb"
            val bg = when {
                usb -> Color(0xFF8E8E93)              // 灰：USB 不能录
                recording -> Color(0xFFB3261E)        // 录制中：深红
                else -> Color(0xFFE5484D)             // 待录：红
            }
            Box(
                Modifier
                    .size(UiSpec.REMOTE_SHUTTER)
                    .shadow(10.dp, CircleShape)
                    .clip(CircleShape)
                    .background(bg)
                    .clickable { vm.toggleMovie() },   // USB 下也点：由 VM 回一条说明气泡
                contentAlignment = Alignment.Center
            ) {
                if (recording) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(14.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.White)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            movieTimeText(vm.movieElapsedSec.value),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                } else {
                    Canvas(Modifier.size(UiSpec.REMOTE_SHUTTER * 0.55f)) {
                        val r = size.minDimension / 2f
                        drawCircle(Color.White, radius = r * 0.88f, style = Stroke(3.dp.toPx()))
                        drawCircle(
                            if (usb) Color.White.copy(alpha = 0.45f) else Color.White,
                            radius = r * 0.50f
                        )
                    }
                }
            }
        } else {
            // 大快门：**按下即连发、松手即停**（2026-10-20 用户要连拍）
            //  · 单击 = 按住时间只够 1 张（按下就发第一张，松手停）——手感与机身快门一致
            //  · 按住 = 循环发 0x100E/0x9207，速度上限是 PTP 往返（Wi-Fi 约 3~5 张/秒）
            //  · 张数上限 = 机身「连拍最大张数」（0xD069）
            val bursting = vm.burstActive.value
            androidx.compose.runtime.DisposableEffect(Unit) {
                onDispose { vm.stopBurst() }
            }
            Box(
                Modifier
                    .size(UiSpec.REMOTE_SHUTTER)
                    .shadow(10.dp, CircleShape)
                    .clip(CircleShape)
                    .background(
                        if (vm.shutterBusy.value || bursting) UiSpec.accent(dark).copy(alpha = 0.75f)
                        else UiSpec.accent(dark)
                    )
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                vm.startBurst()
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    vm.stopBurst()
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                when {
                    // 连拍中直接报已拍张数（比转圈更有用）
                    bursting -> Text(
                        "${vm.burstCount.value}",
                        color = Color.White,
                        style = MaterialTheme.typography.titleLarge
                    )
                    vm.shutterBusy.value -> CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(34.dp)
                    )
                    else -> Canvas(Modifier.size(UiSpec.REMOTE_SHUTTER * 0.55f)) {
                        val r = size.minDimension / 2f
                        drawCircle(Color.White, radius = r * 0.88f, style = Stroke(3.dp.toPx()))
                        drawCircle(Color.White, radius = r * 0.32f)
                    }
                }
            }
        }
    }
}

/* ---------- 参数面板：常用/更多两页（R9.1），页内仍按功能分组平铺 ---------- */

/** 视频参数面板：与拍照面板同一套 SheetPanel / 分组 / 胶囊组件，行结构对齐——
 *  常用页 = 曝光（ISO/光圈/快门 → EV/测光）+ 成像（白平衡/优化校准）+ 驱动（AutoISO/ISO 上限）；
 *  更多页 = 画质（尺寸帧率/裁切）+ 成像处理（D-Lighting/减震/暗角 · 降噪/畸变/衍射）+ 对焦（AF 区域/对焦模式）。
 *  仅视频档显示（ParamSheet 分流），写值与事件同步都走 videoState（与拍照参数完全独立）。 */
@Composable
private fun MainActivity.VideoParamSheet(vm: MainViewModel) {
    val dark = vm.darkModeOn
    SheetPanel(vm, Modifier.fillMaxWidth()) {
        val pfg = if (dark) Color.White else Color(0xFF1C1C1E)
        val pdim = if (dark) Color.White.copy(alpha = 0.5f) else Color.Black.copy(alpha = 0.45f)
        val container = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
        val ro = vm.paramsReadOnly.value
        var page by remember { mutableStateOf(0) }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("视频参数", style = MaterialTheme.typography.labelMedium, color = pdim)
            Spacer(Modifier.weight(1f))
            ParamPageTab("常用", page == 0, dark, pdim) { page = 0 }
            Spacer(Modifier.width(UiSpec.REMOTE_PAGE_TAB_GAP))
            ParamPageTab("更多", page == 1, dark, pdim) { page = 1 }
        }
        val hintText = vm.paramHintText()
        AnimatedVisibility(
            visible = hintText != null,
            enter = fadeIn(tween(160)) + expandVertically(tween(160)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(120))
        ) {
            Text(
                hintText ?: "",
                style = MaterialTheme.typography.labelSmall,
                color = UiSpec.error(dark),
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        if (page == 0) {
            // ---- 曝光组：与拍照同序（ISO / 光圈 / 快门，次行 EV / 测光）----
            ParamGroupLabel("曝光", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, vm.videoWhich(0xD1AA), "ISO", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, vm.videoWhich(0xD1A9), "光圈", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, vm.videoWhich(0xD1A8), "快门", container, pfg, pdim, !ro, Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, vm.videoWhich(0xD1AB), "EV", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, vm.videoWhich(0xD1AF), "测光", container, pfg, pdim, !ro, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }

            // ---- 成像组：白平衡 / 优化校准（与拍照同序）----
            ParamGroupLabel("成像", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, vm.videoWhich(0xD23A), "白平衡", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, vm.videoWhich(0xD237), "优化校准", container, pfg, pdim, !ro, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }

            // ---- 驱动组：AutoISO 开关 + ISO 上限（拍照是"开关/最慢快门/上限"，这里视频没有最慢快门）----
            ParamGroupLabel("驱动", pdim)
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("AutoISO", style = MaterialTheme.typography.labelSmall, color = pdim)
                    Box(Modifier.height(UiSpec.CAPSULE_ITEM_H * 3), contentAlignment = Alignment.Center) {
                        Switch(
                            checked = vm.videoAutoIsoOn(),
                            onCheckedChange = { vm.setVideoAutoIso(it) },
                            enabled = !ro
                        )
                    }
                }
                ParamCapsule(
                    vm, vm.videoWhich(0xD0AE), "ISO 上限", container, pfg, pdim,
                    !ro && vm.videoAutoIsoOn(), Modifier.weight(1f)
                )
                Spacer(Modifier.weight(1f))
            }
        } else {
            // ---- 画质组：尺寸/帧率 · 裁切（对应拍照的 图像品质 / 裁切）----
            ParamGroupLabel("画质", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, vm.videoWhich(0xD0A0), "尺寸/帧率", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, vm.videoWhich(0xD20F), "裁切", container, pfg, pdim, !ro, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }

            // ---- 成像处理组：与拍照的两行结构一致 ----
            ParamGroupLabel("成像处理", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, vm.videoWhich(0xD23B), "D-Lighting", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, vm.videoWhich(0xD1F9), "减震", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, vm.videoWhich(0xD23E), "暗角控制", container, pfg, pdim, !ro, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, vm.videoWhich(0xD236), "高ISO降噪", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, vm.videoWhich(0xD0BC), "自动畸变", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, vm.videoWhich(0xD23F), "衍射补偿", container, pfg, pdim, !ro, Modifier.weight(1f))
            }

            ParamNote("视频与拍照参数相互独立，机身拨回照片档后自动切换。", pdim)
        }
    }
}

@Composable
private fun MainActivity.ParamSheet(vm: MainViewModel) {
    // R15：视频档自动切到「视频参数」面板（与拍照参数各自独立，但布局/组件完全对齐，
    // 免得切档后找不到东西）。机身拨回照片档 → 自动回到拍照面板。
    if (vm.camVideoMode.value == true) { VideoParamSheet(vm); return }
    val dark = vm.darkModeOn
    SheetPanel(vm, Modifier.fillMaxWidth()) {
        val pfg = if (dark) Color.White else Color(0xFF1C1C1E)
        val pdim = if (dark) Color.White.copy(alpha = 0.5f) else Color.Black.copy(alpha = 0.45f)
        val container = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
        val ro = vm.paramsReadOnly.value
        // 订阅能力表版本：desc 是异步查回来的，到达后必须重组——否则「AutoISO 最慢」在首帧
        // 就被判定"该通道未返回候选表"，之后即使候选表到了也不会重建（2026-10-20 真机踩到）
        val descVer = vm.paramsVersion.value
        val minShutterReady = remember(descVer) { vm.paramWheelLabels(13).isNotEmpty() }
        // 页签每次打开面板回到「常用」——日常调参不需要多点一次
        var page by remember { mutableStateOf(0) }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "相机参数",
                style = MaterialTheme.typography.labelMedium,
                color = pdim
            )
            Spacer(Modifier.weight(1f))
            ParamPageTab("常用", page == 0, dark, pdim) { page = 0 }
            Spacer(Modifier.width(UiSpec.REMOTE_PAGE_TAB_GAP))
            ParamPageTab("更多", page == 1, dark, pdim) { page = 1 }
        }
        // 提示固定在标题下：更多页一长，放在末尾等于看不见（写失败/互斥原因必须立即可见）
        // 出现/消失带动画（用户定 2026-10-20）：淡入 + 高度展开，避免提示一出现整块面板往下跳
        val hintText = vm.paramHintText()
        AnimatedVisibility(
            visible = hintText != null,
            enter = fadeIn(tween(160)) + expandVertically(tween(160)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(120))
        ) {
            Text(
                hintText ?: "",
                style = MaterialTheme.typography.labelSmall,
                color = UiSpec.error(dark),
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        if (page == 0) {
            // ---- 曝光组：ISO / 光圈 / 快门（M 档），EV + 测光 ----
            ParamGroupLabel("曝光", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 0, "ISO", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 1, "光圈", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 2, "快门", container, pfg, pdim, !ro, Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 4, "EV", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 5, "测光", container, pfg, pdim, !ro, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }

            // ---- 成像组：白平衡 / 优化校准 ----
            ParamGroupLabel("成像", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 3, "白平衡", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 7, "优化校准", container, pfg, pdim, !ro, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }

            // ---- 驱动组：释放模式；AutoISO 三件套排成一行（开关 / 最慢快门 / 上限）----
            // 三者是同一套 AutoISO 逻辑（2026-10-20 用户定）：开关关 → 另两项一起灰置。
            ParamGroupLabel("驱动", pdim)
            Row(Modifier.fillMaxWidth()) {
                // 开关列：与胶囊同网格位（标签 + 与胶囊等高的居中开关）
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("AutoISO", style = MaterialTheme.typography.labelSmall, color = pdim)
                    Box(Modifier.height(UiSpec.CAPSULE_ITEM_H * 3), contentAlignment = Alignment.Center) {
                        vm.autoIsoOn.value?.let { on ->
                            Switch(checked = on == 1L, onCheckedChange = { vm.setAutoIsoOn(it) }, enabled = !ro)
                        }
                    }
                }
                // 最慢快门的候选表只有 desc 能给出（区间/编码未公开），拿不到就不出胶囊
                if (minShutterReady) {
                    ParamCapsule(
                        vm, 13, "AutoISO 最慢", container, pfg, pdim,
                        !ro && vm.autoIsoOn.value == 1L, Modifier.weight(1f)
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                // 上限只在 AutoISO 开启后可调（关 = 灰置，与机身菜单逻辑一致）
                ParamCapsule(
                    vm, 8, "AutoISO 上限", container, pfg, pdim,
                    !ro && vm.autoIsoOn.value == 1L, Modifier.weight(1f)
                )
            }
            if (!minShutterReady) {
                Text(
                    "当前相机未提供 AutoISO 最慢快门选项，暂不可调",
                    style = MaterialTheme.typography.labelSmall,
                    color = pdim,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            // 机身处于 App 不可写档（C15~C120 / 快速设置位 / 扩展高速）时给出明确注记
            if (vm.releaseModeAppLocked()) {
                Text(
                    "当前「${vm.releaseModeLabel()}」需在机身上切换，应用内仅支持单张、连拍和自拍",
                    style = MaterialTheme.typography.labelSmall,
                    color = UiSpec.amber(dark),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        } else {
            // ---- 画质组：图像品质 / 裁切区域 ----
            ParamGroupLabel("画质", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 9, "图像品质", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 10, "裁切", container, pfg, pdim, !ro, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }

            // ---- 成像组：动态 D-Lighting / 减震 ----
            ParamGroupLabel("成像处理", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 11, "D-Lighting", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 12, "减震", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 105, "防闪烁", container, pfg, pdim, !ro, Modifier.weight(1f))
            }
            // R9.2：降噪 / 镜头校正（第二行）
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 100, "高ISO降噪", container, pfg, pdim, !ro, Modifier.weight(1f))
                // 长曝降噪 0xD06B：USB 通道下写入无效（用户实测）→ 该通道灰置
                ParamCapsule(
                    vm, 101, "长曝降噪", container, pfg, pdim,
                    !ro && !vm.enumChannelBlocked(0xD06B), Modifier.weight(1f)
                )
                ParamCapsule(vm, 102, "暗角控制", container, pfg, pdim, !ro, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 103, "自动畸变", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 104, "衍射补偿", container, pfg, pdim, !ro, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }
            // USB 通道禁用的两项在这里说明（灰置只说明"不能点"，原因要写出来）
            ParamNote(vm.usbParamBlockNote(), UiSpec.amber(dark))

            // ---- 特效组：HDR（曝光差异/平滑/存单张在 HDR 关时灰置，与机身菜单一致）----
            // HDR 与包围曝光机身侧互斥（真机写对方开关返 0x200F）：一方开启 → 另一方的开关
            // 直接灰置不可用，不做"点了再报错"（用户定 2026-10-20）。各自的其余项不受影响。
            // 互斥灰置统一走 VM 判定（与写值拦截同一处逻辑，UI 与写值规则不会漂移）
            val hdrOn = vm.enumValue(0xD130).let { it != null && it != 0L }
            val brkOn = vm.enumValue(0xD0C0) == 1L
            ParamGroupLabel("特效", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(
                    vm, 106, "HDR", container, pfg, pdim,
                    !ro && !vm.enumConflictBlocked(0xD130), Modifier.weight(1f)
                )
                ParamCapsule(vm, 120, "HDR 曝光差异", container, pfg, pdim, !ro && hdrOn, Modifier.weight(1f))
                ParamCapsule(vm, 107, "HDR 平滑", container, pfg, pdim, !ro && hdrOn, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 108, "HDR 存单张", container, pfg, pdim, !ro && hdrOn, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }
            // 包围曝光：开关 / 类型 / 步长 + 张数（关时后三项灰置）
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(
                    vm, 109, "包围曝光", container, pfg, pdim,
                    !ro && !vm.enumConflictBlocked(0xD0C0), Modifier.weight(1f)
                )
                ParamCapsule(vm, 121, "包围类型", container, pfg, pdim, !ro && brkOn, Modifier.weight(1f))
                ParamCapsule(vm, 110, "包围步长", container, pfg, pdim, !ro && brkOn, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 111, "包围张数", container, pfg, pdim, !ro && brkOn, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }
            // 灰置原因要说清楚，否则用户只看到"点不动"
            ParamNote(vm.exclusiveBlockReason(), pdim)

            // ---- 驱动组：释放模式 / 连拍上限 / 低速连拍帧率（AutoISO 三件套已移到「常用」页）----
            ParamGroupLabel("驱动", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 6, "释放模式", container, pfg, pdim, !ro, Modifier.weight(1f))
                // 0xD069 = 一次连拍最多拍几张（机身「连拍最大张数」，1~200），不是帧率
                ParamCapsule(vm, 14, "连拍张数", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 15, "低速连拍", container, pfg, pdim, !ro, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()) {
                // 电子前帘 0xD20D：USB 通道下写入无效（用户实测）→ 该通道灰置
                ParamCapsule(
                    vm, 112, "电子前帘", container, pfg, pdim,
                    !ro && !vm.enumChannelBlocked(0xD20D), Modifier.weight(1f)
                )
                ParamCapsule(vm, 113, "静音拍摄", container, pfg, pdim, !ro, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }

            // ---- 对焦组：AF 记忆 / 低光照 AF / 峰值对焦 ----
            ParamGroupLabel("对焦", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 114, "AF 记忆", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 115, "低光照 AF", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 116, "峰值对焦", container, pfg, pdim, !ro, Modifier.weight(1f))
            }

            // ---- 取景组：改这三项要重开取景才生效 ----
            ParamGroupLabel("取景", pdim)
            Row(Modifier.fillMaxWidth()) {
                ParamCapsule(vm, 117, "取景尺寸", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 118, "取景压缩", container, pfg, pdim, !ro, Modifier.weight(1f))
                ParamCapsule(vm, 119, "设置应用取景", container, pfg, pdim, !ro, Modifier.weight(1f))
            }
            Text(
                "以上三项修改后，需重新开启取景才会生效",
                style = MaterialTheme.typography.labelSmall,
                color = pdim,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** 参数面板页签（常用 / 更多）；选中 = 主色底白字 */
@Composable
private fun ParamPageTab(text: String, selected: Boolean, dark: Boolean, dim: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .height(UiSpec.REMOTE_PAGE_TAB_H)
            .clip(RoundedCornerShape(UiSpec.REMOTE_PAGE_TAB_H / 2))
            .background(if (selected) UiSpec.accent(dark) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = UiSpec.REMOTE_PAGE_TAB_HPAD),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) Color.White else dim
        )
    }
}

/** 参数面板分组标题（曝光 / 成像 / 驱动；间距与字号均走 UiSpec 令牌） */
@Composable
private fun ParamGroupLabel(text: String, color: Color) {
    Spacer(Modifier.height(UiSpec.REMOTE_GROUP_GAP))
    Text(text, style = MaterialTheme.typography.labelSmall, color = color)
    Spacer(Modifier.height(UiSpec.REMOTE_GROUP_LABEL_GAP))
}

/* ---------- 构图面板：网格宫格 + 水平仪开关 ---------- */

@Composable
private fun MainActivity.GridSheet(vm: MainViewModel) {
    val dark = vm.darkModeOn
    SheetPanel(vm, Modifier.fillMaxWidth()) {
        Text(
            "构图辅助",
            style = MaterialTheme.typography.labelMedium,
            color = if (dark) Color.White.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.5f)
        )
        Spacer(Modifier.height(8.dp))
        val types = GridType.entries.toList()
        val sel = vm.remoteGrid.value
        for (row in types.chunked(3)) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = UiSpec.REMOTE_TILE_GAP),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (t in row) {
                    RemoteTile(
                        t.label, on = t.ordinal == sel, dark = dark,
                        modifier = Modifier.weight(1f)
                    ) { vm.setRemoteGrid(t.ordinal) }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        // R7 机身水平仪独立开关（2026-10-18 用户定：从网格共管拆出）
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    "机身水平仪",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (dark) Color.White else Color(0xFF1C1C1E)
                )
                Text(
                    "读取机身水平仪数据，机型不支持时自动隐藏",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (dark) Color.White.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.4f)
                )
            }
            Switch(checked = vm.lvLevelOn.value, onCheckedChange = { vm.setLvLevel(it) })
        }
    }
}

/* ---------- 直方图面板：关 / 亮度 / RGB（2026-10-23 用户定） ---------- */

@Composable
private fun MainActivity.HistSheet(vm: MainViewModel) {
    val dark = vm.darkModeOn
    val dim = if (dark) Color.White.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.5f)
    val hint = if (dark) Color.White.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.4f)
    SheetPanel(vm, Modifier.fillMaxWidth()) {
        Text("直方图", style = MaterialTheme.typography.labelMedium, color = dim)
        Spacer(Modifier.height(8.dp))
        val labels = listOf("关", "亮度", "RGB")
        Row(
            Modifier.fillMaxWidth().padding(vertical = UiSpec.REMOTE_TILE_GAP),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            labels.forEachIndexed { i, label ->
                RemoteTile(
                    label, on = vm.histMode.value == i, dark = dark,
                    modifier = Modifier.weight(1f)
                ) { vm.setHistMode(i) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "显示在取景框左下角：亮度用于查看曝光分布，RGB 用于查看色偏与溢出。",
            style = MaterialTheme.typography.labelSmall,
            color = hint
        )
    }
}

/* ---------- 峰值对焦面板：开关 + 四色 + 三档灵敏度（2026-10-23 用户定） ---------- */

@Composable
private fun MainActivity.PeakSheet(vm: MainViewModel) {
    val dark = vm.darkModeOn
    val dim = if (dark) Color.White.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.5f)
    val hint = if (dark) Color.White.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.4f)
    SheetPanel(vm, Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "峰值对焦",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (dark) Color.White else Color(0xFF1C1C1E)
                )
                Text(
                    "在取景画面中用彩色标出合焦边缘，与机身峰值对焦相互独立",
                    style = MaterialTheme.typography.labelSmall,
                    color = hint
                )
            }
            Switch(checked = vm.peakOn.value, onCheckedChange = { vm.setPeakOn(it) })
        }
        Spacer(Modifier.height(10.dp))
        Text("颜色", style = MaterialTheme.typography.labelMedium, color = dim)
        Row(
            Modifier.fillMaxWidth().padding(vertical = UiSpec.REMOTE_TILE_GAP),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            UiSpec.PEAK_COLOR_LABELS.forEachIndexed { i, label ->
                RemoteTile(
                    label, on = vm.peakColor.value == i, dark = dark,
                    dot = UiSpec.PEAK_COLORS[i], modifier = Modifier.weight(1f)
                ) { vm.setPeakColor(i) }
            }
        }
        Text("灵敏度", style = MaterialTheme.typography.labelMedium, color = dim)
        Row(
            Modifier.fillMaxWidth().padding(vertical = UiSpec.REMOTE_TILE_GAP),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            UiSpec.PEAK_SENS_LABELS.forEachIndexed { i, label ->
                RemoteTile(
                    label, on = vm.peakSens.value == i, dark = dark,
                    modifier = Modifier.weight(1f)
                ) { vm.setPeakSens(i) }
            }
        }
        Text(
            "低灵敏度仅标强边缘、画面更干净；高灵敏度更易看清暗部合焦点。",
            style = MaterialTheme.typography.labelSmall,
            color = hint
        )
    }
}

/* ---------- 对焦面板：模式宫格 + MF/AF 区域动态切换 + 拍摄模式 ---------- */

@Composable
private fun MainActivity.FocusSheet(vm: MainViewModel) {
    val dark = vm.darkModeOn
    // R15.1（2026-10-22 用户定）：这个面板随档位自动切换 ——
    // 照片档用 0xD061 对焦模式 / 0xD05D AF 区域；视频档用 0xD1FA / 0xD1F8。
    // 底行那颗「AF-C · 单点」胶囊读的是同一对状态，拨档后两处一起变。
    val video = vm.camVideoMode.value == true
    val mfOn = if (video) vm.videoFocusIsMf() else vm.focusMode.value == 0x04L
    SheetPanel(vm, Modifier.fillMaxWidth()) {
        Text(
            if (video) "视频对焦模式" else "对焦模式",
            style = MaterialTheme.typography.labelMedium,
            color = if (dark) Color.White.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.5f)
        )
        Spacer(Modifier.height(8.dp))
        val choices = remember(vm.paramsVersion.value, video) {
            if (video) vm.videoFocusModeChoices() else vm.focusModeChoices()
        }
        val cur = if (video) vm.videoFocusModeValue() else vm.focusMode.value
        for (row in choices.chunked(3)) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = UiSpec.REMOTE_TILE_GAP),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for ((code, label) in row) {
                    RemoteTile(
                        label, on = code == cur, dark = dark,
                        modifier = Modifier.weight(1f),
                        enabled = !vm.paramsReadOnly.value
                    ) {
                        val i = choices.indexOfFirst { it.first == code }
                        if (video) vm.setVideoFocusModeIdx(i) else vm.setFocusModeIdx(i)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        // 下半动态区：AF 档 → AF 区域宫格；MF 档 → 手动对焦面板（220ms 切换动画）
        Spacer(Modifier.height(10.dp))
        AnimatedContent(
            targetState = mfOn,
            transitionSpec = {
                (slideInVertically(tween(UiSpec.STANDARD)) { it / 3 } + fadeIn(tween(UiSpec.STANDARD)))
                    .togetherWith(
                        slideOutVertically(tween(UiSpec.QUICK)) { -it / 3 } +
                            fadeOut(tween(UiSpec.QUICK))
                    )
            },
            label = "focusPanel"
        ) { mf ->
            if (mf) MfPanel(vm) else AfAreaSection(vm, video)
        }
        // 以下都是照片档概念（AF 拍/直拍、0x9204 对焦步进、AF 微调）——
        // 视频档整组隐藏，不摆点了没用的按钮（2026-10-22 用户定）。
        if (!video) {
            // 拍摄模式（原底行胶囊移入面板；MF 切入时 VM 自动改直拍）
            Spacer(Modifier.height(10.dp))
            val fgDim = if (dark) Color.White.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.5f)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "拍摄模式",
                    style = MaterialTheme.typography.labelMedium,
                    color = fgDim
                )
                RemoteTile(
                    "AF 拍", on = vm.shootAf.value, dark = dark,
                    modifier = Modifier.weight(1f)
                ) { vm.shootAf.value = true }
                RemoteTile(
                    "直拍", on = !vm.shootAf.value, dark = dark,
                    modifier = Modifier.weight(1f)
                ) { vm.shootAf.value = false }
            }
            // MF 档 + AF 拍：相机不会自动合焦（0x9204/0x90C1 在 MF 档被拒），给明确提示而不是悄悄改用户选择
            if (mfOn && vm.shootAf.value) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "MF 档下不会自动对焦，建议改用「直拍」",
                    style = MaterialTheme.typography.labelSmall,
                    color = UiSpec.amber(dark)
                )
            }
            // 对焦步进（0x9204）：AF 档真正可用；MF 档机身拒绝，灰置并给注记
            FocusStepRow(vm, enabled = vm.lvActive.value && !mfOn)
            if (mfOn) {
                Spacer(Modifier.height(2.dp))
                Text(
                    "MF 档下无法远程步进对焦，请转动镜头对焦环",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (dark) Color.White.copy(alpha = 0.4f) else Color.Black.copy(alpha = 0.4f)
                )
            }
            AfCalSection(vm)
        }
        if (vm.focusHint.value != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                vm.focusHint.value ?: "",
                style = MaterialTheme.typography.labelSmall,
                color = UiSpec.error(dark)
            )
        }
        if (vm.paramsReadOnly.value) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Wi-Fi 连接下仅支持查看参数，请改用 USB 调节",
                style = MaterialTheme.typography.labelSmall,
                color = UiSpec.error(dark)
            )
        }
    }
}

/** AF 区域宫格：照片档 0xD05D（u16 枚举，desc 优先、死通道降级 6 值）；
 *  视频档 0xD1F8（8 值，0xD1F8/0xD1FA 同一套 AF_AREA_LABELS）。 */
@Composable
private fun AfAreaSection(vm: MainViewModel, video: Boolean) {
    val dark = vm.darkModeOn
    Column {
        Text(
            "AF 区域",
            style = MaterialTheme.typography.labelMedium,
            color = if (dark) Color.White.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.5f)
        )
        Spacer(Modifier.height(8.dp))
        val areaChoices = remember(vm.paramsVersion.value, video) {
            if (video) vm.videoAfAreaChoices() else vm.afAreaChoices()
        }
        val areaCur = if (video) vm.videoAfAreaValue() else vm.afAreaMode.value
        for (row in areaChoices.chunked(3)) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = UiSpec.REMOTE_TILE_GAP),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for ((code, label) in row) {
                    RemoteTile(
                        label, on = code == areaCur, dark = dark,
                        modifier = Modifier.weight(1f),
                        enabled = !vm.paramsReadOnly.value
                    ) {
                        val i = areaChoices.indexOfFirst { it.first == code }
                        if (video) vm.setVideoAfAreaIdx(i) else vm.setAfAreaIdx(i)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 手动对焦说明区（MF 档）：**不做假按钮**。
 *  Z6 II 在 MF 档对 0x9204 恒返回 0xA004（22 组 dir×amount + 0x9203/0x9428 两种取景态实测），
 *  机身策略是把对焦交给用户，App 侧无法远程驱动；可用的步进入口在对焦面板底部的「对焦步进」
 *  （AF 档下 0x9204 返回 0x2001，已验证可驱动）。 */
@Composable
private fun MfPanel(vm: MainViewModel) {
    val dark = vm.darkModeOn
    val fg = if (dark) Color.White.copy(alpha = 0.85f) else Color(0xFF1C1C1E)
    val fgHint = if (dark) Color.White.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.42f)
    Column {
        Text(
            "MF 档下请使用镜头对焦环",
            style = MaterialTheme.typography.labelMedium,
            color = fg
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "机身在 MF 档下不接受远程对焦指令。如需用近/远步进微调，请切换到 AF-S 或 AF-C 后使用下方「对焦步进」。",
            style = MaterialTheme.typography.labelSmall,
            color = fgHint
        )
    }
}

/** 对焦步进（近 / 远 + 步长循环）：放在对焦面板公共区，AF 档可用、MF 档灰置。
 *  这是 0x9204 唯一真正生效的入口（AF 档 rc=0x2001，MF 档恒 0xA004）。 */
@Composable
private fun FocusStepRow(vm: MainViewModel, enabled: Boolean) {
    val dark = vm.darkModeOn
    val stepLabel = listOf("微", "中", "粗").getOrElse(vm.focusStep.value - 1) { "中" }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "对焦步进",
            style = MaterialTheme.typography.labelMedium,
            color = if (dark) Color.White.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.5f)
        )
        RemoteTile("近", on = false, dark = dark, modifier = Modifier.weight(1f), enabled = enabled) {
            vm.stepFocus(1)
        }
        RemoteTile("远", on = false, dark = dark, modifier = Modifier.weight(1f), enabled = enabled) {
            vm.stepFocus(2)
        }
        // 步长循环：微 → 中 → 粗 → 微（比三个 tile 省一行高度）
        RemoteTile("步长 $stepLabel", on = false, dark = dark, modifier = Modifier.weight(1f), enabled = enabled) {
            vm.focusStep.value = vm.focusStep.value % 3 + 1
        }
    }
}

/** R2 点按对焦标定（设置开关 afCalOn 控制显隐）：拖动实时生效并持久化 */
@Composable
private fun AfCalSection(vm: MainViewModel) {
    if (!vm.afCalOn.value) return
    val dark = vm.darkModeOn
    val calW = vm.afCalW.value
    val calH = vm.afCalH.value
    Spacer(Modifier.height(10.dp))
    Text(
        "点按对焦标定 · " + if (calW > 0 && calH > 0) "手动 ${calW}×${calH}"
        else "自动" + (vm.afSpace()?.let { "（${it.first}×${it.second}）" } ?: ""),
        style = MaterialTheme.typography.labelMedium,
        color = if (dark) Color.White.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.5f)
    )
    Spacer(Modifier.height(4.dp))
    for (axis in 0..1) {
        val cur = if (axis == 0) calW else calH
        val eff = if (axis == 0) vm.afSpace()?.first ?: 2120 else vm.afSpace()?.second ?: 3200
        val setValue: (Float) -> Unit = { v ->
            if (axis == 0) vm.setAfCalW(v.toInt()) else vm.setAfCalH(v.toInt())
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (axis == 0) "X宽" else "Y高",
                style = MaterialTheme.typography.labelMedium,
                color = if (dark) Color.White.copy(alpha = 0.75f) else Color(0xFF1C1C1E)
            )
            androidx.compose.material3.Slider(
                value = (if (cur > 0) cur else eff).toFloat(),
                onValueChange = setValue,
                valueRange = 200f..8000f,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
            )
            Text(
                "${if (cur > 0) cur else "$eff?"}",
                style = MaterialTheme.typography.labelMedium,
                color = if (cur > 0) UiSpec.accent(dark)
                        else if (dark) Color.White.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.5f),
                modifier = Modifier.width(44.dp)
            )
            Text(
                "−",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable {
                        val base = if (cur > 0) cur else eff
                        setValue((base - 20).toFloat())
                    },
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "＋",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable {
                        val base = if (cur > 0) cur else eff
                        setValue((base + 20).toFloat())
                    },
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
    Text(
        if (calW > 0 && calH > 0) "恢复自动标定" else "当前使用自动坐标",
        style = MaterialTheme.typography.labelSmall,
        color = if (calW > 0 && calH > 0) UiSpec.accent(dark)
                else if (dark) Color.White.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.4f),
        modifier = Modifier
            .padding(top = 4.dp)
            .clickable(enabled = calW > 0 || calH > 0) { vm.resetAfCal() }
    )
}

/* ---------- 公共小件 ---------- */

/** 小胶囊（取景/构图/开启取景入口；on = 主色底） */
@Composable
private fun RemoteToolPill(
    label: String,
    on: Boolean,
    dark: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier
            .height(UiSpec.REMOTE_TOOL_H)
            .clip(RoundedCornerShape(UiSpec.REMOTE_TOOL_H / 2))
            .background(
                when {
                    on -> UiSpec.accent(dark)
                    !enabled -> UiSpec.REMOTE_PILL_BG_OFF
                    else -> UiSpec.REMOTE_PILL_BG
                }
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (on) Color.White else Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.labelMedium
        )
    }
}

/** 宫格选项 tile（构图/对焦模式/AF 区域/步长共用；on = 主色底） */
@Composable
private fun RemoteTile(
    label: String,
    on: Boolean,
    dark: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    dot: Color? = null,
    onClick: () -> Unit
) {
    Box(
        modifier
            .height(UiSpec.REMOTE_TILE_H)
            .clip(RoundedCornerShape(UiSpec.ROUND_SMALL))
            .background(
                when {
                    on -> UiSpec.accent(dark)
                    !enabled -> UiSpec.remoteTileBg(dark).copy(alpha = 0.4f)
                    else -> UiSpec.remoteTileBg(dark)
                }
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (dot != null) PeakColorDot(dot)
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    on -> Color.White
                    enabled -> if (dark) Color.White.copy(alpha = 0.8f) else Color(0xFF1C1C1E)
                    else -> if (dark) Color.White.copy(alpha = 0.35f) else Color(0xFF1C1C1E).copy(alpha = 0.35f)
                }
            )
        }
    }
}

/** 面板容器（毛玻璃卡；内容超高自动滚动） */
@Composable
private fun MainActivity.SheetPanel(
    vm: MainViewModel,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val dark = vm.darkModeOn
    Surface(
        modifier.then(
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
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            content()
        }
    }
}
