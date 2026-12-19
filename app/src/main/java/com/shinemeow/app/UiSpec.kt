package com.shinemeow.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* =====================================================================
 *  配色主题：设置·外观可实时切换，切换后所有取色处立即重组生效
 *  （UiSpec 各取色函数/属性内部读 currentTheme，本身是 Compose 状态）
 * ===================================================================== */

/** 主题标识；DEFAULT = 原版青绿（初始值，保证升级后外观不变） */
enum class ThemeKey(val label: String) {
    DEFAULT("青绿（默认）"),
    CAT_ORANGE("橘猫橙"),
    NIKON_YELLOW("尼康黄"),
    GLACIER_BLUE("冰川蓝"),
    LAVENDER("薰衣草紫")
}

/** 一套主题的全部品牌色（浅/深两套；L=浅色模式，D=深色模式） */
data class UiTheme(
    val accentL: Color, val accentD: Color,     // 主色：文字/图标/进度/描边/下载按钮
    val deepL: Color, val deepD: Color,         // 深一档主色：实底徽章/选中 chip/下载完成底
    val thumbL: Color, val thumbD: Color,       // 滚动条拖块选中色
    val errorL: Color, val errorD: Color,       // 断开/失败
    val amberL: Color, val amberD: Color,       // 连接中/警示
    val usbL: Color, val usbD: Color,           // USB 通道色（与主色并置区分双通道）
    val wifiSurfL: Color, val wifiSurfD: Color, // Wi-Fi 卡底（浅/深）
    val wifiOnL: Color, val wifiOnD: Color,     // Wi-Fi 卡文字
    val usbSurfL: Color, val usbSurfD: Color,   // USB 卡底
    val usbOnL: Color, val usbOnD: Color,       // USB 卡文字
    val jpg: Color, val nef: Color              // 格式徽章 JPG / NEF
)

