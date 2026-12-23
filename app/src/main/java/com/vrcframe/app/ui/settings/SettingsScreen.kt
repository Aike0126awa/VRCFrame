@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.vrcframe.app.ui.settings

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vrcframe.app.BuildConfig
import com.vrcframe.app.R
import com.vrcframe.app.data.model.AppLanguage
import com.vrcframe.app.data.model.DateFormatStyle
import com.vrcframe.app.data.model.LiveUpdatesMode
import com.vrcframe.app.data.model.LocationGranularity
import com.vrcframe.app.data.model.WatermarkLanguage
import com.vrcframe.app.data.model.WatermarkSettings
import com.vrcframe.app.service.AutoWatermarkProgressNotifier
import com.vrcframe.app.service.LiveUpdatesDevicePolicy
import com.vrcframe.app.service.LiveUpdatesSupportTier
import com.vrcframe.app.service.PermissionStatus
import com.vrcframe.app.ui.PredictiveNavigation
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    page: SettingsPage?,
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    settings: WatermarkSettings,
    permissionStatus: PermissionStatus,
    isMonitorServiceRunning: Boolean,
    liveUpdatesTier: LiveUpdatesSupportTier,
    canPostPromotedNotifications: Boolean,
    highlightLiveUpdatesCard: Boolean,
    onHighlightLiveUpdatesConsumed: () -> Unit,
    hasOverlayPermission: Boolean,
    isColorOsDevice: Boolean,
    onToggleAutoMonitor: (Boolean) -> Unit,
    onToggleOverlayBubble: (Boolean) -> Unit,
    onOpenOverlayPermissionSettings: () -> Unit,
    onRequestPermissions: () -> Unit,
    onLiveUpdatesModeChange: (LiveUpdatesMode) -> Unit,
    onOpenPromotedNotificationSettings: () -> Unit,
    onOpenBannerNotificationSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onAppLanguageChange: (AppLanguage) -> Unit,
    onWatermarkLanguageChange: (WatermarkLanguage) -> Unit,
    onAuthorNameChange: (String) -> Unit,
    onDateFormatChange: (DateFormatStyle) -> Unit,
    onLocationGranularityChange: (LocationGranularity) -> Unit,
    onFallbackLocationChange: (String) -> Unit,
    onJpegQualityChange: (Int) -> Unit,
    onPreserveLivePhotoChange: (Boolean) -> Unit,
    onAllowOnlineGeocodingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stateHolder = rememberSaveableStateHolder()
    PredictiveNavigation(
        destination = page,
        onBack = onBack,
        modifier = modifier.fillMaxSize(),
    ) { destination ->
        stateHolder.SaveableStateProvider(destination?.name ?: "menu") {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (destination) {
                    null -> {
                        AutoFrameSwitch(isMonitorServiceRunning, onToggleAutoMonitor)
                        SettingsMenu(settings, permissionStatus, onOpenPage)
                        Text(
                            text = "VRCFrame v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                        )
                    }
                    SettingsPage.MONITOR -> MonitorSettings(
                        settings = settings,
                        hasOverlayPermission = hasOverlayPermission,
                        isColorOsDevice = isColorOsDevice,
                        onToggleOverlayBubble = onToggleOverlayBubble,
                        onOpenOverlayPermissionSettings = onOpenOverlayPermissionSettings,
                        onOpenBatterySettings = onOpenBatterySettings,
                    )
                    SettingsPage.PERMISSIONS -> PermissionsSettings(
                        permissionStatus = permissionStatus,
                        onRequestPermissions = onRequestPermissions,
                    )
                    SettingsPage.LIVE -> LiveSettings(
                        settings = settings,
                        permissionStatus = permissionStatus,
                        liveUpdatesTier = liveUpdatesTier,
                        canPostPromotedNotifications = canPostPromotedNotifications,
                        highlightLiveUpdatesCard = highlightLiveUpdatesCard,
                        onHighlightLiveUpdatesConsumed = onHighlightLiveUpdatesConsumed,
                        onRequestPermissions = onRequestPermissions,
                        onLiveUpdatesModeChange = onLiveUpdatesModeChange,
                        onOpenPromotedNotificationSettings = onOpenPromotedNotificationSettings,
                        onOpenBannerNotificationSettings = onOpenBannerNotificationSettings,
                    )
                    SettingsPage.LANGUAGE -> LanguageSettings(
                        settings = settings,
                        onAppLanguageChange = onAppLanguageChange,
                        onWatermarkLanguageChange = onWatermarkLanguageChange,
                    )
                    SettingsPage.DEFAULTS -> DefaultsSettings(
                        settings = settings,
                        onAuthorNameChange = onAuthorNameChange,
                        onDateFormatChange = onDateFormatChange,
                        onLocationGranularityChange = onLocationGranularityChange,
                        onFallbackLocationChange = onFallbackLocationChange,
                        onAllowOnlineGeocodingChange = onAllowOnlineGeocodingChange,
                    )
                    SettingsPage.EXPORT -> ExportSettings(
                        settings = settings,
                        onJpegQualityChange = onJpegQualityChange,
                        onPreserveLivePhotoChange = onPreserveLivePhotoChange,
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun AutoFrameSwitch(isMonitorServiceRunning: Boolean, onToggleAutoMonitor: (Boolean) -> Unit) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_auto_monitor_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (isMonitorServiceRunning) {
                        stringResource(R.string.settings_auto_monitor_running)
                    } else {
                        stringResource(R.string.settings_auto_monitor_idle)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isMonitorServiceRunning) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                )
            }
            Switch(
                checked = isMonitorServiceRunning,
                onCheckedChange = onToggleAutoMonitor,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun MonitorSettings(
    settings: WatermarkSettings,
    hasOverlayPermission: Boolean,
    isColorOsDevice: Boolean,
    onToggleOverlayBubble: (Boolean) -> Unit,
    onOpenOverlayPermissionSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_overlay_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = if (hasOverlayPermission) {
                            stringResource(R.string.settings_overlay_granted)
                        } else {
                            stringResource(R.string.settings_overlay_denied)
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
                        Text(stringResource(R.string.settings_grant_action))
                    }
                }
            }

            HorizontalDivider()

            OutlinedButton(
                onClick = onOpenBatterySettings,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (isColorOsDevice) {
                        stringResource(R.string.settings_battery_coloros)
                    } else {
                        stringResource(R.string.settings_battery_generic)
                    }
                )
            }

            if (isColorOsDevice) {
                Text(
                    text = stringResource(R.string.settings_coloros_tombstone_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun PermissionsSettings(
    permissionStatus: PermissionStatus,
    onRequestPermissions: () -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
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
                    text = stringResource(R.string.settings_permissions_title),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!permissionStatus.allGrantedForAutoMonitor) {
                    FilledTonalButton(onClick = onRequestPermissions) {
                        Text(stringResource(R.string.settings_permissions_grant_all))
                    }
                } else {
                    Text(
                        text = stringResource(R.string.settings_permissions_ready),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            PermissionRow(stringResource(R.string.settings_perm_media_read), permissionStatus.hasMediaRead)
            PermissionRow(stringResource(R.string.settings_perm_media_location), permissionStatus.hasMediaLocation)
            PermissionRow(stringResource(R.string.settings_perm_notifications), permissionStatus.hasNotifications)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun LiveSettings(
    settings: WatermarkSettings,
    permissionStatus: PermissionStatus,
    liveUpdatesTier: LiveUpdatesSupportTier,
    canPostPromotedNotifications: Boolean,
    highlightLiveUpdatesCard: Boolean,
    onHighlightLiveUpdatesConsumed: () -> Unit,
    onRequestPermissions: () -> Unit,
    onLiveUpdatesModeChange: (LiveUpdatesMode) -> Unit,
    onOpenPromotedNotificationSettings: () -> Unit,
    onOpenBannerNotificationSettings: () -> Unit,
) {
    val liveUpdatesBringIntoViewRequester = remember { BringIntoViewRequester() }
    val liveUpdatesHighlightAlpha = remember { Animatable(0f) }

    LaunchedEffect(highlightLiveUpdatesCard) {
        if (highlightLiveUpdatesCard) {
            delay(120)
            liveUpdatesBringIntoViewRequester.bringIntoView()
            repeat(2) {
                liveUpdatesHighlightAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 280),
                )
                liveUpdatesHighlightAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 360),
                )
            }
            onHighlightLiveUpdatesConsumed()
        }
    }

    val highlightProgress = liveUpdatesHighlightAlpha.value
    val liveUpdatesContainerColor = lerp(
        MaterialTheme.colorScheme.surfaceContainerLow,
        MaterialTheme.colorScheme.primaryContainer,
        highlightProgress * 0.65f,
    )
    val liveUpdatesBorder = if (highlightProgress > 0.01f) {
        BorderStroke(
            width = 2.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = highlightProgress),
        )
    } else {
        null
    }
    val shouldCheckPromotedPermission =
        LiveUpdatesDevicePolicy.shouldPromptForPromotedNotificationPermission(
            tier = liveUpdatesTier,
            mode = settings.liveUpdatesMode,
        )

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(liveUpdatesBringIntoViewRequester),
        colors = CardDefaults.cardColors(containerColor = liveUpdatesContainerColor),
        border = liveUpdatesBorder,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LiveUpdatesMode.entries.forEach { mode ->
                    val labelRes = mode.labelRes()
                    FilterChip(
                        selected = settings.liveUpdatesMode == mode,
                        onClick = { onLiveUpdatesModeChange(mode) },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }

            val tierStatusRes = when {
                Build.VERSION.SDK_INT < LiveUpdatesDevicePolicy.MIN_LIVE_UPDATES_SDK ->
                    R.string.settings_live_tier_below_a16
                liveUpdatesTier == LiveUpdatesSupportTier.VERIFIED ->
                    R.string.settings_live_tier_verified
                liveUpdatesTier == LiveUpdatesSupportTier.NATIVE_UNVERIFIED ->
                    R.string.settings_live_tier_native_unverified
                else ->
                    R.string.settings_live_tier_unsupported
            }
            Text(
                text = stringResource(tierStatusRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (shouldCheckPromotedPermission) {
                val lastResult = AutoWatermarkProgressNotifier.lastPromotionResult.collectAsStateWithLifecycle()
                Text(
                    text = stringResource(lastResult.value ?: R.string.live_result_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                HorizontalDivider()
                if (!permissionStatus.hasNotifications) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_live_perm_notif_missing_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = stringResource(R.string.settings_live_perm_notif_missing_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = onRequestPermissions) {
                            Text(stringResource(R.string.settings_grant_action))
                        }
                    }
                } else if (canPostPromotedNotifications) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_live_perm_label),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(R.string.settings_live_perm_enabled),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_live_perm_disabled_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = stringResource(R.string.settings_live_perm_disabled_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = onOpenPromotedNotificationSettings) {
                            Text(stringResource(R.string.settings_grant_action))
                        }
                    }
                }
            }

            val context = LocalContext.current
            if (remember(context) { LiveUpdatesDevicePolicy.showOneUiNowBarGuide(context) }) {
                OneUiNowBarGuide()
            }

            HorizontalDivider()

            OutlinedButton(
                onClick = onOpenBannerNotificationSettings,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.settings_banner_button))
            }
        }
    }
}

