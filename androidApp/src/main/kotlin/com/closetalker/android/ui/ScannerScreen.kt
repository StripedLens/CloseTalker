package com.closetalker.android.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerShapes
import com.closetalker.android.ui.theme.CloseTalkerSizes
import com.closetalker.android.ui.theme.CloseTalkerSpacing
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
internal fun ScannerScreen(onCode: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    fun isGranted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    var granted by remember { mutableStateOf(isGranted()) }
    var blocked by remember { mutableStateOf(false) }
    var cameraFailed by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        granted = allowed
        blocked = !allowed && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = isGranted() }

    Box(modifier = Modifier.fillMaxSize().background(CloseTalkerColors.CameraBackdrop)) {
        if (granted && !cameraFailed) {
            CameraPreview(onCode = onCode, onFailed = { cameraFailed = true })
            Column(
                modifier = Modifier.align(Alignment.Center).padding(CloseTalkerSpacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.lg),
            ) {
                Box(
                    Modifier
                        .size(CloseTalkerSizes.scannerFrame)
                        .border(
                            CloseTalkerSizes.scannerFrameStroke,
                            CloseTalkerColors.CameraFrame,
                            CloseTalkerShapes.card,
                        ),
                )
                Text(
                    "On the other phone, open My code. Point the camera at it.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = CloseTalkerColors.CameraFrame,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .background(CloseTalkerColors.CameraBackdrop.copy(alpha = 0.6f), CloseTalkerShapes.small)
                        .padding(CloseTalkerSpacing.sm),
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(max = CloseTalkerSizes.contentMaxWidth)
                    .padding(CloseTalkerSpacing.lg),
            ) {
                when {
                    cameraFailed -> Notice(
                        tone = NoticeTone.CAUTION,
                        title = "The camera isn't available",
                        message = "Close other apps that use it and try again. You can also use Find someone by code on Nearby.",
                        actionLabel = "Try again",
                        onAction = { cameraFailed = false },
                    )

                    blocked -> Notice(
                        tone = NoticeTone.CAUTION,
                        title = "Camera access is turned off",
                        message = "Allow Camera in settings to scan codes. CloseTalker never saves pictures.",
                        actionLabel = "Open settings",
                        onAction = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    ),
                                )
                            }
                        },
                    )

                    else -> Notice(
                        tone = NoticeTone.INFO,
                        title = "Allow the camera to scan codes",
                        message = "It's used only while this screen is open. CloseTalker never saves pictures.",
                        actionLabel = "Allow",
                        onAction = { launcher.launch(Manifest.permission.CAMERA) },
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .windowInsetsPadding(CloseTalkerWindowInsets.topBarInsets)
                .padding(CloseTalkerSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackButton(onClose, tint = CloseTalkerColors.CameraFrame)
            Text(
                "Scan their code",
                style = MaterialTheme.typography.titleLarge,
                color = CloseTalkerColors.CameraFrame,
                modifier = Modifier.semantics { heading() },
            )
        }
    }
}

@Composable
private fun CameraPreview(onCode: (String) -> Unit, onFailed: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnCode by rememberUpdatedState(onCode)
    val currentOnFailed by rememberUpdatedState(onFailed)
    val previewView = remember { PreviewView(context) }

    DisposableEffect(lifecycleOwner) {
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val analysisExecutor = Executors.newSingleThreadExecutor()
        val disposed = AtomicBoolean(false)
        var provider: ProcessCameraProvider? = null
        val preview = Preview.Builder().build().apply { surfaceProvider = previewView.surfaceProvider }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                // The codes are dense, and the default analysis size is too coarse to read them.
                ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(
                        Size(1280, 720),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                    ),
                ).build(),
            )
            .build()
        analysis.setAnalyzer(
            analysisExecutor,
            QrAnalyzer { text -> mainExecutor.execute { if (!disposed.getAndSet(true)) currentOnCode(text) } },
        )

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (disposed.get()) return@addListener
            runCatching {
                val ready = future.get()
                provider = ready
                val camera = if (ready.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                ready.bindToLifecycle(lifecycleOwner, camera, preview, analysis)
            }.onFailure { currentOnFailed() }
        }, mainExecutor)

        onDispose {
            disposed.set(true)
            provider?.unbind(preview, analysis)
            analysis.clearAnalyzer()
            analysisExecutor.shutdown()
        }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}

/** Reads QR codes from camera frames in memory. Frames are never stored. */
internal class QrAnalyzer(private val onText: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val reader = QRCodeReader()

    override fun analyze(image: ImageProxy) {
        image.use {
            val plane = it.planes[0]
            val luminance = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
            decode(luminance, plane.rowStride, it.width, it.height)?.let(onText)
        }
    }

    fun decode(luminance: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        // The last row may be shorter than the stride, so pad before handing it to ZXing.
        val padded = if (luminance.size < rowStride * height) luminance.copyOf(rowStride * height) else luminance
        val source = PlanarYUVLuminanceSource(padded, rowStride, height, 0, 0, width, height, false)
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), HINTS).text
        } catch (_: NotFoundException) {
            null
        } catch (_: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }

    private companion object {
        val HINTS = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