/** 主题注册表：新增主题只需在此加一项，设置页自动出现 */
val UI_THEMES: Map<ThemeKey, UiTheme> = mapOf(
    ThemeKey.DEFAULT to UiTheme(
        accentL = Color(0xFF00695C), accentD = Color(0xFF4DB6AC),
        deepL = Color(0xFF00695C), deepD = Color(0xFF00796B),
        thumbL = Color(0xFF00897B), thumbD = Color(0xFF80CBC4),
        errorL = Color(0xFFB71C1C), errorD = Color(0xFFEF9A9A),
        amberL = Color(0xFF8D6E00), amberD = Color(0xFFFFD54F),
        usbL = Color(0xFF1565C0), usbD = Color(0xFF64B5F6),
        wifiSurfL = Color(0xFFE0F2F1), wifiSurfD = Color(0xFF10312D),
        wifiOnL = Color(0xFF004D40), wifiOnD = Color(0xFF80CBC4),
        usbSurfL = Color(0xFFE3F2FD), usbSurfD = Color(0xFF101838),
        usbOnL = Color(0xFF0D47A1), usbOnD = Color(0xFFB3D6F7),
        jpg = Color(0xFF00695C), nef = Color(0xFF6A1B9A)
    ),
    // 与 logo 橘猫同源：蓝橙互补区分双通道，JPG 徽章转橙
    ThemeKey.CAT_ORANGE to UiTheme(
        accentL = Color(0xFFBF5F17), accentD = Color(0xFFFFA85C),
        deepL = Color(0xFF9A4A0F), deepD = Color(0xFFE8873A),
        thumbL = Color(0xFFD2691E), thumbD = Color(0xFFFFB77A),
        errorL = Color(0xFFB71C1C), errorD = Color(0xFFEF9A9A),
        amberL = Color(0xFF8D6E00), amberD = Color(0xFFFFD54F),
        usbL = Color(0xFF1565C0), usbD = Color(0xFF64B5F6),
        wifiSurfL = Color(0xFFFDEDDC), wifiSurfD = Color(0xFF2E1B0D),
        wifiOnL = Color(0xFF7A3E0A), wifiOnD = Color(0xFFFFC08A),
        usbSurfL = Color(0xFFE3F2FD), usbSurfD = Color(0xFF101838),
        usbOnL = Color(0xFF0D47A1), usbOnD = Color(0xFFB3D6F7),
        jpg = Color(0xFFC96A1B), nef = Color(0xFF6A1B9A)
    ),
    // 尼康黄黑铭牌；「连接中」改橙避让主黄；浅色模式主色压暗保可读
    ThemeKey.NIKON_YELLOW to UiTheme(
        accentL = Color(0xFF8F7100), accentD = Color(0xFFFFE100),
        deepL = Color(0xFF6E5700), deepD = Color(0xFFF0C400),
        thumbL = Color(0xFFB28900), thumbD = Color(0xFFFFE95C),
        errorL = Color(0xFFB71C1C), errorD = Color(0xFFEF9A9A),
        amberL = Color(0xFFC43E00), amberD = Color(0xFFFF8A50),
        usbL = Color(0xFF1565C0), usbD = Color(0xFF64B5F6),
        wifiSurfL = Color(0xFFFAF3CD), wifiSurfD = Color(0xFF26200A),
        wifiOnL = Color(0xFF5C4800), wifiOnD = Color(0xFFFFE95C),
        usbSurfL = Color(0xFFE3F2FD), usbSurfD = Color(0xFF101838),
        usbOnL = Color(0xFF0D47A1), usbOnD = Color(0xFFB3D6F7),
        jpg = Color(0xFFA88500), nef = Color(0xFF6A1B9A)
    ),
    // 冷调清透；USB 改青绿与主蓝互换，双通道区分度不变
    ThemeKey.GLACIER_BLUE to UiTheme(
        accentL = Color(0xFF0277BD), accentD = Color(0xFF4FC3F7),
        deepL = Color(0xFF01579B), deepD = Color(0xFF29B6F6),
        thumbL = Color(0xFF0288D1), thumbD = Color(0xFF81D4FA),
        errorL = Color(0xFFB71C1C), errorD = Color(0xFFEF9A9A),
        amberL = Color(0xFF8D6E00), amberD = Color(0xFFFFD54F),
        usbL = Color(0xFF00695C), usbD = Color(0xFF4DB6AC),
        wifiSurfL = Color(0xFFE1F0FA), wifiSurfD = Color(0xFF0D1E2E),
        wifiOnL = Color(0xFF01426B), wifiOnD = Color(0xFF81D4FA),
        usbSurfL = Color(0xFFE0F2F1), usbSurfD = Color(0xFF10312D),
        usbOnL = Color(0xFF004D40), usbOnD = Color(0xFF80CBC4),
        jpg = Color(0xFF0277BD), nef = Color(0xFF6A1B9A)
    ),
    // 尼康 Z 系宣传色；USB 改青区分，JPG 徽章转青
    ThemeKey.LAVENDER to UiTheme(
        accentL = Color(0xFF5E35B1), accentD = Color(0xFFB39DDB),
        deepL = Color(0xFF4527A0), deepD = Color(0xFF9575CD),
        thumbL = Color(0xFF6A4FB6), thumbD = Color(0xFFC7B3E8),
        errorL = Color(0xFFB71C1C), errorD = Color(0xFFEF9A9A),
        amberL = Color(0xFF8D6E00), amberD = Color(0xFFFFD54F),
        usbL = Color(0xFF00695C), usbD = Color(0xFF4DB6AC),
        wifiSurfL = Color(0xFFEDE7F8), wifiSurfD = Color(0xFF221A38),
        wifiOnL = Color(0xFF3E2A72), wifiOnD = Color(0xFFC7B3E8),
        usbSurfL = Color(0xFFE0F2F1), usbSurfD = Color(0xFF10312D),
        usbOnL = Color(0xFF004D40), usbOnD = Color(0xFF80CBC4),
        jpg = Color(0xFF00897B), nef = Color(0xFF6A1B9A)
    )
)

/* =====================================================================
 *  UiSpec — 全局可调参数中心
 *  ---------------------------------------------------------------------
 *  所有跨界面复用的"设计令牌"集中在这里：改这里 = 全 App 生效。
 *  新代码一律取令牌引用，不要写散值；一次性局部 padding 可留在原地。
 *
 *  ▍动画三档（tween 默认曲线即 FastOutSlowIn，无需显式传 easing）
 *    QUICK    消失/收起/退出/跟手回弹
 *    STANDARD 出现/展开/状态切换/颜色过渡
 *    EMPHASIS 卡片变形/大位移/页面级转场
 *  ▍圆角双档
 *    ROUND_SMALL 按钮/胶囊/徽章/内框/列表项
 *    ROUND_LARGE 卡片/操作条/信息卡/容器
 *  ▍颜色分两类
 *    函数型：浅/深两套配色按 dark 参数取值（调用处传 vm.darkModeOn）
 *    常量型：不随深色模式变化的固定色（蒙层/徽章/占位符等）
 *  ▍毛玻璃（GLASS_*）：弹层模糊/着色/描边/阴影统一规格，调观感只动这一区
 * ===================================================================== */