@Composable
private fun OneUiNowBarGuide() {
    val context = LocalContext.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.now_bar_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.now_bar_steps), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.now_bar_note), style = MaterialTheme.typography.bodySmall)
            FilledTonalButton(onClick = {
                val opened = runCatching {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                }.isSuccess
                if (!opened) Toast.makeText(context, R.string.now_bar_manual, Toast.LENGTH_LONG).show()
            }) {
                Text(stringResource(R.string.now_bar_open))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun LanguageSettings(
    settings: WatermarkSettings,
    onAppLanguageChange: (AppLanguage) -> Unit,
    onWatermarkLanguageChange: (WatermarkLanguage) -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_app_language_label),
                style = MaterialTheme.typography.labelLarge,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppLanguage.entries.forEach { lang ->
                    val labelRes = when (lang) {
                        AppLanguage.FOLLOW_SYSTEM -> R.string.settings_lang_follow_system
                        AppLanguage.ZH_CN -> R.string.settings_lang_zh_cn
                        AppLanguage.ZH_TW -> R.string.settings_lang_zh_tw
                        AppLanguage.EN -> R.string.settings_lang_en
                    }
                    FilterChip(
                        selected = settings.appLanguage == lang,
                        onClick = { onAppLanguageChange(lang) },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }

            HorizontalDivider()

            Text(
                text = stringResource(R.string.settings_watermark_language_label),
                style = MaterialTheme.typography.labelLarge,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WatermarkLanguage.entries.forEach { wmLang ->
                    val labelRes = when (wmLang) {
                        WatermarkLanguage.FOLLOW_APP -> R.string.settings_wm_lang_follow_app
                        WatermarkLanguage.EN -> R.string.settings_wm_lang_en
                        WatermarkLanguage.ZH_CN -> R.string.settings_wm_lang_zh_cn
                        WatermarkLanguage.ZH_TW -> R.string.settings_wm_lang_zh_tw
                    }
                    FilterChip(
                        selected = settings.watermarkLanguage == wmLang,
                        onClick = { onWatermarkLanguageChange(wmLang) },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun DefaultsSettings(
    settings: WatermarkSettings,
    onAuthorNameChange: (String) -> Unit,
    onDateFormatChange: (DateFormatStyle) -> Unit,
    onLocationGranularityChange: (LocationGranularity) -> Unit,
    onFallbackLocationChange: (String) -> Unit,
    onAllowOnlineGeocodingChange: (Boolean) -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = settings.authorName,
                onValueChange = onAuthorNameChange,
                label = { Text(stringResource(R.string.settings_author_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = stringResource(R.string.settings_date_format_label),
                style = MaterialTheme.typography.labelLarge,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DateFormatStyle.entries.forEach { style ->
                    val labelRes = when (style) {
                        DateFormatStyle.MM_DD_YYYY -> R.string.settings_date_mm_dd_yyyy
                        DateFormatStyle.YYYY_MM_DD -> R.string.settings_date_yyyy_mm_dd
                    }
                    FilterChip(
                        selected = settings.dateFormat == style,
                        onClick = { onDateFormatChange(style) },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }

            Text(
                text = stringResource(R.string.settings_location_granularity_label),
                style = MaterialTheme.typography.labelLarge,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LocationGranularity.entries.forEach { granularity ->
                    val labelRes = when (granularity) {
                        LocationGranularity.CITY -> R.string.settings_loc_city
                        LocationGranularity.CITY_DISTRICT -> R.string.settings_loc_city_district
                        LocationGranularity.DETAILED -> R.string.settings_loc_detailed
                    }
                    FilterChip(
                        selected = settings.locationGranularity == granularity,
                        onClick = { onLocationGranularityChange(granularity) },
                        label = { Text(stringResource(labelRes)) },
                    )
                }
            }

            OutlinedTextField(
                value = settings.fallbackLocation,
                onValueChange = onFallbackLocationChange,
                label = { Text(stringResource(R.string.settings_fallback_location_label)) },
                placeholder = { Text(stringResource(R.string.settings_fallback_location_placeholder)) },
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
                        text = stringResource(R.string.settings_online_geocoding_title),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(R.string.settings_online_geocoding_desc),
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
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ExportSettings(
    settings: WatermarkSettings,
    onJpegQualityChange: (Int) -> Unit,
    onPreserveLivePhotoChange: (Boolean) -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.settings_jpeg_quality),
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
                        text = stringResource(R.string.settings_preserve_live_title),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(R.string.settings_preserve_live_desc),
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
            text = stringResource(if (granted) R.string.settings_perm_granted else R.string.settings_perm_denied),
            style = MaterialTheme.typography.labelMedium,
            color = if (granted) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.error
            },
        )
    }
}

enum class SettingsPage(val title: Int, val icon: ImageVector) {
    DEFAULTS(R.string.settings_defaults_title, Icons.Default.Badge),
    EXPORT(R.string.settings_export_title, Icons.Default.PhotoLibrary),
    LANGUAGE(R.string.settings_languages, Icons.Default.Language),
    MONITOR(R.string.settings_monitor, Icons.Default.AutoAwesome),
    LIVE(R.string.settings_live_updates_title, Icons.Default.Notifications),
    PERMISSIONS(R.string.settings_permissions_title, Icons.Default.Security),
}

@Composable
private fun SettingsMenu(
    settings: WatermarkSettings,
    permissions: PermissionStatus,
    onOpen: (SettingsPage) -> Unit,
) {
    val groups = listOf(
        R.string.settings_frame_group to listOf(SettingsPage.DEFAULTS, SettingsPage.EXPORT, SettingsPage.LANGUAGE),
        R.string.settings_system_group to listOf(SettingsPage.MONITOR, SettingsPage.LIVE, SettingsPage.PERMISSIONS),
    )
    groups.forEach { (heading, pages) ->
        Text(
            stringResource(heading),
            modifier = Modifier.padding(start = 12.dp, top = 8.dp),
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleSmallEmphasized,
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            pages.forEachIndexed { index, page ->
                val top = if (index == 0) 24.dp else 5.dp
                val bottom = if (index == pages.lastIndex) 24.dp else 5.dp
                val summary = when (page) {
                    SettingsPage.DEFAULTS -> stringResource(R.string.settings_defaults_summary)
                    SettingsPage.EXPORT -> stringResource(R.string.settings_quality_summary, settings.jpegQuality)
                    SettingsPage.LANGUAGE -> stringResource(R.string.settings_language_card_title)
                    SettingsPage.MONITOR -> stringResource(R.string.settings_overlay_title)
                    SettingsPage.LIVE -> stringResource(settings.liveUpdatesMode.labelRes())
                    SettingsPage.PERMISSIONS -> stringResource(
                        if (permissions.allGrantedForAutoMonitor) R.string.settings_permissions_ready
                        else R.string.settings_permissions_grant_all
                    )
                }
                Surface(
                    onClick = { onOpen(page) },
                    shape = RoundedCornerShape(top, top, bottom, bottom),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Surface(
                            color = if (heading == R.string.settings_frame_group)
                                MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Icon(page.icon, null, Modifier.padding(10.dp).size(22.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(page.title), style = MaterialTheme.typography.titleMedium)
                            Text(summary, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                    }
                }
            }
        }
    }
}


private fun LiveUpdatesMode.labelRes() = when (this) {
    LiveUpdatesMode.AUTO -> R.string.settings_live_mode_auto
    LiveUpdatesMode.FORCE_ENABLE -> R.string.settings_live_mode_force
    LiveUpdatesMode.CLASSIC_ONLY -> R.string.settings_live_mode_classic
}
