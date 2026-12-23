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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.CloseFullscreen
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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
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
        GridPlayback(picked, allVideos = videos, onClose = onClose)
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

/** How the panes are arranged on screen. */
private enum class GridLayout(val label: String) {
    GRID("Grid"), ROWS("Stacked"), COLUMNS("Side by side"), SPOTLIGHT("Spotlight")
}

@Composable
private fun GridPlayback(items: List<MediaItemEntity>, allVideos: List<MediaItemEntity>, onClose: () -> Unit) {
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
    // Which tiles have their sound on (any number can be on at once — tap each tile's speaker).
    var audioOn by remember(items) { mutableStateOf(setOf(0)) }
    var playingAll by remember { mutableStateOf(true) }
    // Which tile, if any, is enlarged to full screen (the others keep playing in a strip).
    var focused by remember(items) { mutableStateOf<Int?>(null) }
    var layout by remember { mutableStateOf(GridLayout.GRID) }
    var showShorts by remember { mutableStateOf(false) }
    var layoutMenu by remember { mutableStateOf(false) }
    val shorts = remember(allVideos) {
        allVideos.filter { it.mimeType?.startsWith("audio") != true && (it.durationMs ?: 0L) in 1..120_000 }
    }

    DisposableEffect(players) {
        onDispose { players.forEach { it.release() } }
    }
    // Apply the audio selection.
    androidx.compose.runtime.LaunchedEffect(audioOn) {
        players.forEachIndexed { i, p -> p.volume = if (i in audioOn) 1f else 0f }
    }
    // Back collapses the enlarged view first, before leaving multi-view.
    BackHandler(enabled = focused != null) { focused = null }

    if (focused != null) {
        FocusedView(
            index = focused!!,
            players = players,
            items = items,
            onBack = { focused = null },
            onSwitch = { i -> focused = i; audioOn = setOf(i) },
        )
        return
    }

    // The panes to arrange: each chosen video, plus the Shorts feed when turned on.
    val panes: List<@Composable (Modifier) -> Unit> = buildList {
        items.indices.forEach { index ->
            add { m ->
                Tile(
                    player = players[index],
                    title = items[index].title,
                    audioOn = index in audioOn,
                    soloed = focused == index,
                    modifier = m,
                    onTapSolo = { focused = index; audioOn = setOf(index) },
                    onToggleAudio = { audioOn = if (index in audioOn) audioOn - index else audioOn + index },
                )
            }
        }
        if (showShorts && shorts.isNotEmpty()) {
            add { m -> MiniShortsPane(shorts, m) }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            PaneLayout(panes, layout, Modifier.weight(1f))
        }

        // Top-right controls: layout, shorts, play/pause all, close.
        Row(Modifier.align(Alignment.TopEnd).statusBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
            Box {
                IconButton(onClick = { layoutMenu = true }) {
                    Icon(Icons.Rounded.Dashboard, contentDescription = "Layout", tint = Color.White)
                }
                androidx.compose.material3.DropdownMenu(expanded = layoutMenu, onDismissRequest = { layoutMenu = false }) {
                    GridLayout.entries.forEach { opt ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(opt.label) },
                            onClick = { layout = opt; layoutMenu = false },
                        )
                    }
                    if (shorts.isNotEmpty()) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(if (showShorts) "Hide Shorts pane" else "Add Shorts pane") },
                            onClick = { showShorts = !showShorts; layoutMenu = false },
                        )
                    }
                }
            }
            IconButton(onClick = {
                playingAll = !playingAll
                players.forEach { it.playWhenReady = playingAll }
            }) {
                Icon(if (playingAll) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play or pause all", tint = Color.White)
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
        }
    }
}

/** Arranges the panes according to [layout]. Works for any pane count. */
@Composable
private fun PaneLayout(panes: List<@Composable (Modifier) -> Unit>, layout: GridLayout, modifier: Modifier) {
    val cell = Modifier.padding(2.dp)
    when (layout) {
        GridLayout.ROWS -> Column(modifier) {
            panes.forEach { pane -> Box(Modifier.fillMaxWidth().weight(1f)) { pane(cell.fillMaxSize()) } }
        }
        GridLayout.COLUMNS -> Row(modifier) {
            panes.forEach { pane -> Box(Modifier.fillMaxHeight().weight(1f)) { pane(cell.fillMaxSize()) } }
        }
        GridLayout.SPOTLIGHT -> Column(modifier) {
            Box(Modifier.fillMaxWidth().weight(3f)) { panes.first()(cell.fillMaxSize()) }
            if (panes.size > 1) {
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    panes.drop(1).forEach { pane -> Box(Modifier.fillMaxHeight().weight(1f)) { pane(cell.fillMaxSize()) } }
                }
            }
        }
        GridLayout.GRID -> Column(modifier) {
            panes.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    row.forEach { pane -> Box(Modifier.weight(1f).fillMaxSize()) { pane(cell.fillMaxSize()) } }
                    if (row.size == 1) Box(Modifier.weight(1f)) {} // keep the last odd cell half-width
                }
            }
        }
    }
}