object UiSpec {

    /** 当前主题（Compose 状态）：设置·外观切换后，所有读取取色函数/属性的
     *  组合作用域自动重组 → 实时生效，无需重启。持久化见 vm.setTheme()。 */
    var currentTheme: ThemeKey by mutableStateOf(ThemeKey.DEFAULT)

    /** 当前主题色表（读状态 → 组合内读取自动订阅） */
    private val T: UiTheme get() = UI_THEMES[currentTheme] ?: UI_THEMES.getValue(ThemeKey.DEFAULT)

    /* ---------- 动画三档（ms） ---------- */
    const val QUICK = 160   // 快速动画：消失/收起/退出/跟手回弹
    const val STANDARD = 220 // 标准动画：出现/展开/状态切换/颜色过渡
    const val BALL_SNAP = 240 // 快门球吸边动画时长（略长于标准档，滑入感更从容）
    const val EMPHASIS = 320 // 强调动画：卡片变形/大位移/页面级转场

    /* ---------- 网格增删动画（Modifier.animateItem） ---------- */
    /** 新增照片淡入（拍后插入 / 枚举新增）：略长于删除，让"多出来一张"看得清 */
    const val GRID_ITEM_FADE_IN = 220
    /** 单次滚动回调最多推进的行数：LazyGrid 应用位移是按行逐行走的（O(行数)），
     *  一帧变长 → fling 位移变大 → 走得更多 → 更慢，会雪崩。钳住上限即可掐断链条。 */
    const val GRID_MAX_ROWS_PER_SCROLL = 6f
    /** 被删照片淡出：要快，别拖住后面格子的重排 */
    const val GRID_ITEM_FADE_OUT = 140
    /** 重排位移动画的回弹阻尼（<1 带一点回弹；0.85 比 Compose 默认更软，不弹跳） */
    const val GRID_ITEM_DAMPING = 0.85f

    /* ---------- 网格跟随预览专用 ---------- */
    const val FOLLOW_SCROLL = 250 // 跟随预览翻页的网格滚动动画时长（分段步进与精确对齐共用；2026-10-17 用户定 250ms）

    /* ---------- 交互阈值 ---------- */
    /** 列表行「划走」判定：拖动距离 / 行宽 超过该比例即移出（0.20 = 20%）。
     *  2026-10-20 用户定 20%（原 35% 要拖过三分之一屏才认，手感偏"拖不动"）。 */
    const val QUEUE_DISMISS_RATIO = 0.20f

    /* ---------- 圆角双档 ---------- */
    val ROUND_SMALL = 10.dp // 按钮/胶囊/徽章/内框/列表项
    val ROUND_LARGE = 14.dp // 卡片/操作条/信息卡/容器

    /* ---------- 网格角标：内边距 + 圆角（2026-10-24 用户定稿）----------
     *  目标：胶囊到**选中蓝框内缘**的距离（未选中时=到图片边缘），直边与圆角处相等。
     *  几何（r = ROUND_SMALL 格子圆角，P = 到格子边缘的 padding，rc = 角标圆角）：
     *    P = gap + SEL_BORDER_W/2                      （border 描边居中 → 内侵 1.5dp）
     *    角上间隙 − 直边间隙 = 0.414 × (P + rc − r)      （0.414 = √2−1，与边框宽无关）
     *    ⟹ 两处相等 ⟺ P + rc = r
     *  定稿值：P = 4dp、rc = 6dp → 4 + 6 = 10 ✓，视觉间距 gap = 2.5dp 处处相等。
     *  ⚠️ 角标高只有 18dp（16sp 行高 + 2×1dp），rc > 9dp 会被 Skia clamp 成药丸
     *     （10dp 就是药丸，用户明确不要）；6dp 才是"矩形加圆角"。
     *  ⚠️ 改这两个值必须成对改（保持 P + rc = 10），否则角上会空/挤。 */
    val GRID_BADGE_PAD = 4.dp
    val GRID_BADGE_ROUND = 6.dp



    /* ---------- 主色（浅/深） ---------- */
    /** 主青绿：文字/图标/进度/描边/下载按钮 */
    fun accent(dark: Boolean) = if (dark) T.accentD else T.accentL

    /** 深一档主色：实底徽章/选中 chip/下载完成底 */
    fun accentDeep(dark: Boolean) = if (dark) T.deepD else T.deepL

    /** 滚动条拖块选中色 */
    fun thumbSel(dark: Boolean) = if (dark) T.thumbD else T.thumbL

