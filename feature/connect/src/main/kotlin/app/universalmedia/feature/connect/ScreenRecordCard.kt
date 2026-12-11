package app.universalmedia.feature.connect

import android.media.projection.MediaProjectionManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.universalmedia.media.mirror.ScreenRecordState
import app.universalmedia.media.mirror.ScreenRecordStatus
import app.universalmedia.media.mirror.ScreenRecorderService

/**
 * Records the phone's screen into the private library. Apps that protect their video record as a
 * black screen — that's the operating system's protection, not something the app works around.
 */
@Composable
internal fun ScreenRecordCard() {
    val context = LocalContext.current
    val status by ScreenRecordState.status.collectAsStateWithLifecycle()
    var micOn by remember { mutableStateOf(false) }
    val recording = status is ScreenRecordStatus.Recording

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            ScreenRecorderService.start(context, result.resultCode, data, micOn)
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micOn = it }

    LaunchedEffect(status) {
        (status as? ScreenRecordStatus.Finished)?.let {
            Toast.makeText(context, "Screen recording saved to your library", Toast.LENGTH_SHORT).show()
        }
        (status as? ScreenRecordStatus.Failed)?.let {
            Toast.makeText(context, it.reason, Toast.LENGTH_LONG).show()
            ScreenRecordState.consumeFinished()
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Record screen", style = MaterialTheme.typography.titleMedium)
            Text(
                "Saves straight into your private library. Protected apps (most paid streaming) record as a black screen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.padding(4.dp))
            if (!recording) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Record microphone", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = micOn,
                        onCheckedChange = { want ->
                            if (want) micPermission.launch(android.Manifest.permission.RECORD_AUDIO) else micOn = false
                        },
                    )
                }
                Spacer(Modifier.padding(4.dp))
                Button(onClick = {
                    val manager = context.getSystemService(MediaProjectionManager::class.java) ?: return@Button
                    consent.launch(manager.createScreenCaptureIntent())
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.FiberManualRecord, contentDescription = null, tint = Color.Red)
                    Spacer(Modifier.width(8.dp))
                    Text("Start recording")
                }
            } else {
                Button(onClick = { ScreenRecorderService.stop(context) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Stop, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Stop recording")
                }
            }
        }
    }
}
