package app.universalmedia.feature.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.video.AudioConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Grid3x3
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.universalmedia.media.download.PrivateLibrary
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.delay

/** What a finished capture produced, for the caller to add to the library. */
data class CameraCapture(val uri: Uri, val title: String, val mimeType: String, val isVideo: Boolean)

/**
 * A private camera: photos and video are written straight into the app's hidden library,
 * never the phone's camera roll, and carry no location data. Tap to focus and pinch to zoom
 * come from the preview itself.
 */
@Composable
fun CameraScreen(
    onClose: () -> Unit,
    onCaptured: (CameraCapture) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        hasPermission = grants[Manifest.permission.CAMERA] == true
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }

    if (!hasPermission) {
        PermissionPrompt(onGrant = { permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }, onClose = onClose)
        return
    }

    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.VIDEO_CAPTURE)
        }
    }
    DisposableEffect(lifecycleOwner) {
        controller.bindToLifecycle(lifecycleOwner)
        onDispose { controller.unbind() }
    }

    var videoMode by remember { mutableStateOf(false) }
    var front by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    var micOn by remember { mutableStateOf(true) }
    var grid by remember { mutableStateOf(false) }
    var timerSeconds by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(0) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var paused by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(front) {
        controller.cameraSelector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
    }
    LaunchedEffect(torch) { controller.enableTorch(torch) }

    fun doCapture() {
        if (busy) return
        if (videoMode) {
            if (recording != null) {
                recording?.stop()
                return
            }
            busy = true
            recording = startRecording(context, controller, micOn) { capture ->
                busy = false
                recording = null
                paused = false
                if (capture != null) onCaptured(capture)
            }
            busy = false
        } else {
            busy = true
            takePhoto(context, controller) { capture ->
                busy = false
                if (capture != null) onCaptured(capture)
            }
        }
    }

    fun triggerWithTimer() {
        if (timerSeconds <= 0 || recording != null) {
            doCapture()
        } else {
            countdown = timerSeconds
        }
    }

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            countdown -= 1
            if (countdown == 0) doCapture()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    this.controller = controller
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (grid) RuleOfThirds(Modifier.fillMaxSize())

        if (countdown > 0) {
            Text(
                countdown.toString(),
                color = Color.White,
                style = MaterialTheme.typography.displayLarge,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Top controls.
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { recording?.stop(); onClose() }) {
                Icon(Icons.Rounded.Close, contentDescription = "Close camera", tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            if (!front) {
                IconButton(onClick = { torch = !torch }) {
                    Icon(if (torch) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff, contentDescription = "Flash", tint = Color.White)
                }
            }
            IconButton(onClick = { grid = !grid }) {
                Icon(Icons.Rounded.Grid3x3, contentDescription = "Grid", tint = if (grid) MaterialTheme.colorScheme.primary else Color.White)
            }
            if (videoMode) {
                IconButton(onClick = { micOn = !micOn }, enabled = recording == null) {
                    Icon(if (micOn) Icons.Rounded.Mic else Icons.Rounded.MicOff, contentDescription = "Microphone", tint = Color.White)
                }
            }
            IconButton(onClick = { timerSeconds = nextTimer(timerSeconds) }) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Timer, contentDescription = "Self-timer", tint = if (timerSeconds > 0) MaterialTheme.colorScheme.primary else Color.White)
                    if (timerSeconds > 0) Text("${timerSeconds}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        // Bottom controls.
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Photo / Video switch (hidden while recording).
            if (recording == null) {
                Row(
                    Modifier.padding(bottom = 16.dp).background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(20.dp)).padding(4.dp),
                ) {
                    ModeChip("Photo", !videoMode) { videoMode = false }
                    ModeChip("Video", videoMode) { videoMode = true }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(64.dp))
                // Shutter.
                Box(
                    Modifier
                        .size(76.dp)
                        .border(4.dp, Color.White, CircleShape)
                        .padding(6.dp)
                        .clickable { triggerWithTimer() },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(if (videoMode) Color.Red else Color.White, if (recording != null) RoundedCornerShape(8.dp) else CircleShape),
                    )
                }
                // Pause/resume (video) or flip (photo).
                Box(Modifier.width(64.dp), contentAlignment = Alignment.Center) {
                    if (recording != null) {
                        IconButton(onClick = {
                            val r = recording ?: return@IconButton
                            if (paused) { r.resume(); paused = false } else { r.pause(); paused = true }
                        }) {
                            Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, contentDescription = "Pause/resume", tint = Color.White)
                        }
                    } else {
                        IconButton(onClick = { front = !front }) {
                            Icon(Icons.Rounded.Cameraswitch, contentDescription = "Switch camera", tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) Color.Black else Color.White,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .clickable(onClick = onClick)
            .background(if (selected) Color.White else Color.Transparent, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun RuleOfThirds(modifier: Modifier) {
    Canvas(modifier) {
        val c = Color.White.copy(alpha = 0.3f)
        for (i in 1..2) {
            val x = size.width * i / 3
            val y = size.height * i / 3
            drawLine(c, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 1f)
            drawLine(c, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f)
        }
    }
}

@Composable
private fun PermissionPrompt(onGrant: () -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Text("Camera access is needed", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.size(12.dp))
            Text(
                "Photos and videos are saved privately inside the app, never to your camera roll.",
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.size(16.dp))
            Row {
                TextButton(onClick = onClose) { Text("Not now") }
                TextButton(onClick = onGrant) { Text("Allow") }
            }
        }
    }
}

private fun nextTimer(current: Int): Int = when (current) {
    0 -> 3
    3 -> 10
    else -> 0
}

private fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())

private fun takePhoto(context: Context, controller: LifecycleCameraController, done: (CameraCapture?) -> Unit) {
    val dir = File(context.filesDir, "library/Camera").apply { mkdirs() }
    val file = File(dir, "IMG_${stamp()}.jpg")
    val options = androidx.camera.core.ImageCapture.OutputFileOptions.Builder(file).build()
    controller.takePicture(
        options,
        ContextCompat.getMainExecutor(context),
        object : androidx.camera.core.ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: androidx.camera.core.ImageCapture.OutputFileResults) {
                val uri = androidx.core.content.FileProvider.getUriForFile(context, PrivateLibrary.authority(context), file)
                done(CameraCapture(uri, file.nameWithoutExtension, "image/jpeg", isVideo = false))
            }

            override fun onError(exception: androidx.camera.core.ImageCaptureException) {
                file.delete()
                done(null)
            }
        },
    )
}

private fun startRecording(
    context: Context,
    controller: LifecycleCameraController,
    micOn: Boolean,
    done: (CameraCapture?) -> Unit,
): Recording {
    val dir = File(context.filesDir, "library/Videos").apply { mkdirs() }
    val file = File(dir, "VID_${stamp()}.mp4")
    val output = FileOutputOptions.Builder(file).build()
    val audio = if (micOn &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    ) {
        AudioConfig.create(true)
    } else {
        AudioConfig.AUDIO_DISABLED
    }
    return controller.startRecording(output, audio, ContextCompat.getMainExecutor(context)) { event ->
        if (event is VideoRecordEvent.Finalize) {
            // Leaving the camera, locking the phone or running out of space ends a recording with an
            // "error", but what was filmed up to then is complete and must be kept.
            val usable = !event.hasError() || event.error in setOf(
                VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE,
                VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE,
                VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED,
                VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED,
            )
            if (!usable || file.length() == 0L) {
                file.delete()
                done(null)
            } else {
                val uri = androidx.core.content.FileProvider.getUriForFile(context, PrivateLibrary.authority(context), file)
                done(CameraCapture(uri, file.nameWithoutExtension, "video/mp4", isVideo = true))
            }
        }
    }
}