    /* ---------- 状态色（浅/深） ---------- */
    /** 断开/失败 */
    fun error(dark: Boolean) = if (dark) T.errorD else T.errorL

    /** 连接中/警示 */
    fun amber(dark: Boolean) = if (dark) T.amberD else T.amberL

    /** USB 通道色（与主色并置，区分 USB / Wi-Fi 双通道） */
    fun usbBlue(dark: Boolean) = if (dark) T.usbD else T.usbL

    /* ---------- 顶部连接状态胶囊（已连接：型号/断开按钮那条） ---------- */
    /** 胶囊底色 = 对应通道卡底（深色=暗蓝/暗青，浅色=淡蓝/淡青） */
    fun connChipBg(dark: Boolean, usb: Boolean) = if (usb) usbSurface(dark) else wifiSurface(dark)

    /** 胶囊文字色 = 对应通道色（USB=通道色，Wi-Fi=主色） */
    fun connChipText(dark: Boolean, usb: Boolean) = if (usb) usbBlue(dark) else accent(dark)

    /* ---------- 连接卡片（双卡/重连卡）底与文字 ---------- */
    /** USB 卡 */
    fun usbSurface(dark: Boolean) = if (dark) T.usbSurfD else T.usbSurfL
    fun usbOnSurface(dark: Boolean) = if (dark) T.usbOnD else T.usbOnL

    /** Wi-Fi 卡 */
    fun wifiSurface(dark: Boolean) = if (dark) T.wifiSurfD else T.wifiSurfL
    fun wifiOnSurface(dark: Boolean) = if (dark) T.wifiOnD else T.wifiOnL

    /* ---------- 网格/预览固定色（由主色派生，随主题变化）---------- */
    /** 多选选中遮罩（叠加在缩略图上，主色 20% 透明） */
    fun selOverlay(dark: Boolean) = (if (dark) T.accentD else T.accentL).copy(alpha = 0.20f)

    /** 已下载圆标底（右下角 ✓J / ✓N，主色 80% 不透明）。注意：文件模式的单格 ✓
     *  已改为用**本格式自己的徽章色**（2026-10-24 用户要求），不再走这里。 */
    fun dlMark(dark: Boolean) = (if (dark) T.accentD else T.accentL).copy(alpha = 0.80f)

    /** JPG 徽章色：**固定蓝，不随主题变**（2026-10-24 用户定：全 App 统一成冰川蓝主题的蓝
     *  #0277BD）。原实现是 `get() = T.jpg`，各主题取值不同（默认深青绿 / 猫橙 / 尼康黄 /
     *  冰川蓝 / 薰衣草青），切主题时 JPG 徽章会跟着变色 —— 用户明确要求固定。 */
    val JPG_BADGE = Color(0xFF0277BD)
    /** NEF 徽章色（各主题取值一致，仍是 #6A1B9A，保留属性形式便于以后单独调） */
    val NEF_PURPLE: Color get() = T.nef
    /** 视频徽章色（MOV/MP4）：琥珀，和 JPG 蓝 / NEF 紫区分开 */
    val MOV_ORANGE = Color(0xFFE0913A)

    /* ---------- 中性固定色 ---------- */
    /** 侧板/设置抽屉蒙层 */
    val MASK = Color(0x66000000)

    /** 排队中等中性灰字 */
    val GREY_TEXT = Color(0xFF999999)

    /** 预览缩略图占位：图标 / 文字 */
    val PLACEHOLDER_ICON = Color(0xFFDDDDDD)
    val PLACEHOLDER_TEXT = Color(0xFF777777)

