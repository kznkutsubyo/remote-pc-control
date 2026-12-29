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
fun ExchangeTab(
    vm: MainViewModel,
    state: MainUiState,
    onLaunchUpload: (Intent) -> Unit,
    onLaunchDownload: (Intent) -> Unit,
    palette: RemoteThemePalette,
    profile: DeviceProfileModel?,
    onAddDevice: () -> Unit
) {
        val ctx = LocalContext.current
    if (profile == null) {
        EmptyDeviceOnboardingCard(
                vm = vm,
                palette = palette, onAddDevice = onAddDevice, onImportCode = {})
        return
    }

    val files = state.sharedFilesMap[profile.id]
    val filesError = state.sharedFilesErrors[profile.id]
    var noteText by remember(profile.id) {
        mutableStateOf(vm.prefs.getString("draft_${profile.id}", "") ?: "")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "tip_transfer") {
            CoachMarkTipBanner(
                    vm = vm,
                    palette = palette,
                tipKey = "transfer",
                message = vm.tr("tipTransfer"),
                refreshTick = state.tipRefreshTick
            )
        }
        // Upload & Shared Files Header Card
        item(key = "files_header_card") {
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = vm.tr("sharedFiles"),
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = vm.tr("fileLimit"),
                                color = palette.textSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                        IconButton(
                            onClick = { vm.refreshSharedFiles(profile) },
                            enabled = !state.busy
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh_cw),
                                contentDescription = vm.tr("refresh"),
                                tint = palette.accent
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surface2,
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = vm.tr("filesSaveLocationTitle"),
                                color = palette.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = vm.tr("filesSaveLocationBody"),
                                color = palette.textSecondary,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Button(
                        onClick = {
                            vm.pickerDevice = profile
                            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                type = "*/*"
                                addCategory(Intent.CATEGORY_OPENABLE)
                            }
                            onLaunchUpload(pick)
                        },
                        enabled = !state.transfer.active,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_upload),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(text = vm.tr("sendFile"), color = Color.White, fontWeight = FontWeight.Bold)
                    }

                    if (state.transfer.active) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.surface2,
                            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = state.transfer.title,
                                        color = palette.textPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = { vm.cancelActiveTransfer() },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(text = vm.tr("cancel"), color = palette.danger, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                if (state.transfer.total > 0L) {
                                    val frac = (state.transfer.bytes.toFloat() / state.transfer.total.toFloat()).coerceIn(0f, 1f)
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        color = palette.accent,
                                        trackColor = palette.border,
                                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "${(frac * 100).roundToInt()}% · ${vm.formatSize(state.transfer.bytes)} / ${vm.formatSize(state.transfer.total)}",
                                        color = palette.textSecondary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        color = palette.accent,
                                        trackColor = palette.border,
                                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = vm.formatSize(state.transfer.bytes),
                                        color = palette.textSecondary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = {
                            vm.runRpc(
                                profile,
                                JSONObject().put("action", "files.open_folder"),
                                historyLabel = vm.tr("openPcFolderHistory")
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_folder),
                            contentDescription = null,
                            tint = palette.accentSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = vm.tr("openPcFolderBtn"),
                            color = palette.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    when {
                        state.loadingFilesFor == profile.id -> {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = vm.tr("loadingFiles"),
                                color = palette.textSecondary,
                                fontSize = 12.5.sp
                            )
                        }
                        filesError != null -> {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = vm.tr("filesLoadFailed") + "\n" + filesError,
                                color = palette.danger,
                                fontSize = 12.5.sp
                            )
                        }
                        files == null -> {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = vm.tr("filesHint"),
                                color = palette.textSecondary,
                                fontSize = 12.5.sp
                            )
                        }
                        files.isEmpty() -> {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = vm.tr("emptyFiles"),
                                color = palette.textSecondary,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                }
            }
        }

        if (!files.isNullOrEmpty() && state.loadingFilesFor != profile.id && filesError == null) {
            items(
                items = files,
                key = { file -> "file_${file.name}" }
            ) { file ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.surface1,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_file_text),
                            contentDescription = null,
                            tint = palette.success,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = file.name,
                                color = palette.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = vm.formatSize(file.size),
                                color = palette.textSecondary,
                                fontSize = 11.sp
                            )
                        }
                        IconButton(
                            enabled = !state.transfer.active,
                            onClick = {
                                vm.pickerDevice = profile
                                vm.pendingDownloadName = file.name
                                val saveIntent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                    type = "application/octet-stream"
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    putExtra(Intent.EXTRA_TITLE, file.name)
                                }
                                onLaunchDownload(saveIntent)
                            }
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_download),
                                contentDescription = vm.tr("download"),
                                tint = palette.accent
                            )
                        }
                    }
                }
            }
        }

        // Shared Text / Clipboard Card
        item(key = "shared_text_card") {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = vm.tr("sharedText"),
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = noteText,
                    onValueChange = {
                        noteText = it
                        vm.prefs.edit().putString("draft_${profile.id}", it).apply()
                    },
                    placeholder = { Text(vm.tr("textHint")) },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            vm.runRpc(
                                profile,
                                JSONObject().put("action", "note.set").put("text", noteText),
                                historyLabel = vm.tr("sharedText")
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(text = vm.tr("send"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            vm.runRpc(profile, JSONObject().put("action", "note.get")) { res ->
                                val fetched = res.optString("text", "")
                                noteText = fetched
                                vm.prefs.edit().putString("draft_${profile.id}", fetched).apply()
                            }
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_download),
                            contentDescription = vm.tr("receiveText"),
                            tint = palette.success,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("PC Remote", noteText))
                            vm.setBanner(vm.tr("copied"), "success")
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_copy),
                            contentDescription = vm.tr("copyText"),
                            tint = palette.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val phoneClip = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: ""
                            val payloadText = noteText.ifEmpty { phoneClip }
                            if (payloadText.isNotEmpty()) {
                                vm.runRpc(
                                    profile,
                                    JSONObject().put("action", "clipboard.set").put("text", payloadText),
                                    historyLabel = vm.tr("pcClipboardSend")
                                ) {
                                    vm.setBanner(vm.tr("pcClipboardSynced"), "success")
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_copy),
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = vm.tr("pcClipboardSend"),
                            color = palette.textPrimary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            vm.runRpc(profile, JSONObject().put("action", "clipboard.get")) { res ->
                                val fetched = res.optString("text", "")
                                noteText = fetched
                                vm.prefs.edit().putString("draft_${profile.id}", fetched).apply()
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("PC Clipboard", fetched))
                                vm.setBanner(vm.tr("copied"), "success")
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_download),
                            contentDescription = null,
                            tint = palette.accentSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = vm.tr("pcClipboardPull"),
                            color = palette.textPrimary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        }
    }
}

// =========================================================================
// TAB 4: SETTINGS & DEVICES (Настройки и ПК)
// =========================================================================

