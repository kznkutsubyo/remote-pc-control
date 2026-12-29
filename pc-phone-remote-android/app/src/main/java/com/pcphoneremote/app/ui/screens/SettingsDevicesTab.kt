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
fun SettingsAndDevicesTab(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    active: DeviceProfileModel?,
    enrollMeta: UnlockCrypto.EnrollmentMeta?,
    onAddDevice: () -> Unit,
    onEditDevice: (Int) -> Unit,
    onImportCode: () -> Unit,
    onOpenEnrollModal: () -> Unit,
    onOpenRdpModal: (JSONObject?) -> Unit
) {
        val ctx = LocalContext.current
    var showLanguagePicker by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "tip_settings") {
            CoachMarkTipBanner(
                    vm = vm,
                    palette = palette,
                tipKey = "settings",
                message = vm.tr("tipSettings"),
                refreshTick = state.tipRefreshTick
            )
        }
        // 1. Computers Header Card (Устройства ПК)
        item(key = "profiles_header_card") {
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
                            text = vm.tr("profilesTitle"),
                            color = palette.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onImportCode,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(text = vm.tr("importProfileTitle"), fontSize = 12.sp)
                            }
                            Button(
                                onClick = onAddDevice,
                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.semantics { contentDescription = vm.tr("addProfileTitle") }
                            ) {
                                Text(text = vm.tr("addProfileTitle"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { vm.launchQrScanner() },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_qr_scan),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = vm.tr("scanQrCameraBtn"),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = { vm.setShowScanNetworkModal(true) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.55f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = palette.accent.copy(alpha = 0.10f)
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = vm.tr("scanNetworkBtn"),
                                color = palette.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (state.profiles.isEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = vm.tr("onboardingSteps"),
                            color = palette.textSecondary,
                            fontSize = 12.5.sp
                        )
                    }
                }
            }
        }

        itemsIndexed(
            items = state.profiles,
            key = { _, item -> "profile_${item.id}" }
        ) { idx, item ->
            val isSelected = idx == state.selectedProfileIndex
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (isSelected) palette.accent.copy(alpha = 0.12f) else palette.surface1,
                border = BorderStroke(1.dp, if (isSelected) palette.accent else palette.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        vm.selectProfile(idx)
                        vm.selectTab(0)
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_devices_tab),
                        contentDescription = null,
                        tint = if (isSelected) palette.accent else palette.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            color = palette.textPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (state.statusesMap.containsKey(item.id)) vm.tr("online") else vm.tr("selectedDeviceTitle"),
                            color = palette.textSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                    IconButton(onClick = { onEditDevice(idx) }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_pencil),
                            contentDescription = vm.tr("edit"),
                            tint = palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // 2. Windows Sign-In & RDP Security Card
        if (active != null) {
            item(key = "remote_login_card") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = palette.surface1,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = vm.tr("remoteLogin"),
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    if (enrollMeta != null) {
                        Text(
                            text = "✓ ${vm.tr("unlockEnrolledBadge")} (${active.name})\n${if (enrollMeta.requiresPhonePin) vm.tr("unlockSubPin") else vm.tr("unlockSubKey")}",
                            color = palette.success,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    } else {
                        Text(
                            text = vm.tr("unlockSettingsHint"),
                            color = palette.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onOpenEnrollModal,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(text = vm.tr("unlockBindBtn"), color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                        if (enrollMeta != null) {
                            OutlinedButton(
                                onClick = {
                                    UnlockCrypto.clearEnrollment(ctx, active.id)
                                    vm.bumpEnrollmentRefresh()
                                    vm.setBanner(vm.tr("unlockKeyRemoved"), "muted")
                                },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(text = vm.tr("unpairBtn"), color = palette.danger, fontSize = 12.5.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            val st = state.statusesMap[active.id]
                            var rdp = st?.optJSONObject("rdp")
                            if (vm.prefs.contains("rdp_${active.id}")) {
                                try {
                                    rdp = JSONObject(vm.prefs.getString("rdp_${active.id}", "{}") ?: "{}")
                                } catch (_: Exception) {
                                }
                            }
                            onOpenRdpModal(rdp)
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = "${vm.tr("rdpSettingsBtn")} (${active.name})", color = palette.textPrimary, fontSize = 12.5.sp)
                    }
                }
            }
            }
        }

        // 3. Theme, Palette, Animations, Language
        item(key = "theme_settings_card") {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = vm.tr("themeTitle"),
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.surface2)
                        .padding(4.dp)
                ) {
                    val modes = listOf(false to vm.tr("themeDark"), true to vm.tr("themeLight"))
                    modes.forEach { (light, label) ->
                        val selected = state.isLightTheme == light
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) palette.accent else Color.Transparent)
                                .clickable { vm.toggleThemeMode(light) }
                        ) {
                            Text(
                                text = label,
                                color = if (selected) Color.White else palette.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Text(
                    text = vm.tr("paletteTitle"),
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )

                val swatchColors = listOf(
                    Color(0xFF8B7CFF) to vm.tr("violet"),
                    Color(0xFF3DD68C) to vm.tr("mint"),
                    Color(0xFF38BDF8) to vm.tr("ocean"),
                    Color(0xFFF5B14C) to vm.tr("amber"),
                    Color(0xFFFF7AB6) to vm.tr("rose")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    swatchColors.forEachIndexed { idx, (swatchColor, name) ->
                        val selected = state.paletteIndex == idx
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable {
                                vm.setPaletteIndex(idx)
                            }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(swatchColor)
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) palette.textPrimary else palette.border,
                                        shape = CircleShape
                                    )
                            ) {
                                if (selected) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_check),
                                        contentDescription = name,
                                        tint = Color(0xFF101014),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(text = name, color = palette.textSecondary, fontSize = 10.5.sp)
                        }
                    }
                }

                // Animations Switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = vm.tr("motionTitle"),
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Switch(
                        checked = !state.reduceMotion,
                        onCheckedChange = { enabled ->
                            vm.setReduceMotion(!enabled)
                        }
                    )
                }

                // Strict HTTPS Only Switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = vm.tr("strictHttpsTitle"),
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = state.strictHttpsOnly,
                        onCheckedChange = { enabled ->
                            vm.setStrictHttpsOnly(enabled)
                        }
                    )
                }

                // Language Button
                OutlinedButton(
                    onClick = { showLanguagePicker = true },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val langIdx = Translations.LANG_CODES.indexOf(state.langCode).coerceAtLeast(0)
                    Text(
                        text = "${vm.tr("languageTitle")}: ${Translations.LANG_NAMES[langIdx]}",
                        color = palette.textPrimary
                    )
                }

                OutlinedButton(
                    onClick = { vm.resetAllTipsAndShowTour() },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lightbulb),
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(text = vm.tr("replayTourBtn"), color = palette.accent, fontWeight = FontWeight.SemiBold)
                }

                // Clear History Button
                OutlinedButton(
                    onClick = {
                        val edit = vm.prefs.edit()
                        for (key in vm.prefs.all.keys) {
                            if (key.startsWith("history_")) edit.remove(key)
                        }
                        edit.apply()
                        vm.setBanner(vm.tr("done"), "success")
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_trash),
                        contentDescription = null,
                        tint = palette.danger,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(text = vm.tr("clearHistory"), color = palette.danger)
                }
            }
        }
        }

        if (active != null) {
            item(key = "smart_automation_card") {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = palette.surface1,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = vm.tr("autoLockTitle"),
                                color = palette.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = state.autoLockOnDisconnect,
                                onCheckedChange = { vm.setAutoLockOnDisconnect(it) }
                            )
                        }
                        OutlinedTextField(
                            value = state.homeWifiSsid,
                            onValueChange = { vm.setHomeWifiSsid(it) },
                            label = { Text(vm.tr("homeWifiLabel")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            item(key = "audit_feed_hdr") {
                val auditList = state.auditEventsMap[active.id] ?: emptyList()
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
                                text = vm.tr("auditTitle"),
                                color = palette.textPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row {
                                TextButton(onClick = { vm.refreshAuditEvents(active) }) {
                                    Text(vm.tr("refresh"), color = palette.accent, fontSize = 12.sp)
                                }
                                TextButton(onClick = { vm.clearAuditEvents(active) }) {
                                    Text(vm.tr("clear"), color = palette.danger, fontSize = 12.sp)
                                }
                            }
                        }
                        if (auditList.isEmpty()) {
                            Text(vm.tr("auditEmpty"), color = palette.textSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }

            items(
                items = (state.auditEventsMap[active.id] ?: emptyList()).take(20),
                key = { ev -> "audit_${ev.id}" }
            ) { ev ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.surface1,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(
                            text = "${ev.action} · ${ev.actor}",
                            color = if (ev.ok) palette.success else palette.danger,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        val metaLine = listOf(ev.platform, ev.ip, ev.detail).filter { it.isNotEmpty() }.joinToString(" · ")
                        if (metaLine.isNotEmpty()) {
                            Text(metaLine, color = palette.textSecondary, fontSize = 11.5.sp, maxLines = 2)
                        }
                    }
                }
            }
        }
    }

    if (showLanguagePicker) {
        Dialog(onDismissRequest = { showLanguagePicker = false }) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = palette.surface1,
                border = BorderStroke(1.dp, palette.border)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = vm.tr("languageTitle"),
                        color = palette.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(10.dp))
                    Translations.LANG_CODES.forEachIndexed { idx, code ->
                        TextButton(
                            onClick = {
                                vm.setLanguage(code)
                                showLanguagePicker = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = Translations.LANG_NAMES[idx],
                                color = if (code == state.langCode) palette.accent else palette.textPrimary,
                                fontWeight = if (code == state.langCode) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// BOTTOM NAVIGATION BAR
// =========================================================================

@Composable
fun DeviceEditorModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    editIndex: Int,
    prefill: UnlockCrypto.DiscoveredPc? = null,
    onScanNetwork: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val existing = if (editIndex >= 0 && editIndex < state.profiles.size) state.profiles[editIndex] else null
    val prefillHost = if (prefill != null) {
        if (prefill.https) "https://${prefill.host}:${prefill.port}" else prefill.host
    } else null
    var name by remember(editIndex, prefill) { mutableStateOf(prefill?.name ?: existing?.name ?: "") }
    var host by remember(editIndex, prefill) { mutableStateOf(prefillHost ?: existing?.host ?: "") }
    var port by remember(editIndex, prefill) { mutableStateOf(prefill?.port?.toString() ?: existing?.port ?: "8765") }
    var mac by remember(editIndex, prefill) { mutableStateOf(prefill?.mac ?: existing?.mac ?: "") }
    var tlsFp by remember(editIndex, prefill) { mutableStateOf(prefill?.tlsFingerprint ?: existing?.tlsFingerprint ?: "") }
    var pin by remember(editIndex) { mutableStateOf(existing?.pin ?: "") }
    var showHost by remember(editIndex, prefill) { mutableStateOf(existing == null || prefill != null) }
    var showPin by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf("") }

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
                    text = vm.tr(if (existing == null) "addProfileTitle" else "edit"),
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                if (existing == null) {
                    OutlinedButton(
                        onClick = onScanNetwork,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.accent.copy(alpha = 0.10f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_search),
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = vm.tr("scanNetworkBtn"),
                            color = palette.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(vm.tr("profileNameLabel")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(vm.tr("hostLabel")) },
                    placeholder = { Text(vm.tr("hostHint")) },
                    singleLine = true,
                    visualTransformation = if (showHost) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        if (host.isNotEmpty()) {
                            TextButton(onClick = { showHost = !showHost }) {
                                Text(if (showHost) vm.tr("hide") else vm.tr("show"), fontSize = 11.sp)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it },
                    label = { Text(vm.tr("portLabel")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it },
                    label = { Text("${vm.tr("pinHint")} (PIN)") },
                    placeholder = {
                        Text(
                            if (existing?.deviceToken?.isNotEmpty() == true) vm.tr("pinPairedPlaceholder")
                            else vm.tr("pinPlaceholder")
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (showPin) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        if (pin.isNotEmpty()) {
                            TextButton(onClick = { showPin = !showPin }) {
                                Text(if (showPin) vm.tr("hide") else vm.tr("show"), fontSize = 11.sp)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                if (errorText.isNotEmpty()) {
                    Text(text = errorText, color = palette.danger, fontSize = 12.sp)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (existing != null) {
                        TextButton(
                            onClick = {
                                val mutable = state.profiles.toMutableList()
                                mutable.removeAt(editIndex)
                                vm.removeCachedDeviceState(existing.id)
                                vm.updateProfiles(mutable, state.selectedProfileIndex.coerceIn(0, (mutable.size - 1).coerceAtLeast(0)))
                                onDismiss()
                            }
                        ) {
                            Text(text = vm.tr("deleteProfileTitle"), color = palette.danger)
                        }
                    } else {
                        Spacer(Modifier.width(4.dp))
                    }

                    Row {
                        TextButton(onClick = onDismiss) {
                            Text(text = vm.tr("cancel"), color = palette.textSecondary)
                        }
                        Spacer(Modifier.width(6.dp))
                        Button(
                            onClick = {
                                val cleanHost = host.trim()
                                val cleanPort = port.trim().ifEmpty { "8765" }
                                val effectiveFp = if (existing != null && !existing.host.equals(cleanHost, ignoreCase = true) && prefill == null) {
                                    ""
                                } else {
                                    tlsFp
                                }
                                val keptToken = if (pin.isEmpty() && existing != null && existing.host.equals(cleanHost, ignoreCase = true)) {
                                    existing.deviceToken
                                } else {
                                    ""
                                }
                                try {
                                    RemoteClient(cleanHost, cleanPort, pin, effectiveFp, state.strictHttpsOnly)
                                    if (!cleanHost.startsWith("http")) {
                                        val portNum = cleanPort.toInt()
                                        if (portNum !in 1..65535) throw Exception("invalidAddress")
                                    }
                                    if (pin.isEmpty() && keptToken.isEmpty()) throw Exception("pinRequired")
                                } catch (e: Exception) {
                                    errorText = vm.tr(e.message ?: "invalidAddress")
                                    return@Button
                                }
                                val model = DeviceProfileModel(
                                    id = existing?.id ?: UUID.randomUUID().toString(),
                                    name = name.trim().ifEmpty { vm.tr("defaultProfileName") },
                                    host = cleanHost,
                                    port = cleanPort,
                                    pin = pin,
                                    mac = mac.trim().ifEmpty { existing?.mac ?: "" },
                                    tlsFingerprint = effectiveFp,
                                    deviceToken = keptToken
                                )
                                val mutable = state.profiles.toMutableList()
                                val nextSel = if (existing == null) {
                                    mutable.add(model)
                                    mutable.size - 1
                                } else {
                                    mutable[editIndex] = model
                                    vm.removeCachedDeviceState(existing.id)
                                    state.selectedProfileIndex
                                }
                                vm.updateProfiles(mutable, nextSel)
                                onDismiss()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.semantics { contentDescription = vm.tr("saveProfileTitle") }
                        ) {
                            Text(
                                text = vm.tr("saveProfileTitle"),
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ImportCodeModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    initialCode: String,
    onDismiss: () -> Unit
) {
    var rawCode by remember { mutableStateOf(initialCode) }
    var errorMsg by remember { mutableStateOf("") }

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
                    text = vm.tr("importProfileTitle"),
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = vm.tr("importProfileMessage"),
                    color = palette.textSecondary,
                    fontSize = 12.sp
                )
                Button(
                    onClick = {
                        vm.launchQrScanner { scanned ->
                            rawCode = scanned
                            vm.importCodeOrUri(scanned) { ok, msg ->
                                if (ok) onDismiss()
                                else errorMsg = msg
                            }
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
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedTextField(
                    value = rawCode,
                    onValueChange = { rawCode = it },
                    placeholder = { Text(vm.tr("importPlaceholder")) },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorMsg.isNotEmpty()) {
                    Text(text = errorMsg, color = palette.danger, fontSize = 12.sp)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(text = vm.tr("cancel"), color = palette.textSecondary)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            vm.importCodeOrUri(rawCode) { ok, msg ->
                                if (ok) onDismiss()
                                else errorMsg = msg
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(text = vm.tr("importProfileAction"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun QuickDevicePickerModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    onAddDevice: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            LazyColumn(
                modifier = Modifier
                    .padding(18.dp)
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "picker_title") {
                    Text(
                        text = vm.tr("profilesTitle"),
                        color = palette.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                itemsIndexed(
                    items = state.profiles,
                    key = { _, p -> "pick_${p.id}" }
                ) { idx, p ->
                    val selected = idx == state.selectedProfileIndex
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) palette.accent.copy(alpha = 0.14f) else palette.surface2,
                        border = BorderStroke(1.dp, if (selected) palette.accent else palette.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                vm.selectProfile(idx)
                                onDismiss()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = p.name,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (selected) "✓ ${vm.tr("selectedDeviceTitle")}" else vm.tr("online"),
                                color = palette.textSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }
                item(key = "picker_add") {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        TextButton(onClick = onAddDevice) {
                            Text(text = "+ ${vm.tr("addProfileTitle")}", color = palette.accent, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}


@Composable
fun LanDiscoveryModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    onSelectPc: (UnlockCrypto.DiscoveredPc) -> Unit,
    onDismiss: () -> Unit
) {
    var scanning by remember { mutableStateOf(true) }
    var scanAttempt by remember { mutableIntStateOf(0) }
    var discovered by remember { mutableStateOf<List<UnlockCrypto.DiscoveredPc>>(emptyList()) }

    LaunchedEffect(scanAttempt) {
        scanning = true
        val scanThread = Thread({
            val found = vm.discoverLocalPcs(1800)
            vm.uiHandler.post {
                discovered = found
                scanning = false
            }
        }, "pcpr-lan-scan")
        scanThread.isDaemon = true
        scanThread.start()
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            LazyColumn(
                modifier = Modifier
                    .padding(20.dp)
                    .heightIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "lan_hdr") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(R.drawable.ic_search),
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = vm.tr("scanPickTitle"),
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (scanning) {
                    item(key = "lan_scanning") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(vertical = 10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = palette.accent,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = vm.tr("scanningNetwork"),
                                color = palette.textSecondary,
                                fontSize = 13.sp
                            )
                        }
                    }
                } else if (discovered.isEmpty()) {
                    item(key = "lan_empty") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.surface2,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = vm.tr("scanNoneFound"),
                                color = palette.textSecondary,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                } else {
                    item(key = "lan_found_count") {
                        Text(
                            text = "${vm.tr("scanFoundPrefix")}${discovered.size}",
                            color = palette.success,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    items(
                        items = discovered,
                        key = { pc -> "lan_${pc.host}_${pc.port}" }
                    ) { pc ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.surface2,
                            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectPc(pc) }
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = pc.name,
                                            color = palette.textPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = palette.accent.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = pc.os.uppercase(Locale.ROOT),
                                                color = palette.accent,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = "${pc.host}:${pc.port}",
                                        color = palette.textSecondary,
                                        fontSize = 12.5.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    if (pc.mac.isNotEmpty()) {
                                        Text(
                                            text = "MAC: ${pc.mac}",
                                            color = palette.textSecondary,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                                Icon(
                                    painter = painterResource(R.drawable.ic_chevron_right),
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                item(key = "lan_actions") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text(text = vm.tr("cancel"), color = palette.textSecondary)
                        }
                        Spacer(Modifier.width(6.dp))
                        Button(
                            onClick = { scanAttempt++ },
                            enabled = !scanning,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = vm.tr("refresh"),
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

