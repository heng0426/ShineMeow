package com.shinemeow.app

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/* =====================================================================
 *  取景叠加层：直方图 + 峰值对焦（2026-10-23）
 *  ---------------------------------------------------------------------
 *  两件事都基于**同一帧**的降采样像素，所以计算放在取景线程里（MainViewModel
 *  processLvOverlays 调用），UI 只负责画已算好的结果：
 *    · 直方图：降采样后统计 256 桶（亮度 / RGB 三通道），按峰值归一化
 *    · 峰值对焦：对亮度做 Sobel，|gx|+|gy| 超阈值处描成实色，其余全透明
 *  ⚠️ 峰值不是机身 0xD1B9 峰值对焦（那只作用于机身屏幕/EVF，PTP 取景流不带），
 *    这里是 App 端自己对取景画面做边缘检测 —— 两者独立，可同时开。
 * ===================================================================== */

/** 一帧直方图数据：256 桶，已归一化到 0~1（RGB 模式才带三通道数组） */
class LvHistogram(
    val luma: FloatArray,
    val r: FloatArray? = null,
    val g: FloatArray? = null,
    val b: FloatArray? = null
)

/**
 * 直方图 / 峰值的取景线程侧计算器。
 * **只在取景线程用**：内部缓冲区全部复用（降采样位图、像素数组、掩码数组、
 * 两张峰值位图乒乓），逐帧零分配 —— 每帧 400×267 的 getPixels/setPixels 已经
 * 是主要开销，再叠 GC 会把 26fps 拖崩。
 */
internal class LvOverlayProcessor {

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var scaled: Bitmap? = null
    private var scaledCanvas: android.graphics.Canvas? = null
    private var w = 0
    private var h = 0

    private var px = IntArray(0)
    private var luma = ByteArray(0)

    /** 峰值掩码（透明 / 实色）与两张输出位图：乒乓发布，避免 UI 正在画的那张被改写 */
    private var mask = IntArray(0)
    private var peakA: Bitmap? = null
    private var peakB: Bitmap? = null
    private var useA = true

