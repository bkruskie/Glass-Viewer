package app.universalmedia.feature.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.universalmedia.media.cast.LibraryShare

/** "Share library with TVs": lets a TV's own media app browse and play the phone's library. */
@Composable
internal fun LibraryShareCard(
    share: LibraryShare,
    mediaItemDao: app.universalmedia.core.database.MediaItemDao,
    converter: app.universalmedia.media.download.Mp4Converter,
    tvVersions: app.universalmedia.media.download.TvVersions,
) {
    val on by share.running.collectAsStateWithLifecycle()
    val items by remember { mediaItemDao.observeAll() }.collectAsStateWithLifecycle(emptyList())
    val tsItems = items.filter { app.universalmedia.media.download.Mp4Converter.needsConversion(it) }
    val progress by converter.progress.collectAsStateWithLifecycle()
    val result by converter.lastResult.collectAsStateWithLifecycle()
    var noWifi by remember { mutableStateOf(false) }
    fun toggle(want: Boolean) {
        noWifi = false
        if (want) noWifi = !share.start() else share.stop()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable { toggle(!on) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Share library with TVs", style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    noWifi -> "Connect to Wi-Fi first."
                    on -> "On. On the TV, open its media app (Roku Media Player, Samsung or LG media player, VLC) and choose “${share.name}”."
                    else -> "For Roku and other TVs that can't take video from apps: the TV's media app browses and plays your library."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (noWifi) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = on, onCheckedChange = ::toggle)
    }
    TvVersionsCard(items, tvVersions, sharing = on)
    // Saved streams (.ts) play on Roku but can't be paused or skipped there; MP4 can.
    val p = progress
    if (on && (tsItems.isNotEmpty() || p != null || result != null)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(16.dp),
        ) {
            when {
                p != null -> {
                    Text("Converting ${p.index} of ${p.count}: ${p.title}", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { p.percent / 100f },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    Text(
                        "Keep the app open. Each video is checked before the original is replaced.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                tsItems.isNotEmpty() -> {
                    Text(
                        "${tsItems.size} saved ${if (tsItems.size == 1) "video is" else "videos are"} .ts: Roku can play them but can't pause or skip. " +
                            "Converting to MP4 keeps the same quality and fixes that.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    androidx.compose.material3.FilledTonalButton(
                        onClick = { converter.enqueue(tsItems) },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text(if (tsItems.size == 1) "Convert to MP4" else "Convert all ${tsItems.size} to MP4") }
                }
            }
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
        }
    }
}
