package app.universalmedia.feature.player

import android.content.pm.ActivityInfo
import androidx.compose.runtime.mutableStateOf

/**
 * The screen orientation the user picked with the player's Rotate screen button,
 * or null to follow the video's shape. The app's root applies it while fullscreen
 * and clears it when fullscreen ends.
 */
object PlayerOrientation {
    val lock = mutableStateOf<Int?>(null)

    fun toggle(currentlyLandscape: Boolean) {
        lock.value = if (currentlyLandscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
}
