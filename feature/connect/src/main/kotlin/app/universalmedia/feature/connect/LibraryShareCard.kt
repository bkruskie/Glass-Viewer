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
internal fun LibraryShareCard(share: LibraryShare) {
    val on by share.running.collectAsStateWithLifecycle()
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
}
