package com.pcphoneremote.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pcphoneremote.app.data.DeviceProfileModel
import com.pcphoneremote.app.data.MainUiState
import com.pcphoneremote.app.ui.screens.*
import com.pcphoneremote.app.ui.theme.RemoteThemePalette
import com.pcphoneremote.app.ui.theme.buildRemotePalette
import com.pcphoneremote.app.ui.viewmodel.MainViewModel
import org.json.JSONObject
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val uploadFileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { vm.uploadFileFromUri(it) }
        }
    }

    private val saveDownloadLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { vm.downloadFileToUri(it) }
        }
    }

    private var pendingMicProfile: DeviceProfileModel? = null
    private val micPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val p = pendingMicProfile
        pendingMicProfile = null
        if (granted && p != null) {
            vm.togglePhoneMicStream(p)
        } else {
            vm.setBanner(vm.tr("micPermNeeded"), "warn")
        }
    }

    private fun requestMicStream(profile: DeviceProfileModel) {
        if (vm.audioHelper.isStreamingMic ||
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            vm.togglePhoneMicStream(profile)
        } else {
            pendingMicProfile = profile
            micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Translations.init(this)
        handleIncomingIntent(intent)

        setContent {
            val state by vm.uiState.collectAsState()
            val palette = remember(state.isLightTheme, state.paletteIndex) {
                buildRemotePalette(state.isLightTheme, state.paletteIndex)
            }
            SideEffect {
                updateSystemBars(palette)
            }
            MaterialTheme(
                colorScheme = if (palette.isLight) {
                    lightColorScheme(
                        primary = palette.accent,
                        background = palette.bg,
                        surface = palette.surface1,
                        onBackground = palette.textPrimary,
                        onSurface = palette.textPrimary
                    )
                } else {
                    darkColorScheme(
                        primary = palette.accent,
                        background = palette.bg,
                        surface = palette.surface1,
                        onBackground = palette.textPrimary,
                        onSurface = palette.textPrimary
                    )
                }
            ) {
                RemoteAppRoot(state = state, palette = palette)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "pcphone") {
            val raw = data.toString()
            if (data.host == "enroll") {
                vm.setDeepLinkEnrollCode(raw)
            } else if (data.host == "add") {
                vm.importCodeOrUri(raw)
            }
        }
    }

    private fun updateSystemBars(palette: RemoteThemePalette) {
        val statusColor = android.graphics.Color.argb(
            255,
            (palette.bg.red * 255).roundToInt(),
            (palette.bg.green * 255).roundToInt(),
            (palette.bg.blue * 255).roundToInt()
        )
        val navColor = android.graphics.Color.argb(
            255,
            (palette.surface1.red * 255).roundToInt(),
            (palette.surface1.green * 255).roundToInt(),
            (palette.surface1.blue * 255).roundToInt()
        )
        enableEdgeToEdge(
            statusBarStyle = if (palette.isLight) {
                SystemBarStyle.light(statusColor, statusColor)
            } else {
                SystemBarStyle.dark(statusColor)
            },
            navigationBarStyle = if (palette.isLight) {
                SystemBarStyle.light(navColor, navColor)
            } else {
                SystemBarStyle.dark(navColor)
            }
        )
    }

    private fun launchRdpClient(profile: DeviceProfileModel, stateJson: JSONObject?, onNeedConfigure: (JSONObject?) -> Unit) {
        var rdp = stateJson?.optJSONObject("rdp")
        try {
            if (vm.prefs.contains("rdp_${profile.id}")) {
                rdp = JSONObject(vm.prefs.getString("rdp_${profile.id}", "{}") ?: "{}")
            }
        } catch (_: Exception) {
        }
        val host = rdp?.optString("host")?.trim() ?: ""
        if (host.isEmpty()) {
            onNeedConfigure(rdp)
            return
        }
        val port = rdp?.optInt("port", 3389) ?: 3389
        val address = if (host.contains(":") && !host.startsWith("[")) "[$host]" else host
        var uri = "rdp://full%20address=" + Uri.encode("s:$address:$port")
        val username = rdp?.optString("username", "") ?: ""
        if (username.isNotEmpty()) uri += "&username=" + Uri.encode("s:$username")
        val gateway = rdp?.optString("gateway", "") ?: ""
        if (gateway.isNotEmpty()) uri += "&gatewayhostname=" + Uri.encode("s:$gateway") + "&gatewayusagemethod=i:1"
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.microsoft.rdc.androidx")))
            } catch (_: Exception) {
                Toast.makeText(this, vm.tr("rdpInstall"), Toast.LENGTH_LONG).show()
            }
        }
    }

    @Composable
    private fun RemoteAppRoot(state: MainUiState, palette: RemoteThemePalette) {
        val active = state.activeProfile
        var showDeviceEditorIndex by remember { mutableStateOf<Int?>(null) }
        var showImportModal by remember { mutableStateOf(false) }
        var showUnlockSheet by remember { mutableStateOf(false) }
        var showEnrollModal by remember { mutableStateOf(false) }
        var showTimerModal by remember { mutableStateOf(false) }
        var showPowerModal by remember { mutableStateOf(false) }
        var showRdpConfigModal by remember { mutableStateOf<JSONObject?>(null) }
        var showDevicePickerModal by remember { mutableStateOf(false) }
        var showScreenLiveModal by remember { mutableStateOf(false) }
        var showAudioMixerModal by remember { mutableStateOf(false) }

        LaunchedEffect(state.deepLinkEnrollCode) {
            if (state.deepLinkEnrollCode != null) {
                showEnrollModal = true
            }
        }

        val enrollMeta = remember(active?.id, state.enrollmentRefreshTick) {
            if (active != null) UnlockCrypto.getEnrollmentMeta(this@MainActivity, active.id) else null
        }

        Scaffold(
            containerColor = palette.bg,
            bottomBar = {
                BottomGlassNavigation(
                    vm = vm,
                    state = state,
                    palette = palette,
                    selectedTab = state.currentTab,
                    onSelectTab = { vm.selectTab(it) }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.bg)
                    .padding(innerPadding)
            ) {
                TopDevicePillBar(
                    vm = vm,
                    state = state,
                    palette = palette,
                    active = active,
                    statusJson = if (active != null) state.statusesMap[active.id] else null,
                    busy = state.busy,
                    onSwitchDevice = {
                        if (state.profiles.size > 1) showDevicePickerModal = true
                        else vm.selectTab(3)
                    },
                    onRefresh = { if (active != null) vm.refreshDeviceStatus(active) },
                    onToggleTheme = { vm.toggleThemeMode(!state.isLightTheme) }
                )

                StatusFeedbackStrip(vm = vm, state = state, palette = palette)

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    val useTwoPane = maxWidth >= 700.dp && active != null
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.weight(if (useTwoPane) 1.05f else 1f).fillMaxHeight()) {
                    when (state.currentTab) {
                        0 -> RemoteDashboardTab(
                            vm = vm,
                            state = state,
                            palette = palette,
                            profile = active,
                            enrollMeta = enrollMeta,
                            onAddDevice = { showDeviceEditorIndex = -1 },
                            onImportCode = { showImportModal = true },
                            onOpenUnlockSheet = { showUnlockSheet = true },
                            onOpenEnrollModal = { showEnrollModal = true },
                            onOpenTimerModal = { showTimerModal = true },
                            onOpenPowerModal = { showPowerModal = true },
                            onOpenAudioMixer = { showAudioMixerModal = true },
                            onTogglePhoneMic = { p -> requestMicStream(p) }
                        )
                        1 -> StudioProTab(
                            vm = vm,
                            state = state,
                            palette = palette,
                            profile = active,
                            onAddDevice = { showDeviceEditorIndex = -1 },
                            onOpenScreenLive = { showScreenLiveModal = true }
                        )
                        2 -> ExchangeTab(
                            vm = vm,
                            state = state,
                            onLaunchUpload = { uploadFileLauncher.launch(it) },
                            onLaunchDownload = { saveDownloadLauncher.launch(it) },
                            palette = palette,
                            profile = active,
                            onAddDevice = { showDeviceEditorIndex = -1 }
                        )
                        else -> SettingsAndDevicesTab(
                            vm = vm,
                            state = state,
                            palette = palette,
                            active = active,
                            enrollMeta = enrollMeta,
                            onAddDevice = { showDeviceEditorIndex = -1 },
                            onEditDevice = { idx -> showDeviceEditorIndex = idx },
                            onImportCode = { showImportModal = true },
                            onOpenEnrollModal = { showEnrollModal = true },
                            onOpenRdpModal = { rdpJson -> showRdpConfigModal = rdpJson ?: JSONObject() }
                        )
                    }
                        }
                        if (useTwoPane && active != null) {
                            Box(modifier = Modifier.weight(0.95f).fillMaxHeight()) {
                                ScreenLivePane(
                                    vm = vm,
                                    state = state,
                                    palette = palette,
                                    profile = active,
                                    isEmbedded = true
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showDeviceEditorIndex != null) {
            DeviceEditorModal(
                vm = vm,
                state = state,
                palette = palette,
                editIndex = showDeviceEditorIndex!!,
                prefill = state.editorPrefill,
                onScanNetwork = { vm.setShowScanNetworkModal(true) },
                onDismiss = {
                    vm.setEditorPrefill(null)
                    showDeviceEditorIndex = null
                }
            )
        }

        if (showImportModal) {
            ImportCodeModal(
                vm = vm,
                state = state,
                palette = palette,
                initialCode = "",
                onDismiss = { showImportModal = false }
            )
        }

        if (showEnrollModal) {
            EnrollWindowsUnlockModal(
                vm = vm,
                state = state,
                palette = palette,
                profile = active,
                initialCode = state.deepLinkEnrollCode ?: "",
                onDismiss = {
                    vm.setDeepLinkEnrollCode(null)
                    showEnrollModal = false
                }
            )
        }

        if (showUnlockSheet && active != null) {
            WindowsUnlockSheetModal(
                vm = vm,
                state = state,
                palette = palette,
                profile = active,
                enrollMeta = enrollMeta,
                statusJson = state.statusesMap[active.id],
                onOpenEnroll = {
                    showUnlockSheet = false
                    showEnrollModal = true
                },
                onOpenRdp = {
                    showUnlockSheet = false
                    launchRdpClient(active, state.statusesMap[active.id]) { rdp ->
                        showRdpConfigModal = rdp ?: JSONObject()
                    }
                },
                onDismiss = { showUnlockSheet = false }
            )
        }

        if (showTimerModal && active != null) {
            TimerSheetModal(
                vm = vm,
                state = state,
                palette = palette,
                profile = active,
                onDismiss = { showTimerModal = false }
            )
        }

        if (showPowerModal && active != null) {
            PowerHoldSheetModal(
                vm = vm,
                state = state,
                palette = palette,
                profile = active,
                onDismiss = { showPowerModal = false }
            )
        }

        if (showRdpConfigModal != null && active != null) {
            RdpConfigModal(
                vm = vm,
                state = state,
                palette = palette,
                profile = active,
                initialRdp = showRdpConfigModal!!,
                onDismiss = { showRdpConfigModal = null }
            )
        }

        if (showDevicePickerModal) {
            QuickDevicePickerModal(
                vm = vm,
                state = state,
                palette = palette,
                onAddDevice = {
                    showDevicePickerModal = false
                    showDeviceEditorIndex = -1
                },
                onDismiss = { showDevicePickerModal = false }
            )
        }

        if (state.showScanNetworkModal) {
            LanDiscoveryModal(
                vm = vm,
                state = state,
                palette = palette,
                onSelectPc = { pc ->
                    vm.setEditorPrefill(pc)
                    vm.setShowScanNetworkModal(false)
                    showDeviceEditorIndex = -1
                },
                onDismiss = { vm.setShowScanNetworkModal(false) }
            )
        }

        if (state.showOnboardingTour) {
            FirstTimeOnboardingModal(
                vm = vm,
                palette = palette,
                onFinish = { vm.completeOnboardingTour() }
            )
        }

        if (state.showQrScannerModal) {
            QrCameraScannerModal(
                vm = vm,
                palette = palette,
                onResult = { raw -> vm.onQrScanned(raw) },
                onDismiss = { vm.dismissQrScanner() }
            )
        }

        if (showScreenLiveModal && active != null) {
            ScreenLiveModal(
                vm = vm,
                state = state,
                palette = palette,
                profile = active,
                onDismiss = { showScreenLiveModal = false }
            )
        }

        if (showAudioMixerModal && active != null) {
            AudioMixerModal(
                vm = vm,
                state = state,
                palette = palette,
                profile = active,
                onDismiss = { showAudioMixerModal = false }
            )
        }

        val tofuPrompt = state.pendingTofu
        if (tofuPrompt != null) {
            AlertDialog(
                onDismissRequest = { vm.dismissTofu() },
                containerColor = palette.surface1,
                title = {
                    Text(
                        text = vm.tr(if (tofuPrompt.pinMismatch) "tofuPinMismatchTitle" else "tofuTitle"),
                        color = if (tofuPrompt.pinMismatch) palette.danger else palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = vm.tr(if (tofuPrompt.pinMismatch) "tofuPinMismatchBody" else "tofuBody"),
                            color = palette.textSecondary,
                            fontSize = 13.sp
                        )
                        Text(
                            text = tofuPrompt.host,
                            color = palette.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.surface2,
                            border = BorderStroke(1.dp, palette.border)
                        ) {
                            Text(
                                text = RemoteClient.formatFingerprint(tofuPrompt.sha256),
                                color = palette.accentSecondary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { vm.trustPendingTofu() },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent)
                    ) {
                        Text(vm.tr("tofuTrustBtn"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { vm.dismissTofu() }) {
                        Text(vm.tr("cancel"), color = palette.textSecondary)
                    }
                }
            )
        }
    }
}
