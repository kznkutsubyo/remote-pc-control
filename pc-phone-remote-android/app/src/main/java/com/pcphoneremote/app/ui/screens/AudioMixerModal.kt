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
fun AudioMixerModal(
    vm: MainViewModel,
    state: MainUiState,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel,
    onDismiss: () -> Unit
) {
    var devicesList by remember { mutableStateOf<List<Triple<String, String, Boolean>>>(emptyList()) }
    var sessionsList by remember { mutableStateOf<List<Triple<Int, String, Pair<Int, Boolean>>>>(emptyList()) }

    fun loadAudio() {
        vm.runRpc(profile, JSONObject().put("action", "audio.list"), allowConcurrent = true) { res ->
            val devs = res.optJSONArray("devices") ?: JSONArray()
            val dOut = mutableListOf<Triple<String, String, Boolean>>()
            for (i in 0 until devs.length()) {
                val o = devs.optJSONObject(i) ?: continue
                dOut.add(Triple(o.optString("id"), o.optString("name"), o.optBoolean("active", false)))
            }
            devicesList = dOut

            val sess = res.optJSONArray("sessions") ?: JSONArray()
            val sOut = mutableListOf<Triple<Int, String, Pair<Int, Boolean>>>()
            for (i in 0 until sess.length()) {
                val o = sess.optJSONObject(i) ?: continue
                sOut.add(Triple(o.optInt("pid"), o.optString("name"), Pair(o.optInt("volume", 100), o.optBoolean("muted", false))))
            }
            sessionsList = sOut
        }
    }

    LaunchedEffect(profile.id) { loadAudio() }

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
                    .heightIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "aud_hdr") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(R.drawable.ic_headphones),
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(vm.tr("audioMixerBtn"), color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { loadAudio() }) { Text(vm.tr("refresh"), color = palette.accent, fontSize = 12.sp) }
                    }
                }

                item(key = "aud_outputs_title") {
                    Text(vm.tr("audioOutputsTitle"), color = palette.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                items(
                    items = devicesList,
                    key = { (did, _, _) -> "aud_dev_$did" }
                ) { (did, dname, isActive) ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isActive) palette.accent.copy(alpha = 0.2f) else palette.surface2,
                        border = BorderStroke(1.dp, if (isActive) palette.accent else palette.border),
                        modifier = Modifier.fillMaxWidth().clickable {
                            vm.runRpc(profile, JSONObject().put("action", "audio.set_output").put("device_id", did), allowConcurrent = true) {
                                loadAudio()
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(if (isActive) R.drawable.ic_volume_2 else R.drawable.ic_volume_1),
                                contentDescription = null,
                                tint = if (isActive) palette.accent else palette.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = dname,
                                color = palette.textPrimary,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                }

                item(key = "aud_apps_title") {
                    Text(vm.tr("audioAppsTitle"), color = palette.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                items(
                    items = sessionsList,
                    key = { (pid, name, _) -> "aud_sess_${pid}_$name" }
                ) { (pid, name, volPair) ->
                    var curVol by remember(pid, volPair.first) { mutableFloatStateOf(volPair.first.toFloat()) }
                    var isMuted by remember(pid, volPair.second) { mutableStateOf(volPair.second) }
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(name, color = palette.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                isMuted = !isMuted
                                vm.runRpc(profile, JSONObject().put("action", "audio.set_app_volume").put("pid", pid).put("muted", isMuted), allowConcurrent = true)
                            }) {
                                Icon(
                                    painter = painterResource(if (isMuted) R.drawable.ic_action_mute else R.drawable.ic_volume_2),
                                    contentDescription = null,
                                    tint = if (isMuted) palette.danger else palette.accent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("${curVol.roundToInt()}%", fontSize = 12.sp)
                            }
                        }
                        Slider(
                            value = curVol,
                            onValueChange = { curVol = it },
                            valueRange = 0f..100f,
                            onValueChangeFinished = {
                                vm.runRpc(profile, JSONObject().put("action", "audio.set_app_volume").put("pid", pid).put("volume", curVol.roundToInt()), allowConcurrent = true)
                            }
                        )
                    }
                }

                item(key = "aud_close") {
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.surface2),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(vm.tr("cancel"), color = palette.textPrimary)
                    }
                }
            }
        }
    }
}
