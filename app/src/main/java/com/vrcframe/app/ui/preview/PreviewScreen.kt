@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.vrcframe.app.ui.preview

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vrcframe.app.R
import com.vrcframe.app.data.model.LocationResolveStatus
import com.vrcframe.app.ui.layout.FoldableLayoutDecision
import com.vrcframe.app.ui.layout.NavigationLayoutMode
import com.vrcframe.app.ui.layout.PreviewLayoutMode
import java.util.Locale

@Composable
fun PreviewScreen(
    uiState: PreviewUiState,
    hasMediaLocationPermission: Boolean,
    layoutDecision: FoldableLayoutDecision = FoldableLayoutDecision(
        navigationMode = NavigationLayoutMode.BOTTOM_BAR,
        previewMode = PreviewLayoutMode.SINGLE_PANE,
    ),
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

    when (layoutDecision.previewMode) {
        PreviewLayoutMode.DUAL_PANE -> {
            // Unfolded large foldable / tablet: fixed centered left preview + scrollable right controls
            val hingeStart = layoutDecision.verticalHingeStartDp
            val hingeGap = layoutDecision.verticalHingeWidthDp.coerceAtLeast(16f)
            Row(
                modifier = modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                val leftModifier = if (hingeStart != null) {
                    // Align left pane cleanly to the vertical crease (accounting for NavigationRail ~80dp + 16dp padding)
                    val adjustedWidth = (hingeStart - 96f).coerceAtLeast(240f)
                    Modifier
                        .width(adjustedWidth.dp)
                        .fillMaxHeight()
                } else {
                    Modifier
                        .weight(1.05f)
                        .fillMaxHeight()
                }

                Column(
                    modifier = leftModifier,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PreviewStageCard(
                        uiState = uiState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        fillAvailableSpace = true,
                    )
                    if (uiState.uris.size > 1) {
                        MultiPhotoSwitcher(
                            currentIndex = uiState.currentIndex,
                            totalCount = uiState.uris.size,
                            onSelectIndex = onSelectIndex,
                        )
                    }
                }

                Spacer(Modifier.width(hingeGap.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!hasMediaLocationPermission) {
                        PermissionHintBanner(onRequestPermissions = onRequestPermissions)
                    }
                    PhotoEditFormCard(
                        uiState = uiState,
                        onAuthorChange = onAuthorChange,
                        onDateChange = onDateChange,
                        onLocationChange = onLocationChange,
                        onNoteChange = onNoteChange,
                        onPreserveLivePhotoChange = onPreserveLivePhotoChange,
                    )
                    PreviewActionButtons(
                        uiState = uiState,
                        onPickPhotos = onPickPhotos,
                        onExportCurrent = onExportCurrent,
                        onExportAll = onExportAll,
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
        }

        PreviewLayoutMode.TABLETOP_SPLIT -> {
            // Large foldable (>= 600dp) in horizontal half-opened posture: top preview + bottom controls
            val hingeGap = layoutDecision.horizontalHingeHeightDp.coerceAtLeast(16f)
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    PreviewStageCard(
                        uiState = uiState,
                        modifier = Modifier.fillMaxSize(),
                        fillAvailableSpace = true,
                    )
                }

                Spacer(Modifier.height(hingeGap.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!hasMediaLocationPermission) {
                        PermissionHintBanner(onRequestPermissions = onRequestPermissions)
                    }
                    if (uiState.uris.size > 1) {
                        MultiPhotoSwitcher(
                            currentIndex = uiState.currentIndex,
                            totalCount = uiState.uris.size,
                            onSelectIndex = onSelectIndex,
                        )
                    }
                    PhotoEditFormCard(
                        uiState = uiState,
                        onAuthorChange = onAuthorChange,
                        onDateChange = onDateChange,
                        onLocationChange = onLocationChange,
                        onNoteChange = onNoteChange,
                        onPreserveLivePhotoChange = onPreserveLivePhotoChange,
                    )
                    PreviewActionButtons(
                        uiState = uiState,
                        onPickPhotos = onPickPhotos,
                        onExportCurrent = onExportCurrent,
                        onExportAll = onExportAll,
                    )
                    Spacer(Modifier.height(12.dp))
                }
            }
        }

        PreviewLayoutMode.SINGLE_PANE -> {
            // Standard phone, outer cover screen, and ALL vertical flip foldables (< 600dp)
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

                PreviewStageCard(
                    uiState = uiState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp, max = 360.dp),
                    fillAvailableSpace = false,
                )

                if (uiState.uris.size > 1) {
                    MultiPhotoSwitcher(
                        currentIndex = uiState.currentIndex,
                        totalCount = uiState.uris.size,
                        onSelectIndex = onSelectIndex,
                    )
                }

                PhotoEditFormCard(
                    uiState = uiState,
                    onAuthorChange = onAuthorChange,
                    onDateChange = onDateChange,
                    onLocationChange = onLocationChange,
                    onNoteChange = onNoteChange,
                    onPreserveLivePhotoChange = onPreserveLivePhotoChange,
                )

                PreviewActionButtons(
                    uiState = uiState,
                    onPickPhotos = onPickPhotos,
                    onExportCurrent = onExportCurrent,
                    onExportAll = onExportAll,
                )

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun PreviewStageCard(
    uiState: PreviewUiState,
    modifier: Modifier = Modifier,
    fillAvailableSpace: Boolean,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = uiState.previewBitmap
            if (uiState.isLoading || bmp == null) {
                LoadingIndicator()
            } else {
                val imgModifier = if (fillAvailableSpace) {
                    Modifier
                        .fillMaxSize()
                        .shadow(elevation = 6.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 332.dp)
                        .shadow(elevation = 6.dp)
                }
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = stringResource(R.string.preview_content_desc),
                    contentScale = ContentScale.Fit,
                    modifier = imgModifier,
                )
            }
        }
    }
}

