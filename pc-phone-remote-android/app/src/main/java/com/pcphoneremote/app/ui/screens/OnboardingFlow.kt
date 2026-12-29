package com.pcphoneremote.app.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.pcphoneremote.app.R
import com.pcphoneremote.app.ui.theme.RemoteThemePalette
import com.pcphoneremote.app.ui.viewmodel.MainViewModel
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun EmptyDeviceOnboardingCard(
    vm: MainViewModel,
    palette: RemoteThemePalette,
    onAddDevice: () -> Unit,
    onImportCode: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(R.drawable.ic_launcher),
            contentDescription = null,
            modifier = Modifier
                .size(80.dp)
                .clip(RoundedCornerShape(22.dp))
        )
        Spacer(Modifier.height(18.dp))
        Text(
            text = vm.tr("onboardingTitle"),
            color = palette.textPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = vm.tr("onboardingSubtitle"),
            color = palette.textSecondary,
            fontSize = 13.5.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = { vm.launchQrScanner() },
            colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_qr_scan),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = vm.tr("scanQrCameraBtn"),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = { vm.setShowScanNetworkModal(true) },
            shape = RoundedCornerShape(14.dp),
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
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = vm.tr("scanNetworkBtn"),
                color = palette.accent,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onAddDevice,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = vm.tr("addProfileTitle") }
        ) {
            Text(
                text = vm.tr("addProfileTitle"),
                color = palette.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onImportCode,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = vm.tr("importProfileTitle"),
                color = palette.textPrimary,
                fontSize = 14.sp
            )
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { vm.showOnboardingTourModal() }) {
            Icon(
                painter = painterResource(R.drawable.ic_lightbulb),
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = vm.tr("tourTitle"),
                color = palette.accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun CoachMarkTipBanner(
    vm: MainViewModel,
    palette: RemoteThemePalette,
    tipKey: String,
    message: String,
    refreshTick: Int
) {
    val visible = remember(tipKey, refreshTick) { !vm.isTipDismissed(tipKey) }
    AnimatedVisibility(visible = visible) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = palette.accent.copy(alpha = if (palette.isLight) 0.10f else 0.14f),
            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.42f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lightbulb),
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(16.dp)
                )
                Text(
                    text = message,
                    color = palette.textPrimary,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { vm.dismissTip(tipKey) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "✕",
                        color = palette.textSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun FirstTimeOnboardingModal(
    vm: MainViewModel,
    palette: RemoteThemePalette,
    onFinish: () -> Unit
) {
    var step by remember { mutableIntStateOf(0) }
    val steps = listOf(
        Triple(R.drawable.ic_search to palette.accentSecondary, vm.tr("tourStep1Title"), vm.tr("tourStep1Body")),
        Triple(R.drawable.ic_shield to palette.success, vm.tr("tourStep2Title"), vm.tr("tourStep2Body")),
        Triple(R.drawable.ic_keyboard to palette.accent, vm.tr("tourStep3Title"), vm.tr("tourStep3Body")),
        Triple(R.drawable.ic_bolt to palette.warning, vm.tr("tourStep4Title"), vm.tr("tourStep4Body"))
    )
    val (iconSpec, stepTitle, stepBody) = steps[step]
    val (stepIconRes, stepIconTint) = iconSpec

    Dialog(onDismissRequest = onFinish) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher),
                    contentDescription = null,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(18.dp))
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = vm.tr("tourTitle"),
                    color = palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(12.dp))
                Icon(
                    painter = painterResource(stepIconRes),
                    contentDescription = null,
                    tint = stepIconTint,
                    modifier = Modifier.size(30.dp)
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = stepTitle,
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stepBody,
                    color = palette.textSecondary,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(18.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in steps.indices) {
                        Box(
                            modifier = Modifier
                                .width(if (i == step) 20.dp else 8.dp)
                                .height(8.dp)
                                .clip(CircleShape)
                                .background(if (i == step) palette.accent else palette.border)
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (step > 0) {
                        TextButton(onClick = { step-- }) {
                            Text(text = vm.tr("tourPrev"), color = palette.textSecondary)
                        }
                    } else {
                        TextButton(onClick = onFinish) {
                            Text(text = vm.tr("tourDone"), color = palette.textSecondary, fontSize = 12.sp)
                        }
                    }

                    Button(
                        onClick = { if (step < steps.lastIndex) step++ else onFinish() },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            text = vm.tr(if (step < steps.lastIndex) "tourNext" else "tourDone"),
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@SuppressLint("UnsafeOptInUsageError")
@Composable
fun QrCameraScannerModal(
    vm: MainViewModel,
    palette: RemoteThemePalette,
    onResult: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCameraPerm = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) {
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val delivered = remember { AtomicBoolean(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = palette.surface1,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .wrapContentHeight()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(R.drawable.ic_qr_scan),
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = vm.tr("scanQrCameraBtn"),
                            color = palette.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text(vm.tr("cancel"), color = palette.textSecondary)
                    }
                }

                Text(
                    text = vm.tr("scanQrCameraPrompt"),
                    color = palette.textSecondary,
                    fontSize = 13.sp
                )

                if (hasCameraPerm) {
                    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
                    val scanner = remember {
                        BarcodeScanning.getClient(
                            BarcodeScannerOptions.Builder()
                                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                                .build()
                        )
                    }
                    DisposableEffect(Unit) {
                        onDispose {
                            try { scanner.close() } catch (_: Exception) {}
                            analysisExecutor.shutdownNow()
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.Black)
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                val previewView = PreviewView(ctx)
                                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                                cameraProviderFuture.addListener({
                                    try {
                                        val cameraProvider = cameraProviderFuture.get()
                                        val preview = Preview.Builder().build().also {
                                            it.setSurfaceProvider(previewView.surfaceProvider)
                                        }
                                        val analysis = ImageAnalysis.Builder()
                                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                            .build()
                                        analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                            val mediaImg = imageProxy.image
                                            if (mediaImg != null && !delivered.get()) {
                                                val input = InputImage.fromMediaImage(
                                                    mediaImg,
                                                    imageProxy.imageInfo.rotationDegrees
                                                )
                                                scanner.process(input)
                                                    .addOnSuccessListener { barcodes ->
                                                        val raw = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
                                                        if (!raw.isNullOrBlank() && delivered.compareAndSet(false, true)) {
                                                            vm.uiHandler.post { onResult(raw) }
                                                        }
                                                    }
                                                    .addOnCompleteListener {
                                                        imageProxy.close()
                                                    }
                                            } else {
                                                imageProxy.close()
                                            }
                                        }
                                        cameraProvider.unbindAll()
                                        cameraProvider.bindToLifecycle(
                                            lifecycleOwner,
                                            CameraSelector.DEFAULT_BACK_CAMERA,
                                            preview,
                                            analysis
                                        )
                                    } catch (_: Exception) {
                                    }
                                }, ContextCompat.getMainExecutor(ctx))
                                previewView
                            }
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.surface2,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = vm.tr("cameraPermissionNeeded"),
                                color = palette.textSecondary,
                                fontSize = 13.sp
                            )
                            Button(
                                onClick = { permLauncher.launch(Manifest.permission.CAMERA) },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(vm.tr("scanQrCameraBtn"), color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}
