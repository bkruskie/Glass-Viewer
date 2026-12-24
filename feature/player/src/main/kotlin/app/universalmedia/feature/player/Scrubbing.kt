package app.universalmedia.feature.player

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Moving through a video with a finger. While dragging, the picture follows along by jumping
 * between quick-to-show frames; letting go lands on the exact spot and carries on playing.
 */
@OptIn(UnstableApi::class)
internal class Scrubber(private val player: ExoPlayer) {
    /** Where the finger is, or null when not dragging. */
    var targetMs by mutableStateOf<Long?>(null)
        private set
    private var wasPlaying = false
    private var lastSeekAt = 0L

    val durationMs: Long get() = player.duration.coerceAtLeast(0L)
    val canSeek: Boolean get() = durationMs > 0 && player.isCurrentMediaItemSeekable

    /** False when this video can't be moved through. */
    fun start(): Boolean {
        if (targetMs != null) return true
        if (!canSeek) return false
        wasPlaying = player.playWhenReady
        targetMs = player.currentPosition
        player.playWhenReady = false
        return true
    }

    fun moveTo(ms: Long) {
        if (targetMs == null) return
        val to = ms.coerceIn(0L, durationMs)
        targetMs = to
        // One jump at a time: asking for the next before the last is shown would freeze the picture.
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastSeekAt >= MIN_GAP_MS && (player.playbackState == Player.STATE_READY || now - lastSeekAt >= MAX_WAIT_MS)) {
            lastSeekAt = now
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
            player.seekTo(to)
        }
    }

    /** Moves by a share of the screen's width: all of a short video, a comfortable part of a long one. */
    fun moveBy(fractionOfWidth: Float) {
        val from = targetMs ?: return
        moveTo(from + (fractionOfWidth * spanMs(durationMs)).toLong())
    }

    fun end() {
        val to = targetMs ?: return
        player.setSeekParameters(SeekParameters.EXACT)
        player.seekTo(to.coerceAtMost((durationMs - 100).coerceAtLeast(0L)))
        if (wasPlaying) player.playWhenReady = true
        targetMs = null
    }

    /** A jump forward or back; false when this video can't be moved through. */
    fun skip(ms: Long): Boolean {
        if (!canSeek) return false
        player.seekTo((player.currentPosition + ms).coerceIn(0L, durationMs))
        return true
    }

    companion object {
        private const val MIN_GAP_MS = 60L
        private const val MAX_WAIT_MS = 700L
        const val CANT_SEEK = "This video can't be skipped while it's streaming. Save it and you can."

        fun spanMs(durationMs: Long): Long = if (durationMs <= 120_000) durationMs else maxOf(120_000L, durationMs / 5)
    }
}

/** Drag sideways anywhere to move through the video. Up and down stay free for swiping to the next one. */
internal fun Modifier.scrubByDragging(scrubber: Scrubber): Modifier = pointerInput(scrubber) {
    detectHorizontalDragGestures(
        onDragStart = { scrubber.start() },
        onDragEnd = { scrubber.end() },
        onDragCancel = { scrubber.end() },
    ) { change, amount ->
        change.consume()
        if (size.width > 0) scrubber.moveBy(amount / size.width)
    }
}

/**
 * The line showing how far along the video is. Touch or drag it to go to that spot; it grows under
 * the finger. The touch area is much taller than the line.
 */
@Composable
internal fun SeekLine(player: ExoPlayer, scrubber: Scrubber, modifier: Modifier = Modifier) {
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0L)
            delay(100)
        }
    }
    // Leaving mid-drag must not leave the player paused.
    DisposableEffect(scrubber) { onDispose { runCatching { scrubber.end() } } }
    val active = scrubber.targetMs != null
    val fraction = if (duration > 0) ((scrubber.targetMs ?: position).toFloat() / duration).coerceIn(0f, 1f) else 0f
    var width by remember { mutableIntStateOf(0) }
    Box(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .onSizeChanged { width = it.width }
            .semantics {
                contentDescription = "Position in the video"
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { to ->
                    if (scrubber.start()) { scrubber.moveTo((to * scrubber.durationMs).toLong()); scrubber.end(); true } else false
                }
            }
            .pointerInput(scrubber) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun go(x: Float) = scrubber.moveTo((x / size.width.coerceAtLeast(1) * scrubber.durationMs).toLong())
                    if (scrubber.start()) {
                        down.consume()
                        try {
                            go(down.position.x)
                            horizontalDrag(down.id) { it.consume(); go(it.position.x) }
                        } finally {
                            scrubber.end()
                        }
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val line = if (active) 6.dp else 3.dp
        Box(Modifier.fillMaxWidth().height(line).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.3f))) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color.White))
        }
        val knob = if (active) 18.dp else 10.dp
        Box(
            Modifier
                .offset { IntOffset(((width - knob.roundToPx()) * fraction).roundToInt(), 0) }
                .size(knob)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** The time under the finger, shown while dragging. */
@Composable
internal fun ScrubTime(scrubber: Scrubber, modifier: Modifier = Modifier) {
    val at = scrubber.targetMs ?: return
    Text(
        scrubClock(at) + " / " + scrubClock(scrubber.durationMs),
        style = MaterialTheme.typography.headlineSmall,
        color = Color.White,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
            .padding(horizontal = 18.dp, vertical = 8.dp),
    )
}

internal fun scrubClock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
