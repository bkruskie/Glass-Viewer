package app.universalmedia.feature.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.universalmedia.media.cast.CastManager

/**
 * A small TV remote that sits above the bottom bar on every screen while something
 * plays on a TV (cast from here, or a Roku playing from the shared library).
 * Tap the title for the full remote in Connect.
 */
@Composable
fun TvRemoteBar(cast: CastManager, onOpen: () -> Unit) {
    val active by cast.active.collectAsStateWithLifecycle()
    val a = active ?: return
    val s = a.status
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer)) {
        if (s.durationMs > 0) {
            LinearProgressIndicator(
                progress = { (s.positionMs.toFloat() / s.durationMs).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(onClick = onOpen).padding(vertical = 8.dp)) {
                Text(
                    "On ${a.device.name}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    a.item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { cast.seekTo((s.positionMs - 10_000).coerceAtLeast(0)) }) {
                Icon(Icons.Rounded.Replay10, contentDescription = "Back 10 seconds")
            }
            IconButton(onClick = { if (s.playing) cast.pause() else cast.play() }) {
                Icon(if (s.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = if (s.playing) "Pause" else "Play")
            }
            IconButton(onClick = { cast.seekTo(s.positionMs + 10_000) }) {
                Icon(Icons.Rounded.Forward10, contentDescription = "Forward 10 seconds")
            }
            IconButton(onClick = { cast.stop() }) {
                Icon(Icons.Rounded.Close, contentDescription = "Stop playing on the TV")
            }
        }
    }
}
