package app.universalmedia.feature.player

import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.universalmedia.core.database.MediaItemEntity

/**
 * Multi-view: play 2–4 videos at once in a grid. One video carries the sound at a time
 * (tap a tile to switch), and any tile's sound can be turned on as well with its speaker
 * button, so several can be mixed. Each video uses its own player, apart from the main one.
 *
 * Four at once is demanding; on a phone that can't keep up, lower the videos' quality or
 * use fewer tiles.
 */
@Composable
fun GridPlayerScreen(
    videos: List<MediaItemEntity>,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    var chosen by remember { mutableStateOf<List<MediaItemEntity>?>(null) }
    val picked = chosen
    if (picked == null) {
        MultiViewPicker(videos, onCancel = onClose, onPlay = { chosen = it })
    } else {
        GridPlayback(picked, onClose = onClose)
    }
}

@Composable
private fun MultiViewPicker(
    videos: List<MediaItemEntity>,
    onCancel: () -> Unit,
    onPlay: (List<MediaItemEntity>) -> Unit,
) {
    var selected by remember { mutableStateOf(listOf<Long>()) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().padding(16.dp)) {
        Text("Pick 2–4 videos", style = MaterialTheme.typography.titleLarge)
        Text(
            "They'll play together in a grid.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.padding(4.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(videos, key = { it.id }) { item ->
                val isSel = item.id in selected
                Row(
                    Modifier.fillMaxWidth().clickable {
                        selected = when {
                            isSel -> selected - item.id
                            selected.size >= 4 -> selected
                            else -> selected + item.id
                        }
                    }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = isSel, onCheckedChange = null)
                    Text(
                        item.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalArrangement = Arrangement.End) {
            androidx.compose.material3.TextButton(onClick = onCancel) { Text("Cancel") }
            Spacer(Modifier.padding(4.dp))
            Button(
                enabled = selected.size in 2..4,
                onClick = { onPlay(videos.filter { it.id in selected }) },
            ) { Text("Play ${selected.size}") }
        }
    }
}

@Composable
private fun GridPlayback(items: List<MediaItemEntity>, onClose: () -> Unit) {
    val context = LocalContext.current
    val players = remember(items) {
        items.map { item ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.parse(item.uri)))
                repeatMode = Player.REPEAT_MODE_ONE
                prepare()
                playWhenReady = true
                volume = 0f
            }
        }
    }
    // Which tiles have their sound on. Start with the first tile only.
    var audioOn by remember(items) { mutableStateOf(setOf(0)) }
    var playingAll by remember { mutableStateOf(true) }

    DisposableEffect(players) {
        onDispose { players.forEach { it.release() } }
    }
    // Apply the audio selection.
    androidx.compose.runtime.LaunchedEffect(audioOn) {
        players.forEachIndexed { i, p -> p.volume = if (i in audioOn) 1f else 0f }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Keep the tiles and their controls clear of the status bar and the phone's
        // navigation bar, so the per-tile speaker buttons aren't under the system buttons.
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            // Lay out as rows of two (1–2 → one row, 3–4 → two rows).
            val rows = items.indices.chunked(2)
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    row.forEach { index ->
                        Tile(
                            player = players[index],
                            title = items[index].title,
                            audioOn = index in audioOn,
                            soloed = audioOn == setOf(index),
                            modifier = Modifier.weight(1f).fillMaxSize().padding(2.dp),
                            onTapSolo = { audioOn = setOf(index) },
                            onToggleAudio = {
                                audioOn = if (index in audioOn) audioOn - index else audioOn + index
                            },
                        )
                    }
                }
            }
        }

        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                playingAll = !playingAll
                players.forEach { it.playWhenReady = playingAll }
            }) {
                Icon(if (playingAll) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play or pause all", tint = Color.White)
            }
        }
        IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding()) {
            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
        }
    }
}

@Composable
private fun Tile(
    player: ExoPlayer,
    title: String,
    audioOn: Boolean,
    soloed: Boolean,
    modifier: Modifier,
    onTapSolo: () -> Unit,
    onToggleAudio: () -> Unit,
) {
    Box(
        modifier
            .background(Color.Black)
            .border(if (soloed) 2.dp else 0.dp, if (soloed) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(onClick = onTapSolo),
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    this.player = player
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
            },
            update = { it.player = player },
            modifier = Modifier.fillMaxSize(),
        )
        Text(
            title,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart).background(Color.Black.copy(alpha = 0.4f)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
        IconButton(onClick = onToggleAudio, modifier = Modifier.align(Alignment.BottomEnd)) {
            Icon(
                if (audioOn) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                contentDescription = if (audioOn) "Sound on" else "Sound off",
                tint = if (audioOn) MaterialTheme.colorScheme.primary else Color.White,
            )
        }
    }
}
