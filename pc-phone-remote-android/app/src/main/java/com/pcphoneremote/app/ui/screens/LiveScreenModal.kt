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
fun ScreenLiveModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        ScreenLivePane(
            vm = vm,
            state = state,
            palette = palette,
            profile = profile,
            isEmbedded = false,
            onDismiss = onDismiss
        )
    }
}

@Composable
fun ScreenLivePane(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel,
    isEmbedded: Boolean,
    onDismiss: (() -> Unit)? = null
) {
    var screenBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var monitorsList by remember { mutableStateOf<List<Pair<Int, String>>>(emptyList()) }
    var selectedMonitor by remember { mutableIntStateOf(0) }
    var tapButton by remember { mutableStateOf("left") }
    var autoRefresh by remember { mutableStateOf(true) }
    var usePollingFallback by remember(profile.id) { mutableStateOf(false) }
    var imgSize by remember { mutableStateOf(IntSize(1, 1)) }
    var statusNote by remember { mutableStateOf("") }

    fun applyMonitorsArray(mons: JSONArray?) {
        if (mons == null) return
        val parsed = mutableListOf<Pair<Int, String>>()
        for (i in 0 until mons.length()) {
            val m = mons.optJSONObject(i) ?: continue
            val id = m.optInt("id", i)
            val lbl = "${m.optString("name", "Display")} (${m.optInt("width")}×${m.optInt("height")})"
            parsed.add(Pair(id, lbl))
        }
        monitorsList = parsed
    }

    fun captureScreen() {
        vm.runRpc(
            profile,
            JSONObject()
                .put("action", "screen.capture")
                .put("monitor", selectedMonitor)
                .put("max_width", 960)
                .put("quality", 60),
            allowConcurrent = true
        ) { res ->
            val b64 = res.optString("image_b64", "")
            if (b64.isNotEmpty()) {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) {
                    screenBitmap = bmp.asImageBitmap()
                    statusNote = ""
                }
            }
            applyMonitorsArray(res.optJSONArray("monitors"))
        }
    }

    DisposableEffect(profile.id, selectedMonitor, autoRefresh, usePollingFallback) {
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val connHolder = java.util.concurrent.atomic.AtomicReference<java.net.HttpURLConnection?>(null)
        if (autoRefresh && !usePollingFallback) {
            val streamThread = Thread({
                try {
                    val client = vm.getOrCreateClient(profile)
                    client.streamMjpg(
                        selectedMonitor,
                        8,
                        58,
                        960,
                        running,
                        connHolder,
                        object : RemoteClient.MjpgStreamListener {
                            override fun onMonitorsHeader(monitorsJson: String) {
                                try {
                                    val arr = JSONArray(monitorsJson)
                                    vm.uiHandler.post { if (running.get()) applyMonitorsArray(arr) }
                                } catch (_: Exception) {}
                            }

                            override fun onFrame(jpegBytes: ByteArray) {
                                val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return
                                val imgBmp = bmp.asImageBitmap()
                                vm.uiHandler.post {
                                    if (running.get()) {
                                        screenBitmap = imgBmp
                                        statusNote = ""
                                    }
                                }
                            }
                        }
                    )
                } catch (tofu: RemoteClient.UntrustedCertificateException) {
                    if (running.get()) {
                        vm.uiHandler.post {
                            vm.setPendingTofu(TofuPromptState(
                                profileId = profile.id,
                                host = profile.endpoint,
                                sha256 = tofu.sha256,
                                subject = tofu.subject,
                                pinMismatch = tofu.pinMismatch
                            ))
                            statusNote = vm.tr(tofu.message ?: "tofuTitle")
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) {
                        val code = e.message ?: "Error"
                        vm.uiHandler.post {
                            if (code == "mjpgUnsupported") {
                                usePollingFallback = true
                            } else {
                                statusNote = vm.tr(code)
                            }
                        }
                    }
                }
            }, "pcpr-mjpg-stream")
            streamThread.isDaemon = true
            streamThread.start()
        }
        onDispose {
            running.set(false)
            val activeConn = connHolder.getAndSet(null)
            if (activeConn != null) {
                Thread {
                    try { activeConn.disconnect() } catch (_: Exception) {}
                }.start()
            }
        }
    }

    LaunchedEffect(profile.id, selectedMonitor, autoRefresh, usePollingFallback) {
        if (!autoRefresh) {
            if (screenBitmap == null) captureScreen()
        } else if (usePollingFallback) {
            while (autoRefresh && usePollingFallback) {
                captureScreen()
                delay(650)
            }
        }
    }

        Surface(
            shape = RoundedCornerShape(if (isEmbedded) 20.dp else 24.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (isEmbedded) 10.dp else 14.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(R.drawable.ic_monitor),
                            contentDescription = null,
                            tint = palette.accentSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = vm.tr("screenViewBtn"),
                            color = palette.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (!isEmbedded && onDismiss != null) {
                        TextButton(onClick = onDismiss) { Text("✕", color = palette.textSecondary) }
                    }
                }

                if (monitorsList.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        monitorsList.forEach { (mid, mname) ->
                            FilterChip(
                                selected = selectedMonitor == mid,
                                onClick = { selectedMonitor = mid },
                                label = { Text(mname, fontSize = 11.sp) }
                            )
                        }
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 380.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.Black)
                        .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                ) {
                    val bmp = screenBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "PC Screen",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { imgSize = it }
                                .pointerInput(selectedMonitor, tapButton) {
                                    detectTapGestures { offset ->
                                        val nx = (offset.x / imgSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        val ny = (offset.y / imgSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        vm.runRpc(
                                            profile,
                                            JSONObject()
                                                .put("action", "screen.tap")
                                                .put("nx", nx.toDouble())
                                                .put("ny", ny.toDouble())
                                                .put("monitor", selectedMonitor)
                                                .put("button", tapButton),
                                            allowConcurrent = true
                                        ) {
                                            if (!autoRefresh || usePollingFallback) {
                                                vm.uiHandler.postDelayed({ captureScreen() }, 250)
                                            }
                                        }
                                    }
                                }
                        )
                    } else {
                        Text(
                            text = statusNote.ifEmpty { vm.tr("sending") },
                            color = palette.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("left" to vm.tr("screenTapLeft"), "right" to vm.tr("screenTapRight"), "double" to vm.tr("screenTapDouble")).forEach { (id, lbl) ->
                        val activeBtn = tapButton == id
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (activeBtn) palette.accent else palette.surface2,
                            modifier = Modifier.weight(1f).clickable { tapButton = id }
                        ) {
                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text(lbl, color = if (activeBtn) Color.White else palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = autoRefresh, onCheckedChange = { autoRefresh = it })
                        Spacer(Modifier.width(6.dp))
                        Text(vm.tr("screenAutoRefresh"), color = palette.textPrimary, fontSize = 12.sp)
                    }
                    Button(
                        onClick = { captureScreen() },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_camera),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(vm.tr("screenCaptureBtn"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
}

