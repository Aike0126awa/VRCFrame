package com.vrcframe.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vrcframe.app.data.model.DateFormatStyle
import com.vrcframe.app.data.model.LocationGranularity
import com.vrcframe.app.data.model.WatermarkSettings
import com.vrcframe.app.service.PermissionStatus
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: WatermarkSettings,
    permissionStatus: PermissionStatus,
    isMonitorServiceRunning: Boolean,
    showLiveUpdatesPrompt: Boolean,
    hasOverlayPermission: Boolean,
    isColorOsDevice: Boolean,
    onToggleAutoMonitor: (Boolean) -> Unit,
    onToggleOverlayBubble: (Boolean) -> Unit,
    onOpenOverlayPermissionSettings: () -> Unit,
    onRequestPermissions: () -> Unit,
    onOpenPromotedNotificationSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onAuthorNameChange: (String) -> Unit,
    onDateFormatChange: (DateFormatStyle) -> Unit,
    onLocationGranularityChange: (LocationGranularity) -> Unit,
    onFallbackLocationChange: (String) -> Unit,
    onJpegQualityChange: (Int) -> Unit,
    onPreserveLivePhotoChange: (Boolean) -> Unit,
    onAllowOnlineGeocodingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Background Auto-Watermark & Quick Settings Tile card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "后台自动加框监听（较耗电）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (isMonitorServiceRunning) {
                                "监听中：正在后台实时监听 DCIM/Camera 新拍照片并自动加框至 Pictures/VRCFrame"
                            } else {
                                "开启后将常挂后台实时监听相册新增照片并自动加框，因需保持后台运行会导致较明显耗电，建议按需开启"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isMonitorServiceRunning) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Switch(
                        checked = isMonitorServiceRunning,
                        onCheckedChange = onToggleAutoMonitor,
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "悬浮窗防冻结浮标",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = if (hasOverlayPermission) {
                                "监听时在屏幕边缘显示极简半透明浮标（可拖动、点击可快速停止），帮助豁免系统后台冻结。"
                            } else {
                                "授予悬浮窗权限后，监听时在屏幕边缘显示小浮标以保持后台活跃；未授权时仍可正常使用。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (hasOverlayPermission) {
                        Switch(
                            checked = settings.overlayBubbleEnabled,
                            onCheckedChange = onToggleOverlayBubble,
                        )
                    } else {
                        FilledTonalButton(onClick = onOpenOverlayPermissionSettings) {
                            Text("去授权")
                        }
                    }
                }

                if (showLiveUpdatesPrompt) {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "开启实时更新 / 流体云显示",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "允许后，后台自动加框进度将以状态栏胶囊与实时进度条静音展示，完成后自动消失。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = onOpenPromotedNotificationSettings) {
                            Text("去开启")
                        }
                    }
                }

                HorizontalDivider()

                OutlinedButton(
                    onClick = onOpenBatterySettings,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (isColorOsDevice) "应用耗电管理 / 后台保活设置" else "忽略电池优化 / 后台保活设置")
                }

                if (isColorOsDevice) {
                    Text(
                        text = "提示：受 ColorOS 17 系统墓碑机制限制，退至后台后进程可能被系统自动冻结（此时几乎零耗电）。若拍完照未实时触发，下拉通知栏点一下常驻通知或切回 VRCFrame，解冻后将自动批量补齐刚拍的照片。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Permissions one-tap checklist card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "权限状态检查",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!permissionStatus.allGrantedForAutoMonitor) {
                        FilledTonalButton(onClick = onRequestPermissions) {
                            Text("一键授权")
                        }
                    } else {
                        Text(
                            text = "全部就绪",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                PermissionRow("读取相册照片", permissionStatus.hasMediaRead)
                PermissionRow("读取原图 GPS 位置", permissionStatus.hasMediaLocation)
                PermissionRow("前台监听常驻通知", permissionStatus.hasNotifications)
            }
        }

        // Watermark identity & metadata settings
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "水印默认信息",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )

                OutlinedTextField(
                    value = settings.authorName,
                    onValueChange = onAuthorNameChange,
                    label = { Text("默认拍摄者用户名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = "日期显示格式",
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DateFormatStyle.entries.forEach { style ->
                        FilterChip(
                            selected = settings.dateFormat == style,
                            onClick = { onDateFormatChange(style) },
                            label = { Text(style.label) },
                        )
                    }
                }

                Text(
                    text = "GPS 地点显示粒度",
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LocationGranularity.entries.forEach { granularity ->
                        FilterChip(
                            selected = settings.locationGranularity == granularity,
                            onClick = { onLocationGranularityChange(granularity) },
                            label = { Text(granularity.label) },
                        )
                    }
                }

                OutlinedTextField(
                    value = settings.fallbackLocation,
                    onValueChange = onFallbackLocationChange,
                    label = { Text("无定位时默认兜底文案") },
                    placeholder = { Text("默认留空：自动隐藏定位图标与地点文字") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "允许联网反查地名",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "仅在系统地名解析失败时向第三方逆地理服务（BigDataCloud）发送经纬度，默认关闭。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.allowOnlineGeocoding,
                        onCheckedChange = onAllowOnlineGeocodingChange,
                    )
                }
            }
        }

        // Export & Live Photo settings
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "导出与实况照片",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "输出 JPEG 画质",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "${settings.jpegQuality}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Slider(
                    value = settings.jpegQuality.toFloat(),
                    onValueChange = { onJpegQualityChange(it.roundToInt()) },
                    valueRange = 75f..100f,
                    steps = 24,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "默认保留实况照片动态",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "识别到 O Live Photo / Motion Photo 时同步给内嵌视频加框",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.preserveLivePhoto,
                        onCheckedChange = onPreserveLivePhotoChange,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = if (granted) "已授权" else "未授权",
            style = MaterialTheme.typography.labelMedium,
            color = if (granted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.error
            },
        )
    }
}
