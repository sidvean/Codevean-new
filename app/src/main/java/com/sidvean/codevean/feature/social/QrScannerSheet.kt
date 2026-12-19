package com.sidvean.codevean.feature.social

import android.Manifest
import android.content.pm.PackageManager
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.sidvean.codevean.core.designsystem.LocalReducedMotion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private val ScannerRedDot = Color(0xFFFF2A3C)

/**
 * Full-screen CameraX + pure-JVM ZXing QR Scanner.
 * Features a rounded Red Dot scanning frame, flashlight toggle, and zero-permission Android Photo
 * Picker "Scan from Gallery" button. Never loads ML Kit binaries.
 */
@Composable
fun QrScannerOverlay(
    onHandleScanned: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = rememberCodeveanHaptics()
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasRequestedPermission by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }
    val scanConsumed = remember { AtomicBoolean(false) }
    val isDisposed = remember { AtomicBoolean(false) }

    BackHandler(onBack = onDismiss)

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !hasRequestedPermission) {
            hasRequestedPermission = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Zero-permission Android Photo Picker for decoding a shared QR screenshot
    val galleryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val rawText = SocialQrCodec.decodeQrFromGalleryUri(context, uri)
            val parsedHandle = SocialQrCodec.parseProfileHandle(rawText)
            if (parsedHandle != null && scanConsumed.compareAndSet(false, true)) {
                haptics.navTick()
                onHandleScanned(parsedHandle)
            } else {
                feedbackBanner = context.getString(R.string.social_qr_invalid_code)
            }
        }
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose {
            isDisposed.set(true)
            runCatching { activeCamera?.cameraControl?.enableTorch(false) }
            runCatching { cameraProvider?.unbindAll() }
            runCatching { analysisExecutor.shutdown() }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF050505))
            .testTag("qr_scanner_screen")
    ) {
        if (hasCameraPermission) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    val previewView = PreviewView(viewContext).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        setOnTouchListener { view, event ->
                            when (event.action) {
                                MotionEvent.ACTION_DOWN -> true
                                MotionEvent.ACTION_UP -> {
                                    view.performClick()
                                    val camera = activeCamera
                                    if (camera != null) {
                                        runCatching {
                                            val point = meteringPointFactory.createPoint(event.x, event.y)
                                            val action = FocusMeteringAction.Builder(
                                                point,
                                                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                                            )
                                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                                .build()
                                            camera.cameraControl.startFocusAndMetering(action)
                                        }
                                    }
                                    true
                                }
                                else -> false
                            }
                        }
                    }
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(viewContext)
                    cameraProviderFuture.addListener(
                        {
                            runCatching {
                                val provider = cameraProviderFuture.get()
                                if (isDisposed.get()) {
                                    provider.unbindAll()
                                    return@runCatching
                                }
                                cameraProvider = provider
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                val analysis = ImageAnalysis.Builder()
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                    try {
                                        if (scanConsumed.get() || isDisposed.get()) return@setAnalyzer
                                        val plane = imageProxy.planes.firstOrNull() ?: return@setAnalyzer
                                        val decoded = SocialQrCodec.decodeQrFromYuvPlane(
                                            buffer = plane.buffer,
                                            width = imageProxy.width,
                                            height = imageProxy.height,
                                            rowStride = plane.rowStride,
                                            pixelStride = plane.pixelStride
                                        )
                                        val parsedHandle = SocialQrCodec.parseProfileHandle(decoded)
                                        if (parsedHandle != null && scanConsumed.compareAndSet(false, true)) {
                                            previewView.post {
                                                haptics.navTick()
                                                onHandleScanned(parsedHandle)
                                            }
                                        }
                                    } finally {
                                        imageProxy.close()
                                    }
                                }
                                provider.unbindAll()
                                val camera = provider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    analysis
                                )
                                activeCamera = camera
                            }
                        },
                        ContextCompat.getMainExecutor(viewContext)
                    )
                    previewView
                }
            )

            // Dark scrim + rounded Red Dot scanning frame
            val reducedMotion = LocalReducedMotion.current
            val scanFraction = if (reducedMotion) {
                0.5f
            } else {
                val scanTransition = rememberInfiniteTransition(label = "qr_scan_line")
                val fraction by scanTransition.animateFloat(
                    initialValue = 0.08f,
                    targetValue = 0.92f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 2200, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "qr_scan_y"
                )
                fraction
            }
            Canvas(modifier = Modifier.fillMaxSize()) {
                val frameSide = (size.minDimension * 0.68f).coerceIn(220.dp.toPx(), 300.dp.toPx())
                val left = (size.width - frameSide) / 2f
                val top = (size.height - frameSide) / 2f - 28.dp.toPx()
                val radius = 24.dp.toPx()

                // Outer translucent carbon veil
                drawRect(color = Color.Black.copy(alpha = 0.45f))

                // Rounded Red Dot scanning frame
                drawRoundRect(
                    color = ScannerRedDot,
                    topLeft = Offset(left, top),
                    size = Size(frameSide, frameSide),
                    cornerRadius = CornerRadius(radius, radius),
                    style = Stroke(width = 3.dp.toPx())
                )

                // Subtle sweeping laser line
                val lineY = top + frameSide * scanFraction
                drawLine(
                    color = ScannerRedDot.copy(alpha = 0.78f),
                    start = Offset(left + 18.dp.toPx(), lineY),
                    end = Offset(left + frameSide - 18.dp.toPx(), lineY),
                    strokeWidth = 2.dp.toPx()
                )
            }
        } else {
            // Permission denied / fallback view still offers Scan from Gallery
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = stringResource(R.string.social_qr_camera_permission_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                PrimaryPillButton(
                    text = stringResource(R.string.social_qr_grant_camera),
                    onClick = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                    modifier = Modifier.testTag("qr_scanner_grant_camera_button")
                )
            }
        }

        // Top controls: Close + Flashlight toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color(0xB30C0C0C))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .testTag("qr_scanner_close_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.sheet_close_cd),
                    tint = Color.White
                )
            }

            Text(
                text = stringResource(R.string.social_qr_scan_title),
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.sp
                ),
                color = Color.White
            )

            IconButton(
                onClick = {
                    val cam = activeCamera ?: return@IconButton
                    if (cam.cameraInfo.hasFlashUnit()) {
                        val next = !torchEnabled
                        torchEnabled = next
                        cam.cameraControl.enableTorch(next)
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (torchEnabled) ScannerRedDot else Color(0xB30C0C0C))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .testTag("qr_scanner_torch_button")
            ) {
                Icon(
                    imageVector = if (torchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                    contentDescription = stringResource(R.string.social_qr_torch_cd),
                    tint = Color.White
                )
            }
        }

        // Bottom bar: feedback + "Scan from Gallery"
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            feedbackBanner?.let { msg ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(ScannerRedDot.copy(alpha = 0.92f))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = msg,
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = Color.White
                    )
                }
            }

            SecondaryPillButton(
                text = stringResource(R.string.social_qr_scan_from_gallery),
                leadingIcon = Icons.Outlined.PhotoLibrary,
                onClick = {
                    haptics.navTick()
                    feedbackBanner = null
                    galleryPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("qr_scanner_gallery_button")
            )
        }
    }
}
