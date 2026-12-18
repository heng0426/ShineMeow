package com.shinemeow.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/* =====================================================================
 *  构图网格覆盖层（组件参考 CompositionGrid 移植版，2026-10-18）
 *  叠加在遥控页取景画面上，9 种构图辅助线 + 关闭。
 *  ===================================================================== */

/** 构图辅助线类型（OFF=关闭）。 */
enum class GridType {
    OFF, THIRDS, THIRDS_DIAGONAL, QUARTERS, GOLDEN, CENTER_CIRCLE, ASPECT_16_9, ASPECT_235, ASPECT_4_3;

    /** 设置页/宫格选择器显示名 */
    val label: String
        get() = when (this) {
            OFF -> "关"
            THIRDS -> "三分线"
            THIRDS_DIAGONAL -> "对角三分"
            QUARTERS -> "四分线"
            GOLDEN -> "黄金分割"
            CENTER_CIRCLE -> "中心圆"
            ASPECT_16_9 -> "16:9"
            ASPECT_235 -> "2.35:1"
            ASPECT_4_3 -> "4:3"
        }

    companion object {
        fun fromOrdinal(i: Int): GridType = entries.getOrElse(i) { OFF }
    }
}

/** 在取景画面上绘制构图辅助线（白色 75% 线，叠层不拦截手势）。 */
@Composable
fun CompositionGrid(
    type: GridType,
    modifier: Modifier = Modifier,
    lineColor: Color = Color.White.copy(alpha = 0.75f)
) {
    if (type == GridType.OFF) return
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun vLine(x: Float) = drawLine(lineColor, Offset(x, 0f), Offset(x, h), 1.5f)
        fun hLine(y: Float) = drawLine(lineColor, Offset(0f, y), Offset(w, y), 1.5f)
        when (type) {
            GridType.THIRDS -> {
                vLine(w / 3); vLine(w * 2 / 3); hLine(h / 3); hLine(h * 2 / 3)
            }
            GridType.THIRDS_DIAGONAL -> {
                vLine(w / 3); vLine(w * 2 / 3); hLine(h / 3); hLine(h * 2 / 3)
                drawLine(lineColor, Offset(0f, 0f), Offset(w, h), 1.2f)
                drawLine(lineColor, Offset(w, 0f), Offset(0f, h), 1.2f)
            }
            GridType.QUARTERS -> {
                vLine(w / 4); vLine(w / 2); vLine(w * 3 / 4)
                hLine(h / 4); hLine(h / 2); hLine(h * 3 / 4)
            }
            GridType.GOLDEN -> {
                val g = 0.382f
                vLine(w * g); vLine(w * (1 - g)); hLine(h * g); hLine(h * (1 - g))
            }
            GridType.CENTER_CIRCLE -> drawCircle(
                lineColor, radius = w * 0.18f, center = Offset(w / 2, h / 2), style = Stroke(1.5f)
            )
            GridType.ASPECT_16_9, GridType.ASPECT_235, GridType.ASPECT_4_3 -> {
                val ratio = when (type) {
                    GridType.ASPECT_16_9 -> 16f / 9f
                    GridType.ASPECT_235 -> 2.35f
                    else -> 4f / 3f
                }
                val frameH = if (w / ratio <= h) w / ratio else h
                val frameW = frameH * ratio
                drawRect(
                    lineColor,
                    topLeft = Offset((w - frameW) / 2, (h - frameH) / 2),
                    size = Size(frameW, frameH),
                    style = Stroke(1.5f),
                )
            }
            GridType.OFF -> {}
        }
    }
}

/** R7 机身水平仪叠加：中心随倾角旋转的水平线 + 中心点 + 底部角度数字。
 *  数据由 VM 以 500ms 轮询 0xD057（Q16.16 定点 /65536=度）提供；显示与构图网格
 *  开关共管（网格开才挂载本组件）。|角度|≤LEVEL_OK_TOL 转 theme 主色表示已水平。 */
@Composable
fun CameraLevelOverlay(angleDeg: Float, modifier: Modifier = Modifier) {
    val ok = abs(angleDeg) <= UiSpec.LEVEL_OK_TOL
    val color = if (ok) UiSpec.accent(dark = true) else Color.White
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val half = size.width * UiSpec.LEVEL_LINE_LEN / 2f
            rotate(degrees = angleDeg, pivot = Offset(cx, cy)) {
                drawLine(color, Offset(cx - half, cy), Offset(cx + half, cy), UiSpec.LEVEL_STROKE.toPx())
                drawCircle(color, radius = UiSpec.LEVEL_STROKE.toPx() / 2f, center = Offset(cx, cy))
            }
        }
        Text(
            "%.1f°".format(angleDeg),
            color = color,
            fontSize = UiSpec.LEVEL_FONT,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = UiSpec.LEVEL_TEXT_GAP)
        )
    }
}
