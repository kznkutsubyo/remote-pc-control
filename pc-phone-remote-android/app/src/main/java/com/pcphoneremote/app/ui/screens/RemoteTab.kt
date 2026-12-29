@file:Suppress("UNUSED_PARAMETER")
package com.pcphoneremote.app.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pcphoneremote.app.R
import com.pcphoneremote.app.RemoteClient
import com.pcphoneremote.app.Translations
import com.pcphoneremote.app.UnlockCrypto
import com.pcphoneremote.app.data.*
import com.pcphoneremote.app.ui.theme.RemoteThemePalette
import com.pcphoneremote.app.ui.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

@Composable
fun TopDevicePillBar(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    active: DeviceProfileModel?,
    statusJson: JSONObject?,
    busy: Boolean,
    onSwitchDevice: () -> Unit,
    onRefresh: () -> Unit,
    onToggleTheme: () -> Unit
) {
    val isOnline = statusJson != null
    val isLocked = statusJson?.optBoolean("locked", false) == true
    val dotColor = when {
        !isOnline -> palette.textSecondary
        isLocked -> palette.warning
        else -> palette.success
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Active PC Pill
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .weight(1f)
                .clickable { onSwitchDevice() }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(
                        when {
                            !isOnline -> R.drawable.ic_monitor
                            isLocked -> R.drawable.ic_action_lock
                            else -> R.drawable.ic_shield
                        }
                    ),
                    contentDescription = null,
                    tint = dotColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = active?.name ?: vm.tr("onboardingTitle"),
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (active == null) vm.tr("notConfigured")
                        else if (!isOnline) vm.tr("notChecked")
                        else if (isLocked) vm.tr("sessionLocked")
                        else vm.tr("online"),
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = palette.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        // Refresh Button (exposes "Обновить" contentDescription for UIAutomator compatibility)
        Surface(
            shape = CircleShape,
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = vm.tr("refresh") }
                .clickable(enabled = active != null && !busy) { onRefresh() }
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (busy) {
                    CircularProgressIndicator(
                        color = palette.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh_cw),
                        contentDescription = vm.tr("refresh"),
                        tint = palette.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Spacer(Modifier.width(8.dp))

        // Quick Theme Toggle Button (exposes "Тема" contentDescription for UIAutomator compatibility)
        Surface(
            shape = CircleShape,
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = vm.tr("themeTitle") }
                .clickable { onToggleTheme() }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(if (palette.isLight) R.drawable.ic_sun else R.drawable.ic_moon),
                    contentDescription = vm.tr("themeTitle"),
                    tint = palette.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun StatusFeedbackStrip(vm: MainViewModel, state: MainUiState, palette: RemoteThemePalette) {
    val textColor = when (state.bannerColorType) {
        "success" -> palette.success
        "warn" -> palette.warning
        "danger" -> palette.danger
        else -> palette.textSecondary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = state.bannerMessage.ifEmpty { vm.tr("idle") },
            color = textColor,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// =========================================================================
// TAB 1: REMOTE DASHBOARD (Пульт)
// =========================================================================

@Composable
fun RemoteDashboardTab(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel?,
    enrollMeta: UnlockCrypto.EnrollmentMeta?,
    onAddDevice: () -> Unit,
    onImportCode: () -> Unit,
    onOpenUnlockSheet: () -> Unit,
    onOpenEnrollModal: () -> Unit,
    onOpenTimerModal: () -> Unit,
    onOpenPowerModal: () -> Unit,
    onOpenAudioMixer: () -> Unit,
    onTogglePhoneMic: (DeviceProfileModel) -> Unit = {}
) {
    if (profile == null) {
        EmptyDeviceOnboardingCard(
                vm = vm,
                palette = palette,
            onAddDevice = onAddDevice,
            onImportCode = onImportCode
        )
        return
    }

    val stateJson = state.statusesMap[profile.id]
    val unlockSnapshot = stateJson?.optJSONObject("unlock")
    val pcReportsEnrolled = unlockSnapshot?.optBoolean("enrolled", false) == true
    val isEnrolled = enrollMeta != null
    val isLocked = stateJson?.optBoolean("locked", false) == true

    val cpuVal = if (stateJson != null && stateJson.has("cpu")) stateJson.optDouble("cpu", 0.0).roundToInt() else null
    val ramVal = if (stateJson != null && stateJson.has("ram")) stateJson.optDouble("ram", 0.0).roundToInt() else null
    val diskVal = if (stateJson != null && stateJson.has("disk")) stateJson.optDouble("disk", 0.0).roundToInt() else null
    val batteryVal = when {
        stateJson == null || !stateJson.has("battery") || stateJson.isNull("battery") -> null
        stateJson.optJSONObject("battery")?.has("percent") == true -> stateJson.optJSONObject("battery")?.optInt("percent", 0)
        stateJson.opt("battery") is Number -> (stateJson.opt("battery") as Number).toInt()
        else -> null
    }
    val uptimeSec = stateJson?.optLong("uptime", 0L) ?: 0L
    val historyItems = vm.getHistory(profile)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "tip_remote") {
            CoachMarkTipBanner(
                    vm = vm,
                    palette = palette,
                tipKey = "remote",
                message = vm.tr("tipRemote"),
                refreshTick = state.tipRefreshTick
            )
        }
        // Pre-setup Warning Card: warns user that Windows login from phone is available after entering PIN/password in Windows configure.bat
        if (!isEnrolled) {
            item(key = "pre_enroll_card") {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = palette.warning.copy(alpha = if (palette.isLight) 0.10f else 0.14f),
                    border = BorderStroke(1.dp, palette.warning.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(R.drawable.ic_log_in),
                                contentDescription = null,
                                tint = palette.warning,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = vm.tr("unlockBannerTitle"),
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = vm.tr("unlockBannerBody"),
                            color = palette.textSecondary,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onOpenEnrollModal,
                                colors = ButtonDefaults.buttonColors(containerColor = palette.warning),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = vm.tr("unlockBindBtn"),
                                    color = Color(0xFF101014),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            OutlinedButton(
                                onClick = onOpenUnlockSheet,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, palette.border),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = vm.tr("remoteLogin"),
                                    color = palette.textPrimary,
                                    fontSize = 12.5.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // Hero Status & Windows Sign-In Card
        item(key = "hero_status_card") {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface1,
            border = BorderStroke(
                1.dp,
                if (isLocked) palette.warning.copy(alpha = 0.55f) else palette.border
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                // Status badges row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val badgeBg = when {
                        stateJson == null -> palette.surface2
                        isLocked -> palette.warning.copy(alpha = 0.16f)
                        else -> palette.success.copy(alpha = 0.16f)
                    }
                    val badgeFg = when {
                        stateJson == null -> palette.textSecondary
                        isLocked -> palette.warning
                        else -> palette.success
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = badgeBg
                    ) {
                        Text(
                            text = when {
                                stateJson == null -> vm.tr("notChecked")
                                isLocked -> vm.tr("badgeLocked")
                                else -> vm.tr("badgeActive")
                            },
                            color = badgeFg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (profile.isHttps) palette.success.copy(alpha = 0.14f) else palette.warning.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = when {
                                profile.tlsFingerprint.isNotEmpty() -> vm.tr("httpsPinnedBadge")
                                profile.isHttps -> vm.tr("httpsTlsBadge")
                                else -> vm.tr("lanHttpBadge")
                            },
                            color = if (profile.isHttps) palette.success else palette.warning,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }

                    if (uptimeSec > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(R.drawable.ic_clock),
                                contentDescription = null,
                                tint = palette.textSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = vm.formatDuration(uptimeSec),
                                color = palette.textSecondary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                // 3 Circular Ring Gauges (CPU %, RAM %, Battery/Disk %)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    CircularMetricGauge(
                                vm = vm,
                                state = state,
                                palette = palette,
                        label = "CPU",
                        percent = cpuVal,
                        ringColor = palette.accent
                    )
                    CircularMetricGauge(
                                vm = vm,
                                state = state,
                                palette = palette,
                        label = vm.tr("memory"),
                        percent = ramVal,
                        ringColor = palette.success
                    )
                    CircularMetricGauge(
                                vm = vm,
                                state = state,
                                palette = palette,
                        label = if (batteryVal != null) vm.tr("battery") else vm.tr("diskC"),
                        percent = batteryVal ?: diskVal,
                        ringColor = palette.accentSecondary
                    )
                }

                Spacer(Modifier.height(18.dp))

                // Primary Windows Sign-In / Unlock CTA Button
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.accent)
                        .clickable { onOpenUnlockSheet() }
                        .padding(vertical = 14.dp, horizontal = 16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_log_in),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = if (isLocked) vm.tr("unlockHeroReady") else vm.tr("unlockHeroCta"),
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (isEnrolled) {
                                    if (enrollMeta!!.requiresPhonePin) {
                                        "${vm.tr("unlockEnrolledBadge")} · ${vm.tr("unlockSubPin")}"
                                    } else {
                                        "${vm.tr("unlockEnrolledBadge")} · ${vm.tr("unlockSubKey")}"
                                    }
                                } else if (pcReportsEnrolled) {
                                    vm.tr("unlockSubPcReady")
                                } else {
                                    vm.tr("unlockSubPrebind")
                                },
                                color = Color.White.copy(alpha = 0.88f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { vm.startArriveHomeFlow(profile, onOpenUnlockSheet) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = vm.tr("arriveHomeBtn"),
                        color = palette.accentSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        }

        // 4 Quick Action Tiles (2x2 Grid)
        item(key = "quick_actions_grid") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = vm.tr("controlsTitle"),
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 2.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QuickActionTile(
                        vm = vm,
                        modifier = Modifier.weight(1f),
                        palette = palette,
                        iconRes = R.drawable.ic_action_lock,
                        iconTint = palette.accent,
                        title = vm.tr("lockTitle"),
                        subtitle = vm.tr("lockSub"),
                        onClick = {
                            vm.runRpc(
                                profile,
                                JSONObject().put("action", "command").put("command", "lock"),
                                historyLabel = vm.tr("lockTitle")
                            ) {
                                vm.refreshDeviceStatus(profile)
                            }
                        }
                    )
                    QuickActionTile(
                        vm = vm,
                        modifier = Modifier.weight(1f),
                        palette = palette,
                        iconRes = R.drawable.ic_action_sleep,
                        iconTint = palette.warning,
                        title = vm.tr("sleepTitle"),
                        subtitle = vm.tr("sleepSub"),
                        onClick = {
                            vm.runRpc(
                                profile,
                                JSONObject().put("action", "command").put("command", "sleep"),
                                historyLabel = vm.tr("sleepTitle")
                            )
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QuickActionTile(
                        vm = vm,
                        modifier = Modifier.weight(1f),
                        palette = palette,
                        iconRes = R.drawable.ic_clock,
                        iconTint = palette.accentSecondary,
                        title = vm.tr("timer"),
                        subtitle = "1–180 ${vm.tr("minutes")}",
                        onClick = onOpenTimerModal
                    )
                    QuickActionTile(
                        vm = vm,
                        modifier = Modifier.weight(1f),
                        palette = palette,
                        iconRes = R.drawable.ic_action_power,
                        iconTint = palette.danger,
                        title = vm.tr("powerTitle"),
                        subtitle = vm.tr("powerSub"),
                        onClick = onOpenPowerModal
                    )
                }
            }
        }

        // Compact Media & Sound Dock
        item(key = "media_dock_card") {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = vm.tr("media"),
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onOpenAudioMixer) {
                        Icon(
                            painter = painterResource(R.drawable.ic_headphones),
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = vm.tr("audioMixerBtn"),
                            color = palette.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MediaIconButton(
                        vm = vm,
                        modifier = Modifier.weight(1f),
                        palette = palette,
                        iconRes = R.drawable.ic_skip_back,
                        label = vm.tr("previous"),
                        highlight = false
                    ) {
                        vm.runRpc(profile, JSONObject().put("action", "media").put("key", "previous"), vm.tr("previous"))
                    }
                    MediaIconButton(
                        vm = vm,
                        modifier = Modifier.weight(1.25f),
                        palette = palette,
                        iconRes = R.drawable.ic_circle_play,
                        label = vm.tr("play_pause"),
                        highlight = true
                    ) {
                        vm.runRpc(profile, JSONObject().put("action", "media").put("key", "play_pause"), vm.tr("play_pause"))
                    }
                    MediaIconButton(
                        vm = vm,
                        modifier = Modifier.weight(1f),
                        palette = palette,
                        iconRes = R.drawable.ic_skip_forward,
                        label = vm.tr("next"),
                        highlight = false
                    ) {
                        vm.runRpc(profile, JSONObject().put("action", "media").put("key", "next"), vm.tr("next"))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MediaIconButton(
                        vm = vm,
                        modifier = Modifier.weight(1f),
                        palette = palette,
                        iconRes = R.drawable.ic_volume_1,
                        label = vm.tr("volume_down"),
                        highlight = false
                    ) {
                        vm.runRpc(profile, JSONObject().put("action", "media").put("key", "volume_down"), vm.tr("volume_down"))
                    }
                    MediaIconButton(
                        vm = vm,
                        modifier = Modifier.weight(1.25f),
                        palette = palette,
                        iconRes = R.drawable.ic_action_mute,
                        label = vm.tr("mute"),
                        highlight = false
                    ) {
                        vm.runRpc(profile, JSONObject().put("action", "media").put("key", "mute"), vm.tr("mute"))
                    }
                    MediaIconButton(
                        vm = vm,
                        modifier = Modifier.weight(1f),
                        palette = palette,
                        iconRes = R.drawable.ic_volume_2,
                        label = vm.tr("volume_up"),
                        highlight = false
                    ) {
                        vm.runRpc(profile, JSONObject().put("action", "media").put("key", "volume_up"), vm.tr("volume_up"))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { vm.togglePcAudioStream(profile) },
                        colors = ButtonDefaults.buttonColors(containerColor = if (state.pcAudioStreaming) palette.accent else palette.surface2),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp)
                    ) {
                        Text(
                            text = vm.tr("pcAudioBtn"),
                            color = if (state.pcAudioStreaming) Color.White else palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    Button(
                        onClick = { onTogglePhoneMic(profile) },
                        colors = ButtonDefaults.buttonColors(containerColor = if (state.phoneMicStreaming) palette.danger else palette.surface2),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 44.dp)
                    ) {
                        Text(
                            text = vm.tr("phoneMicBtn"),
                            color = if (state.phoneMicStreaming) Color.White else palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        }

        // Display & Brightness Card
        item(key = "display_brightness_card") {
        val brightEntry = state.brightnessMap[profile.id]
        val brightSupported = brightEntry?.first == true
        var sliderBright by remember(profile.id, brightEntry?.second) {
            mutableFloatStateOf((brightEntry?.second ?: 80).toFloat())
        }
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = vm.tr("displayCardTitle"),
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (brightSupported) {
                        Text(
                            text = "${sliderBright.roundToInt()}%",
                            color = palette.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                if (brightSupported) {
                    Slider(
                        value = sliderBright,
                        onValueChange = { sliderBright = it },
                        valueRange = 0f..100f,
                        onValueChangeFinished = {
                            val pct = sliderBright.roundToInt()
                            vm.setLocalBrightness(profile.id, true, pct)
                            vm.runRpc(
                                profile,
                                JSONObject().put("action", "display.brightness").put("brightness", pct),
                                historyLabel = "${vm.tr("displayCardTitle")} $pct%"
                            )
                        }
                    )
                } else {
                    Spacer(Modifier.height(10.dp))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "primary" to vm.tr("monPrimary"),
                        "duplicate" to vm.tr("monDuplicate"),
                        "extend" to vm.tr("monExtend"),
                        "second_only" to vm.tr("monSecond")
                    ).forEach { (profId, lbl) ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                vm.runRpc(
                                    profile,
                                    JSONObject().put("action", "display.set_profile").put("profile", profId),
                                    historyLabel = lbl,
                                    allowConcurrent = true
                                )
                            },
                            label = { Text(lbl, fontSize = 11.5.sp) }
                        )
                    }
                    FilterChip(
                        selected = state.nightLightOn,
                        onClick = { vm.toggleNightLight(profile) },
                        label = { Text(vm.tr("nightLight"), fontSize = 11.5.sp) }
                    )
                }
                OutlinedButton(
                    onClick = {
                        vm.runRpc(profile, JSONObject().put("action", "display.off"), historyLabel = vm.tr("screenOffBtn"))
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_screen_off),
                        contentDescription = null,
                        tint = palette.warning,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = vm.tr("screenOffBtn"),
                        color = palette.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        }

        // Recent Activity History
        if (historyItems.isNotEmpty()) {
            item(key = "recent_history_card") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.surface1,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = vm.tr("recent"),
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(8.dp))
                    historyItems.take(4).forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(if (item.ok) R.drawable.ic_check else R.drawable.ic_clock),
                                contentDescription = null,
                                tint = if (item.ok) palette.success else palette.danger,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = item.label,
                                color = palette.textPrimary,
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(item.time)),
                                color = palette.textSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
fun CircularMetricGauge(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    label: String,
    percent: Int?,
    ringColor: Color,
    size: Dp = 84.dp
) {
    val targetSweep = ((percent ?: 0).coerceIn(0, 100) / 100f) * 360f
    val animatedSweep by animateFloatAsState(
        targetValue = targetSweep,
        animationSpec = tween(durationMillis = if (state.reduceMotion) 0 else 500),
        label = label
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(size)
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                val strokeWidth = 7.dp.toPx()
                drawArc(
                    color = palette.surface2,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
                if (percent != null && animatedSweep > 0f) {
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = animatedSweep,
                        useCenter = false,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }
            }
            Text(
                text = if (percent != null) "$percent%" else "--",
                color = palette.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            color = palette.textSecondary,
            fontSize = 11.5.sp
        )
    }
}

@Composable
private fun QuickActionTile(
    vm: MainViewModel,
    modifier: Modifier = Modifier,
    palette: RemoteThemePalette,
    iconRes: Int,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = palette.surface1,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier
            .semantics { contentDescription = title }
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = title,
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun MediaIconButton(
    vm: MainViewModel,
    modifier: Modifier = Modifier,
    palette: RemoteThemePalette,
    iconRes: Int,
    label: String,
    highlight: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (highlight) palette.accent.copy(alpha = 0.18f) else palette.surface2,
        border = BorderStroke(1.dp, if (highlight) palette.accent.copy(alpha = 0.45f) else palette.border),
        modifier = modifier
            .height(48.dp)
            .semantics { contentDescription = label }
            .clickable { onClick() }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label,
                tint = if (highlight) palette.accent else palette.textPrimary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

// =========================================================================
// TAB 2: STUDIO PRO (Тачпад, Сценарии, Stream Deck, Wake-on-LAN, Процессы)
// =========================================================================

@Composable
fun BottomGlassNavigation(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit
) {
    val tabs = listOf(
        Triple(0, R.drawable.ic_remote_tab, vm.tr("tabRemote")),
        Triple(1, R.drawable.ic_devices_tab, vm.tr("tabStudio")),
        Triple(2, R.drawable.ic_arrow_down_up, vm.tr("exchange")),
        Triple(3, R.drawable.ic_settings_tab, vm.tr("tabSettings"))
    )

    Surface(
        color = palette.surface1,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { (index, iconRes, label) ->
                val selected = selectedTab == index
                val itemColor = if (selected) palette.accent else palette.textSecondary
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) palette.accent.copy(alpha = 0.12f) else Color.Transparent)
                        .semantics { contentDescription = label }
                        .clickable { onSelectTab(index) }
                        .padding(vertical = 6.dp)
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = label,
                        tint = itemColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = label,
                        color = itemColor,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

// =========================================================================
// WINDOWS SIGN-IN / UNLOCK MODAL & ENROLLMENT MODAL
// =========================================================================

@Composable
fun WindowsUnlockSheetModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel,
    enrollMeta: UnlockCrypto.EnrollmentMeta?,
    statusJson: JSONObject?,
    onOpenEnroll: () -> Unit,
    onOpenRdp: () -> Unit,
    onDismiss: () -> Unit
) {
        val ctx = LocalContext.current
    val isLinuxSession = statusJson?.optJSONObject("unlock")?.optString("vault_mode", "") == "linux_logind"
    val hasSplitKeyVault = enrollMeta?.hasSplitKey == true
    val requiresPhonePin = enrollMeta?.requiresPhonePin == true
    var useManualPassword by remember(hasSplitKeyVault) { mutableStateOf(!hasSplitKeyVault) }
    var phonePinInput by remember { mutableStateOf("") }
    var showPhonePin by remember { mutableStateOf(false) }
    var passwordInput by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var stepState by remember { mutableIntStateOf(0) } // 0=idle, 1=challenge, 2=encrypt, 3=submit, 4=done
    var errorMsg by remember { mutableStateOf("") }
    var successMsg by remember { mutableStateOf("") }

    fun executeLinuxUnlockFlow() {
        errorMsg = ""
        successMsg = ""
        stepState = 1
        vm.worker.execute {
            try {
                val client = vm.getOrCreateClient(profile)
                val resp = client.call(JSONObject().put("action", "unlock.linux"))
                vm.uiHandler.post {
                    stepState = 4
                    successMsg = resp.optString("message", "").ifEmpty { vm.tr("unlockSuccess") }
                    vm.addHistory(profile, vm.tr("remoteLogin"), true)
                    vm.refreshDeviceStatus(profile)
                }
            } catch (e: Exception) {
                vm.uiHandler.post {
                    stepState = 0
                    errorMsg = e.message?.ifEmpty { null } ?: vm.tr("errUnlockFailed")
                    vm.addHistory(profile, vm.tr("remoteLogin"), false)
                }
            }
        }
    }

    fun executeUnlockFlow() {
        if (enrollMeta == null) {
            errorMsg = vm.tr("errEnrollFirst")
            return
        }
        if (useManualPassword && passwordInput.isEmpty()) {
            errorMsg = vm.tr("errEnterWinPassword")
            return
        }
        if (!useManualPassword && requiresPhonePin) {
            if (phonePinInput.isEmpty()) {
                errorMsg = vm.tr("errEnterPhonePin")
                return
            }
            if (!UnlockCrypto.checkPhonePinLocally(ctx, profile.id, phonePinInput.toCharArray())) {
                errorMsg = vm.tr("errWrongPhonePin")
                return
            }
        }
        errorMsg = ""
        successMsg = ""
        stepState = 1

        val proceedToUnlock = {
            val capturedPw = if (useManualPassword) passwordInput.toCharArray() else null
            val capturedPin = if (!useManualPassword && requiresPhonePin) phonePinInput.toCharArray() else null
            vm.worker.execute {
                try {
                    val client = vm.getOrCreateClient(profile)
                    val challenge = client.call(JSONObject().put("action", "unlock.challenge"))
                    vm.uiHandler.post { stepState = 2 }

                    val submitPayload = UnlockCrypto.buildUnlockSubmitRequest(
                        context = ctx,
                        profileId = profile.id,
                        challenge = challenge,
                        passwordChars = capturedPw,
                        phonePinChars = capturedPin
                    )
                    vm.uiHandler.post {
                        passwordInput = ""
                        phonePinInput = ""
                        stepState = 3
                    }

                    val submitResp = client.call(submitPayload)
                    vm.uiHandler.post {
                        stepState = 4
                        val alreadyUnlocked = submitResp.optBoolean("already_unlocked", false) ||
                            submitResp.optString("message", "").contains("уже разблокирована")
                        val providerInstalled = submitResp.optBoolean("provider_installed", true) &&
                            !submitResp.optString("message", "").contains("Установить модуль")
                        successMsg = when {
                            alreadyUnlocked && providerInstalled -> vm.tr("unlockAlreadyUnlocked")
                            alreadyUnlocked -> vm.tr("unlockVerifiedNeedProvider")
                            else -> vm.tr("unlockSuccess")
                        }
                        vm.addHistory(profile, vm.tr("remoteLogin"), true)
                        vm.refreshDeviceStatus(profile)
                    }
                } catch (e: Exception) {
                    vm.uiHandler.post {
                        stepState = 0
                        val rawErr = e.message ?: ""
                        val translated = vm.tr(rawErr)
                        errorMsg = when {
                            rawErr.contains("Модуль экрана блокировки") -> vm.tr("errProviderNotInstalled")
                            rawErr.contains("Windows lock screen provider did not respond") -> vm.tr("errProviderTimeout")
                            rawErr == "loginFailed" -> vm.tr("loginFailed")
                            rawErr == "rateLimited" -> vm.tr("rateLimited")
                            rawErr == "updateServer" -> vm.tr("updateServer")
                            translated.isNotEmpty() && translated != rawErr -> translated
                            rawErr.isNotEmpty() -> rawErr
                            else -> vm.tr("errUnlockFailed")
                        }
                        vm.addHistory(profile, vm.tr("remoteLogin"), false)
                    }
                }
            }
        }

        if (!useManualPassword && !requiresPhonePin) {
            UnlockCrypto.confirmUserPresence(
                activity = (ctx as Activity),
                title = vm.tr("unlockSheetTitle"),
                subtitle = "${vm.tr("biometricConfirmSub")} ${profile.name}",
                cancelLabel = vm.tr("cancel"),
                onVerified = { proceedToUnlock() },
                onCancelled = { reason ->
                    stepState = 0
                    errorMsg = reason
                }
            )
        } else {
            proceedToUnlock()
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_log_in),
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = vm.tr("unlockSheetTitle"),
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = profile.name,
                            color = palette.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }

                // Mandatory Pre-Setup Warning Notice (Windows only)
                if (!isLinuxSession) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.warning.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, palette.warning.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = vm.tr("unlockSheetWarning"),
                            color = palette.textPrimary,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                if (isLinuxSession) {
                    if (errorMsg.isNotEmpty()) {
                        Text(text = errorMsg, color = palette.danger, fontSize = 12.sp)
                    }
                    if (successMsg.isNotEmpty()) {
                        Text(text = "✓ $successMsg", color = palette.success, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { executeLinuxUnlockFlow() },
                        enabled = stepState == 0 || stepState == 4,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = vm.tr("linuxSignInCta"),
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                } else if (enrollMeta == null) {
                    Button(
                        onClick = onOpenEnroll,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.warning),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = vm.tr("unlockBindBtn"),
                            color = Color(0xFF101014),
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    // Mode Selector: Phone PIN / Split-Key + Biometrics vs Manual E2E Windows Password entry
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surface2)
                            .padding(4.dp)
                    ) {
                        if (hasSplitKeyVault) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (!useManualPassword) palette.accent else Color.Transparent)
                                    .clickable { useManualPassword = false }
                            ) {
                                Text(
                                    text = if (requiresPhonePin) vm.tr("unlockTabPin") else vm.tr("unlockTabBio"),
                                    color = if (!useManualPassword) Color.White else palette.textPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (useManualPassword) palette.accent else Color.Transparent)
                                .clickable { useManualPassword = true }
                        ) {
                            Text(
                                text = vm.tr("unlockTabPassword"),
                                color = if (useManualPassword) Color.White else palette.textPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    AnimatedVisibility(visible = !useManualPassword && requiresPhonePin) {
                        OutlinedTextField(
                            value = phonePinInput,
                            onValueChange = { phonePinInput = it },
                            label = { Text(vm.tr("phonePinLabel")) },
                            placeholder = { Text(vm.tr("phonePinPlaceholder")) },
                            singleLine = true,
                            visualTransformation = if (showPhonePin) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                TextButton(onClick = { showPhonePin = !showPhonePin }) {
                                    Text(if (showPhonePin) vm.tr("hide") else vm.tr("show"), fontSize = 11.sp)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    AnimatedVisibility(visible = useManualPassword) {
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text(vm.tr("winAccountPasswordLabel")) },
                            placeholder = { Text(vm.tr("winAccountPasswordPlaceholder")) },
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                TextButton(onClick = { showPassword = !showPassword }) {
                                    Text(if (showPassword) vm.tr("hide") else vm.tr("show"), fontSize = 11.sp)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // 3-Step Cryptographic Progress Stepper
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.surface2
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StepRow(palette, vm.tr("unlockStep1"), active = stepState == 1, done = stepState > 1)
                            StepRow(palette, vm.tr("unlockStep2"), active = stepState == 2, done = stepState > 2)
                            StepRow(palette, vm.tr("unlockStep3"), active = stepState == 3, done = stepState > 3)
                        }
                    }

                    if (errorMsg.isNotEmpty()) {
                        Text(text = errorMsg, color = palette.danger, fontSize = 12.sp)
                    }
                    if (successMsg.isNotEmpty()) {
                        Text(text = "✓ $successMsg", color = palette.success, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }

                    Button(
                        onClick = { executeUnlockFlow() },
                        enabled = stepState == 0 || stepState == 4,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = vm.tr("unlockActionBtn"),
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                }

                // Secondary RDP Client handoff
                OutlinedButton(
                    onClick = onOpenRdp,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = vm.tr("unlockRdpFallback"), color = palette.textPrimary, fontSize = 12.5.sp)
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(text = vm.tr("cancel"), color = palette.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun StepRow(palette: RemoteThemePalette, label: String, active: Boolean, done: Boolean) {
    val color = when {
        done -> palette.success
        active -> palette.accent
        else -> palette.textSecondary
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = when {
                done -> "✓"
                active -> "◉"
                else -> "○"
            },
            color = color,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            color = color,
            fontSize = 11.5.sp,
            fontWeight = if (active || done) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
fun EnrollWindowsUnlockModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel?,
    initialCode: String,
    onDismiss: () -> Unit
) {
    var codeInput by remember(initialCode) { mutableStateOf(initialCode) }
    val parsedPreview = remember(codeInput) { UnlockCrypto.parseEnrollCode(codeInput) }
    var hostOverride by remember { mutableStateOf("") }
    LaunchedEffect(parsedPreview?.host) {
        val h = parsedPreview?.host.orEmpty()
        if (h.isNotEmpty()) {
            hostOverride = if (h.startsWith("172.") && profile != null && profile.host.isNotEmpty() && !profile.host.startsWith("172.")) {
                profile.host
            } else {
                h
            }
        }
    }
    var statusError by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                Text(
                    text = vm.tr("unlockBindBtn"),
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = vm.tr("enrollInstructions"),
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp
                )
                Button(
                    onClick = {
                        vm.launchQrScanner { scanned ->
                            codeInput = scanned
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_qr_scan),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = vm.tr("scanQrCameraBtn"),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                var showEnrollHost by remember { mutableStateOf(false) }
                OutlinedTextField(
                    value = codeInput,
                    onValueChange = { codeInput = it },
                    placeholder = { Text(vm.tr("importPlaceholder")) },
                    minLines = 3,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                if (parsedPreview != null) {
                    OutlinedTextField(
                        value = hostOverride,
                        onValueChange = { hostOverride = it },
                        label = { Text(vm.tr("hostLabel")) },
                        placeholder = { Text(vm.tr("hostHint")) },
                        singleLine = true,
                        visualTransformation = if (showEnrollHost) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showEnrollHost = !showEnrollHost }) {
                                Text(if (showEnrollHost) vm.tr("hide") else vm.tr("show"), fontSize = 11.sp)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (hostOverride.startsWith("172.")) {
                        Text(
                            text = vm.tr("enrollSubnetWarning"),
                            color = palette.warning,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
                if (statusError.isNotEmpty()) {
                    Text(text = statusError, color = palette.danger, fontSize = 12.sp)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(text = vm.tr("cancel"), color = palette.textSecondary)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            vm.importCodeOrUri(codeInput, hostOverride) { ok, msg ->
                                if (ok) onDismiss()
                                else statusError = msg
                            }
                        },
                        enabled = !state.busy,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(text = vm.tr("pairActionBtn"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

// =========================================================================
// TIMER MODAL & POWER HOLD-TO-CONFIRM MODAL
// =========================================================================

@Composable
fun TimerSheetModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel,
    onDismiss: () -> Unit
) {
    var minutes by remember { mutableFloatStateOf(30f) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = vm.tr("timer"),
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${minutes.roundToInt()} ${vm.tr("minutes")}",
                    color = palette.warning,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Slider(
                    value = minutes,
                    onValueChange = { minutes = it },
                    valueRange = 1f..180f
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(15, 30, 60, 120).forEach { preset ->
                        SmallDeckChip(Modifier.weight(1f), palette, "$preset ${vm.tr("minutes")}") {
                            minutes = preset.toFloat()
                        }
                    }
                }
                Text(
                    text = vm.tr("timerWarning"),
                    color = palette.textSecondary,
                    fontSize = 11.5.sp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    OutlinedButton(
                        onClick = {
                            vm.runRpc(profile, JSONObject().put("action", "timer.cancel"), vm.tr("cancelTimer"))
                            onDismiss()
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(text = vm.tr("cancelTimer"), color = palette.danger, fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            vm.runRpc(
                                profile,
                                JSONObject().put("action", "timer.set").put("minutes", minutes.roundToInt()),
                                vm.tr("timer")
                            )
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(text = vm.tr("schedule"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun PowerHoldSheetModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = vm.tr("powerTitle"),
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = vm.tr("holdHint"),
                    color = palette.textSecondary,
                    fontSize = 12.sp
                )

                HoldToConfirmPowerButton(
                        vm = vm,
                        palette = palette,
                    title = vm.tr("restartTitle"),
                    subtitle = vm.tr("restartSub"),
                    barColor = palette.warning
                ) {
                    vm.runRpc(
                        profile,
                        JSONObject().put("action", "command").put("command", "restart"),
                        historyLabel = vm.tr("restartTitle")
                    )
                    onDismiss()
                }

                HoldToConfirmPowerButton(
                        vm = vm,
                        palette = palette,
                    title = vm.tr("shutdownTitle"),
                    subtitle = vm.tr("shutdownSub"),
                    barColor = palette.danger
                ) {
                    vm.runRpc(
                        profile,
                        JSONObject().put("action", "command").put("command", "shutdown"),
                        historyLabel = vm.tr("shutdownTitle")
                    )
                    onDismiss()
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(text = vm.tr("cancel"), color = palette.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun HoldToConfirmPowerButton(
    vm: MainViewModel,
    palette: RemoteThemePalette,
    title: String,
    subtitle: String,
    barColor: Color,
    onConfirmed: () -> Unit
) {
    var holding by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(holding) {
        if (holding) {
            val start = System.currentTimeMillis()
            while (holding) {
                val elapsed = System.currentTimeMillis() - start
                progress = (elapsed / 1200f).coerceIn(0f, 1f)
                if (progress >= 1f) {
                    holding = false
                    progress = 0f
                    onConfirmed()
                    break
                }
                delay(16L)
            }
        } else {
            progress = 0f
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface2)
            .border(1.dp, barColor.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        holding = true
                        tryAwaitRelease()
                        holding = false
                    }
                )
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress)
                .background(barColor.copy(alpha = 0.35f))
        )
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = 11.sp
                )
            }
            Text(
                text = if (holding) "${(progress * 100).roundToInt()}%" else vm.tr("holdBadge"),
                color = barColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

// =========================================================================
// ONBOARDING, DEVICE EDITOR, IMPORT & RDP MODALS
// =========================================================================

@Composable
fun RdpConfigModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel,
    initialRdp: JSONObject,
    onDismiss: () -> Unit
) {
    var rdpHost by remember { mutableStateOf(initialRdp.optString("host", profile.host)) }
    var rdpPort by remember { mutableStateOf(initialRdp.optString("port", "3389")) }
    var rdpUser by remember { mutableStateOf(initialRdp.optString("username", "")) }
    var rdpGateway by remember { mutableStateOf(initialRdp.optString("gateway", "")) }
    var showRdpSensitive by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "RDP (${profile.name})",
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = vm.tr("rdpSimple"),
                    color = palette.textSecondary,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = rdpHost,
                    onValueChange = { rdpHost = it },
                    label = { Text(vm.tr("rdpAddress")) },
                    singleLine = true,
                    visualTransformation = if (showRdpSensitive) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        if (rdpHost.isNotEmpty()) {
                            TextButton(onClick = { showRdpSensitive = !showRdpSensitive }) {
                                Text(if (showRdpSensitive) vm.tr("hide") else vm.tr("show"), fontSize = 11.sp)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = rdpPort,
                    onValueChange = { rdpPort = it },
                    label = { Text(vm.tr("portLabel")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = rdpUser,
                    onValueChange = { rdpUser = it },
                    label = { Text(vm.tr("rdpUser")) },
                    singleLine = true,
                    visualTransformation = if (showRdpSensitive) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = rdpGateway,
                    onValueChange = { rdpGateway = it },
                    label = { Text("RD Gateway (${vm.tr("optional")})") },
                    singleLine = true,
                    visualTransformation = if (showRdpSensitive) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (err.isNotEmpty()) {
                    Text(text = err, color = palette.danger, fontSize = 12.sp)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = {
                        vm.prefs.edit().remove("rdp_${profile.id}").apply()
                        onDismiss()
                    }) {
                        Text(text = vm.tr("usePcSettings"), color = palette.textSecondary, fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            val portNum = rdpPort.trim().toIntOrNull() ?: 0
                            val addr = rdpHost.trim()
                            if (addr.isEmpty() || addr.contains("/") || addr.contains(" ") || portNum !in 1..65535) {
                                err = vm.tr("invalidAddress")
                                return@Button
                            }
                            val saved = JSONObject()
                                .put("host", addr)
                                .put("port", portNum)
                                .put("username", rdpUser.trim())
                                .put("gateway", rdpGateway.trim())
                            vm.prefs.edit().putString("rdp_${profile.id}", saved.toString()).apply()
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(text = vm.tr("saveProfileTitle"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

