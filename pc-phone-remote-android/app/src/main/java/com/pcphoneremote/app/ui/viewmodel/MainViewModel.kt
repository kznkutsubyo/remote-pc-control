package com.pcphoneremote.app.ui.viewmodel

import android.app.Application
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Base64
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import com.pcphoneremote.app.AudioStreamHelper
import com.pcphoneremote.app.RemoteClient
import com.pcphoneremote.app.Translations
import com.pcphoneremote.app.UnlockCrypto
import com.pcphoneremote.app.data.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val profileRepo = ProfileRepository(application)
    val discoveryRepo = DiscoveryRepository(application)
    val audioHelper = AudioStreamHelper()
    val prefs get() = profileRepo.prefs

    val uiHandler = Handler(Looper.getMainLooper())
    val worker: ExecutorService = Executors.newSingleThreadExecutor()
    val clients = ConcurrentHashMap<String, RemoteApiClient>()

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    val state: MainUiState get() = _uiState.value

    private val transferCancelFlag = AtomicBoolean(false)
    private val transferConnHolder = AtomicReference<HttpURLConnection?>(null)
    var pickerDevice: DeviceProfileModel? = null
    var pendingDownloadName: String? = null

    @Volatile private var wolGeneration: Int = 0
    private var qrCallback: ((String) -> Unit)? = null

    // Touchpad throttling
    private var pendingDx = 0f
    private var pendingDy = 0f
    private var touchMoveScheduled = false

    init {
        Translations.init(application)
        val loaded = profileRepo.loadProfiles()
        val light = prefs.getBoolean(ProfileRepository.PREF_LIGHT_THEME, false)
        val paletteIdx = prefs.getInt("palette", 0).coerceIn(0, 4)
        val lang = prefs.getString("lang", "ru") ?: "ru"
        val motion = prefs.getBoolean("reduce_motion", false)
        val strictHttps = prefs.getBoolean("strict_https_only", false)
        val autoLock = prefs.getBoolean("auto_lock_on_disconnect", false)
        val homeSsid = prefs.getString("home_wifi_ssid", "") ?: ""
        val selIdx = prefs.getInt(ProfileRepository.PREF_SELECTED_PROFILE, 0)
            .coerceIn(0, (loaded.size - 1).coerceAtLeast(0))
        val initialTab = prefs.getInt(ProfileRepository.PREF_TAB, if (loaded.isEmpty()) 3 else 0)
            .coerceIn(0, 3)
        val showTour = !prefs.getBoolean("onboarding_tour_completed_v2", false)

        profileRepo.saveProfiles(loaded, selIdx)

        _uiState.value = MainUiState(
            profiles = loaded,
            selectedProfileIndex = selIdx,
            currentTab = initialTab,
            isLightTheme = light,
            paletteIndex = paletteIdx,
            langCode = lang,
            reduceMotion = motion,
            strictHttpsOnly = strictHttps,
            autoLockOnDisconnect = autoLock,
            homeWifiSsid = homeSsid,
            bannerMessage = Translations.tr(lang, "idle"),
            showOnboardingTour = showTour
        )
    }

    override fun onCleared() {
        audioHelper.stopAll()
        cancelWolPolling()
        cancelActiveTransfer()
        uiHandler.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        super.onCleared()
    }

    fun tr(key: String): String = Translations.tr(state.langCode, key)

    fun setBanner(msg: String, type: String = "muted") {
        _uiState.update { it.copy(bannerMessage = msg, bannerColorType = type) }
    }

    fun selectTab(tab: Int) {
        val clean = tab.coerceIn(0, 3)
        prefs.edit().putInt(ProfileRepository.PREF_TAB, clean).apply()
        _uiState.update { it.copy(currentTab = clean) }
    }

    fun selectProfile(index: Int) {
        val list = state.profiles
        val clean = index.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        _uiState.update { it.copy(selectedProfileIndex = clean) }
        profileRepo.saveProfiles(list, clean)
    }

    fun updateProfiles(nextProfiles: List<DeviceProfileModel>, nextSelectedIndex: Int = state.selectedProfileIndex) {
        val cleanIdx = nextSelectedIndex.coerceIn(0, (nextProfiles.size - 1).coerceAtLeast(0))
        _uiState.update { it.copy(profiles = nextProfiles, selectedProfileIndex = cleanIdx) }
        profileRepo.saveProfiles(nextProfiles, cleanIdx)
    }

    fun invalidateClient(profileId: String) {
        clients.remove(profileId)
    }

    fun toggleThemeMode(light: Boolean) {
        prefs.edit().putBoolean(ProfileRepository.PREF_LIGHT_THEME, light).apply()
        _uiState.update { it.copy(isLightTheme = light) }
    }

    fun setPaletteIndex(idx: Int) {
        val clean = idx.coerceIn(0, 4)
        prefs.edit().putInt("palette", clean).apply()
        _uiState.update { it.copy(paletteIndex = clean) }
    }

    fun setLanguage(code: String) {
        prefs.edit().putString("lang", code).apply()
        _uiState.update {
            it.copy(
                langCode = code,
                bannerMessage = Translations.tr(code, "idle"),
                bannerColorType = "muted"
            )
        }
    }

    fun setReduceMotion(reduce: Boolean) {
        prefs.edit().putBoolean("reduce_motion", reduce).apply()
        _uiState.update { it.copy(reduceMotion = reduce) }
    }

    fun setStrictHttpsOnly(strict: Boolean) {
        prefs.edit().putBoolean("strict_https_only", strict).apply()
        clients.clear()
        _uiState.update { it.copy(strictHttpsOnly = strict) }
    }

    fun bumpEnrollmentRefresh() {
        _uiState.update { it.copy(enrollmentRefreshTick = it.enrollmentRefreshTick + 1) }
    }

    fun setShowScanNetworkModal(show: Boolean) {
        _uiState.update { it.copy(showScanNetworkModal = show) }
    }

    fun setEditorPrefill(prefill: UnlockCrypto.DiscoveredPc?) {
        _uiState.update { it.copy(editorPrefill = prefill) }
    }

    fun setDeepLinkEnrollCode(code: String?) {
        _uiState.update { it.copy(deepLinkEnrollCode = code) }
    }

    fun completeOnboardingTour() {
        prefs.edit().putBoolean("onboarding_tour_completed_v2", true).apply()
        _uiState.update { it.copy(showOnboardingTour = false) }
    }

    fun showOnboardingTourModal() {
        _uiState.update { it.copy(showOnboardingTour = true) }
    }

    fun isTipDismissed(key: String): Boolean = profileRepo.isTipDismissed(key)

    fun dismissTip(key: String) {
        profileRepo.dismissTip(key)
        _uiState.update { it.copy(tipRefreshTick = it.tipRefreshTick + 1) }
    }

    fun resetAllTipsAndShowTour() {
        profileRepo.resetAllTipsAndTour()
        _uiState.update { it.copy(tipRefreshTick = it.tipRefreshTick + 1, showOnboardingTour = true) }
    }

    fun launchQrScanner(onRawResult: ((String) -> Unit)? = null) {
        qrCallback = onRawResult
        _uiState.update { it.copy(showQrScannerModal = true) }
    }

    fun dismissQrScanner() {
        qrCallback = null
        _uiState.update { it.copy(showQrScannerModal = false) }
    }

    fun onQrScanned(rawValue: String) {
        val raw = rawValue.trim()
        val cb = qrCallback
        qrCallback = null
        _uiState.update { it.copy(showQrScannerModal = false) }
        if (raw.isEmpty()) return
        if (cb != null) {
            cb(raw)
        } else {
            importCodeOrUri(raw) { ok, msg ->
                setBanner(if (ok) tr("qrConnectedSuccess") else msg, if (ok) "success" else "danger")
            }
        }
    }

    fun trustPendingTofu() {
        val prompt = state.pendingTofu ?: return
        val idx = state.profiles.indexOfFirst { it.id == prompt.profileId }
        if (idx >= 0) {
            val updated = state.profiles.toMutableList()
            val nextProfile = updated[idx].copy(tlsFingerprint = prompt.sha256)
            updated[idx] = nextProfile
            clients.remove(nextProfile.id)
            _uiState.update { it.copy(profiles = updated, pendingTofu = null) }
            profileRepo.saveProfiles(updated, state.selectedProfileIndex)
            refreshDeviceStatus(nextProfile)
        } else {
            _uiState.update { it.copy(pendingTofu = null) }
        }
    }

    fun dismissTofu() {
        _uiState.update { it.copy(pendingTofu = null) }
    }

    fun setPendingTofu(prompt: TofuPromptState?) {
        _uiState.update { it.copy(pendingTofu = prompt) }
    }

    fun setLocalBrightness(profileId: String, supported: Boolean, percent: Int) {
        _uiState.update { it.copy(brightnessMap = it.brightnessMap + (profileId to Pair(supported, percent))) }
    }

    fun removeCachedDeviceState(profileId: String) {
        clients.remove(profileId)
        _uiState.update { it.copy(statusesMap = it.statusesMap - profileId) }
    }

    fun discoverLocalPcs(timeoutMs: Int = 1800): List<UnlockCrypto.DiscoveredPc> {
        return discoveryRepo.discoverLocalPcs(timeoutMs)
    }

    fun addHistory(profile: DeviceProfileModel, label: String, ok: Boolean) {
        profileRepo.addHistory(profile.id, label, ok)
    }

    fun getHistory(profile: DeviceProfileModel): List<HistoryItem> = profileRepo.getHistory(profile.id)

    fun clearHistory(profile: DeviceProfileModel) {
        profileRepo.clearHistory(profile.id)
    }

    fun getOrCreateApiClient(profile: DeviceProfileModel): RemoteApiClient {
        return clients.getOrPut(profile.id) {
            val profileId = profile.id
            val listener = object : RemoteClient.TokenListener {
                override fun onTokenIssued(token: String) {
                    profileRepo.updateDeviceToken(profileId, token, true)
                    uiHandler.post {
                        val list = state.profiles
                        val idx = list.indexOfFirst { it.id == profileId }
                        if (idx >= 0) {
                            val updated = list.toMutableList()
                            updated[idx] = updated[idx].copy(deviceToken = token, pin = "")
                            _uiState.update { it.copy(profiles = updated) }
                        }
                    }
                }

                override fun onTokenRevoked() {
                    profileRepo.updateDeviceToken(profileId, "", false)
                    uiHandler.post {
                        val list = state.profiles
                        val idx = list.indexOfFirst { it.id == profileId }
                        if (idx >= 0) {
                            val updated = list.toMutableList()
                            updated[idx] = updated[idx].copy(deviceToken = "")
                            _uiState.update { it.copy(profiles = updated) }
                        }
                        clients.remove(profileId)
                    }
                }

                override fun onE2eKeyDiscovered(e2ePubB64: String) {
                    uiHandler.post {
                        val list = state.profiles
                        val idx = list.indexOfFirst { it.id == profileId }
                        if (idx >= 0 && list[idx].e2ePublicKey.isEmpty()) {
                            val updated = list.toMutableList()
                            updated[idx] = updated[idx].copy(e2ePublicKey = e2ePubB64)
                            updateProfiles(updated)
                        }
                    }
                }
            }
            RemoteApiClient(
                profile = profile,
                strictHttpsOnly = state.strictHttpsOnly,
                deviceId = profileRepo.clientDeviceId(),
                deviceName = profileRepo.clientDeviceName(),
                tokenListener = listener
            )
        }
    }

    fun getOrCreateClient(profile: DeviceProfileModel): RemoteClient = getOrCreateApiClient(profile).delegate

    fun runRpc(
        profile: DeviceProfileModel,
        payload: JSONObject,
        historyLabel: String? = null,
        allowConcurrent: Boolean = false,
        onError: ((String) -> Unit)? = null,
        onSuccess: (JSONObject) -> Unit = {}
    ) {
        if (state.busy && !allowConcurrent) {
            Toast.makeText(getApplication(), tr("inProgress"), Toast.LENGTH_SHORT).show()
            return
        }
        if (!allowConcurrent) {
            _uiState.update { it.copy(busy = true, bannerMessage = tr("sending"), bannerColorType = "warn") }
        }
        worker.execute {
            var response: JSONObject? = null
            var errorText: String? = null
            var tofuCert: RemoteClient.UntrustedCertificateException? = null
            try {
                val client = getOrCreateApiClient(profile)
                response = client.call(payload)
            } catch (tofu: RemoteClient.UntrustedCertificateException) {
                tofuCert = tofu
                errorText = tofu.message ?: "tofuTitle"
            } catch (e: Exception) {
                errorText = e.message ?: e.javaClass.simpleName
            }
            uiHandler.post {
                if (!allowConcurrent) {
                    _uiState.update { it.copy(busy = false) }
                }
                if (tofuCert != null) {
                    _uiState.update {
                        it.copy(
                            pendingTofu = TofuPromptState(
                                profileId = profile.id,
                                host = profile.endpoint,
                                sha256 = tofuCert.sha256,
                                subject = tofuCert.subject,
                                pinMismatch = tofuCert.pinMismatch
                            )
                        )
                    }
                }
                if (historyLabel != null) {
                    addHistory(profile, historyLabel, errorText == null)
                }
                if (errorText == null && response != null) {
                    if (!allowConcurrent) setBanner(tr("done"), "success")
                    onSuccess(response)
                } else {
                    val localizedErr = tr(errorText ?: "Error")
                    if (!allowConcurrent) setBanner(tr("errorPrefix") + localizedErr, "danger")
                    onError?.invoke(localizedErr)
                }
            }
        }
    }

    fun refreshDeviceStatus(profile: DeviceProfileModel) {
        runRpc(profile, JSONObject().put("action", "status")) { result ->
            _uiState.update { it.copy(statusesMap = it.statusesMap + (profile.id to result)) }
            val detectedMac = result.optString("mac", "").trim()
            if (detectedMac.isNotEmpty() && profile.mac.isEmpty()) {
                val list = state.profiles
                val idx = list.indexOfFirst { it.id == profile.id }
                if (idx >= 0) {
                    val updated = list.toMutableList()
                    updated[idx] = updated[idx].copy(mac = detectedMac)
                    updateProfiles(updated)
                }
            }
            setBanner(tr("connectionOk"), "success")
            refreshDisplayStatus(profile)
            refreshCustomButtons(profile)
            refreshVerifiedScripts(profile)
        }
    }

    fun togglePcAudioStream(profile: DeviceProfileModel) {
        if (audioHelper.isPlayingPcAudio) {
            audioHelper.stopPcAudioPlayback { active, _ ->
                uiHandler.post { _uiState.update { it.copy(pcAudioStreaming = active) } }
            }
            return
        }
        audioHelper.startPcAudioPlayback(getOrCreateClient(profile)) { active, err ->
            uiHandler.post {
                _uiState.update { it.copy(pcAudioStreaming = active) }
                if (err != null) setBanner(err, "danger")
                else if (active) setBanner(tr("pcAudioBtn"), "success")
            }
        }
    }

    fun togglePhoneMicStream(profile: DeviceProfileModel) {
        if (audioHelper.isStreamingMic) {
            audioHelper.stopMicToPc { active, _ ->
                uiHandler.post { _uiState.update { it.copy(phoneMicStreaming = active) } }
            }
            return
        }
        audioHelper.startMicToPc(getOrCreateClient(profile)) { active, err ->
            uiHandler.post {
                _uiState.update { it.copy(phoneMicStreaming = active) }
                if (err != null) setBanner(err, "danger")
                else if (active) setBanner(tr("phoneMicBtn"), "success")
            }
        }
    }

    fun toggleNightLight(profile: DeviceProfileModel) {
        val next = !state.nightLightOn
        _uiState.update { it.copy(nightLightOn = next) }
        runRpc(
            profile,
            JSONObject().put("action", "display.night_light").put("enabled", next).put("warmth", 65),
            historyLabel = tr("nightLight"),
            allowConcurrent = true
        )
    }

    fun setAutoLockOnDisconnect(enabled: Boolean) {
        prefs.edit().putBoolean("auto_lock_on_disconnect", enabled).apply()
        _uiState.update { it.copy(autoLockOnDisconnect = enabled) }
    }

    fun setHomeWifiSsid(ssid: String) {
        val clean = ssid.trim()
        prefs.edit().putString("home_wifi_ssid", clean).apply()
        _uiState.update { it.copy(homeWifiSsid = clean) }
    }

    fun startArriveHomeFlow(profile: DeviceProfileModel, onReadyToUnlock: () -> Unit) {
        val candidateMac = profile.mac.trim()
        if (candidateMac.isEmpty()) {
            onReadyToUnlock()
            return
        }
        startWolWakeWithProgress(profile, candidateMac)
        val gen = wolGeneration
        Thread({
            while (wolGeneration == gen) {
                val w = state.wol
                if (!w.polling) {
                    if (w.succeeded) {
                        uiHandler.post { onReadyToUnlock() }
                    }
                    break
                }
                try { Thread.sleep(400L) } catch (_: InterruptedException) { break }
            }
        }, "pcpr-arrive-home").apply { isDaemon = true; start() }
    }

    fun saveCustomButton(profile: DeviceProfileModel, id: String, label: String, kind: String, target: String) {
        val btn = JSONObject()
            .put("label", label.trim())
            .put("kind", kind)
            .put("target", target.trim())
        if (id.isNotEmpty()) btn.put("id", id)
        runRpc(profile, JSONObject().put("action", "deck.custom_save").put("button", btn), historyLabel = label) {
            refreshCustomButtons(profile)
        }
    }

    fun deleteCustomButton(profile: DeviceProfileModel, id: String) {
        runRpc(profile, JSONObject().put("action", "deck.custom_delete").put("id", id), historyLabel = tr("delete")) {
            refreshCustomButtons(profile)
        }
    }

    fun refreshVerifiedScripts(profile: DeviceProfileModel) {
        runRpc(profile, JSONObject().put("action", "scripts.list"), allowConcurrent = true) { res ->
            val arr = res.optJSONArray("scripts") ?: JSONArray()
            val list = mutableListOf<VerifiedScriptItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    VerifiedScriptItem(
                        id = o.optString("id", ""),
                        name = o.optString("name", ""),
                        description = o.optString("description", ""),
                        timeoutSec = o.optInt("timeout_sec", 15),
                        requireConfirm = o.optBoolean("require_confirm", true)
                    )
                )
            }
            _uiState.update { it.copy(scriptsMap = it.scriptsMap + (profile.id to list)) }
        }
    }

    fun runVerifiedScript(profile: DeviceProfileModel, scriptId: String, onResult: (JSONObject) -> Unit) {
        runRpc(
            profile,
            JSONObject().put("action", "scripts.run").put("id", scriptId).put("confirmed", true),
            historyLabel = "Script: $scriptId"
        ) { res ->
            onResult(res)
            refreshAuditEvents(profile)
        }
    }

    fun refreshAuditEvents(profile: DeviceProfileModel) {
        runRpc(profile, JSONObject().put("action", "audit.list").put("limit", 30), allowConcurrent = true) { res ->
            val arr = res.optJSONArray("events") ?: JSONArray()
            val list = mutableListOf<AuditEventItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    AuditEventItem(
                        id = o.optString("id", "$i"),
                        ts = o.optLong("ts", 0L),
                        category = o.optString("category", ""),
                        action = o.optString("action", ""),
                        actor = o.optString("actor", ""),
                        platform = o.optString("platform", ""),
                        ip = o.optString("ip", ""),
                        detail = o.optString("detail", ""),
                        ok = o.optBoolean("ok", true)
                    )
                )
            }
            _uiState.update { it.copy(auditEventsMap = it.auditEventsMap + (profile.id to list)) }
        }
    }

    fun clearAuditEvents(profile: DeviceProfileModel) {
        runRpc(profile, JSONObject().put("action", "audit.clear"), historyLabel = tr("clear")) {
            _uiState.update { it.copy(auditEventsMap = it.auditEventsMap + (profile.id to emptyList())) }
        }
    }

    fun refreshDisplayStatus(profile: DeviceProfileModel) {
        runRpc(profile, JSONObject().put("action", "display.status"), allowConcurrent = true) { res ->
            val sup = res.optBoolean("supported", false)
            val pct = if (res.isNull("brightness")) 80 else res.optInt("brightness", 80).coerceIn(0, 100)
            _uiState.update { it.copy(brightnessMap = it.brightnessMap + (profile.id to Pair(sup, pct))) }
        }
    }

    fun refreshCustomButtons(profile: DeviceProfileModel) {
        runRpc(profile, JSONObject().put("action", "deck.custom_list"), allowConcurrent = true) { res ->
            val arr = res.optJSONArray("buttons") ?: JSONArray()
            val list = mutableListOf<CustomButtonItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(
                    CustomButtonItem(
                        id = obj.optString("id", ""),
                        label = obj.optString("label", ""),
                        icon = obj.optString("icon", ""),
                        kind = obj.optString("kind", "hotkey"),
                        target = obj.optString("target", "")
                    )
                )
            }
            _uiState.update { it.copy(customButtonsMap = it.customButtonsMap + (profile.id to list)) }
        }
    }

    fun refreshSharedFiles(profile: DeviceProfileModel) {
        if (state.busy) return
        _uiState.update {
            it.copy(
                loadingFilesFor = profile.id,
                sharedFilesErrors = it.sharedFilesErrors - profile.id
            )
        }
        runRpc(profile, JSONObject().put("action", "files.list"), onError = { error ->
            _uiState.update {
                it.copy(
                    loadingFilesFor = null,
                    sharedFilesErrors = it.sharedFilesErrors + (profile.id to error)
                )
            }
        }) { result ->
            val arr = result.optJSONArray("files") ?: JSONArray()
            val list = mutableListOf<SharedFileItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(SharedFileItem(obj.optString("name", ""), obj.optLong("size", 0L)))
            }
            _uiState.update {
                it.copy(
                    loadingFilesFor = null,
                    sharedFilesMap = it.sharedFilesMap + (profile.id to list)
                )
            }
        }
    }

    fun refreshProcesses(profile: DeviceProfileModel) {
        runRpc(profile, JSONObject().put("action", "processes.list")) { result ->
            val arr = result.optJSONArray("processes") ?: JSONArray()
            val list = mutableListOf<ProcessItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(
                    ProcessItem(
                        name = obj.optString("name", ""),
                        pid = obj.optInt("pid", 0),
                        memMb = obj.optDouble("mem_mb", 0.0)
                    )
                )
            }
            _uiState.update { it.copy(processesMap = it.processesMap + (profile.id to list)) }
        }
    }

    fun queueTouchMove(profile: DeviceProfileModel, dx: Float, dy: Float) {
        pendingDx += dx
        pendingDy += dy
        if (touchMoveScheduled) return
        touchMoveScheduled = true
        uiHandler.postDelayed({
            touchMoveScheduled = false
            val sendX = pendingDx.roundToInt().coerceIn(-400, 400)
            val sendY = pendingDy.roundToInt().coerceIn(-400, 400)
            pendingDx = 0f
            pendingDy = 0f
            if (sendX != 0 || sendY != 0) {
                val req = JSONObject()
                    .put("action", "touchpad")
                    .put("mode", "move")
                    .put("dx", sendX)
                    .put("dy", sendY)
                runRpc(profile, req, allowConcurrent = true)
            }
        }, 42L)
    }

    fun cancelWolPolling() {
        wolGeneration++
        _uiState.update { it.copy(wol = WolWakeUiState()) }
    }

    fun startWolWakeWithProgress(profile: DeviceProfileModel, rawMac: String) {
        val candidateMac = rawMac.trim().ifEmpty {
            profile.mac.ifEmpty { state.statusesMap[profile.id]?.optString("mac", "") ?: "" }
        }
        val hexOnly = candidateMac.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        if (hexOnly.length != 12) {
            _uiState.update {
                it.copy(
                    wol = WolWakeUiState(
                        profileId = profile.id,
                        polling = false,
                        succeeded = false,
                        elapsedSec = 0,
                        statusText = tr("errInvalidMac"),
                        diagnosticText = tr("wolDiagNoMac")
                    )
                )
            }
            setBanner(tr("errInvalidMac"), "danger")
            return
        }

        val gen = ++wolGeneration
        _uiState.update {
            it.copy(
                wol = WolWakeUiState(
                    profileId = profile.id,
                    polling = true,
                    succeeded = false,
                    elapsedSec = 0,
                    statusText = tr("wolPollingProgress"),
                    diagnosticText = ""
                )
            )
        }

        val poller = Thread({
            try {
                discoveryRepo.sendMagicPacket(candidateMac, profile.host, state.langCode)
            } catch (_: Exception) {}
            try {
                getOrCreateApiClient(profile).call(JSONObject().put("action", "wol.wake").put("mac", candidateMac))
            } catch (_: Exception) {}

            uiHandler.post {
                if (wolGeneration == gen) {
                    setBanner(tr("wolSentPrefix"), "success")
                    addHistory(profile, "Wake-on-LAN", true)
                }
            }

            val totalWaitSec = 24
            val startMs = System.currentTimeMillis()
            var woke = false
            while (wolGeneration == gen) {
                val elapsed = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                uiHandler.post {
                    if (wolGeneration == gen) {
                        _uiState.update { it.copy(wol = it.wol.copy(elapsedSec = elapsed.coerceIn(0, totalWaitSec))) }
                    }
                }
                if (elapsed >= totalWaitSec) break
                try {
                    if (getOrCreateApiClient(profile).pingHealth(1200)) {
                        woke = true
                        break
                    }
                } catch (_: Exception) {}
                try { Thread.sleep(1500L) } catch (_: InterruptedException) { break }
            }

            uiHandler.post {
                if (wolGeneration != gen) return@post
                if (woke) {
                    _uiState.update {
                        it.copy(
                            wol = it.wol.copy(
                                polling = false,
                                succeeded = true,
                                statusText = tr("wolAwakeSuccess"),
                                diagnosticText = ""
                            )
                        )
                    }
                    setBanner(tr("wolAwakeSuccess"), "success")
                    refreshDeviceStatus(profile)
                } else {
                    _uiState.update {
                        it.copy(
                            wol = it.wol.copy(
                                polling = false,
                                succeeded = false,
                                statusText = tr("wolTimeoutTitle"),
                                diagnosticText = tr("wolDiagTimeout")
                            )
                        )
                    }
                    setBanner(tr("wolTimeoutTitle"), "warn")
                }
            }
        }, "pcpr-wol-poller")
        poller.isDaemon = true
        poller.start()
    }

    fun cancelActiveTransfer() {
        transferCancelFlag.set(true)
        val conn = transferConnHolder.getAndSet(null)
        if (conn != null) {
            Thread {
                try { conn.disconnect() } catch (_: Exception) {}
            }.start()
        }
    }

    fun uploadFileFromUri(uri: Uri) {
        val app = getApplication<Application>()
        val device = pickerDevice ?: return
        var displayName = "upload"
        var fileSize = -1L
        try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor: Cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) displayName = cursor.getString(nameIdx)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) fileSize = cursor.getLong(sizeIdx)
                }
            }
        } catch (_: Exception) {}

        val finalName = displayName
        val knownSize = fileSize
        transferCancelFlag.set(false)
        _uiState.update {
            it.copy(
                transfer = TransferUiState(
                    active = true,
                    title = "↑ $finalName",
                    bytes = 0L,
                    total = knownSize
                )
            )
        }
        setBanner(tr("sending"), "warn")

        val uploadThread = Thread({
            var err: String? = null
            var tofuErr: RemoteClient.UntrustedCertificateException? = null
            try {
                val client = getOrCreateApiClient(device)
                var lastUiTick = 0L
                try {
                    val inStream = app.contentResolver.openInputStream(uri) ?: throw Exception("fileUnavailable")
                    client.uploadFileStream(
                        finalName,
                        inStream,
                        knownSize,
                        transferCancelFlag,
                        transferConnHolder
                    ) { sent, total ->
                        val now = System.currentTimeMillis()
                        if (now - lastUiTick >= 60L || (total > 0 && sent >= total)) {
                            lastUiTick = now
                            uiHandler.post {
                                _uiState.update { it.copy(transfer = it.transfer.copy(bytes = sent, total = total)) }
                            }
                        }
                    }
                } catch (unsupported: Exception) {
                    if (unsupported.message == "streamUnsupported") {
                        if (knownSize > RemoteClient.FILE_LIMIT) throw Exception("fileLimit")
                        val bytes = RemoteClient.readLimited(app.contentResolver.openInputStream(uri), RemoteClient.FILE_LIMIT)
                        val payload = JSONObject()
                            .put("action", "files.put")
                            .put("name", finalName)
                            .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                        client.call(payload)
                    } else {
                        throw unsupported
                    }
                }
            } catch (tofu: RemoteClient.UntrustedCertificateException) {
                tofuErr = tofu
                err = tofu.message ?: "tofuTitle"
            } catch (e: Exception) {
                err = e.message ?: "Error"
            }
            val finalErr = err
            val finalTofu = tofuErr
            uiHandler.post {
                _uiState.update { cur ->
                    cur.copy(
                        transfer = cur.transfer.copy(active = false),
                        pendingTofu = if (finalTofu != null) {
                            TofuPromptState(
                                profileId = device.id,
                                host = device.endpoint,
                                sha256 = finalTofu.sha256,
                                subject = finalTofu.subject,
                                pinMismatch = finalTofu.pinMismatch
                            )
                        } else cur.pendingTofu
                    )
                }
                if (finalErr == "transferCancelled") {
                    setBanner(tr("transferCancelled"), "warn")
                } else {
                    addHistory(device, tr("sendFile"), finalErr == null)
                    if (finalErr == null) {
                        setBanner(tr("done"), "success")
                        refreshSharedFiles(device)
                    } else {
                        setBanner(tr("errorPrefix") + tr(finalErr), "danger")
                    }
                }
            }
        }, "pcpr-file-upload")
        uploadThread.isDaemon = true
        uploadThread.start()
    }

    fun downloadFileToUri(uri: Uri) {
        val app = getApplication<Application>()
        val device = pickerDevice ?: return
        val fileName = pendingDownloadName ?: return
        pendingDownloadName = null
        transferCancelFlag.set(false)
        _uiState.update {
            it.copy(
                transfer = TransferUiState(
                    active = true,
                    title = "↓ $fileName",
                    bytes = 0L,
                    total = -1L
                )
            )
        }
        setBanner(tr("sending"), "warn")

        val downloadThread = Thread({
            var err: String? = null
            var tofuErr: RemoteClient.UntrustedCertificateException? = null
            try {
                val client = getOrCreateApiClient(device)
                var lastUiTick = 0L
                try {
                    app.contentResolver.openOutputStream(uri, "wt")?.use { out: OutputStream ->
                        client.downloadFileStream(
                            fileName,
                            out,
                            transferCancelFlag,
                            transferConnHolder
                        ) { received, total ->
                            val now = System.currentTimeMillis()
                            if (now - lastUiTick >= 60L || (total > 0 && received >= total)) {
                                lastUiTick = now
                                uiHandler.post {
                                    _uiState.update { it.copy(transfer = it.transfer.copy(bytes = received, total = total)) }
                                }
                            }
                        }
                    } ?: throw Exception("fileUnavailable")
                } catch (unsupported: Exception) {
                    if (unsupported.message == "streamUnsupported") {
                        val resp = client.call(JSONObject().put("action", "files.get").put("name", fileName))
                        val bytes = Base64.decode(resp.getString("data"), Base64.DEFAULT)
                        app.contentResolver.openOutputStream(uri, "wt")?.use { out: OutputStream ->
                            out.write(bytes)
                        } ?: throw Exception("fileUnavailable")
                    } else {
                        throw unsupported
                    }
                }
            } catch (tofu: RemoteClient.UntrustedCertificateException) {
                tofuErr = tofu
                err = tofu.message ?: "tofuTitle"
            } catch (e: Exception) {
                err = e.message ?: "Error"
            }
            val finalErr = err
            val finalTofu = tofuErr
            uiHandler.post {
                _uiState.update { cur ->
                    cur.copy(
                        transfer = cur.transfer.copy(active = false),
                        pendingTofu = if (finalTofu != null) {
                            TofuPromptState(
                                profileId = device.id,
                                host = device.endpoint,
                                sha256 = finalTofu.sha256,
                                subject = finalTofu.subject,
                                pinMismatch = finalTofu.pinMismatch
                            )
                        } else cur.pendingTofu
                    )
                }
                if (finalErr == "transferCancelled") {
                    try { app.contentResolver.delete(uri, null, null) } catch (_: Exception) {}
                    setBanner(tr("transferCancelled"), "warn")
                } else {
                    addHistory(device, tr("download"), finalErr == null)
                    if (finalErr == null) setBanner(tr("done"), "success")
                    else setBanner(tr("errorPrefix") + tr(finalErr), "danger")
                }
            }
        }, "pcpr-file-download")
        downloadThread.isDaemon = true
        downloadThread.start()
    }

    fun importCodeOrUri(
        rawInput: String,
        hostOverride: String = "",
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        val app = getApplication<Application>()
        val raw = rawInput.trim()
        val parsedEnroll = UnlockCrypto.parseEnrollCode(raw)
        if (parsedEnroll != null) {
            var targetProfile = state.activeProfile
            var effectiveHost = hostOverride.trim().ifEmpty { parsedEnroll.host }
            var effectivePort = parsedEnroll.port.ifBlank { "8765" }
            if (!effectiveHost.startsWith("http://") && !effectiveHost.startsWith("https://") && effectiveHost.contains(":")) {
                val hPart = effectiveHost.substringBeforeLast(":").trim()
                val pPart = effectiveHost.substringAfterLast(":").trim()
                if (hPart.isNotEmpty() && pPart.all { it.isDigit() }) {
                    effectiveHost = hPart
                    effectivePort = pPart
                }
            }
            if (effectiveHost.isNotEmpty() && parsedEnroll.pin.isNotEmpty()) {
                val curList = state.profiles
                val exactIdx = curList.indexOfFirst {
                    it.host.equals(effectiveHost, ignoreCase = true) && it.port == effectivePort
                }
                val samePinIdx = curList.indexOfFirst {
                    it.pin == parsedEnroll.pin && (
                        it.name.equals(parsedEnroll.pcName, ignoreCase = true) ||
                            it.host.startsWith("172.")
                        )
                }
                if (exactIdx >= 0) {
                    val updated = curList.toMutableList()
                    val nextFp = parsedEnroll.tlsFingerprint.ifEmpty { updated[exactIdx].tlsFingerprint }
                    updated[exactIdx] = updated[exactIdx].copy(pin = parsedEnroll.pin, tlsFingerprint = nextFp, deviceToken = "")
                    clients.remove(updated[exactIdx].id)
                    updateProfiles(updated, exactIdx)
                    targetProfile = updated[exactIdx]
                } else if (samePinIdx >= 0) {
                    val updated = curList.toMutableList()
                    val patched = updated[samePinIdx].copy(
                        name = parsedEnroll.pcName.ifBlank { updated[samePinIdx].name },
                        host = effectiveHost,
                        port = effectivePort,
                        pin = parsedEnroll.pin,
                        tlsFingerprint = parsedEnroll.tlsFingerprint.ifEmpty { updated[samePinIdx].tlsFingerprint },
                        deviceToken = ""
                    )
                    updated[samePinIdx] = patched
                    clients.remove(patched.id)
                    updateProfiles(updated, samePinIdx)
                    targetProfile = patched
                } else {
                    val created = DeviceProfileModel(
                        name = parsedEnroll.pcName.ifBlank { tr("defaultProfileName") },
                        host = effectiveHost,
                        port = effectivePort,
                        pin = parsedEnroll.pin,
                        tlsFingerprint = parsedEnroll.tlsFingerprint
                    )
                    val nextList = curList + created
                    updateProfiles(nextList, nextList.size - 1)
                    targetProfile = created
                }
            }
            if (targetProfile == null) {
                val msg = tr("missingHost")
                setBanner(msg, "danger")
                onComplete?.invoke(false, msg)
                return
            }
            val finalProfile = targetProfile
            try {
                val (req, commitFn) = UnlockCrypto.buildEnrollmentRequest(app, finalProfile.id, parsedEnroll)
                runRpc(
                    finalProfile,
                    req,
                    historyLabel = tr("unlockBindBtn"),
                    onError = { err -> onComplete?.invoke(false, err) },
                    onSuccess = {
                        commitFn()
                        bumpEnrollmentRefresh()
                        refreshDeviceStatus(finalProfile)
                        onComplete?.invoke(true, tr("unlockEnrolledBadge"))
                    }
                )
            } catch (e: Exception) {
                val msg = e.message ?: tr("importProfileError")
                setBanner(msg, "danger")
                onComplete?.invoke(false, msg)
            }
            return
        }

        try {
            val item = parseAddProfilePayload(raw, tr("defaultProfileName"))
            val profile = DeviceProfileModel(
                name = item.optString("name", tr("defaultProfileName")).ifBlank { tr("defaultProfileName") },
                host = item.optString("host", "").trim(),
                port = item.optString("port", "8765").ifBlank { "8765" },
                pin = item.optString("pin", ""),
                mac = item.optString("mac", "").trim(),
                tlsFingerprint = RemoteClient.normalizeFingerprint(item.optString("tls_fp", item.optString("fp", ""))),
                e2ePublicKey = item.optString("e2e_pub", "").trim()
            )
            RemoteClient(profile.host, profile.port, profile.pin, profile.tlsFingerprint, state.strictHttpsOnly)
            if (profile.pin.isEmpty()) throw IllegalArgumentException()
            val curList = state.profiles
            val existingIdx = curList.indexOfFirst {
                it.host.equals(profile.host, ignoreCase = true) && it.port == profile.port
            }
            val active: DeviceProfileModel
            if (existingIdx >= 0) {
                val updated = curList.toMutableList()
                val keptMac = profile.mac.ifBlank { updated[existingIdx].mac }
                val keptFp = profile.tlsFingerprint.ifBlank { updated[existingIdx].tlsFingerprint }
                updated[existingIdx] = updated[existingIdx].copy(
                    name = profile.name,
                    pin = profile.pin,
                    mac = keptMac,
                    tlsFingerprint = keptFp,
                    deviceToken = ""
                )
                clients.remove(updated[existingIdx].id)
                updateProfiles(updated, existingIdx)
                active = updated[existingIdx]
            } else {
                val nextList = curList + profile
                updateProfiles(nextList, nextList.size - 1)
                active = profile
            }
            selectTab(0)
            refreshDeviceStatus(active)
            setBanner(tr("importProfileSaved"), "success")
            onComplete?.invoke(true, tr("importProfileSaved"))
        } catch (_: Exception) {
            setBanner(tr("importProfileError"), "danger")
            onComplete?.invoke(false, tr("importProfileError"))
        }
    }

    fun formatDuration(seconds: Long): String {
        val d = seconds / 86400
        val h = (seconds % 86400) / 3600
        val m = (seconds % 3600) / 60
        return when {
            d > 0 -> "$d${tr("unitDay")} $h${tr("unitHour")}"
            h > 0 -> "$h${tr("unitHour")} $m${tr("unitMinShort")}"
            else -> "$m ${tr("unitMinShort")}"
        }
    }

    fun formatSize(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024L * 1024L -> String.format("%.2f %s", bytes / (1024.0 * 1024.0 * 1024.0), tr("unitGb"))
            bytes >= 1024L * 1024L -> String.format("%.1f %s", bytes / (1024.0 * 1024.0), tr("unitMb"))
            bytes >= 1024L -> "${bytes / 1024L} ${tr("unitKb")}"
            else -> "$bytes ${tr("unitByte")}"
        }
    }

    companion object {
        fun parseAddProfilePayload(raw: String, defaultName: String = "My PC"): JSONObject {
            val trimmed = raw.trim()
            if (trimmed.startsWith("{")) return JSONObject(trimmed)
            val jUri = java.net.URI(trimmed)
            val scheme = (jUri.scheme ?: "").lowercase()
            val hostPart = jUri.host ?: ""
            val queryParams = mutableMapOf<String, String>()
            val rawQuery = jUri.rawQuery ?: ""
            if (rawQuery.isNotEmpty()) {
                for (pair in rawQuery.split("&")) {
                    val idx = pair.indexOf('=')
                    if (idx > 0) {
                        val k = java.net.URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                        val v = java.net.URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                        queryParams[k] = v
                    }
                }
            }
            return when {
                scheme == "pcphone" && hostPart == "add" -> {
                    JSONObject()
                        .put("name", queryParams["name"] ?: defaultName)
                        .put("host", queryParams["host"] ?: "")
                        .put("port", queryParams["port"] ?: "8765")
                        .put("pin", queryParams["pin"] ?: "")
                        .put("mac", queryParams["mac"] ?: "")
                        .put("tls_fp", queryParams["tls_fp"] ?: queryParams["fp"] ?: "")
                        .put("e2e_pub", queryParams["e2e_pub"] ?: "")
                }
                (scheme == "http" || scheme == "https") && hostPart.isNotBlank() -> {
                    val rawHost = queryParams["host"] ?: hostPart
                    val portVal = queryParams["port"] ?: (if (jUri.port > 0) jUri.port.toString() else "8765")
                    val normalizedHost = if (scheme == "https" && !rawHost.startsWith("http")) {
                        "https://$rawHost:$portVal"
                    } else {
                        rawHost
                    }
                    JSONObject()
                        .put("name", queryParams["name"] ?: hostPart.ifBlank { defaultName })
                        .put("host", normalizedHost)
                        .put("port", portVal)
                        .put("pin", queryParams["pin"] ?: "")
                        .put("mac", queryParams["mac"] ?: "")
                        .put("tls_fp", queryParams["tls_fp"] ?: "")
                        .put("e2e_pub", queryParams["e2e_pub"] ?: "")
                }
                else -> throw IllegalArgumentException("Unsupported pairing URI")
            }
        }
    }
}
