package com.vrcframe.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vrcframe.app.service.AutoWatermarkProgressNotifier
import com.vrcframe.app.service.BatterySettingsHelper
import com.vrcframe.app.service.CameraMonitorService
import com.vrcframe.app.service.PermissionHelper
import com.vrcframe.app.ui.picker.MediaStoreGalleryPicker
import com.vrcframe.app.ui.preview.PreviewScreen
import com.vrcframe.app.ui.preview.PreviewViewModel
import com.vrcframe.app.ui.settings.SettingsScreen
import com.vrcframe.app.ui.settings.SettingsViewModel
import com.vrcframe.app.ui.theme.VrcFrameTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val previewViewModel: PreviewViewModel by viewModels()
    private val settingsViewModel: SettingsViewModel by viewModels()

    private val openSettingsForPermissionsTrigger = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        handleIncomingIntent(intent)

        setContent {
            VrcFrameTheme {
                VrcFrameMainApp(
                    previewViewModel = previewViewModel,
                    settingsViewModel = settingsViewModel,
                    openSettingsTrigger = openSettingsForPermissionsTrigger,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_OPEN_SETTINGS_FOR_PERMISSIONS, false)) {
            openSettingsForPermissionsTrigger.value = true
            intent.removeExtra(EXTRA_OPEN_SETTINGS_FOR_PERMISSIONS)
        }
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = extractSingleUri(intent)
                if (uri != null) {
                    previewViewModel.setPhotos(listOf(uri), fromExternalShare = true)
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = extractMultipleUris(intent)
                if (uris.isNotEmpty()) {
                    previewViewModel.setPhotos(uris, fromExternalShare = true)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSingleUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        } ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
    }

    @Suppress("DEPRECATION")
    private fun extractMultipleUris(intent: Intent): List<Uri> {
        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        }
        if (!list.isNullOrEmpty()) return list

        val clip = intent.clipData ?: return emptyList()
        return buildList {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { add(it) }
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_SETTINGS_FOR_PERMISSIONS = "extra_open_settings_for_permissions"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VrcFrameMainApp(
    previewViewModel: PreviewViewModel,
    settingsViewModel: SettingsViewModel,
    openSettingsTrigger: MutableStateFlow<Boolean>,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val previewState by previewViewModel.uiState.collectAsStateWithLifecycle()
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
    val isMonitorRunning by CameraMonitorService.isRunning.collectAsStateWithLifecycle()
    val shouldOpenSettings by openSettingsTrigger.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showInAppGalleryPicker by remember { mutableStateOf(false) }
    var pendingStartMonitorAfterGrant by remember { mutableStateOf(false) }
    var pendingOpenPickerAfterGrant by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val requiredPermissions = remember { PermissionHelper.requiredPermissionsForAutoMonitor() }

    var permissionStatus by remember {
        mutableStateOf(PermissionHelper.checkStatus(context))
    }
    var canPostPromotedNotifications by remember {
        mutableStateOf(AutoWatermarkProgressNotifier.canPostPromotedNotifications(context))
    }
    var hasOverlayPermission by remember {
        mutableStateOf(Settings.canDrawOverlays(context))
    }

    // Re-check permissions & trigger catch-up scan whenever user returns to VRCFrame
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionStatus = PermissionHelper.checkStatus(context)
                canPostPromotedNotifications =
                    AutoWatermarkProgressNotifier.canPostPromotedNotifications(context)
                hasOverlayPermission = Settings.canDrawOverlays(context)
                if (CameraMonitorService.isRunning.value) {
                    CameraMonitorService.refreshOverlayVisibility()
                    CameraMonitorService.requestCatchUpScan()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val systemPhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)
    ) { uris ->
        if (uris.isNotEmpty()) {
            previewViewModel.setPhotos(uris, fromExternalShare = true)
            selectedTab = 0
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val updated = PermissionHelper.checkStatus(context)
        permissionStatus = updated
        if (pendingStartMonitorAfterGrant) {
            pendingStartMonitorAfterGrant = false
            if (updated.allGrantedForAutoMonitor) {
                CameraMonitorService.start(context)
            }
        }
        if (pendingOpenPickerAfterGrant) {
            pendingOpenPickerAfterGrant = false
            if (updated.hasMediaRead) {
                showInAppGalleryPicker = true
            } else {
                scope.launch {
                    snackbarHostState.showSnackbar("未授予相册权限，已降级为系统选图（可能无法读取 GPS 位置）")
                }
                systemPhotoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
        }
    }

    LaunchedEffect(shouldOpenSettings) {
        if (shouldOpenSettings) {
            selectedTab = 1
            openSettingsTrigger.value = false
            if (!PermissionHelper.hasAutoMonitorPermissions(context)) {
                pendingStartMonitorAfterGrant = true
                permissionLauncher.launch(requiredPermissions)
            }
        }
    }

    LaunchedEffect(previewState.snackbarMessage) {
        val msg = previewState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        previewViewModel.consumeSnackbar()
    }

    if (showInAppGalleryPicker) {
        MediaStoreGalleryPicker(
            onDismiss = { showInAppGalleryPicker = false },
            onConfirmSelection = { uris ->
                showInAppGalleryPicker = false
                previewViewModel.setPhotos(uris, fromExternalShare = false)
                selectedTab = 0
            },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(if (selectedTab == 0) "VRCFrame" else "设置")
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    label = { Text("加框") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("设置") },
                )
            }
        },
    ) { innerPadding ->
        if (selectedTab == 0) {
            PreviewScreen(
                uiState = previewState,
                hasMediaLocationPermission = permissionStatus.hasMediaLocation,
                onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                onPickPhotos = {
                    if (permissionStatus.hasMediaRead) {
                        showInAppGalleryPicker = true
                    } else {
                        pendingOpenPickerAfterGrant = true
                        permissionLauncher.launch(requiredPermissions)
                    }
                },
                onSelectIndex = previewViewModel::selectIndex,
                onAuthorChange = previewViewModel::updateAuthorName,
                onDateChange = previewViewModel::updateDateText,
                onLocationChange = previewViewModel::updateLocationText,
                onNoteChange = previewViewModel::updateNoteText,
                onPreserveLivePhotoChange = previewViewModel::updatePreserveLivePhoto,
                onExportCurrent = previewViewModel::exportCurrentPhoto,
                onExportAll = previewViewModel::exportAllPhotos,
                modifier = Modifier.padding(innerPadding),
            )
        } else {
            val isColorOs = remember { BatterySettingsHelper.isColorOsDevice(context) }
            SettingsScreen(
                settings = settings,
                permissionStatus = permissionStatus,
                isMonitorServiceRunning = isMonitorRunning,
                showLiveUpdatesPrompt = AutoWatermarkProgressNotifier.isLiveUpdatesSupported() &&
                    !canPostPromotedNotifications,
                hasOverlayPermission = hasOverlayPermission,
                isColorOsDevice = isColorOs,
                onToggleAutoMonitor = { enabled ->
                    if (enabled) {
                        if (PermissionHelper.hasAutoMonitorPermissions(context)) {
                            CameraMonitorService.start(context)
                        } else {
                            pendingStartMonitorAfterGrant = true
                            permissionLauncher.launch(requiredPermissions)
                        }
                    } else {
                        CameraMonitorService.stop(context)
                    }
                },
                onToggleOverlayBubble = { enabled ->
                    settingsViewModel.setOverlayBubbleEnabled(enabled)
                    CameraMonitorService.refreshOverlayVisibility()
                },
                onOpenOverlayPermissionSettings = {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}"),
                    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    runCatching { context.startActivity(intent) }
                },
                onRequestPermissions = { permissionLauncher.launch(requiredPermissions) },
                onOpenPromotedNotificationSettings = {
                    AutoWatermarkProgressNotifier.openPromotedNotificationSettings(context)
                },
                onOpenBatterySettings = { BatterySettingsHelper.openBatteryKeepAliveSettings(context) },
                onAuthorNameChange = settingsViewModel::setAuthorName,
                onDateFormatChange = settingsViewModel::setDateFormat,
                onLocationGranularityChange = settingsViewModel::setLocationGranularity,
                onFallbackLocationChange = settingsViewModel::setFallbackLocation,
                onJpegQualityChange = settingsViewModel::setJpegQuality,
                onPreserveLivePhotoChange = settingsViewModel::setPreserveLivePhoto,
                onAllowOnlineGeocodingChange = settingsViewModel::setAllowOnlineGeocoding,
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}