    /* ---------- 布局尺寸 ---------- */
    val TOPBAR_GAP = 8.dp       // 状态栏到顶栏余量的默认值：实际值 = 设置·外观「顶栏上边距」（vm.topBarGapDp，0~32 可调，三页共用；状态栏高度由 safeDrawing 自动吃掉）
    val PAGE_PAD = 16.dp         // 页面水平/底部边距：主页/下载队列/设置三页根容器共用
    val SEL_CARD_OVERHANG = 6.dp // 多选浮层卡片相对网格区的外扩量（左右+底部统一）：与网格完全对齐显得"焊死"，微微外扩更有浮层感
    val PILL_SLOT = 24.dp        // 置顶日期胶囊槽位高（数字越小胶囊下方留白越小）
    val TOPBAR_BTN = 34.dp       // 顶栏圆角按钮容器（返回/筛选/齿轮/反转/合并/下载按钮）
    val TOPBAR_BTN_GAP = 10.dp   // 顶栏按钮之间/按钮与标题之间的间距（主页图标组、下载队列与设置返回行、队列动作区共用）
    val ICON_STD = 20.dp         // 标准图标：自绘图标画布 / 双卡连接图标 / 顶栏按钮内图标
    val ICON_SM = 18.dp          // 行内小图标：胶囊下拉箭头 / 队列行重试·取消 / 预览行图标
    val PILL_HPAD = 10.dp        // 信息胶囊水平内边距（置顶日期/张数/节头胶囊共用）
    val PILL_VPAD = 4.dp         // 信息胶囊垂直内边距（同上，气泡高度 = 字高 + 2×此值）
    val PILL_GAP = 6.dp          // 置顶槽内两个气泡（日期+张数）的间距
    val ACTION_HPAD = 12.dp      // 描边动作胶囊（ActionPill/两段式确认）水平内边距
    val ACTION_VPAD = 6.dp       // 描边动作胶囊垂直内边距
    val CONN_INFO_H = 48.dp      // 连接信息卡片内容行高（锁高，容两行）
    val QUEUE_ROW_H = 60.dp      // 下载队列行内容行高（锁高，状态切换不跳变）
    val QUEUE_GAP = 10.dp        // 下载队列行间距（做进行内底部内边距：划走时随行一起塌缩，不留 10dp 空档）
    val PREVIEW_SLOT_H = 40.dp   // 预览页下载槽行高（锁高，四态垂直居中）
    // 预览页 EXIF 胶囊的单行高度（labelSmall 行高 16sp + 上下 padding 3dp）：
    // 视频没有 EXIF，用它占位，避免照片→视频切换时名称/日期整体下移
    val PREVIEW_EXIF_ROW_H = 22.dp
    val CHECK_ICON = 40.dp       // 多选选中态中央勾尺寸
    val QUEUE_THUMB = 44.dp      // 下载队列行左侧缩略图尺寸
    val DRAG_STRIP_W = 24.dp     // 滚动条拖动层宽度（右缘热区）
    val SCROLLBAR_THICKNESS = 9.dp // 滚动条拖块厚度
    val SCROLLBAR_PAD = 1.dp       // 拖块距屏幕右缘（1dp ≈ 贴边）
    const val SCROLLBAR_MIN_RATIO = 0.06f // 拖块最短占轨道高度的比例（内容再长也看得见）
    const val SCROLLBAR_HIDE_DELAY = 600L // 停止滚动后拖块/气泡保持多久再淡出
    /* ---------- 滚动条拖动：慢速精细、快速跳跃 ---------- */
    /** 每帧内容位移不超过这个行数时走逐像素滚动（scrollBy，画面连续）；
     *  超过就改走索引跳转（scrollToItem，O(1) 定位，位移越大跳越远）。
     *  调大 → 更多走逐像素（更连续，但每帧排布更多行、更吃 CPU）；
     *  调小 → 更早切到跳（更省，但连续区间变短）。 */
    const val SCROLLBAR_PIXEL_STEP_ROWS = 2f
    /* ---------- 滚动条拖动：按**网格滚动速度**分档（2026-10-23 用户定义） ---------- */
    /** 网格滚动速度（内容像素/秒）= 手指拖动速度 × 倍率；倍率 = 内容可滚范围 / 滑块可拖范围，
     *  所以照片越多，同样的手指速度会让网格滚得越快。分档只看这个**结果速度**。
     *  低于 SB_SMOOTH_SPEED：不量化，逐像素连续（等同于直接滑网格的手感）。
     *  SB_SMOOTH_SPEED ~ SB_MID_SPEED：按 SB_MID_STEP 的整数倍跳。
     *  高于 SB_MID_SPEED：按 SB_FAST_STEP 的整数倍跳。
     *  换算：把阈值 ÷ 倍率 = 触发它的手指速度。886 张时倍率≈60，
     *  500px/s 只相当于手指 8px/s；觉得"慢速还是跳"就往上调（例如 1500~3000）。 */
    /* 以下默认值按 2026-10-23 实测校准：demo 886 张 → 内容总高 115720px、行高 352、行距 20、
     * 视口≈1900px → 倍率≈61。倍率 61 意味着「阈值 ÷ 61 = 触发它的手指速度」： */
    const val SB_SMOOTH_SPEED = 30000f // px/s（用户 2026-10-23 指定）≈ 手指 490px/s：不量化，逐像素连续
    const val SB_MID_SPEED = 200000f    // px/s（用户指定）≈ 手指 980px/s：按 MID_STEP 跳
    /* 以下两个步长 2026-10-24 改为**可调**（设置·性能/诊断 →「滚动条分档粒度」，50~1000 步进 50）：
     * 用户要实机测最优值。从 const 改成 var —— 拖动时手势回调每次读当前值，改完下一次拖动即生效，
     * 不需要重组（所以也就不用挂 Compose 状态）。默认值 = 之前实测定下的 100 / 200。 */
    var SB_MID_STEP = 100f      // px ≈ 1/4 行（行高 352）
    var SB_FAST_STEP = 200f     // px ≈ 半行
    val SEL_BORDER_W = 3.dp      // 多选选中态/高亮描边宽
    val SHUTTER_BALL = 64.dp     // 悬浮快门球直径（任务 5；连接态常驻，可拖动吸边）

