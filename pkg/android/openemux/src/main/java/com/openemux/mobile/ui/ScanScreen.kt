package com.openemux.mobile.ui

import android.content.Context
import android.util.Size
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openemux.mobile.netplay.JoinLink
import com.openemux.mobile.netplay.JoinLinkException
import com.openemux.mobile.netplay.QrScan
import com.openemux.mobile.netplay.ScanJudge
import com.openemux.mobile.netplay.ScanOutcome
import com.retroarch.R
import java.util.concurrent.Executors

/**
 * Play together's QR scanner (issue 1355), over the join page: the camera, and the first join link it reads goes to
 * [onFound]. A code that is not one says why and the scanner stays, for the player to aim at the right one. The camera
 * is let go as soon as the scanner closes. Call it only with the camera permission granted.
 */
@Composable
fun ScanDialog(onFound: (JoinLink.Target) -> Unit, onCancel: () -> Unit) {
    val judge = remember { ScanJudge() }
    var message by remember { mutableStateOf<Int?>(null) }
    Dialog(onCancel, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        ScanOverlay(message?.let { stringResource(it) }, onCancel) {
            CameraFrames(
                onText = { text ->
                    when (val outcome = judge.onText(text)) {
                        is ScanOutcome.Fill -> onFound(outcome.target)
                        is ScanOutcome.Wrong -> message = scanMessage(outcome.reason)
                        ScanOutcome.Unusable -> message = R.string.netplay_scan_address
                        null -> Unit
                    }
                },
                onFailed = { message = R.string.netplay_scan_camera_failed },
            )
        }
    }
}

/** What the scanner says of a code it cannot join with. */
fun scanMessage(reason: JoinLinkException.Reason): Int = when (reason) {
    JoinLinkException.Reason.VERSION -> R.string.netplay_scan_newer
    JoinLinkException.Reason.INVALID -> R.string.netplay_scan_not_openemux
}

/**
 * The scanner's page around the camera's [preview]: the title and the hint at the top, the viewfinder in the middle,
 * [message] (why the last code read was not one) and Cancel at the bottom. Stateless, for the lookbook.
 */
@Composable
fun ScanOverlay(message: String?, onCancel: () -> Unit, preview: @Composable () -> Unit) {
    val scrim = Color.Black.copy(alpha = 0.62f)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        preview()
        Box(
            Modifier.align(Alignment.Center).size(VIEWFINDER).border(3.dp, Color.White, RoundedCornerShape(24.dp)),
        )
        Column(
            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(scrim, Color.Transparent)))
                .statusBarsPadding().padding(horizontal = 24.dp).padding(top = 16.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.netplay_scan_title), style = Type.Title.copy(color = Color.White, textAlign = TextAlign.Center))
            Text(
                stringResource(R.string.netplay_scan_hint),
                style = Type.Small.copy(color = Color.White, textAlign = TextAlign.Center),
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, scrim)))
                .navigationBarsPadding().padding(horizontal = 24.dp).padding(top = 32.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (message != null) {
                Text(
                    message,
                    style = Type.Small.copy(color = Oe.Text),
                    modifier = Modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(12.dp.themed)).background(Oe.Sheet)
                        .padding(horizontal = 14.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            SecondaryButton(stringResource(R.string.netplay_cancel), onCancel, Modifier.widthIn(max = 420.dp).fillMaxWidth())
        }
    }
}

/** The viewfinder's square: where a phone held at arm's length puts the other screen's code. */
private val VIEWFINDER = 240.dp

/**
 * The back camera's preview (the front one on a device with no other), and the text of every QR code its frames show
 * to [onText], on the main thread. [onFailed] when the camera cannot be opened.
 */
@Composable
private fun CameraFrames(onText: (String) -> Unit, onFailed: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val text by rememberUpdatedState(onText)
    val failed by rememberUpdatedState(onFailed)
    val view = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // A TextureView: the preview sits in a Compose dialog, under the overlay drawn over it.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    DisposableEffect(owner) {
        val decoder = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        var provider: ProcessCameraProvider? = null
        var imageAnalysis: ImageAnalysis? = null
        var gone = false
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (gone) return@addListener
            try {
                val cameras = future.get().also { provider = it }
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(
                        ResolutionSelector.Builder().setResolutionStrategy(
                            ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                        ).build(),
                    ).build()
                analysis.setAnalyzer(decoder) { image ->
                    val read = image.use(::frameText)
                    if (read != null) main.execute { if (!gone) text(read) }
                }
                val selector = if (cameras.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA
                    else CameraSelector.DEFAULT_FRONT_CAMERA
                cameras.unbindAll()
                imageAnalysis = analysis
                val camera = cameras.bindToLifecycle(owner, selector, preview, analysis)
                // A camera that fails after binding (in use by another app, disabled by policy) says so here, not by throwing.
                camera.cameraInfo.cameraState.observe(owner) { state -> if (state.error != null && !gone) failed() }
            } catch (e: Exception) {
                failed()
            }
        }, main)
        onDispose {
            gone = true
            // No frame may reach the decoder once it is shut down.
            imageAnalysis?.clearAnalyzer()
            provider?.unbindAll()
            decoder.shutdown()
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

/** The QR code's text in [image], read from its luminance plane, or null. */
private fun frameText(image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer.duplicate().apply { rewind() }
    val luma = ByteArray(buffer.remaining()).also { buffer.get(it) }
    return QrScan.decode(luma, plane.rowStride, image.width, image.height)
}

/** Whether this device has a camera to scan with: phones do, most TVs do not. */
fun hasCamera(context: Context): Boolean =
    context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)