/** A compact, swipeable Shorts feed that lives inside one grid pane. Muted by default. */
@Composable
private fun MiniShortsPane(shorts: List<MediaItemEntity>, modifier: Modifier) {
    val context = LocalContext.current
    var muted by remember { mutableStateOf(true) }
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
            volume = 0f
        }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    androidx.compose.runtime.LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }

    val pager = androidx.compose.foundation.pager.rememberPagerState { shorts.size }
    androidx.compose.runtime.LaunchedEffect(pager.settledPage) {
        val item = shorts.getOrNull(pager.settledPage) ?: return@LaunchedEffect
        player.setMediaItem(MediaItem.fromUri(Uri.parse(item.uri)))
        player.prepare()
        player.play()
    }

    Box(modifier.background(Color.Black)) {
        androidx.compose.foundation.pager.VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            if (page == pager.settledPage) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                            this.player = player
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        }
                    },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize().background(Color.Black))
            }
        }
        Text(
            "Shorts",
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.TopStart).background(Color.Black.copy(alpha = 0.4f)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
        IconButton(onClick = { muted = !muted }, modifier = Modifier.align(Alignment.BottomEnd)) {
            Icon(
                if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                contentDescription = if (muted) "Sound on" else "Sound off",
                tint = if (muted) Color.White else MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * One video enlarged to fill the screen while the others keep playing in a strip below. Tap the
 * big video to pause/resume, drag sideways to skip, drag up/down to change its volume, and tap a
 * strip thumbnail to switch which one is enlarged. Back returns to the grid.
 */
@Composable
private fun FocusedView(
    index: Int,
    players: List<ExoPlayer>,
    items: List<MediaItemEntity>,
    onBack: () -> Unit,
    onSwitch: (Int) -> Unit,
) {
    val player = players[index]
    var seekHint by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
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
            Box(
                Modifier
                    .matchParentSize()
                    .pointerInput(player) {
                        detectTapGestures {
                            if (player.isPlaying) player.pause() else player.play()
                        }
                    }
                    .pointerInput(player) {
                        var horizontal = false
                        var decided = false
                        detectDragGestures(
                            onDragStart = { decided = false },
                            onDragEnd = { seekHint = null },
                            onDragCancel = { seekHint = null },
                        ) { change, amount ->
                            change.consume()
                            if (!decided) {
                                horizontal = kotlin.math.abs(amount.x) >= kotlin.math.abs(amount.y)
                                decided = true
                            }
                            if (horizontal) {
                                val dur = player.duration.coerceAtLeast(0)
                                val pos = (player.currentPosition + (amount.x * 150).toLong()).coerceIn(0, dur)
                                player.seekTo(pos)
                                seekHint = formatClockMs(pos) + " / " + formatClockMs(dur)
                            } else {
                                val v = (player.volume - amount.y / 600f).coerceIn(0f, 1f)
                                player.volume = v
                                seekHint = "Volume " + (v * 100).toInt() + "%"
                            }
                        }
                    },
            )
            IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart)) {
                Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Back to grid", tint = Color.White)
            }
            Text(
                items[index].title,
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp, start = 48.dp, end = 16.dp)
                    .background(Color.Black.copy(alpha = 0.4f)).padding(horizontal = 8.dp, vertical = 2.dp),
            )
            seekHint?.let {
                Text(
                    it,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.align(Alignment.Center)
                        .background(Color.Black.copy(alpha = 0.6f), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        // The other videos keep playing in a strip; tap one to enlarge it instead.
        Row(Modifier.fillMaxWidth().height(96.dp)) {
            items.indices.filter { it != index }.forEach { i ->
                Box(
                    Modifier.weight(1f).fillMaxSize().padding(2.dp).background(Color.Black).clickable { onSwitch(i) },
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                                this.player = players[i]
                                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            }
                        },
                        update = { it.player = players[i] },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

private fun formatClockMs(ms: Long): String {
    val t = ms / 1000
    return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, (t % 3600) / 60, t % 60)
    else "%d:%02d".format(t / 60, t % 60)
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
