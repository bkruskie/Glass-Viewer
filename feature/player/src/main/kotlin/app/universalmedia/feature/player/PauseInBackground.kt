package app.universalmedia.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player

/**
 * Pauses screens that own their players (Shorts, Multi-view) when the app is left or locked.
 * They stay paused on return, so nothing starts playing behind the lock screen.
 */
@Composable
internal fun PauseInBackground(players: List<Player>, onPaused: () -> Unit = {}) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val paused by rememberUpdatedState(onPaused)
    DisposableEffect(lifecycle, players) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                players.forEach { it.pause() }
                paused()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}
