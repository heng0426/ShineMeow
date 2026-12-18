package com.shinemeow.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/* =====================================================================
 * 数字一律等宽（tabular figures）
 *
 * 界面上的数值（张数/容量/速度/百分比/ISO/快门/光圈/电量/时间…）宽度会变：
 * 默认字型的数字是比例宽度，"1" 比 "8" 窄，于是每刷一次数就左右抖一下 ——
 * 队列胶囊、顶栏角标、参数值、剩余时间这类高频刷新的位置尤其明显。
 *
 * 做法：15 档字型全部套 `tnum`，所有走 `MaterialTheme.typography.*` 的 Text
 * 自动等宽；`LocalTextStyle` 默认值是 bodyLarge，也一并在内。
 * 新增文字时**不要再逐处 `.copy(fontFeatureSettings = "tnum")`** —— 这里已全局覆盖。
 *
 * 两个边界：
 *   1. tnum 只让「同一字体里的数字」等宽；字符个数变化（9 → 10、9.9MB → 10.1MB）
 *      本身就会变宽，那属于内容变化，不是抖动。
 *   2. 绕过 Typography 自己 new 的 `TextStyle(...)` / Canvas 里的 `Paint` 不吃这里，
 *      要用数字就显式带上 `fontFeatureSettings = "tnum"`（见 RemoteScreen 电量数字、
 *      两处类型徽章、MainViewModel 演示帧水印）。
 * ===================================================================== */

/** `tnum` = Tabular Numbers，OpenType 特性，数字按同一宽度排 */
const val TNUM = "tnum"

private fun TextStyle.tnum(): TextStyle = copy(fontFeatureSettings = TNUM)

/** M3 默认字型：仅 bodyLarge 沿用项目原观感，其余 14 档保持 Material 默认值。 */
private val BaseTypography = Typography(
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    )
)

/** 全 App 生效的字型表：15 档逐一套 tnum。改这里即可，勿逐处打补丁。 */
val Typography = BaseTypography.copy(
    displayLarge = BaseTypography.displayLarge.tnum(),
    displayMedium = BaseTypography.displayMedium.tnum(),
    displaySmall = BaseTypography.displaySmall.tnum(),
    headlineLarge = BaseTypography.headlineLarge.tnum(),
    headlineMedium = BaseTypography.headlineMedium.tnum(),
    headlineSmall = BaseTypography.headlineSmall.tnum(),
    titleLarge = BaseTypography.titleLarge.tnum(),
    titleMedium = BaseTypography.titleMedium.tnum(),
    titleSmall = BaseTypography.titleSmall.tnum(),
    bodyLarge = BaseTypography.bodyLarge.tnum(),
    bodyMedium = BaseTypography.bodyMedium.tnum(),
    bodySmall = BaseTypography.bodySmall.tnum(),
    labelLarge = BaseTypography.labelLarge.tnum(),
    labelMedium = BaseTypography.labelMedium.tnum(),
    labelSmall = BaseTypography.labelSmall.tnum()
)
