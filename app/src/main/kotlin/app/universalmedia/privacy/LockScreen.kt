package app.universalmedia.privacy

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The lock gate. The real PIN unlocks normally; the decoy PIN unlocks into a hidden-looking
 * app ([onUnlock] with decoy=true). Biometric is offered when enabled and enrolled. After
 * several wrong tries the pad pauses briefly. Nothing here reveals which PIN is which.
 */
@Composable
fun LockScreen(
    verifyPin: (String) -> PinResult,
    biometricAvailable: Boolean,
    onBiometric: () -> Unit,
    onUnlock: (decoy: Boolean) -> Unit,
) {
    var entry by remember { mutableStateOf("") }
    var wrongTries by remember { mutableStateOf(0) }
    var pausedUntil by remember { mutableStateOf(0L) }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    // The PIN pad is shown first; fingerprint is offered as a choice (the fingerprint key below),
    // not forced. This keeps the PIN meaningful instead of the device unlock popping up instantly.

    // Let the pad (and its message) come back by itself when the pause is over.
    LaunchedEffect(pausedUntil) {
        if (pausedUntil > 0L) {
            delay((pausedUntil - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            pausedUntil = 0L
        }
    }

    fun submit() {
        when (verifyPin(entry)) {
            PinResult.REAL -> onUnlock(false)
            PinResult.DECOY -> onUnlock(true)
            PinResult.WRONG -> {
                wrongTries++
                if (wrongTries % 5 == 0) pausedUntil = android.os.SystemClock.elapsedRealtime() + 30_000
                entry = ""
                scope.launch {
                    shake.snapTo(0f)
                    shake.animateTo(1f, androidx.compose.animation.core.tween(60))
                    shake.animateTo(-1f, androidx.compose.animation.core.tween(60))
                    shake.animateTo(0f, androidx.compose.animation.core.tween(60))
                }
            }
        }
    }

    fun press(d: String) {
        if (pausedUntil > 0L) return
        if (entry.length >= 12) return
        entry += d
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("Enter PIN", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(20.dp))

            // Dots for the digits entered.
            Row(
                Modifier.offset(x = (shake.value * 12).dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val shown = entry.length.coerceAtMost(8)
                repeat(shown.coerceAtLeast(1)) { i ->
                    Box(
                        Modifier.size(14.dp).clip(CircleShape).background(
                            if (i < entry.length) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceVariant,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            val paused = pausedUntil > 0L
            Text(
                if (paused) "Too many tries. Wait a moment." else " ",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(16.dp))

            // Keypad.
            val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"))
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { d -> Key(d) { press(d) } }
                }
                Spacer(Modifier.height(16.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (biometricAvailable) {
                    KeyIcon(Icons.Rounded.Fingerprint, "Unlock with fingerprint") { onBiometric() }
                } else {
                    Spacer(Modifier.size(72.dp))
                }
                Key("0") { press("0") }
                KeyIcon(Icons.AutoMirrored.Rounded.Backspace, "Delete") { if (entry.isNotEmpty()) entry = entry.dropLast(1) }
            }
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = { if (entry.isNotEmpty()) submit() }, enabled = entry.isNotEmpty() && !paused) {
                Text("Unlock")
            }
        }
    }
}

@Composable
private fun Key(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(72.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, fontSize = 28.sp, fontFamily = FontFamily.SansSerif, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun KeyIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = Modifier.size(72.dp), shape = CircleShape, color = Color.Transparent) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

enum class PinResult { REAL, DECOY, WRONG }
