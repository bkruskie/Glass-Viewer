package app.universalmedia.core.ui

import androidx.compose.runtime.compositionLocalOf

/**
 * True when the app was opened with the decoy PIN. Screens that list saved media read this and
 * show nothing, so the app looks empty and freshly installed. Default false.
 */
val LocalDecoyMode = compositionLocalOf { false }