@Composable
private fun MultiPhotoSwitcher(
    currentIndex: Int,
    totalCount: Int,
    onSelectIndex: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(
            onClick = { onSelectIndex(currentIndex - 1) },
            enabled = currentIndex > 0,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.preview_prev_photo),
            )
        }
        Text(
            text = stringResource(R.string.preview_photo_counter, currentIndex + 1, totalCount),
            style = MaterialTheme.typography.titleSmall,
        )
        IconButton(
            onClick = { onSelectIndex(currentIndex + 1) },
            enabled = currentIndex < totalCount - 1,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = stringResource(R.string.preview_next_photo),
            )
        }
    }
}

@Composable
private fun PhotoEditFormCard(
    uiState: PreviewUiState,
    onAuthorChange: (String) -> Unit,
    onDateChange: (String) -> Unit,
    onLocationChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onPreserveLivePhotoChange: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.preview_edit_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )

            OutlinedTextField(
                value = uiState.authorName,
                onValueChange = onAuthorChange,
                label = { Text(stringResource(R.string.preview_author_label)) },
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
                    label = { Text(stringResource(R.string.preview_date_label)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = uiState.locationText,
                    onValueChange = onLocationChange,
                    label = { Text(stringResource(R.string.preview_location_label)) },
                    singleLine = true,
                    modifier = Modifier.weight(1.3f),
                )
            }

            val meta = uiState.metadata
            val locationHint = when (meta?.locationStatus) {
                LocationResolveStatus.NO_GPS -> if (uiState.isFromExternalShare) {
                    stringResource(R.string.preview_gps_no_gps_external)
                } else {
                    stringResource(R.string.preview_gps_no_gps)
                }
                LocationResolveStatus.GPS_GEOCODE_FAILED -> {
                    val latStr = meta.latitude?.let { String.format(Locale.US, "%.4f", it) } ?: "?"
                    val lngStr = meta.longitude?.let { String.format(Locale.US, "%.4f", it) } ?: "?"
                    stringResource(R.string.preview_gps_geocode_failed, latStr, lngStr)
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
                label = { Text(stringResource(R.string.preview_note_label)) },
                placeholder = { Text(stringResource(R.string.preview_note_placeholder)) },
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
                        text = stringResource(R.string.preview_preserve_live_photo),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val isLive = uiState.metadata?.isLivePhoto == true
                    if (isLive) {
                        Text(
                            text = stringResource(R.string.preview_live_photo_badge),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Switch(
                    checked = uiState.preserveLivePhoto,
                    onCheckedChange = onPreserveLivePhotoChange,
                )
            }
        }
    }
}

@Composable
private fun PreviewActionButtons(
    uiState: PreviewUiState,
    onPickPhotos: () -> Unit,
    onExportCurrent: () -> Unit,
    onExportAll: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            shapes = ButtonDefaults.shapes(),
            onClick = onExportCurrent,
            enabled = !uiState.isExporting && !uiState.isLoading,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
        ) {
            if (uiState.isExporting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(10.dp))
                Text(uiState.exportProgressText ?: stringResource(R.string.export_in_progress))
            } else {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.preview_export_current))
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
                Text(stringResource(R.string.preview_repick))
            }

            if (uiState.uris.size > 1) {
                FilledTonalButton(
                    onClick = onExportAll,
                    enabled = !uiState.isExporting && !uiState.isLoading,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.preview_export_all, uiState.uris.size))
                }
            }
        }
    }
}

@Composable
private fun EmptyLandingView(
    hasMediaLocationPermission: Boolean,
    onRequestPermissions: () -> Unit,
    onPickPhotos: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!hasMediaLocationPermission) {
                PermissionHintBanner(onRequestPermissions = onRequestPermissions)
                Spacer(Modifier.height(24.dp))
            }

            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(104.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.AddPhotoAlternate,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            Text(
                text = stringResource(R.string.preview_empty_title),
                style = MaterialTheme.typography.headlineMediumEmphasized,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.preview_empty_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(24.dp))

            Button(
                onClick = onPickPhotos,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.height(56.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.preview_pick_button))
            }
        }
    }
}

@Composable
private fun PermissionHintBanner(onRequestPermissions: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.LocationOn,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                text = stringResource(R.string.preview_grant_location_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(onClick = onRequestPermissions) {
                Text(stringResource(R.string.preview_grant_button))
            }
        }
    }
}
