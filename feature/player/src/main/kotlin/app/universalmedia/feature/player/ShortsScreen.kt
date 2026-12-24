package app.universalmedia.feature.player

import android.graphics.BitmapFactory
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics

/** Choices for "what counts as a short", in seconds. */
val ShortsLengthChoices = listOf(30, 60, 120, 180, 300, 600, 900)

fun shortsLengthLabel(seconds: Int): String = when {
    seconds < 60 -> "${seconds}s"
    seconds % 60 == 0 -> "${seconds / 60} min"
    else -> "${seconds / 60}m ${seconds % 60}s"
}

/**
 * Shorts: the library's short videos, one per screen. Swipe up for the next, down for
 * the previous. The current one plays on a loop; tap to pause. Uses its own small player,
 * so it doesn't disturb whatever the main player had queued.
 */
@Composable
fun ShortsScreen(
    items: List<MediaItemEntity>,
    maxSeconds: Int,
    onMaxSecondsChange: (Int) -> Unit,
    onBack: () -> Unit,
    onOpenInPlayer: (List<MediaItemEntity>, Int) -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    var shuffled by remember { mutableStateOf(false) }
    // The shuffle keeps its order while the library updates behind it (a new picture or length
    // arriving would otherwise reshuffle everything and restart the video).
    val seed = remember(shuffled) { System.nanoTime() }
    val order = remember(items, seed) {
        if (shuffled) items.sortedBy { kotlin.random.Random(seed xor (it.id * 0x5DEECE66DL)).nextInt() } else items
    }
    var picking by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }

    val player = remember {
        app.universalmedia.media.playback.libraryPlayer(context).apply {
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
        }
    }
    val scrubber = remember(player) { Scrubber(player) }
    PauseInBackground(remember(player) { listOf(player) })
    DisposableEffect(Unit) { onDispose { player.release() } }
    LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (order.isEmpty()) {
            Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("No shorts yet", style = MaterialTheme.typography.titleMedium, color = Color.White)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Videos up to ${shortsLengthLabel(maxSeconds)} long show up here. Change the length with the timer button.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.7f),
                )
            }
        } else {
            val pager = rememberPagerState { order.size }
            // Play whichever video has settled on screen.
            val shownUri = order.getOrNull(pager.settledPage)?.uri
            LaunchedEffect(shownUri) {
                if (shownUri == null) return@LaunchedEffect
                player.setMediaItem(MediaItem.fromUri(Uri.parse(shownUri)))
                player.prepare()
                player.play()
            }
            VerticalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 0) { page ->
                val item = order.getOrNull(page) ?: return@VerticalPager
                val current = page == pager.settledPage
                ShortPage(item, if (current) player else null, scrubber)
            }
            ScrubTime(scrubber, Modifier.align(Alignment.Center))
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                val item = order.getOrNull(pager.currentPage)
                if (item != null) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${pager.currentPage + 1} of ${order.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
                SeekLine(player, scrubber)
            }
            // Side actions.
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = { muted = !muted }) {
                    Icon(if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp, contentDescription = if (muted) "Sound on" else "Mute", tint = Color.White)
                }
                IconButton(onClick = { player.pause(); onOpenInPlayer(order, pager.currentPage) }) {
                    Icon(Icons.Rounded.OpenInFull, contentDescription = "Open in the player", tint = Color.White)
                }
            }
        }

        // Top bar.
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text("Shorts", style = MaterialTheme.typography.titleMedium, color = Color.White)
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = shuffled,
                onClick = { shuffled = !shuffled },
                label = { Text("Shuffle") },
                leadingIcon = { Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp)) },
            )
            Spacer(Modifier.width(6.dp))
            FilterChip(
                selected = true,
                onClick = { picking = true },
                label = { Text("Up to ${shortsLengthLabel(maxSeconds)}") },
                leadingIcon = { Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(16.dp)) },
            )
            Spacer(Modifier.width(8.dp))
        }
    }

    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("What counts as a short") },
            text = {
                Column {
                    ShortsLengthChoices.forEach { s ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onMaxSecondsChange(s); picking = false }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = s == maxSeconds, onClick = { onMaxSecondsChange(s); picking = false })
                            Text("Up to ${shortsLengthLabel(s)}")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
        )
    }
}

@Composable
private fun ShortPage(item: MediaItemEntity, player: ExoPlayer?, scrubber: Scrubber) {
    // Follows the player itself, so it's also right after the app was left and paused it.
    var paused by remember(item.id) { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { paused = !playWhenReady }
        }
        paused = player?.playWhenReady == false
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    fun toggle() { player?.let { p -> if (p.playWhenReady) p.pause() else p.play() } }
    // Tap: pause. Double-tap a side: 5 seconds back or forward. Drag sideways: move through it.
    val touch = if (player == null) Modifier else Modifier
        .scrubByDragging(scrubber)
        .pointerInput(player) {
            detectTapGestures(
                onTap = { toggle() },
                onDoubleTap = { at ->
                    when {
                        at.x < size.width / 3f -> scrubber.skip(-5_000)
                        at.x > size.width * 2 / 3f -> scrubber.skip(5_000)
                        else -> toggle()
                    }
                },
            )
        }
        .semantics { onClick("Play or pause") { toggle(); true } }
    Box(Modifier.fillMaxSize().then(touch)) {
        // The preview picture shows while a page is sliding in, before its video starts.
        val pic = app.universalmedia.core.database.picturePath(item)
        val thumb = remember(pic) {
            pic?.let { runCatching { BitmapFactory.decodeFile(it)?.asImageBitmap() }.getOrNull() }
        }
        if (thumb != null) {
            Image(thumb, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        if (player != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                },
                update = { it.player = player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
            if (paused && scrubber.targetMs == null) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = "Paused",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.align(Alignment.Center).size(72.dp),
                )
            }
        }
    }
}
