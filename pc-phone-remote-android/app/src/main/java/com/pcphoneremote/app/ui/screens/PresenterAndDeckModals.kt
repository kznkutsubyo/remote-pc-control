package com.pcphoneremote.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pcphoneremote.app.data.CustomButtonItem
import com.pcphoneremote.app.data.DeviceProfileModel
import com.pcphoneremote.app.ui.theme.RemoteThemePalette
import com.pcphoneremote.app.ui.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
fun PresenterModeModal(
    vm: MainViewModel,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel,
    onDismiss: () -> Unit
) {
    var running by remember { mutableStateOf(false) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var notes by remember(profile.id) {
        mutableStateOf(vm.prefs.getString("presenter_notes_${profile.id}", "") ?: "")
    }
    var laserSize by remember { mutableStateOf(IntSize(1, 1)) }

    LaunchedEffect(running) {
        while (running) {
            delay(1000L)
            elapsedSec += 1
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            vm.runRpc(profile, JSONObject().put("action", "presenter.laser").put("active", false), allowConcurrent = true)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(vm.tr("presenterBtn"), color = palette.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("✕", color = palette.textSecondary) }
                }

                // Live Presentation Timer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val mm = elapsedSec / 60
                    val ss = elapsedSec % 60
                    Text(
                        text = String.format("%02d:%02d", mm, ss),
                        color = palette.accentSecondary,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { running = !running },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(if (running) "Pause" else "Start", color = Color.White)
                        }
                        OutlinedButton(
                            onClick = { running = false; elapsedSec = 0 },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("00:00", color = palette.textPrimary)
                        }
                    }
                }

                // Slide Navigation Buttons
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "key").put("key", "left"), allowConcurrent = true) },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.surface2),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(56.dp)
                    ) {
                        Text(vm.tr("btnPrevSlide"), color = palette.textPrimary, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "key").put("key", "right"), allowConcurrent = true) },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(56.dp)
                    ) {
                        Text(vm.tr("btnNextSlide"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("btnSlideShow")) {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "key").put("key", "f5"), allowConcurrent = true)
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, vm.tr("blackoutBtn")) {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "key").put("key", "blackout"), allowConcurrent = true)
                    }
                    SmallDeckChip(Modifier.weight(1f), palette, "Esc") {
                        vm.runRpc(profile, JSONObject().put("action", "touchpad").put("mode", "key").put("key", "esc"), allowConcurrent = true)
                    }
                }

                // Virtual Laser Pointer Surface
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.surface2)
                        .border(1.dp, palette.danger.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                        .onSizeChanged { laserSize = it }
                        .pointerInput(profile.id) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var lastSent = 0L
                                val sendPoint = { x: Float, y: Float, active: Boolean ->
                                    val nx = (x / laserSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val ny = (y / laserSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    vm.runRpc(
                                        profile,
                                        JSONObject()
                                            .put("action", "presenter.laser")
                                            .put("active", active)
                                            .put("nx", nx.toDouble())
                                            .put("ny", ny.toDouble()),
                                        allowConcurrent = true
                                    )
                                }
                                sendPoint(down.position.x, down.position.y, true)
                                lastSent = System.currentTimeMillis()
                                do {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull()
                                    if (ch != null && ch.pressed) {
                                        val now = System.currentTimeMillis()
                                        if (now - lastSent >= 50L) {
                                            lastSent = now
                                            sendPoint(ch.position.x, ch.position.y, true)
                                        }
                                        ch.consume()
                                    }
                                } while (ev.changes.any { it.pressed })
                                sendPoint(0.5f, 0.5f, false)
                            }
                        }
                ) {
                    Text(vm.tr("laserHint"), color = palette.textSecondary, fontSize = 12.sp)
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = {
                        notes = it
                        vm.prefs.edit().putString("presenter_notes_${profile.id}", it).apply()
                    },
                    placeholder = { Text(vm.tr("presenterNotes")) },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
fun CustomButtonEditorModal(
    vm: MainViewModel,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel,
    existing: CustomButtonItem?,
    onDismiss: () -> Unit
) {
    var label by remember(existing) { mutableStateOf(existing?.label ?: "") }
    var kind by remember(existing) { mutableStateOf(existing?.kind?.ifEmpty { "hotkey" } ?: "hotkey") }
    var target by remember(existing) { mutableStateOf(existing?.target ?: "alt_tab") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface1,
        title = { Text(vm.tr("addButton"), color = palette.textPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("hotkey" to "Hotkey", "url" to "URL").forEach { (k, lbl) ->
                        FilterChip(
                            selected = kind == k,
                            onClick = { kind = k },
                            label = { Text(lbl) }
                        )
                    }
                }
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it },
                    label = { Text(if (kind == "url") "https://..." else "alt_tab / win_d / f5") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (existing != null) {
                    TextButton(
                        onClick = {
                            vm.deleteCustomButton(profile, existing.id)
                            onDismiss()
                        }
                    ) {
                        Text(vm.tr("delete"), color = palette.danger)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (label.isNotBlank() && target.isNotBlank()) {
                        vm.saveCustomButton(profile, existing?.id ?: "", label, kind, target)
                        onDismiss()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent)
            ) {
                Text("OK", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(vm.tr("cancel"), color = palette.textSecondary) }
        }
    )
}