    val PARAMS_PANEL_W = 300.dp  // 拍摄参数面板宽（ISO/光圈/快门毛玻璃卡）
    val REMOTE_SHUTTER = 76.dp   // 遥控页大快门键直径（任务 6）
    val REMOTE_BTN = 48.dp       // 遥控页控制条按钮尺寸（AF/对焦）
    val CAPSULE_ITEM_H = 20.dp   // 参数胶囊滚轮单挡高度 = 相邻两项间距（按住展开 = 3 挡高、上下预留空间都由它派生——调间距只改这一个值；2026-10-19 用户定 20）
    val BALL_EDGE = 10.dp        // 快门球吸边后距屏幕边缘的距离
    val BALL_SLOP = 18.dp        // 快门球拖动判定阈值（低于此位移算点击）

    /* ---------- 遥控页（RemoteScreen，2026-10-19 二次重排）---------- */
    val REMOTE_SHEET_HPAD = 12.dp   // 面板水平外边距
    val REMOTE_SHEET_VPAD = 4.dp    // 面板垂直外边距
    val REMOTE_TOOL_H = 34.dp       // 小胶囊高（取景/构图/参数入口）
    val REMOTE_BADGE_H = 22.dp      // 取景内信息胶囊统一高（档位 / 拍摄模式 / 帧率三者共用一个值，
                                    // 2026-10-22 用户定：图标胶囊不能比文字胶囊矮，否则看着扁）
    val REMOTE_MODE_H = 40.dp       // 快门行模式胶囊高（对焦胶囊）
    val REMOTE_MODE_MINW = 64.dp    // 快门行模式胶囊最小宽
    val REMOTE_MODE_HPAD = 12.dp    // 快门行模式胶囊左右内边距（文案不再顶到圆角边；
                                    // 最多 12dp：底行还有参数胶囊+76dp 快门，「AF-C · 宽区域L·人物」已接近满行宽）
    val CAPSULE_TEXT_HPAD = 6.dp    // 参数滚轮胶囊内文字左右安全边距（自适应字号的可用宽基准）
    val REMOTE_TILE_H = 38.dp       // 宫格选项高（构图/对焦/AF 区域/步长共用）
    val REMOTE_TILE_GAP = 3.dp      // 宫格行垂直间距
    // REMOTE_MF_BTN_H / MF_REPEAT_DELAY / MF_REPEAT_INTERVAL 已随 MF 长按按钮移除
    // （2026-10-19：Z6 II 在 MF 档拒绝 0x9204，MF 面板改为说明区，步进移到对焦面板公共行）
    val REMOTE_GROUP_GAP = 6.dp        // 参数面板分组之间的垂直间距（R9 分组平铺；本机 4 行胶囊需收紧才一屏放得下）
    val REMOTE_GROUP_LABEL_GAP = 2.dp  // 分组标题与其下胶囊行的间距（R9）
    val REMOTE_PAGE_TAB_H = 22.dp      // 参数面板页签高（R9.1 常用/更多两页化）
    val REMOTE_PAGE_TAB_HPAD = 10.dp   // 页签左右内边距
    val REMOTE_PAGE_TAB_GAP = 6.dp     // 两个页签之间的间距
    val AF_BOX_SCALE = 0.09f        // 点按对焦 AF 框边长占取景短边比例

