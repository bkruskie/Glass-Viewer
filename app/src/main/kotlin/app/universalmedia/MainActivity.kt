package app.universalmedia

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.foundation.background
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.universalmedia.core.model.AppSettings
import app.universalmedia.core.ui.LocalDecoyMode
import app.universalmedia.core.ui.theme.UniversalMediaTheme
import app.universalmedia.feature.browser.SharedTextParser
import app.universalmedia.feature.browser.WebViewPool
import app.universalmedia.media.detection.UrlUtils
import app.universalmedia.navigation.UniversalMediaRoot
import app.universalmedia.privacy.LockScreen
import app.universalmedia.core.datastore.PinHasher
import app.universalmedia.privacy.PinResult
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val webViewPool by lazy { WebViewPool(this) }

    /** A link handed to us by another app (share sheet or "open with"). */
    private val incomingUrl = MutableStateFlow<String?>(null)

    private var inPictureInPicture by mutableStateOf(false)

    // App lock state, driven by settings and the lifecycle.
    private var locked by mutableStateOf(false)
    private var decoy by mutableStateOf(false)
    private var lockInitialized = false
    /** Nothing private is even built until the first unlock. */
    private var openedOnce by mutableStateOf(false)
    @Volatile private var lockEnabled = false
    @Volatile private var faceDownEnabled = false
    private var faceDownSince = 0L

    private val container: AppContainer get() = (application as UniversalMediaApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            // Null until the saved settings are read. Showing defaults meanwhile would open the app
            // unlocked, because the default is "no lock".
            val loaded by container.settings.settings.collectAsStateWithLifecycle<AppSettings?>(null)
            val settings = loaded
            if (settings == null) {
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black))
                return@setContent
            }
            if (!lockInitialized) {
                lockEnabled = settings.appLockEnabled && settings.appLockPin != null
                locked = lockEnabled
                openedOnce = !lockEnabled
                lockInitialized = true
            }
            val pending by incomingUrl.collectAsStateWithLifecycle()
            val keyguard = remember { getSystemService(android.app.KeyguardManager::class.java) }
            // Device unlock (fingerprint / face / PIN) via the system prompt; no FragmentActivity needed.
            val confirmCredential = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
                if (r.resultCode == android.app.Activity.RESULT_OK) { decoy = false; openedOnce = true; locked = false }
            }

            // Keep the lock in step with settings.
            LaunchedEffect(settings.appLockEnabled, settings.appLockPin) {
                lockEnabled = settings.appLockEnabled && settings.appLockPin != null
                if (!lockEnabled) { openedOnce = true; locked = false }
            }
            // Block screenshots/recordings of the app when asked.
            LaunchedEffect(settings.secureScreen) {
                if (settings.secureScreen) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            // Start or stop watching as soon as the setting is known or changed, not only on the next resume.
            val watchFaceDown = settings.faceDownHide && settings.appLockEnabled && settings.appLockPin != null
            LaunchedEffect(watchFaceDown) {
                faceDownEnabled = watchFaceDown
                stopFaceDownWatch()
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) startFaceDownWatch()
            }

            UniversalMediaTheme(pureBlack = settings.pureBlackTheme) {
                Box(Modifier.fillMaxSize()) {
                if (openedOnce) {
                    CompositionLocalProvider(LocalDecoyMode provides decoy) {
                        // Switching between the real and decoy view starts the screens over, so nothing
                        // that was open (a dialog, Multi-view, a sheet) carries across.
                        key(decoy) {
                            UniversalMediaRoot(
                                container = container,
                                webViewPool = webViewPool,
                                incomingUrl = pending,
                                onIncomingConsumed = { incomingUrl.value = null },
                                inPictureInPicture = inPictureInPicture,
                            )
                        }
                    }
                }
                if (locked) {
                    // Covers the app itself; the lock's own window (below) also covers open menus and
                    // sheets, which Android draws above the app.
                    Box(Modifier.fillMaxSize().background(androidx.compose.material3.MaterialTheme.colorScheme.background))
                    Dialog(
                        onDismissRequest = { moveTaskToBack(true) }, // Back leaves the app, never the lock
                        properties = DialogProperties(
                            dismissOnBackPress = true,
                            dismissOnClickOutside = false,
                            usePlatformDefaultWidth = false,
                            decorFitsSystemWindows = false,
                        ),
                    ) {
                    LockScreen(
                        verifyPin = { pin ->
                            when {
                                PinHasher.verify(pin, settings.appLockPin) -> PinResult.REAL
                                settings.decoyPin != null && PinHasher.verify(pin, settings.decoyPin) -> PinResult.DECOY
                                else -> PinResult.WRONG
                            }
                        },
                        biometricAvailable = settings.appLockBiometric && keyguard?.isDeviceSecure == true,
                        onBiometric = {
                            @Suppress("DEPRECATION")
                            val intent = keyguard?.createConfirmDeviceCredentialIntent("Unlock", "Confirm it's you to open")
                            if (intent != null) runCatching { confirmCredential.launch(intent) }
                        },
                        onUnlock = { isDecoy -> if (isDecoy) openDecoy() else { decoy = false; openedOnce = true; locked = false } },
                    )
                    }
                }
                }
            }
        }
    }

    /** Clears what was playing or open first, and only then lifts the lock. */
    private fun openDecoy() {
        container.playback.stop()
        webViewPool.exitFullscreen()
        decoy = true
        openedOnce = true
        lifecycleScope.launch {
            delay(200)
            if (decoy) locked = false // leaving the app meanwhile resets decoy, and it stays locked
        }
    }

    override fun onResume() {
        super.onResume()
        // In Recent apps, show the disguised name, and hide the screen preview while disguised.
        val disguise = app.universalmedia.privacy.AppDisguise.current(this)
        @Suppress("DEPRECATION")
        setTaskDescription(android.app.ActivityManager.TaskDescription(app.universalmedia.privacy.AppDisguise.label(this)))
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(disguise == "Default")
        startFaceDownWatch()
    }

    override fun onPause() {
        super.onPause()
        stopFaceDownWatch()
    }

    /** Re-lock whenever the app leaves the foreground (recents, home, screen off). */
    override fun onStop() {
        super.onStop()
        if (lockEnabled && !inPictureInPicture) {
            locked = true
            decoy = false
        }
    }

    // --- Turn face-down to hide ------------------------------------------------

    private val sensorManager by lazy { getSystemService(SENSOR_SERVICE) as? SensorManager }
    private val faceDownListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!faceDownEnabled) return
            val z = event.values.getOrNull(2) ?: return
            if (z < -8.5f) {
                if (faceDownSince == 0L) faceDownSince = System.currentTimeMillis()
                else if (System.currentTimeMillis() - faceDownSince > 400) {
                    faceDownSince = 0L
                    locked = true
                    decoy = false
                    container.playback.player.pause() // hiding should also be silent
                    moveTaskToBack(true)
                }
            } else {
                faceDownSince = 0L
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun startFaceDownWatch() {
        if (!faceDownEnabled) return
        sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensorManager?.registerListener(faceDownListener, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    private fun stopFaceDownWatch() {
        sensorManager?.unregisterListener(faceDownListener)
        faceDownSince = 0L
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Leaving the app while a video plays on the Player screen shrinks it to picture-in-picture. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val playback = container.playback
        if (!playback.isPlayerScreenVisible || !playback.isPlayingVideo()) return
        val size = playback.player.videoSize
        val ratio = if (size.width > 0 && size.height > 0) {
            val r = size.width.toFloat() / size.height
            when {
                r > 2.39f -> Rational(239, 100)
                r < 0.42f -> Rational(42, 100)
                else -> Rational(size.width, size.height)
            }
        } else {
            Rational(16, 9)
        }
        runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPictureInPicture = isInPictureInPictureMode
        // The little window was closed (not expanded): stop playing, and lock like any other exit.
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            container.playback.player.pause()
            if (lockEnabled) {
                locked = true
                decoy = false
            }
        }
    }

    override fun onDestroy() {
        webViewPool.destroyAll()
        if (isFinishing) container.playback.stop()
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?) {
        val url = when (intent?.action) {
            Intent.ACTION_SEND -> SharedTextParser.firstUrl(intent.getStringExtra(Intent.EXTRA_TEXT))
            Intent.ACTION_VIEW -> intent.dataString?.takeIf(UrlUtils::isHttp)
            else -> null
        }
        if (url != null) incomingUrl.value = url
    }
}
