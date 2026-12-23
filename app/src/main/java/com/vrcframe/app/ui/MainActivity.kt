@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.vrcframe.app.ui

import android.app.Activity
import android.content.Context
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.vrcframe.app.R
import com.vrcframe.app.data.model.LiveUpdatesMode
import com.vrcframe.app.data.prefs.AppLocaleManager
import com.vrcframe.app.service.BatterySettingsHelper
import com.vrcframe.app.service.CameraMonitorService
import com.vrcframe.app.service.LiveUpdatesDevicePolicy
import com.vrcframe.app.service.LiveUpdatesSupportTier
import com.vrcframe.app.service.PermissionHelper
import com.vrcframe.app.ui.layout.FoldableLayoutPolicy
import com.vrcframe.app.ui.layout.NavigationLayoutMode
import com.vrcframe.app.ui.picker.MediaStoreGalleryPicker
import com.vrcframe.app.ui.preview.PreviewScreen
import com.vrcframe.app.ui.preview.PreviewViewModel
import com.vrcframe.app.ui.settings.SettingsPage
import com.vrcframe.app.ui.settings.SettingsScreen
import com.vrcframe.app.ui.settings.SettingsViewModel
import com.vrcframe.app.ui.theme.VrcFrameTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val previewViewModel: PreviewViewModel by viewModels()
    private val settingsViewModel: SettingsViewModel by viewModels()

    private val openSettingsForPermissionsTrigger = MutableStateFlow(false)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapBaseContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        handleIncomingIntent(intent)

        setContent {
            VrcFrameTheme {
                VrcFrameMainApp(
                    activity = this,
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

private enum class OnboardingPermissionStep {
    IDLE,
    WAITING_RUNTIME_PERMISSIONS,
    SHOW_OPLUS_COMBINED_DIALOG,
    WAITING_OPLUS_COMBINED_SETTINGS,
    SHOW_BANNER_DIALOG,
    WAITING_BANNER_SETTINGS,
    SHOW_PROMOTED_DIALOG,
    WAITING_PROMOTED_SETTINGS,
    SHOW_OVERLAY_DIALOG,
    WAITING_OVERLAY_SETTINGS,
    FINISHED,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VrcFrameMainApp(
    activity: Activity,
    previewViewModel: PreviewViewModel,
    settingsViewModel: SettingsViewModel,
    openSettingsTrigger: MutableStateFlow<Boolean>,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val previewState by previewViewModel.uiState.collectAsStateWithLifecycle()
    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
    val isSettingsLoaded by settingsViewModel.isSettingsLoaded.collectAsStateWithLifecycle()
    val isMonitorRunning by CameraMonitorService.isRunning.collectAsStateWithLifecycle()
    val shouldOpenSettings by openSettingsTrigger.collectAsStateWithLifecycle()

    // Collect Jetpack WindowManager folding state across all horizontal foldables & tablets
    val windowLayoutInfo by produceState<WindowLayoutInfo?>(initialValue = null, key1 = activity) {
        runCatching {
            WindowInfoTracker.getOrCreate(activity)
                .windowLayoutInfo(activity)
                .collect { value = it }
        }
    }
    val foldSnapshot = remember(windowLayoutInfo, density) {
        FoldableLayoutPolicy.extractSnapshot(windowLayoutInfo, density)
    }

    // Keep preview watermark prefix synced whenever language settings change
    LaunchedEffect(settings.appLanguage, settings.watermarkLanguage) {
        previewViewModel.refreshWatermarkLanguage(settings)
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var showInAppGalleryPicker by remember { mutableStateOf(false) }
    var pendingStartMonitorAfterGrant by remember { mutableStateOf(false) }
    var pendingOpenPickerAfterGrant by remember { mutableStateOf(false) }
    var pendingPromptPromotedAfterGrant by remember { mutableStateOf(false) }
    var highlightLiveUpdatesCard by remember { mutableStateOf(false) }
    var onboardingStep by rememberSaveable { mutableStateOf(OnboardingPermissionStep.IDLE) }
    val snackbarHostState = remember { SnackbarHostState() }

    val requiredPermissions = remember { PermissionHelper.requiredPermissionsForAutoMonitor() }
    val liveUpdatesTier = remember { LiveUpdatesDevicePolicy.resolveSupportTier(context) }
    val isOplusRom = remember { LiveUpdatesDevicePolicy.isOplusRom(context) }
    val isHarmonyOrEmui = remember { LiveUpdatesDevicePolicy.isHarmonyOrEmuiRom(context) }
    val usesAppSettingsForBanner = remember {
        LiveUpdatesDevicePolicy.usesAppNotificationSettingsForBanner(context)
    }

    var permissionStatus by remember {
        mutableStateOf(PermissionHelper.checkStatus(context))
    }
    var canPostPromotedNotifications by remember {
        mutableStateOf(PermissionHelper.canPostPromotedNotifications(context))
    }
    var hasOverlayPermission by remember {
        mutableStateOf(Settings.canDrawOverlays(context))
    }

    fun finishOnboarding() {
        permissionStatus = PermissionHelper.checkStatus(context)
        canPostPromotedNotifications = PermissionHelper.canPostPromotedNotifications(context)
        hasOverlayPermission = Settings.canDrawOverlays(context)
        onboardingStep = OnboardingPermissionStep.FINISHED
        settingsViewModel.markOnboardingPermissionsCompleted()
    }

    fun advanceAfterPromotedStep() {
        canPostPromotedNotifications = PermissionHelper.canPostPromotedNotifications(context)
        hasOverlayPermission = Settings.canDrawOverlays(context)
        if (!hasOverlayPermission) {
            onboardingStep = OnboardingPermissionStep.SHOW_OVERLAY_DIALOG
        } else {
            finishOnboarding()
        }
    }

    fun advanceAfterBannerStep() {
        permissionStatus = PermissionHelper.checkStatus(context)
        canPostPromotedNotifications = PermissionHelper.canPostPromotedNotifications(context)
        hasOverlayPermission = Settings.canDrawOverlays(context)
        val needPromotedStep = Build.VERSION.SDK_INT >= LiveUpdatesDevicePolicy.MIN_LIVE_UPDATES_SDK &&
            LiveUpdatesDevicePolicy.shouldPromptForPromotedNotificationPermission(
                tier = liveUpdatesTier,
                mode = settings.liveUpdatesMode,
            ) &&
            !canPostPromotedNotifications
        if (needPromotedStep) {
            onboardingStep = OnboardingPermissionStep.SHOW_PROMOTED_DIALOG
        } else {
            advanceAfterPromotedStep()
        }
    }

    fun advanceAfterRuntimePermissions() {
        permissionStatus = PermissionHelper.checkStatus(context)
        canPostPromotedNotifications = PermissionHelper.canPostPromotedNotifications(context)
        hasOverlayPermission = Settings.canDrawOverlays(context)
        if (isOplusRom) {
            if (permissionStatus.hasNotifications) {
                onboardingStep = OnboardingPermissionStep.SHOW_OPLUS_COMBINED_DIALOG
            } else {
                advanceAfterPromotedStep()
            }
            return
        }
        if (permissionStatus.hasNotifications) {
            onboardingStep = OnboardingPermissionStep.SHOW_BANNER_DIALOG
        } else {
            advanceAfterBannerStep()
        }
    }

    fun maybePromptPromotedNotificationPermission(mode: LiveUpdatesMode) {
        val shouldPrompt = LiveUpdatesDevicePolicy.shouldPromptForPromotedNotificationPermission(
            tier = liveUpdatesTier,
            mode = mode,
        ) && !PermissionHelper.canPostPromotedNotifications(context)
        if (!shouldPrompt) return
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = context.getString(R.string.snackbar_promoted_prompt),
                actionLabel = context.getString(R.string.settings_grant_action),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                PermissionHelper.openPromotedNotificationSettings(context)
            }
        }
    }

    // Re-check permissions & trigger catch-up scan whenever user returns to VRCFrame
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionStatus = PermissionHelper.checkStatus(context)
                canPostPromotedNotifications =
                    PermissionHelper.canPostPromotedNotifications(context)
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

    val oplusCombinedSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        canPostPromotedNotifications = PermissionHelper.canPostPromotedNotifications(context)
        if (onboardingStep == OnboardingPermissionStep.WAITING_OPLUS_COMBINED_SETTINGS) {
            advanceAfterPromotedStep()
        }
    }

    val bannerSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (onboardingStep == OnboardingPermissionStep.WAITING_BANNER_SETTINGS) {
            advanceAfterBannerStep()
        }
    }

    val promotedSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        canPostPromotedNotifications = PermissionHelper.canPostPromotedNotifications(context)
        if (onboardingStep == OnboardingPermissionStep.WAITING_PROMOTED_SETTINGS) {
            advanceAfterPromotedStep()
        }
    }

    val overlaySettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        hasOverlayPermission = Settings.canDrawOverlays(context)
        if (onboardingStep == OnboardingPermissionStep.WAITING_OVERLAY_SETTINGS) {
            finishOnboarding()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val updated = PermissionHelper.checkStatus(context)
        permissionStatus = updated
        canPostPromotedNotifications = PermissionHelper.canPostPromotedNotifications(context)
        if (onboardingStep == OnboardingPermissionStep.WAITING_RUNTIME_PERMISSIONS) {
            advanceAfterRuntimePermissions()
        }
        if (pendingStartMonitorAfterGrant) {
            pendingStartMonitorAfterGrant = false
            if (updated.allGrantedForAutoMonitor) {
                CameraMonitorService.start(context)
                maybePromptPromotedNotificationPermission(settings.liveUpdatesMode)
            }
        }
        if (pendingPromptPromotedAfterGrant) {
            pendingPromptPromotedAfterGrant = false
            if (updated.hasNotifications) {
                maybePromptPromotedNotificationPermission(settings.liveUpdatesMode)
            }
        }
        if (pendingOpenPickerAfterGrant) {
            pendingOpenPickerAfterGrant = false
            if (updated.hasMediaRead) {
                showInAppGalleryPicker = true
            } else {
                scope.launch {
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.snackbar_picker_fallback)
                    )
                }
                systemPhotoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
        }
    }

    LaunchedEffect(isSettingsLoaded, settings.hasCompletedOnboardingPermissions) {
        if (!isSettingsLoaded) return@LaunchedEffect
        if (settings.hasCompletedOnboardingPermissions) {
            onboardingStep = OnboardingPermissionStep.FINISHED
            return@LaunchedEffect
        }
        if (onboardingStep == OnboardingPermissionStep.IDLE) {
            val missing = PermissionHelper.missingPermissionsForAutoMonitor(context)
            if (missing.isNotEmpty()) {
                onboardingStep = OnboardingPermissionStep.WAITING_RUNTIME_PERMISSIONS
                permissionLauncher.launch(missing)
            } else {
                advanceAfterRuntimePermissions()
            }
        }
    }

    LaunchedEffect(shouldOpenSettings) {
        if (shouldOpenSettings) {
            selectedTab = 1
            settingsPage = SettingsPage.PERMISSIONS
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

    if (onboardingStep == OnboardingPermissionStep.SHOW_OPLUS_COMBINED_DIALOG) {
        val supportsLiveUpdatesOnOplus =
            Build.VERSION.SDK_INT >= LiveUpdatesDevicePolicy.MIN_LIVE_UPDATES_SDK &&
                LiveUpdatesDevicePolicy.shouldPromptForPromotedNotificationPermission(
                    tier = liveUpdatesTier,
                    mode = settings.liveUpdatesMode,
                )
        AlertDialog(
            onDismissRequest = { advanceAfterPromotedStep() },
            title = {
                Text(
                    stringResource(
                        if (supportsLiveUpdatesOnOplus) {
                            R.string.dialog_oplus_title_live
                        } else {
                            R.string.dialog_oplus_title_banner
                        }
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        if (supportsLiveUpdatesOnOplus) {
                            R.string.dialog_oplus_body_live
                        } else {
                            R.string.dialog_oplus_body_banner
                        }
                    )
                )
            },
            dismissButton = {
                TextButton(onClick = { advanceAfterPromotedStep() }) {
                    Text(stringResource(R.string.dialog_not_now))
                }
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        onboardingStep = OnboardingPermissionStep.WAITING_OPLUS_COMBINED_SETTINGS
                        val launched = PermissionHelper.launchAppNotificationSettings(
                            context = context,
                            addNewTaskFlag = false,
                        ) { intent ->
                            oplusCombinedSettingsLauncher.launch(intent)
                        }
                        if (!launched) {
                            advanceAfterPromotedStep()
                        }
                    },
                ) {
                    Text(stringResource(R.string.dialog_open_settings))
                }
            },
        )
    } else if (onboardingStep == OnboardingPermissionStep.SHOW_BANNER_DIALOG) {
        AlertDialog(
            onDismissRequest = { advanceAfterBannerStep() },
            title = { Text(stringResource(R.string.dialog_banner_title)) },
            text = {
                Text(
                    stringResource(
                        when {
                            isHarmonyOrEmui -> R.string.dialog_banner_body_harmony
                            usesAppSettingsForBanner -> R.string.dialog_banner_body_oem
                            else -> R.string.dialog_banner_body_aosp
                        }
                    )
                )
            },
            dismissButton = {
                TextButton(onClick = { advanceAfterBannerStep() }) {
                    Text(stringResource(R.string.dialog_not_now))
                }
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        onboardingStep = OnboardingPermissionStep.WAITING_BANNER_SETTINGS
                        val launched = PermissionHelper.launchProgressChannelNotificationSettings(
                            context = context,
                            addNewTaskFlag = false,
                        ) { intent ->
                            bannerSettingsLauncher.launch(intent)
                        }
                        if (!launched) {
                            advanceAfterBannerStep()
                        }
                    },
                ) {
                    Text(stringResource(R.string.dialog_open_settings))
                }
            },
        )
    } else if (onboardingStep == OnboardingPermissionStep.SHOW_PROMOTED_DIALOG) {
        AlertDialog(
            onDismissRequest = { advanceAfterPromotedStep() },
            title = { Text(stringResource(R.string.dialog_promoted_title)) },
            text = { Text(stringResource(R.string.dialog_promoted_body)) },
            dismissButton = {
                TextButton(onClick = { advanceAfterPromotedStep() }) {
                    Text(stringResource(R.string.dialog_not_now))
                }
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        onboardingStep = OnboardingPermissionStep.WAITING_PROMOTED_SETTINGS
                        val launched = PermissionHelper.launchPromotedNotificationSettings(
                            context = context,
                            addNewTaskFlag = false,
                        ) { intent ->
                            promotedSettingsLauncher.launch(intent)
                        }
                        if (!launched) {
                            advanceAfterPromotedStep()
                        }
                    },
                ) {
                    Text(stringResource(R.string.dialog_open_settings))
                }
            },
        )
    } else if (onboardingStep == OnboardingPermissionStep.SHOW_OVERLAY_DIALOG) {
        AlertDialog(
            onDismissRequest = { finishOnboarding() },
            title = { Text(stringResource(R.string.dialog_overlay_title)) },
            text = { Text(stringResource(R.string.dialog_overlay_body)) },
            dismissButton = {
                TextButton(onClick = { finishOnboarding() }) {
                    Text(stringResource(R.string.dialog_not_now))
                }
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        onboardingStep = OnboardingPermissionStep.WAITING_OVERLAY_SETTINGS
                        val launched = runCatching {
                            overlaySettingsLauncher.launch(
                                PermissionHelper.buildOverlayPermissionIntent(
                                    context = context,
                                    addNewTaskFlag = false,
                                )
                            )
                        }.isSuccess
                        if (!launched) {
                            finishOnboarding()
                        }
                    },
                ) {
                    Text(stringResource(R.string.dialog_open_settings))
                }
            },
        )
    }

    val showNativeUnverifiedDialog = isSettingsLoaded &&
        settings.hasCompletedOnboardingPermissions &&
        liveUpdatesTier == LiveUpdatesSupportTier.NATIVE_UNVERIFIED &&
        settings.liveUpdatesMode == LiveUpdatesMode.AUTO &&
        !settings.hasShownNativeUnverifiedDialog

    if (showNativeUnverifiedDialog) {
        AlertDialog(
            onDismissRequest = { settingsViewModel.markNativeUnverifiedDialogShown() },
            title = { Text(stringResource(R.string.dialog_native_unverified_title)) },
            text = { Text(stringResource(R.string.dialog_native_unverified_body)) },
            dismissButton = {
                TextButton(
                    onClick = { settingsViewModel.markNativeUnverifiedDialogShown() },
                ) {
                    Text(stringResource(R.string.dialog_got_it))
                }
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        settingsViewModel.markNativeUnverifiedDialogShown()
                        selectedTab = 1
                        settingsPage = SettingsPage.LIVE
                        highlightLiveUpdatesCard = true
                    },
                ) {
                    Text(stringResource(R.string.dialog_go_to_settings))
                }
            },
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val layoutDecision = FoldableLayoutPolicy.resolve(
            windowWidthDp = maxWidth.value,
            windowHeightDp = maxHeight.value,
            foldFeature = foldSnapshot,
        )
        val useRail = layoutDecision.navigationMode == NavigationLayoutMode.NAVIGATION_RAIL

        val detail = settingsPage.takeIf { selectedTab == 1 }
        val closeDetail = {
            settingsPage = null
            highlightLiveUpdatesCard = false
        }
        PredictiveNavigation(
            destination = true.takeIf { showInAppGalleryPicker },
            onBack = { showInAppGalleryPicker = false },
        ) { visible ->
            if (visible == null) {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.surface,
                    topBar = {
                        TopAppBar(
                            navigationIcon = {
                                if (detail != null) {
                                    IconButton(onClick = closeDetail) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.settings_back))
                                    }
                                }
                            },
                            title = {
                                Text(
                                    if (selectedTab == 0) {
                                        stringResource(R.string.app_name)
                                    } else {
                                        stringResource(detail?.title ?: R.string.nav_settings)
                                    },
                                    style = MaterialTheme.typography.titleLargeEmphasized,
                                )
                            },
                        )
                    },
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        if (!useRail) {
                            NavigationBar {
                                NavigationBarItem(
                                    selected = selectedTab == 0,
                                    onClick = { selectedTab = 0 },
                                    icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                    label = { Text(stringResource(R.string.nav_frame)) },
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 1,
                                    onClick = { closeDetail(); selectedTab = 1 },
                                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                    label = { Text(stringResource(R.string.nav_settings)) },
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    val contentArea: @Composable (Modifier) -> Unit = { contentModifier ->
                        if (selectedTab == 0) {
                            PreviewScreen(
                                uiState = previewState,
                                hasMediaLocationPermission = permissionStatus.hasMediaLocation,
                                layoutDecision = layoutDecision,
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
                                modifier = contentModifier,
                            )
                        } else {
                            val isColorOs = remember { BatterySettingsHelper.isColorOsDevice(context) }
                            SettingsScreen(
                                page = settingsPage,
                                onBack = closeDetail,
                                onOpenPage = { settingsPage = it },
                                settings = settings,
                                permissionStatus = permissionStatus,
                                isMonitorServiceRunning = isMonitorRunning,
                                liveUpdatesTier = liveUpdatesTier,
                                canPostPromotedNotifications = canPostPromotedNotifications,
                                highlightLiveUpdatesCard = highlightLiveUpdatesCard,
                                onHighlightLiveUpdatesConsumed = { highlightLiveUpdatesCard = false },
                                hasOverlayPermission = hasOverlayPermission,
                                isColorOsDevice = isColorOs,
                                onToggleAutoMonitor = { enabled ->
                                    if (enabled) {
                                        if (PermissionHelper.hasAutoMonitorPermissions(context)) {
                                            CameraMonitorService.start(context)
                                            maybePromptPromotedNotificationPermission(settings.liveUpdatesMode)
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
                                    val intent = PermissionHelper.buildOverlayPermissionIntent(
                                        context = context,
                                        addNewTaskFlag = true,
                                    )
                                    runCatching { context.startActivity(intent) }
                                },
                                onRequestPermissions = {
                                    pendingPromptPromotedAfterGrant = true
                                    permissionLauncher.launch(requiredPermissions)
                                },
                                onLiveUpdatesModeChange = { mode ->
                                    settingsViewModel.setLiveUpdatesMode(mode)
                                    if (mode == LiveUpdatesMode.FORCE_ENABLE) {
                                        if (!permissionStatus.hasNotifications) {
                                            pendingPromptPromotedAfterGrant = true
                                            permissionLauncher.launch(requiredPermissions)
                                        } else {
                                            maybePromptPromotedNotificationPermission(mode)
                                        }
                                    }
                                },
                                onOpenPromotedNotificationSettings = {
                                    PermissionHelper.openPromotedNotificationSettings(context)
                                },
                                onOpenBannerNotificationSettings = {
                                    PermissionHelper.openProgressChannelNotificationSettings(context)
                                },
                                onOpenBatterySettings = {
                                    BatterySettingsHelper.openBatteryKeepAliveSettings(context)
                                },
                                onAppLanguageChange = { lang ->
                                    settingsViewModel.setAppLanguage(lang)
                                    AppLocaleManager.applyLanguage(context, lang, activity)
                                },
                                onWatermarkLanguageChange = { wmLang ->
                                    settingsViewModel.setWatermarkLanguage(wmLang)
                                },
                                onAuthorNameChange = settingsViewModel::setAuthorName,
                                onDateFormatChange = settingsViewModel::setDateFormat,
                                onLocationGranularityChange = settingsViewModel::setLocationGranularity,
                                onFallbackLocationChange = settingsViewModel::setFallbackLocation,
                                onJpegQualityChange = settingsViewModel::setJpegQuality,
                                onPreserveLivePhotoChange = settingsViewModel::setPreserveLivePhoto,
                                onAllowOnlineGeocodingChange = settingsViewModel::setAllowOnlineGeocoding,
                                modifier = contentModifier,
                            )
                        }
                    }

                    if (useRail) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding),
                        ) {
                            NavigationRail {
                                NavigationRailItem(
                                    selected = selectedTab == 0,
                                    onClick = { selectedTab = 0 },
                                    icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                    label = { Text(stringResource(R.string.nav_frame)) },
                                )
                                NavigationRailItem(
                                    selected = selectedTab == 1,
                                    onClick = { closeDetail(); selectedTab = 1 },
                                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                    label = { Text(stringResource(R.string.nav_settings)) },
                                )
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                contentArea(Modifier.fillMaxSize())
                            }
                        }
                    } else {
                        contentArea(Modifier.padding(innerPadding))
                    }
                }
            } else {
                MediaStoreGalleryPicker(
                    onDismiss = { showInAppGalleryPicker = false },
                    onConfirmSelection = { uris ->
                        showInAppGalleryPicker = false
                        previewViewModel.setPhotos(uris, fromExternalShare = false)
                        selectedTab = 0
                    },
                )
            }
        }
    }
}