    /* 遥控页固定色 */
    val AF_BOX_GREEN = Color(0xFF4CD964)   // 点按对焦成功
    val AF_BOX_RED = Color(0xFFFF3B30)     // 对焦中/失败保持
    val REC_RED = Color(0xFFFF5252)        // 录像中警示
    val BATT_GREEN = Color(0xFF34C759)     // 电池 >70%（固定色，不随主题）
    val BATT_AMBER = Color(0xFFFF9500)     // 电池 36~70%
    val BATT_RED = Color(0xFFFF3B30)       // 电池 ≤35%
    val REMOTE_PILL_BG = Color(0x29FFFFFF)    // 未激活胶囊底（White 16%）
    val REMOTE_PILL_BG_OFF = Color(0x12FFFFFF) // 禁用胶囊底（White 7%）
    fun remoteTileBg(dark: Boolean) = if (dark) Color(0x14FFFFFF) else Color(0x0D000000)

    /** 遥控页磨砂纱（2026-10-19 用户定：比预览页的 MASK 更白/透亮）。
     *  深色主题 = 白纱提亮；浅色主题保持暗纱保证白字可读。 */
    fun remoteVeil(dark: Boolean) = if (dark) Color(0x2EFFFFFF) else Color(0x59000000)

    /** 取景框胶囊：大圆角 + 描边 */
    val REMOTE_FINDER_RADIUS = 24.dp
    val REMOTE_FINDER_BORDER = Color(0x59FFFFFF)

    /* ---------- R7 机身水平仪（取景叠加，CameraLevelOverlay） ---------- */
    val LEVEL_LINE_LEN = 0.34f   // 水平线长度占取景显示区宽的比例
    val LEVEL_STROKE = 2.dp      // 水平线/中心点线宽
    val LEVEL_FONT = 12.sp       // 底部角度数字字号
    val LEVEL_TEXT_GAP = 10.dp   // 角度数字距取景区底边的距离
    const val LEVEL_OK_TOL = 1.0f // 水平判定容差（度）：±1° 内线与数字转主色

    /* ---------- 取景叠加：直方图（左下角小窗，2026-10-23 用户定：关/亮度/RGB 三态） ---------- */
    val HIST_W = 108.dp          // 小窗宽（约占取景框宽 1/3）
    val HIST_H = 58.dp           // 小窗高
    val HIST_PAD = 8.dp          // 距取景框左边/下边的距离（与左上角档位胶囊同值）
    val HIST_CORNER = 8.dp       // 小窗圆角
    val HIST_INNER_PAD = 3.dp    // 曲线绘制区内缩（留出边框呼吸感）
    val HIST_BG = Color(0xB8000000)      // 半透明黑底（72%），压住画面保证曲线可读
    val HIST_BORDER = Color(0x2EFFFFFF)  // 1dp 描边（白 18%）
    val HIST_GRID = Color(0x24FFFFFF)    // 背景四分网格线（白 14%）
    val HIST_LUMA_FILL = Color(0x59FFFFFF) // 亮度曲线填充（白 35%）
    val HIST_LUMA_LINE = Color(0xFFEDEDED) // 亮度曲线描边
    val HIST_R = Color(0xFFFF5252)       // RGB 模式：红通道
    val HIST_G = Color(0xFF4CD964)       // RGB 模式：绿通道
    val HIST_B = Color(0xFF4FC3F7)       // RGB 模式：蓝通道
    val HIST_STROKE = 1.1f               // 曲线线宽（px，DrawScope 直接用）

    /* ---------- 取景叠加：峰值对焦（App 端边缘检测，2026-10-23 用户定：开关 + 四色 + 三档） ---------- */
    /** 峰值描边四色（Nikon 机身同款配色口径）：红 / 白 / 黄 / 蓝 */
    val PEAK_COLORS = listOf(
        Color(0xFFFF3B30), Color(0xFFFFFFFF), Color(0xFFFFD60A), Color(0xFF32D1FF)
    )
    val PEAK_COLOR_LABELS = listOf("红", "白", "黄", "蓝")
    val PEAK_SENS_LABELS = listOf("低", "中", "高")
    /** 灵敏度 → Sobel 梯度阈值（|gx|+|gy|，理论范围 0~1020，全黑→全白阶跃 = 1020）：
     *  阈值越低 → 越多弱边缘被点亮（观感越"强"）。
     *  **2026-10-23 用户实测调档**：原来 低/中/高 = 300/190/110，用户觉得"强度太高"，
     *  于是把**原低档 300 定为新高档**，往更弱的方向再开两档（中 430 / 低 590 ≈ 只有
     *  半幅以上对比度的硬边才描）。三档整体比调档前弱一档半。 */
    fun peakThreshold(sens: Int): Int = when (sens) {
        0 -> 590   // 低：只描高对比硬边（约 ≥58% 亮度差）
        2 -> 300   // 高（= 调档前的"低"档，用户认为已偏强）
        else -> 430 // 中
    }
    /** 峰值计算用降采样宽度（px）：越小越快、描边越粗；400 在 Z6 II 取景帧上约 4 倍缩小 */
    const val PEAK_SCALE_W = 400
    /** 峰值叠加层整体透明度（0.9 = 略透，不完全盖住画面细节） */
    const val PEAK_ALPHA = 0.9f

