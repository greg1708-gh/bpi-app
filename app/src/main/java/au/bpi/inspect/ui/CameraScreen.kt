package au.bpi.inspect.ui

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import au.bpi.inspect.BpiApp

/** Key used to hand photos taken here back to the finding screen. */
const val SHOTS = "shots"

/**
 * Built-in camera, locked to the lens, aspect ratio and resolution chosen in Settings
 * (default ultra-wide 0.6× · 3:4 · 12M). Stays open for several shots; full-size originals go to the Gallery.
 */
@Composable
fun CameraScreen(nav: NavHostController, jobId: Long) {
    val app = BpiApp.instance
    val p = app.prefs
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val job by app.db.jobs().byId(jobId).collectAsState(initial = null)
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }

    var shots by remember { mutableStateOf(listOf<String>()) }
    var busy by remember { mutableStateOf(false) }
    var lensNote by remember { mutableStateOf("") }
    var capture by remember { mutableStateOf(null as ImageCapture?) }
    var camera by remember { mutableStateOf(null as Camera?) }
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }

    val is43 = p.ratio.value == "3:4"
    val target = when (p.res.value) {
        "50M" -> Size(8160, 6120)
        "Highest" -> null
        else -> if (is43) Size(4000, 3000) else Size(4000, 2252)
    }
    val wantZoom = when {
        p.lens.value.startsWith("Ultra") -> 0f   // 0 = widest the phone allows
        p.lens.value.startsWith("Tele") -> 3f
        else -> 1f
    }

    fun finish() {
        if (shots.isNotEmpty()) nav.previousBackStackEntry?.savedStateHandle?.set(SHOTS, shots.joinToString("\n"))
        nav.popBackStack()
    }

    DisposableEffect(granted) {
        var provider: ProcessCameraProvider? = null
        if (granted) {
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                val pr = future.get(); provider = pr
                val rs = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(if (is43) AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        if (target == null) ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
                        else ResolutionStrategy(target, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                    ).build()
                val previewRs = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(if (is43) AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).build()
                val preview = Preview.Builder().setResolutionSelector(previewRs).build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val ic = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setResolutionSelector(rs).setJpegQuality(95).build()
                try {
                    pr.unbindAll()
                    val cam = pr.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, ic)
                    camera = cam; capture = ic
                    val zs = cam.cameraInfo.zoomState.value
                    val min = zs?.minZoomRatio ?: 1f
                    val max = zs?.maxZoomRatio ?: 1f
                    val z = if (wantZoom == 0f) min else wantZoom.coerceIn(min, max)
                    cam.cameraControl.setZoomRatio(z)
                    lensNote = if (wantZoom == 0f && min >= 0.99f) "This phone doesn't offer the ultra-wide lens to apps – switch to Samsung camera in Settings" else ""
                } catch (e: Exception) {
                    Toast.makeText(ctx, "Camera couldn't start: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }, ContextCompat.getMainExecutor(ctx))
        }
        onDispose { provider?.unbindAll() }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!granted) {
            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Camera permission is needed to take photos.", color = Color.White, fontSize = 16.sp)
                PrimaryButton("Allow camera") { ask.launch(Manifest.permission.CAMERA) }
                TextButton(onClick = { nav.popBackStack() }) { Text("Cancel", color = Color.White) }
            }
        } else {
            Box(Modifier.fillMaxWidth().aspectRatio(if (is43) 3f / 4f else 9f / 16f).align(Alignment.Center)) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            }
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { finish() }) { Text(if (shots.isEmpty()) "Cancel" else "Done (${shots.size})", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                    Text(
                        "${p.lens.value} · ${p.ratio.value} · ${p.res.value}", color = Color.White, fontSize = 13.sp,
                        modifier = Modifier.weight(1f).padding(start = 8.dp)
                    )
                }
                if (lensNote.isNotEmpty()) Text(lensNote, color = Color(0xFFFFD27A), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp))
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 24.dp, start = 24.dp, end = 24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (shots.isEmpty()) "" else "${shots.size} saved to Gallery", color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(80.dp).border(4.dp, Color.White, CircleShape).padding(8.dp)
                        .background(if (busy) Color.Gray else Color.White, CircleShape)
                        .clickable(enabled = !busy && capture != null && job != null) {
                            val ic = capture ?: return@clickable
                            val j = job ?: return@clickable
                            busy = true
                            val opts = ImageCapture.OutputFileOptions.Builder(
                                ctx.contentResolver, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Actions.photoValues(j)
                            ).build()
                            ic.takePicture(opts, ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(out: ImageCapture.OutputFileResults) {
                                    out.savedUri?.let { shots = shots + it.toString() }
                                    busy = false
                                }
                                override fun onError(e: ImageCaptureException) {
                                    busy = false
                                    Toast.makeText(ctx, "Photo failed: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            })
                        }
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (shots.isNotEmpty()) Text(
                        "Done", color = C.Ink, fontWeight = FontWeight.Bold,
                        modifier = Modifier.background(Color.White, RoundedCornerShape(20.dp)).clickable { finish() }.padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}
