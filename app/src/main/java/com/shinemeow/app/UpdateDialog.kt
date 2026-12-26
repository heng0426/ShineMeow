package com.shinemeow.app

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.DialogProperties
import com.shinemeow.app.update.UpdateManifest
import com.shinemeow.app.update.UpdateState
import com.shinemeow.app.update.formatUpdateProgressBytes
import com.shinemeow.app.update.formatUpdateSize

/**
 * 应用内升级弹窗：遵循拾影喵统一的毛玻璃弹层与 UiSpec 令牌规范。
 * 不做强制更新；下载中支持「后台继续」与「取消」；存在活跃传输/录像时给出警示提示。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MainActivity.UpdateDialog(
    state: UpdateState,
    hasActiveTask: Boolean,
    onInstall: (UpdateManifest) -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit,
    onCancel: () -> Unit,
    onHideProgress: () -> Unit,
    onRetry: () -> Unit,
    onManualInstall: () -> Unit,
    onOpenPermission: () -> Unit,
    onClose: () -> Unit,
) {
    val dark = vm.darkModeOn
    val cs = MaterialTheme.colorScheme
    val accent = UiSpec.accent(dark)
    val dialogProps = DialogProperties(
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false,
    )
    val dialogModifier = Modifier
        .padding(horizontal = UiSpec.PAGE_PAD)
        .then(
            glassBackdropModifier(
                shape = MaterialTheme.shapes.extraLarge,
                tint = UiSpec.glassTint(dark),
                border = UiSpec.glassBorder(dark),
                blur = UiSpec.GLASS_BLUR,
                shadow = UiSpec.GLASS_SHADOW,
            ),
        )

    when (state) {
        is UpdateState.Available -> AlertDialog(
            properties = dialogProps,
            modifier = dialogModifier,
            containerColor = Color.Transparent,
            onDismissRequest = onLater,
            title = {
                Text(
                    "发现新版本 ${state.manifest.versionName}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_DIALOG_GAP)) {
                    Text(
                        "安装包 ${formatUpdateSize(state.manifest.sizeBytes)} · 覆盖安装，保留设置",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    UpdateChangelog(state.manifest.changelog)
                    if (hasActiveTask) {
                        Text(
                            "当前有传输或录像正在进行，安装更新会重启应用并中断任务。",
                            style = MaterialTheme.typography.bodySmall,
                            color = UiSpec.amber(dark),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onInstall(state.manifest) }) {
                    Text("立即更新", color = accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_ACTION_GAP)) {
                    TextButton(onClick = onSkip) {
                        Text("跳过", color = cs.onSurfaceVariant)
                    }
                    TextButton(onClick = onLater) {
                        Text("稍后", color = cs.onSurfaceVariant)
                    }
                }
            },
        )

        is UpdateState.Working -> AlertDialog(
            properties = dialogProps,
            modifier = dialogModifier,
            containerColor = Color.Transparent,
            onDismissRequest = { if (state.canCancel) onHideProgress() },
            title = {
                Text(
                    "正在更新到 ${state.manifest.versionName}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_PROGRESS_GAP)) {
                    if (state.phase == "正在下载") {
                        LinearProgressIndicator(
                            progress = { state.progress.coerceIn(0, 100) / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = accent,
                            trackColor = cs.surfaceVariant,
                        )
                        Text(
                            "${formatUpdateProgressBytes(state.downloadedBytes)} / ${formatUpdateSize(state.totalBytes)} · ${state.progress}%",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                        Text(
                            "支持断点续传，可后台继续或随时取消",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = accent,
                            trackColor = cs.surfaceVariant,
                        )
                        Text(
                            state.phase,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                if (state.canCancel) {
                    TextButton(onClick = onHideProgress) {
                        Text("后台继续", color = accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            dismissButton = {
                if (state.canCancel) {
                    TextButton(onClick = onCancel) {
                        Text("取消", color = cs.onSurfaceVariant)
                    }
                }
            },
        )

        is UpdateState.NeedsPermission -> AlertDialog(
            properties = dialogProps,
            modifier = dialogModifier,
            containerColor = Color.Transparent,
            onDismissRequest = onClose,
            title = {
                Text(
                    "需要安装权限",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_DIALOG_GAP)) {
                    Text(
                        "请先允许「拾影喵」安装未知应用，授权后会自动继续更新：",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        "设置 → 应用 → 拾影喵 → 安装未知应用 → 允许",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                    )
                    Text(
                        "部分机型会先进入应用列表，找到「拾影喵」开启即可；若被系统拦截，可关闭纯净模式或在应用信息右上角允许「受限制的设置」。",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onOpenPermission) {
                    Text("去授权", color = accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = onClose) {
                    Text("取消", color = cs.onSurfaceVariant)
                }
            },
        )

        is UpdateState.ReadyToInstall -> AlertDialog(
            properties = dialogProps,
            modifier = dialogModifier,
            containerColor = Color.Transparent,
            onDismissRequest = onLater,
            title = {
                Text(
                    "安装包已就绪 ${state.manifest.versionName}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_DIALOG_GAP)) {
                    Text(
                        "已完成下载与签名校验，点击立即启动系统安装。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                    if (hasActiveTask) {
                        Text(
                            "当前有传输或录像正在进行，安装更新会重启应用并中断任务。",
                            style = MaterialTheme.typography.bodySmall,
                            color = UiSpec.amber(dark),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onInstall(state.manifest) }) {
                    Text("立即安装", color = accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = onLater) {
                    Text("稍后", color = cs.onSurfaceVariant)
                }
            },
        )

        is UpdateState.Failed -> AlertDialog(
            properties = dialogProps,
            modifier = dialogModifier,
            containerColor = Color.Transparent,
            onDismissRequest = onClose,
            title = {
                Text(
                    "更新未完成",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
            },
            text = {
                Text(
                    state.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(onClick = onRetry) {
                    Text(
                        if (state.manifest != null) "重试" else "重新检查",
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_ACTION_GAP)) {
                    if (state.canManualExport && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        TextButton(onClick = onManualInstall) {
                            Text("导出安装包", color = cs.onSurfaceVariant)
                        }
                    }
                    TextButton(onClick = onClose) {
                        Text("关闭", color = cs.onSurfaceVariant)
                    }
                }
            },
        )

        else -> Unit
    }
}

@Composable
private fun UpdateChangelog(items: List<String>) {
    val cs = MaterialTheme.colorScheme
    if (items.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = UiSpec.UPDATE_CHANGELOG_MAX_H)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(UiSpec.UPDATE_CHANGELOG_GAP),
    ) {
        items.forEach { item ->
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    "·",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(end = UiSpec.UPDATE_BULLET_GAP),
                )
                Text(
                    item,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
            }
        }
    }
}
