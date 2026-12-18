package com.shinemeow.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.shinemeow.wheelcapsule.WheelCapsule
import com.shinemeow.wheelcapsule.WheelCapsuleColors

/* =====================================================================
 *  摄影参数调值面板（滚轮本体已抽到 :wheelcapsule 模块）
 *  ---------------------------------------------------------------------
 *  参数条（ParamNumbersBar）：ISO / 光圈 / 快门三个胶囊滚轮横排（weight 均分）。
 *  滚轮（WheelCapsule，见 wheelcapsule/WheelCapsule.kt）：静止只显示当前值；
 *  按住原地上下展开 3 项（相邻项渐隐、胶囊裁切不越界）；连续滑动跟手换挡、
 *  过挡震动；松手 150ms 吸附并写挡。上滑 = 序号增大（更暗），下滑 = 更亮；
 *  外壳高度固定 = 展开最大高，上下对称预留空间。
 *  拍后相机读回（selected 变化）自动同步 position；Wi-Fi 只读时整体禁用（灰置）。
 * ===================================================================== */

/** 横向参数条：三胶囊行（ISO/光圈/快门）+ 第二行（白平衡 / EV 胶囊）。
 *  拍后相机读回自动同步显示；labels 以 paramsVersion 为 key，能力查询完成后重建。 */
@Composable
internal fun MainActivity.ParamNumbersBar(
    vm: MainViewModel,
    fg: Color,
    dim: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val dark = vm.darkModeOn
    val container = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            ParamCapsule(vm, 0, "ISO", container, fg, dim, enabled, Modifier.weight(1f))
            ParamCapsule(vm, 1, "光圈", container, fg, dim, enabled, Modifier.weight(1f))
            ParamCapsule(vm, 2, "快门", container, fg, dim, enabled, Modifier.weight(1f))
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth()) {
            ParamCapsule(vm, 3, "白平衡", container, fg, dim, enabled, Modifier.weight(1f))
            ParamCapsule(vm, 4, "EV", container, fg, dim, enabled, Modifier.weight(1f))
            Spacer(Modifier.weight(1f))
        }
    }
}

/** 单个参数胶囊：标签在胶囊上方；按住上下展开调值，松手吸附写挡
 *  （internal：主页 ShutterParamPanel 与遥控页参数 sheet 共用） */
@Composable
internal fun ParamCapsule(
    vm: MainViewModel, which: Int, label: String,
    container: Color, fg: Color, dim: Color, enabled: Boolean,
    modifier: Modifier = Modifier
) {
    // 以 paramsVersion 为 key：能力查询（0x101B）完成后候选列表重建
    // idx 也入 key：释放模式在机身处于不可写档时会把当前值临时置顶（候选数量变化）
    val idx = vm.paramWheelIndex(which)
    val labels = remember(which, vm.paramsVersion.value, idx) { vm.paramWheelLabels(which) }
    // 候选表为空（desc 没回来且无兜底）时给占位，别让 coerceIn(0,-1) 崩：
    // 视频白平衡/优化校准这类只能靠 desc 的项，在能力表不可用的通道上会走到这里
    if (labels.isEmpty()) {
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = dim)
            Box(
                Modifier.height(UiSpec.CAPSULE_ITEM_H * 3).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) { Text("—", style = MaterialTheme.typography.bodyMedium, color = dim) }
        }
        return
    }
    // 相机值不在阶梯上时 paramWheelIndex=-1 → 落到 0 显示，读回后自动校正
    val selected = idx.coerceIn(0, labels.lastIndex)
    // 联动灰置统一走 VM 判定（非 M 档光圈/快门、AutoISO×ISO、互斥、通道…）：
    // 灰置后仍可点击 —— 点一下在标题下闪出原因（否则用户只看到"点不动"，不知道为什么）
    val blocked = vm.paramBlockHint(which) != null
    Column(
        modifier.then(
            if (blocked && enabled)
                Modifier.clickable(interactionSource = remember { MutableInteractionSource() },
                    indication = null) { vm.showBlockHint(which) }
            else Modifier
        ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = dim)
        WheelCapsule(
            items = labels,
            selected = selected,
            // 写值失败时归位（否则胶囊停在拖动位置，显示与机身不符）
            resetKey = vm.paramFailTick.value,
            enabled = enabled && !blocked,
            colors = WheelCapsuleColors(contentColor = fg, containerColor = container),
            itemHeight = UiSpec.CAPSULE_ITEM_H,
            textHorizontalPadding = UiSpec.CAPSULE_TEXT_HPAD,
            onSelect = { vm.applyParamWheel(which, it) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)
        )
    }
}
