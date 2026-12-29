package com.pcphoneremote.app.data

import com.pcphoneremote.app.UnlockCrypto
import org.json.JSONObject
import java.util.UUID

data class DeviceProfileModel(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    val port: String = "8765",
    val pin: String = "",
    val mac: String = "",
    val tlsFingerprint: String = "",
    val deviceToken: String = "",
    val e2ePublicKey: String = ""
) {
    val isHttps: Boolean
        get() = host.trim().startsWith("https://", ignoreCase = true) || tlsFingerprint.isNotEmpty()
    val endpoint: String
        get() = if (host.startsWith("http://") || host.startsWith("https://")) host else "$host:${port.ifEmpty { "8765" }}"
}

data class TofuPromptState(
    val profileId: String,
    val host: String,
    val sha256: String,
    val subject: String,
    val pinMismatch: Boolean
)

data class SharedFileItem(val name: String, val size: Long)
data class ProcessItem(val name: String, val pid: Int, val memMb: Double)
data class CustomButtonItem(val id: String, val label: String, val icon: String, val kind: String, val target: String)
data class HistoryItem(val label: String, val ok: Boolean, val time: Long)
data class AuditEventItem(
    val id: String,
    val ts: Long,
    val category: String,
    val action: String,
    val actor: String,
    val platform: String,
    val ip: String,
    val detail: String,
    val ok: Boolean
)
data class VerifiedScriptItem(
    val id: String,
    val name: String,
    val description: String,
    val timeoutSec: Int,
    val requireConfirm: Boolean
)

data class TransferUiState(
    val active: Boolean = false,
    val title: String = "",
    val bytes: Long = 0L,
    val total: Long = -1L
)

data class WolWakeUiState(
    val profileId: String? = null,
    val polling: Boolean = false,
    val succeeded: Boolean = false,
    val elapsedSec: Int = 0,
    val statusText: String = "",
    val diagnosticText: String = ""
)

data class MainUiState(
    val profiles: List<DeviceProfileModel> = emptyList(),
    val selectedProfileIndex: Int = 0,
    val currentTab: Int = 0,
    val isLightTheme: Boolean = false,
    val paletteIndex: Int = 0,
    val langCode: String = "ru",
    val reduceMotion: Boolean = false,
    val strictHttpsOnly: Boolean = false,
    val pendingTofu: TofuPromptState? = null,
    val busy: Boolean = false,
    val bannerMessage: String = "",
    val bannerColorType: String = "muted",
    val statusesMap: Map<String, JSONObject> = emptyMap(),
    val sharedFilesMap: Map<String, List<SharedFileItem>> = emptyMap(),
    val sharedFilesErrors: Map<String, String> = emptyMap(),
    val loadingFilesFor: String? = null,
    val processesMap: Map<String, List<ProcessItem>> = emptyMap(),
    val customButtonsMap: Map<String, List<CustomButtonItem>> = emptyMap(),
    val brightnessMap: Map<String, Pair<Boolean, Int>> = emptyMap(),
    val enrollmentRefreshTick: Int = 0,
    val tipRefreshTick: Int = 0,
    val showOnboardingTour: Boolean = false,
    val showScanNetworkModal: Boolean = false,
    val showQrScannerModal: Boolean = false,
    val editorPrefill: UnlockCrypto.DiscoveredPc? = null,
    val deepLinkEnrollCode: String? = null,
    val transfer: TransferUiState = TransferUiState(),
    val wol: WolWakeUiState = WolWakeUiState(),
    val auditEventsMap: Map<String, List<AuditEventItem>> = emptyMap(),
    val scriptsMap: Map<String, List<VerifiedScriptItem>> = emptyMap(),
    val pcAudioStreaming: Boolean = false,
    val phoneMicStreaming: Boolean = false,
    val nightLightOn: Boolean = false,
    val autoLockOnDisconnect: Boolean = false,
    val homeWifiSsid: String = ""
) {
    val activeProfile: DeviceProfileModel?
        get() = if (profiles.isEmpty()) null else profiles[selectedProfileIndex.coerceIn(0, profiles.size - 1)]
}
