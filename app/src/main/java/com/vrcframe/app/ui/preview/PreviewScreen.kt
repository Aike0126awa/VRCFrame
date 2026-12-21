package com.vrcframe.app.ui.preview

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vrcframe.app.data.model.LocationResolveStatus
import java.util.Locale

@Composable
fun PreviewScreen(
    uiState: PreviewUiState,
    hasMediaLocationPermission: Boolean,
    onRequestPermissions: () -> Unit,
    onPickPhotos: () -> Unit,
    onSelectIndex: (Int) -> Unit,
    onAuthorChange: (String) -> Unit,
    onDateChange: (String) -> Unit,
    onLocationChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onPreserveLivePhotoChange: (Boolean) -> Unit,
    onExportCurrent: () -> Unit,
    onExportAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!uiState.hasPhoto) {
        EmptyLandingView(
            hasMediaLocationPermission = hasMediaLocationPermission,
            onRequestPermissions = onRequestPermissions,
            onPickPhotos = onPickPhotos,
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!hasMediaLocationPermission) {
            PermissionHintBanner(onRequestPermissions = onRequestPermissions)
        }

        // Live preview stage
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 240.dp, max = 380.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = uiState.previewBitmap
                if (uiState.isLoading || bmp == null) {
                    CircularProgressIndicator()
                } else {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "水印预览",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 352.dp)
                            .shadow(elevation = 6.dp),
                    )
                }
            }
        }

        // Multi-photo switcher
        if (uiState.uris.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = { onSelectIndex(uiState.currentIndex - 1) },
                    enabled = uiState.currentIndex > 0,
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上一张")
                }
                Text(
                    text = "第 ${uiState.currentIndex + 1} / ${uiState.uris.size} 张",
                    style = MaterialTheme.typography.titleSmall,
                )
                IconButton(
                    onClick = { onSelectIndex(uiState.currentIndex + 1) },
                    enabled = uiState.currentIndex < uiState.uris.lastIndex,
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下一张")
                }
            }
        }

        // Editable overrides for current photo
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "单张信息微调",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )

                OutlinedTextField(
                    value = uiState.authorName,
                    onValueChange = onAuthorChange,
                    label = { Text("拍摄者用户名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = uiState.dateText,
                        onValueChange = onDateChange,
                        label = { Text("拍摄日期") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = uiState.locationText,
                        onValueChange = onLocationChange,
                        label = { Text("地点（留空隐藏）") },
                        singleLine = true,
                        modifier = Modifier.weight(1.3f),
                    )
                }

                // Clear, transparent GPS / geocoding status hint
                val meta = uiState.metadata
                val locationHint = when (meta?.locationStatus) {
                    LocationResolveStatus.NO_GPS -> if (uiState.isFromExternalShare) {
                        "未检测到位置信息；系统分享可能会抹除隐私数据，建议使用应用内选图"
                    } else {
                        "原图无 GPS 坐标（留空将自动隐藏定位图标，也可手动填写）"
                    }
                    LocationResolveStatus.GPS_GEOCODE_FAILED -> {
                        val latStr = meta.latitude?.let { String.format(Locale.US, "%.4f", it) } ?: "?"
                        val lngStr = meta.longitude?.let { String.format(Locale.US, "%.4f", it) } ?: "?"
                        "已读到坐标 ($latStr, $lngStr)，但系统解析失败（可手动填写或在设置中开启联网反查）"
                    }
                    LocationResolveStatus.RESOLVED -> null
                    null -> null
                }
                if (locationHint != null) {
                    Text(
                        text = locationHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedTextField(
                    value = uiState.noteText,
                    onValueChange = onNoteChange,
                    label = { Text("可选居中 Note（默认关闭）") },
                    placeholder = { Text("留空即完全保持 VRChat Prints 原版留白") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "若为实况照片则保留动态",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        val isLive = uiState.metadata?.isLivePhoto == true
                        Text(
                            text = if (isLive) {
                                "已检测到实况照片，将同步给内嵌视频加框并保留音轨"
                            } else {
                                "当前为静态照片（遇到实况图将自动启用动态回封）"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isLive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Switch(
                        checked = uiState.preserveLivePhoto,
                        onCheckedChange = onPreserveLivePhotoChange,
                    )
                }
            }
        }

        // Action buttons
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onExportCurrent,
                enabled = !uiState.isExporting && !uiState.isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                if (uiState.isExporting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(uiState.exportProgressText ?: "导出中...")
                } else {
                    Icon(Icons.Default.Check, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("保存当前照片到相册")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPickPhotos,
                    enabled = !uiState.isExporting,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("重新选图")
                }

                if (uiState.uris.size > 1) {
                    FilledTonalButton(
                        onClick = onExportAll,
                        enabled = !uiState.isExporting && !uiState.isLoading,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("全部导出 (${uiState.uris.size})")
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun EmptyLandingView(
    hasMediaLocationPermission: Boolean,
    onRequestPermissions: () -> Unit,
    onPickPhotos: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!hasMediaLocationPermission) {
            PermissionHintBanner(onRequestPermissions = onRequestPermissions)
            Spacer(Modifier.height(24.dp))
        }

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.size(84.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        Text(
            text = "VRCFrame 拍立得水印",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = "从系统相册点击「分享 → VRCFrame」，或直接下方选图，1:1 生成 VRChat Prints 风格白框水印并保存至 Pictures/VRCFrame。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(28.dp))

        Button(
            onClick = onPickPhotos,
            modifier = Modifier
                .fillMaxWidth(0.75f)
                .height(50.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("选择照片开始加框")
        }
    }
}

@Composable
private fun PermissionHintBanner(
    onRequestPermissions: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.LocationOn,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "建议授予媒体位置权限",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = "用于读取照片原始 GPS 坐标，避免系统抹除拍摄地点。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            FilledTonalButton(onClick = onRequestPermissions) {
                Text("授权")
            }
        }
    }
}