    /** 降采样当前帧并取像素 + 预算亮度。一帧只调一次，直方图与峰值共用。 */
    @Synchronized
    fun beginFrame(src: Bitmap) {
        if (src.width <= 0 || src.height <= 0) return
        val tw = UiSpec.PEAK_SCALE_W
        val th = (tw.toFloat() * src.height / src.width).toInt().coerceAtLeast(8)
        if (scaled == null || w != tw || h != th) {
            w = tw
            h = th
            scaled = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            scaledCanvas = android.graphics.Canvas(scaled!!)
            px = IntArray(w * h)
            luma = ByteArray(w * h)
            mask = IntArray(w * h)
            peakA = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            peakB = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            useA = true
        }
        scaledCanvas!!.drawBitmap(src, Rect(0, 0, src.width, src.height), Rect(0, 0, w, h), paint)
        scaled!!.getPixels(px, 0, w, 0, 0, w, h)
        // 亮度 = (77R + 150G + 29B) >> 8（整数近似 Rec.601）
        for (i in px.indices) {
            val p = px[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            luma[i] = ((r * 77 + g * 150 + b * 29) shr 8).toByte()
        }
    }

    /** 直方图：rgb=true 时附带三通道。按 1~254 桶的最大值归一化
     *  （忽略纯黑/纯白两个贴边尖峰，否则暗部细节永远压成一条线）。 */
    @Synchronized
    fun histogram(rgb: Boolean): LvHistogram {
        val n = 256
        val lb = IntArray(n)
        val rb = if (rgb) IntArray(n) else null
        val gb = if (rgb) IntArray(n) else null
        val bb = if (rgb) IntArray(n) else null
        for (i in px.indices) {
            val p = px[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            lb[luma[i].toInt() and 0xFF]++
            if (rgb) { rb!![r]++; gb!![g]++; bb!![b]++ }
        }
        return LvHistogram(
            luma = normalize(lb),
            r = rb?.let { normalize(it) },
            g = gb?.let { normalize(it) },
            b = bb?.let { normalize(it) }
        )
    }

    /** 峰值掩码位图：Sobel 梯度超阈值处涂 argb（其余透明）。返回乒乓后的那张；尚未 beginFrame 返回 null。 */
    @Synchronized
    fun peak(argb: Int, threshold: Int): Bitmap? {
        val dst = if (useA) peakA else peakB
        if (w <= 2 || h <= 2 || dst == null) return null
        java.util.Arrays.fill(mask, 0)
        val lum = luma
        val m = mask
        val wl = w
        val hl = h
        for (y in 1 until hl - 1) {
            val row = y * wl
            for (x in 1 until wl - 1) {
                val i = row + x
                val tl = lum[i - wl - 1].toInt() and 0xFF
                val tc = lum[i - wl].toInt() and 0xFF
                val tr = lum[i - wl + 1].toInt() and 0xFF
                val ml = lum[i - 1].toInt() and 0xFF
                val mr = lum[i + 1].toInt() and 0xFF
                val bl = lum[i + wl - 1].toInt() and 0xFF
                val bc = lum[i + wl].toInt() and 0xFF
                val br = lum[i + wl + 1].toInt() and 0xFF
                val gx = (tr + 2 * mr + br) - (tl + 2 * ml + bl)
                val gy = (bl + 2 * bc + br) - (tl + 2 * tc + tr)
                if (abs(gx) + abs(gy) >= threshold) m[i] = argb
            }
        }
        useA = !useA
        dst.setPixels(m, 0, wl, 0, 0, wl, hl)
        return dst
    }

    private fun normalize(bins: IntArray): FloatArray {
        var mx = 1
        for (i in 1..254) if (bins[i] > mx) mx = bins[i]
        val out = FloatArray(256)
        for (i in 0..255) out[i] = (bins[i].toFloat() / mx).coerceIn(0f, 1f)
        return out
    }
}

/* ---------------------------- UI ---------------------------- */

/** 峰值对焦叠加层：直接把算好的掩码位图按取景框铺满（比例与帧一致，零变形）。 */
@Composable
fun PeakingOverlay(bmp: Bitmap, modifier: Modifier = Modifier) {
    Image(
        bitmap = bmp.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        alpha = UiSpec.PEAK_ALPHA,
        modifier = modifier
    )
}

/** 直方图小窗（取景框左下角）：mode 1=亮度 2=RGB。
 *  数据为空时只画空窗，不闪不跳（首帧到达前 / 刚切开关时）。 */
@Composable
fun HistogramOverlay(hist: LvHistogram?, mode: Int, modifier: Modifier = Modifier) {
    if (mode == 0) return
    val shape = RoundedCornerShape(UiSpec.HIST_CORNER)
    Box(
        modifier
            .size(UiSpec.HIST_W, UiSpec.HIST_H)
            .clip(shape)
            .background(UiSpec.HIST_BG)
            .border(1.dp, UiSpec.HIST_BORDER, shape)
    ) {
        androidx.compose.foundation.Canvas(
            Modifier.fillMaxSize().padding(UiSpec.HIST_INNER_PAD)
        ) {
            val cw = size.width
            val ch = size.height
            // 背景参考线：四分竖线 + 中线
            val gridW = 0.8.dp.toPx()
            for (f in floatArrayOf(0.25f, 0.5f, 0.75f)) {
                drawLine(UiSpec.HIST_GRID, Offset(cw * f, 0f), Offset(cw * f, ch), gridW)
            }
            drawLine(UiSpec.HIST_GRID, Offset(0f, ch * 0.5f), Offset(cw, ch * 0.5f), gridW)
            val d = hist ?: return@Canvas
            if (mode == 1) {
                drawPath(curve(d.luma, cw, ch, closed = true), UiSpec.HIST_LUMA_FILL, style = Fill)
                drawPath(
                    curve(d.luma, cw, ch, closed = false), UiSpec.HIST_LUMA_LINE,
                    style = Stroke(UiSpec.HIST_STROKE)
                )
            } else {
                val sw = Stroke(UiSpec.HIST_STROKE)
                d.r?.let { drawPath(curve(it, cw, ch, false), UiSpec.HIST_R, style = sw) }
                d.g?.let { drawPath(curve(it, cw, ch, false), UiSpec.HIST_G, style = sw) }
                d.b?.let { drawPath(curve(it, cw, ch, false), UiSpec.HIST_B, style = sw) }
            }
        }
    }
}

/** 256 桶 → 折线路径（closed = 额外回到底边闭合成填充区） */
private fun curve(values: FloatArray, w: Float, h: Float, closed: Boolean): Path {
    val path = Path()
    val n = values.size
    if (n < 2) return path
    if (closed) path.moveTo(0f, h)
    for (i in 0 until n) {
        val x = w * i / (n - 1f)
        val y = h - h * values[i].coerceIn(0f, 1f)
        if (i == 0 && !closed) path.moveTo(x, y) else path.lineTo(x, y)
    }
    if (closed) {
        path.lineTo(w, h)
        path.close()
    }
    return path
}

/** 峰值颜色色点（面板里给颜色档位用的小圆点） */
@Composable
fun PeakColorDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(10.dp)
            .clip(RoundedCornerShape(50))
            .background(color)
            .border(1.dp, Color(0x33000000), RoundedCornerShape(50))
    )
}