    /* ---------- 透明度 ---------- */
    val OUTLINE_ALPHA = 0.45f    // 描边胶囊描边强度（ActionPill / 两段式确认未armed态）
    val PILL_SOLID = 0.95f       // 信息胶囊正常底透明度（surfaceVariant 上）
    val PILL_DIM = 0.55f         // 信息胶囊折叠/淡化态底透明度
    val PILL_TINT = 0.14f        // 状态胶囊淡底强度（已完成绿/总数量amber/排队中primary 的浅色填充）
    val DONE_FILL_ALPHA = 0.20f  // 队列行/总览卡下载完成绿色填充

    /* ---------- 毛玻璃（弹层玻璃统一规格，glassBackdropModifier / 删除气泡 / 预览背景消费） ----------
     *  调玻璃观感只动这一区：模糊半径、着色、描边、阴影。
     *  结构 = 模糊像（主内容离屏录制 + BlurEffect）→ outline 裁剪 → 着色 → 描边 → 系统阴影。 */
    /** 模糊半径 px（BlurEffect 横纵同值）：弹窗/筛选面板/多选卡片标准档。调大更雾、文字更稳 */
    const val GLASS_BLUR = 40f
    /** 模糊半径轻档：删除成功气泡 / 预览页背景虚化（小面积、需保留内容轮廓辨识） */
    const val GLASS_BLUR_SOFT = 24f
    /** 弹层着色（叠在模糊像上的半透明色，统一明暗保证文字对比）：深=黑48%，浅=白70% */
    fun glassTint(dark: Boolean) = if (dark) Color(0x7A000000) else Color(0xB3FFFFFF)
    /** 弹层描边（边缘 1dp 一圈，玻璃边界的视觉暗示）：深=白14%，浅=黑10% */
    fun glassBorder(dark: Boolean) = if (dark) Color(0x24FFFFFF) else Color(0x1A000000)
    /** 弹层投影高度（Modifier.shadow，玻璃卡片悬浮感；多选浮层卡片按用户要求不带阴影） */
    val GLASS_SHADOW = 8.dp
    /** 删除成功气泡着色（小面积轻一档：深=黑33%，浅=白55%） */
    fun bubbleTint(dark: Boolean) = if (dark) Color(0x54000000) else Color(0x8CFFFFFF)

    /* ---------- 迷你徽章字号 ---------- */
    val BADGE_FONT = 8.sp        // 文字徽章：顶栏「短⇆长」反转徽章 / 设置页类型小徽章
    val TYPE_BADGE_FONT = 7.sp   // 顶栏合并按钮 JPG/NEF 类型徽章（更小一档）

    /* ---------- 行为参数 ---------- */
    const val CHUNK_TRIGGER = 24 // 分块加载：距已加载末尾该项数内自动追加（≈8 行格子）

    /** 下载进度写入节流（ms）：got 是可观察状态，写入即唤醒观察者。
     *  USB 整包模式每 64KB 回调一次（50MB ≈ 800 次），不节流会让下载页整页重组。
     *  250ms 与速度刷新同频，配合 500ms 线性补间，进度条能完整跑完动画。 */
    var PROGRESS_THROTTLE_MS = 250L

    /* ---------- 应用内升级（UpdateDialog / 设置·关于 / 顶栏设置角标） ---------- */
    /** 主页顶栏设置齿轮右上角的新版本提示圆点尺寸与内缩 */
    val UPDATE_BADGE_DOT = 7.dp
    val UPDATE_BADGE_INSET = 4.dp
    /** 新版本徽章配色：跟随当前配色主题主色 */
    fun updateBadge(dark: Boolean) = accent(dark)
    /** 升级弹窗内部内容间距、进度间距与更新日志滚动区上限 */
    val UPDATE_DIALOG_GAP = 10.dp
    val UPDATE_PROGRESS_GAP = 12.dp
    val UPDATE_CHANGELOG_GAP = 6.dp
    val UPDATE_CHANGELOG_MAX_H = 200.dp
    val UPDATE_BULLET_GAP = 6.dp
    val UPDATE_ACTION_GAP = 8.dp
    val UPDATE_TAG_HPAD = 6.dp
    val UPDATE_TAG_VPAD = 2.dp
}
