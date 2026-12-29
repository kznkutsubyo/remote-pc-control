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
fun StudioProTab(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel?,
    onAddDevice: () -> Unit,
    onOpenScreenLive: () -> Unit
) {
    if (profile == null) {
        EmptyDeviceOnboardingCard(
                vm = vm,
                palette = palette, onAddDevice = onAddDevice, onImportCode = {})
        return
    }

    val stateJson = state.statusesMap[profile.id]
    var macInput by remember(profile.id, profile.mac, stateJson) {
        mutableStateOf(profile.mac.ifEmpty { stateJson?.optString("mac", "") ?: "" })
    }
    val procList = state.processesMap[profile.id] ?: emptyList()
    val customButtons = state.customButtonsMap[profile.id] ?: emptyList()
    var liveKeyText by remember(profile.id) { mutableStateOf("") }
    var killTarget by remember { mutableStateOf<ProcessItem?>(null) }
    var dragLocked by remember(profile.id) { mutableStateOf(false) }
    var showPresenterModal by remember { mutableStateOf(false) }
    var showCustomEditor by remember { mutableStateOf(false) }
    var editingCustomBtn by remember { mutableStateOf<CustomButtonItem?>(null) }
    var scriptConfirmTarget by remember { mutableStateOf<VerifiedScriptItem?>(null) }
    var scriptResultText by remember { mutableStateOf<Pair<String, String>?>(null) }
    val verifiedScripts = state.scriptsMap[profile.id] ?: emptyList()

    if (showPresenterModal) {
        PresenterModeModal(
            vm = vm,
            palette = palette,
            profile = profile,
            onDismiss = { showPresenterModal = false }
        )
    }

    if (showCustomEditor) {
        CustomButtonEditorModal(
            vm = vm,
            palette = palette,
            profile = profile,
            existing = editingCustomBtn,
            onDismiss = { showCustomEditor = false; editingCustomBtn = null }
        )
    }

    if (scriptConfirmTarget != null) {
        val sc = scriptConfirmTarget!!
        AlertDialog(
            onDismissRequest = { scriptConfirmTarget = null },
            containerColor = palette.surface1,
            title = { Text(vm.tr("scriptConfirmTitle"), color = palette.textPrimary) },
            text = { Text("${sc.name}\n${sc.description}", color = palette.textSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        scriptConfirmTarget = null
                        vm.runVerifiedScript(profile, sc.id) { res ->
                            val out = res.optString("stdout", "").ifBlank { res.optString("stderr", "OK") }
                            scriptResultText = sc.name to out.take(1200)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent)
                ) { Text(vm.tr("run"), color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { scriptConfirmTarget = null }) { Text(vm.tr("cancel")) }
            }
        )
    }

    if (scriptResultText != null) {
        val (title, output) = scriptResultText!!
        AlertDialog(
            onDismissRequest = { scriptResultText = null },
            containerColor = palette.surface1,
            title = { Text(title, color = palette.textPrimary) },
            text = { Text(output, color = palette.textSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp) },
            confirmButton = {
                TextButton(onClick = { scriptResultText = null }) { Text("OK", color = palette.accent) }
            }
        )
    }

    if (killTarget != null) {
        val target = killTarget!!
        AlertDialog(
            onDismissRequest = { killTarget = null },
            title = { Text(vm.tr("killProcConfirmTitle")) },
            text = { Text("${target.name} (PID ${target.pid})") },
            confirmButton = {
                Button(
                    onClick = {
                        killTarget = null
                        vm.runRpc(
                            profile,
                            JSONObject().put("action", "processes.kill").put("pid", target.pid),
                            historyLabel = "${vm.tr("killProcAction")} ${target.name}"
                        ) {
                            vm.refreshProcesses(profile)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.danger)
                ) {
                    Text(vm.tr("killProcAction"), color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { killTarget = null }) { Text(vm.tr("cancel")) }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "tip_studio") {
            CoachMarkTipBanner(
                    vm = vm,
                    palette = palette,
                tipKey = "studio",
                message = vm.tr("tipStudio"),
                refreshTick = state.tipRefreshTick
            )
        }

        // 0. Live Screen View & Tap Button
        item(key = "live_screen_cta") {
            Button(
                onClick = onOpenScreenLive,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_monitor),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = vm.tr("screenViewBtn"),
                    color = Color.White,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 0b. Live Keyboard & Hotkeys Card
        item(key = "live_keyboard_card") {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = vm.tr("liveKeyboardTitle"),
                    color = palette.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = liveKeyText,
                        onValueChange = { liveKeyText = it },
                        placeholder = { Text(vm.tr("liveKeyboardHint")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val sendStr = liveKeyText
                            if (sendStr.isNotEmpty()) {
                                liveKeyText = ""
                                vm.runRpc(
                                    profile,
                                    JSONObject().put("action", "keyboard.type").put("text", sendStr),
                                    historyLabel = vm.tr("liveKeyboardTitle")
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(text = vm.tr("send"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(10.dp))
                val hkList = listOf(
                    "Alt+Tab" to "alt_tab",
                    "Win+D" to "win_d",
                    "Lang" to "switch_lang",
                    "Ctrl+C" to "ctrl_c",
                    "Ctrl+V" to "ctrl_v",
                    "Alt+F4" to "alt_f4",
                    "Task Mgr" to "ctrl_shift_esc",
                    "Enter" to "enter",
                    "Esc" to "esc"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    hkList.forEach { (hkLabel, hkId) ->
                        SmallDeckChip(Modifier.widthIn(min = 66.dp), palette, hkLabel) {
                            vm.runRpc(profile, JSONObject().put("action", "keyboard.hotkey").put("hotkey", hkId), historyLabel = hkLabel)
                        }
                    }
                }
            }
        }
        }
        // 1. One-Tap Scenes (Сценарии в 1 тап)
        item(key = "scenes_section") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = vm.tr("scenesTitle"),
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val scenes = listOf(
                        Triple("movie", R.drawable.ic_record to palette.danger, vm.tr("sceneMovie")),
                        Triple("night", R.drawable.ic_action_sleep to palette.accent, vm.tr("sceneNight")),
                        Triple("work", R.drawable.ic_briefcase to palette.accentSecondary, vm.tr("sceneWork")),
                        Triple("presentation", R.drawable.ic_bar_chart to palette.warning, vm.tr("scenePresentation")),
                        Triple("away", R.drawable.ic_walk to palette.success, vm.tr("sceneAway"))
                    )
                    scenes.forEach { (sceneKey, iconSpec, sceneLabel) ->
                        val (iconRes, iconTint) = iconSpec
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.surface1,
                            border = BorderStroke(1.dp, palette.border),
                            modifier = Modifier.clickable {
                                vm.runRpc(
                                    profile,
                                    JSONObject().put("action", "scenes.run").put("scene", sceneKey),
                                    historyLabel = sceneLabel
                                )
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painter = painterResource(iconRes),
                                    contentDescription = null,
                                    tint = iconTint,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = sceneLabel,
                                    color = palette.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Interactive Touchpad & Presentation Remote
        item(key = "touchpad_card") {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = vm.tr("touchpadTitle"),
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = vm.tr("touchpadHint"),
                    color = palette.textSecondary,
                    fontSize = 11.5.sp
                )
                Spacer(Modifier.height(12.dp))

                // Touchpad Surface (1-finger move/tap, 2-finger scroll/zoom, 3-finger swipe)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(175.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.surface2)
                        .border(1.dp, if (dragLocked) palette.accent else palette.border, RoundedCornerShape(18.dp))
                        .pointerInput(profile.id, dragLocked) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                vm.queueTouchMove(
                                    profile,
                                    dragAmount.x * 1.35f,
                                    dragAmount.y * 1.35f
                                )
                            }
                        }
                        .pointerInput(profile.id) {
                            detectTapGestures(
                                onTap = {
                                    if (!dragLocked) {
                                        vm.runRpc(
                                            profile,
                                            JSONObject().put("action", "touchpad").put("mode", "click").put("button", "left"),
                                            allowConcurrent = true
                                        )
                                    }
                                },
                                onDoubleTap = {
                                    vm.runRpc(
                                        profile,
                                        JSONObject().put("action", "touchpad").put("mode", "click").put("button", "double"),
                                        allowConcurrent = true
                                    )
                                },
                                onLongPress = {
                                    vm.runRpc(
                                        profile,
                                        JSONObject().put("action", "touchpad").put("mode", "click").put("button", "right"),
                                        allowConcurrent = true
                                    )
                                }
                            )
                        }
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (dragLocked) "${vm.tr("dragLock")} ON" else "Touchpad",
                            color = if (dragLocked) palette.accent else palette.textSecondary.copy(alpha = 0.72f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = vm.tr("touchpadGestures"),
                            color = palette.textSecondary.copy(alpha = 0.72f),
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Mouse & Scroll Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("btnLeftClick")) {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "click").put("button", "left"), allowConcurrent = true)
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("btnRightClick")) {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "click").put("button", "right"), allowConcurrent = true)
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("btnScrollUp")) {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "scroll").put("delta", 240), allowConcurrent = true)
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("btnScrollDown")) {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "scroll").put("delta", -240), allowConcurrent = true)
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Drag-Lock, Zoom & Presenter Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("dragLock")) {
                        dragLocked = !dragLocked
                        vm.runRpc(
                            profile,
                            JSONObject().put("action", "touchpad").put("mode", if (dragLocked) "drag_start" else "drag_end"),
                            allowConcurrent = true
                        )
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, "Zoom+") {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "zoom").put("delta", 120), allowConcurrent = true)
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("switchDesktop")) {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "gesture").put("gesture", "three_left"), allowConcurrent = true)
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("presenterBtn")) {
                        showPresenterModal = true
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Presentation Remote Keys
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("btnSlideShow")) {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "key").put("key", "f5"), allowConcurrent = true)
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("btnPrevSlide")) {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "key").put("key", "left"), allowConcurrent = true)
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("btnNextSlide")) {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "key").put("key", "right"), allowConcurrent = true)
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, "Esc") {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "key").put("key", "esc"), allowConcurrent = true)
                    }
                }
            }
        }
        }

        // 3. Stream Deck 8-Macro Grid
        item(key = "stream_deck_grid") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = vm.tr("deckTitle"),
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )

                val macros = listOf(
                    Triple("desktop", R.drawable.ic_monitor to palette.accentSecondary, vm.tr("deckDesktop")),
                    Triple("task_manager", R.drawable.ic_bar_chart to palette.accent, vm.tr("deckTaskMgr")),
                    Triple("screenshot", R.drawable.ic_camera to palette.warning, vm.tr("deckScreenshot")),
                    Triple("explorer", R.drawable.ic_folder to palette.success, vm.tr("deckExplorer")),
                    Triple("browser", R.drawable.ic_globe to palette.accentSecondary, vm.tr("deckBrowser")),
                    Triple("mute", R.drawable.ic_action_mute to palette.danger, vm.tr("deckMute")),
                    Triple("play_pause", R.drawable.ic_circle_play to palette.accent, vm.tr("deckPlayPause")),
                    Triple("lock", R.drawable.ic_action_lock to palette.accent, vm.tr("deckLock"))
                )
                for (rowIdx in 0 until 2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        for (colIdx in 0 until 4) {
                            val (macroId, iconSpec, title) = macros[rowIdx * 4 + colIdx]
                            val (iconRes, iconTint) = iconSpec
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = palette.surface1,
                                border = BorderStroke(1.dp, palette.border),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(80.dp)
                                    .clickable {
                                        vm.runRpc(
                                            profile,
                                            JSONObject().put("action", "deck.run").put("macro", macroId),
                                            historyLabel = title
                                        )
                                    }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(6.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        painter = painterResource(iconRes),
                                        contentDescription = null,
                                        tint = iconTint,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = title,
                                        color = palette.textPrimary,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "custom_buttons_hdr") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = vm.tr("customButtonsTitle"),
                    color = palette.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { editingCustomBtn = null; showCustomEditor = true }) {
                    Text(vm.tr("addButton"), color = palette.accent, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (customButtons.isNotEmpty()) {
            itemsIndexed(
                items = customButtons.chunked(2),
                key = { idx, pairRow -> "custom_pair_${idx}_${pairRow.first().id}" }
            ) { _, pairRow ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pairRow.forEach { btn ->
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            SmallDeckChip(
                                modifier = Modifier.weight(1f),
                                palette = palette,
                                text = btn.label
                            ) {
                                vm.runRpc(
                                    profile,
                                    JSONObject().put("action", "deck.custom_run").put("id", btn.id),
                                    historyLabel = btn.label
                                )
                            }
                            IconButton(
                                onClick = { editingCustomBtn = btn; showCustomEditor = true },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_pencil),
                                    contentDescription = vm.tr("edit"),
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                    if (pairRow.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // 3b. Verified Local PC Scripts
        item(key = "verified_scripts_hdr") {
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
                        Text(vm.tr("scriptsTitle"), color = palette.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                        TextButton(onClick = { vm.refreshVerifiedScripts(profile) }) {
                            Text(vm.tr("refresh"), color = palette.accent, fontSize = 12.5.sp)
                        }
                    }
                    if (verifiedScripts.isEmpty()) {
                        Text(vm.tr("scriptsEmpty"), color = palette.textSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
        items(items = verifiedScripts, key = { sc -> "script_${sc.id}" }) { sc ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surface1,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(sc.name, color = palette.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        if (sc.description.isNotEmpty()) {
                            Text(sc.description, color = palette.textSecondary, fontSize = 11.5.sp, maxLines = 2)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { scriptConfirmTarget = sc },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(vm.tr("run"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 4. Wake-on-LAN Card
        item(key = "wol_card") {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = vm.tr("wolTitle"),
                    color = palette.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = vm.tr("wolHint"),
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
                )
                var showMac by remember { mutableStateOf(false) }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = macInput,
                    onValueChange = {
                        macInput = it
                        val idx = state.profiles.indexOfFirst { p -> p.id == profile.id }
                        if (idx >= 0) {
                            val list = state.profiles.toMutableList()
                            list[idx] = list[idx].copy(mac = it.trim())
                            vm.updateProfiles(list)
                        }
                    },
                    label = { Text(vm.tr("wolMacLabel")) },
                    singleLine = true,
                    visualTransformation = if (showMac) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        if (macInput.isNotEmpty()) {
                            TextButton(onClick = { showMac = !showMac }) {
                                Text(if (showMac) vm.tr("hide") else vm.tr("show"), fontSize = 11.sp)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { vm.startWolWakeWithProgress(profile, macInput) },
                    enabled = !(state.wol.polling && state.wol.profileId == profile.id),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = vm.tr("wolWakeBtn"),
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (state.wol.profileId == profile.id && state.wol.statusText.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    val boxColor = when {
                        state.wol.succeeded -> palette.success.copy(alpha = 0.13f)
                        state.wol.polling -> palette.accent.copy(alpha = 0.12f)
                        else -> palette.warning.copy(alpha = 0.13f)
                    }
                    val borderColor = when {
                        state.wol.succeeded -> palette.success.copy(alpha = 0.5f)
                        state.wol.polling -> palette.accent.copy(alpha = 0.5f)
                        else -> palette.warning.copy(alpha = 0.5f)
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = boxColor,
                        border = BorderStroke(1.dp, borderColor),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (state.wol.polling) "$state.wol.statusText (${state.wol.elapsedSec}s)" else state.wol.statusText,
                                    color = palette.textPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { vm.cancelWolPolling() },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(text = "✕", color = palette.textSecondary, fontSize = 13.sp)
                                }
                            }
                            if (state.wol.polling) {
                                LinearProgressIndicator(
                                    progress = { (state.wol.elapsedSec / 24f).coerceIn(0.05f, 1f) },
                                    color = palette.accent,
                                    trackColor = palette.border,
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                                )
                            }
                            if (state.wol.diagnosticText.isNotEmpty()) {
                                Text(
                                    text = state.wol.diagnosticText,
                                    color = palette.textSecondary,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp
                                )
                                OutlinedButton(
                                    onClick = { vm.startWolWakeWithProgress(profile, macInput) },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(text = vm.tr("wolRetryBtn"), color = palette.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
        }

        // 5. Top Windows Processes Header + Virtualized Process Rows
        item(key = "processes_header_card") {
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
                            text = vm.tr("processesTitle"),
                            color = palette.textPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(onClick = { vm.refreshProcesses(profile) }) {
                            Text(text = vm.tr("refresh"), color = palette.accent, fontSize = 12.5.sp)
                        }
                    }
                    if (procList.isEmpty()) {
                        Text(
                            text = vm.tr("processesEmptyHint"),
                            color = palette.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        items(
            items = procList,
            key = { proc -> "proc_${proc.pid}_${proc.name}" }
        ) { proc ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surface1,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = proc.name,
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "PID ${proc.pid}",
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                    Text(
                        text = "${proc.memMb.roundToInt()} ${vm.tr("unitMb")}",
                        color = palette.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.width(4.dp))
                    IconButton(
                        onClick = { killTarget = proc },
                        modifier = Modifier
                            .size(48.dp)
                            .semantics { contentDescription = "${vm.tr("killProcAction")} ${proc.name}" }
                    ) {
                        Text("✕", color = palette.danger, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SmallDeckChip(
    modifier: Modifier = Modifier,
    palette: RemoteThemePalette,
    text: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surface2,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable { onClick() }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
        ) {
            Text(
                text = text,
                color = palette.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// =========================================================================
// TAB 3: EXCHANGE (Файлы и общий буфер текста)
// =========================================================================

