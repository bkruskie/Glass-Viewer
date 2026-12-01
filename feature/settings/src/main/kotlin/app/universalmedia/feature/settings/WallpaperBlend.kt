package app.universalmedia.feature.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Loads a screenshot, shrunk so it fits comfortably in memory. */
internal fun loadScreenshot(context: Context, uri: Uri): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 1080) sample *= 2
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}.getOrNull()

/**
 * The part of a home-screen screenshot under the chosen square, made into a full-bleed icon:
 * home screens show only the middle 2/3 of such icons, so the crop is widened by half to match.
 */
internal fun wallpaperIcon(shot: Bitmap, centerX: Float, centerY: Float, side: Float, glass: Boolean = true): Bitmap {
    val full = side * 1.5f
    val left = (centerX - full / 2).toInt().coerceIn(0, (shot.width - 1).coerceAtLeast(0))
    val top = (centerY - full / 2).toInt().coerceIn(0, (shot.height - 1).coerceAtLeast(0))
    val w = full.toInt().coerceAtMost(shot.width - left).coerceAtLeast(1)
    val h = full.toInt().coerceAtMost(shot.height - top).coerceAtLeast(1)
    val crop = Bitmap.createBitmap(shot, left, top, w, h)
    val icon = Bitmap.createScaledBitmap(crop, 432, 432, true)
    return if (glass) frost(icon) else icon
}

/**
 * Makes the picture look like frosted glass lying on the wallpaper: softly blurred,
 * slightly lighter, with a sheen in the top-left and a faint edge around the visible part.
 */
internal fun frost(src: Bitmap): Bitmap {
    // Soft blur: shrink a lot, then grow back with smoothing.
    val small = Bitmap.createScaledBitmap(src, 27, 27, true)
    val out = Bitmap.createScaledBitmap(small, src.width, src.height, true).copy(Bitmap.Config.ARGB_8888, true)
    val c = android.graphics.Canvas(out)
    val size = out.width.toFloat()
    c.drawColor(android.graphics.Color.argb(46, 255, 255, 255))
    // Only the middle 2/3 is shown as the icon; draw the glass details there.
    val inset = size / 6f
    val rect = android.graphics.RectF(inset, inset, size - inset, size - inset)
    val radius = rect.width() * 0.26f
    val sheen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.LinearGradient(
            rect.left, rect.top, rect.centerX(), rect.centerY(),
            android.graphics.Color.argb(90, 255, 255, 255), android.graphics.Color.argb(0, 255, 255, 255),
            android.graphics.Shader.TileMode.CLAMP,
        )
    }
    c.drawRoundRect(rect, radius, radius, sheen)
    val edge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = size / 108f * 1.6f
        color = android.graphics.Color.argb(110, 255, 255, 255)
    }
    val e = edge.strokeWidth
    c.drawRoundRect(android.graphics.RectF(rect.left + e, rect.top + e, rect.right - e, rect.bottom - e), radius, radius, edge)
    return out
}

/** Full-screen: drag the square onto the empty spot where the icon will go. */
@Composable
internal fun WallpaperBlendDialog(shot: Bitmap, onDone: (Bitmap) -> Unit, onDismiss: () -> Unit) {
    // Square position/size in screenshot pixels. Default: about one home-screen icon, mid-screen.
    var cx by remember { mutableFloatStateOf(shot.width * 0.5f) }
    var cy by remember { mutableFloatStateOf(shot.height * 0.5f) }
    var side by remember { mutableFloatStateOf(shot.width * 0.13f) }
    var glass by remember { androidx.compose.runtime.mutableStateOf(true) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Picture on top, controls in their own area below it, both clear of the system bars.
        Column(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .systemBarsPadding(),
        ) {
            Text(
                "Drag the square onto the empty spot where the icon will go, and size it to match the other icons.",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val density = LocalDensity.current
                val boxW = constraints.maxWidth.toFloat()
                val boxH = constraints.maxHeight.toFloat()
                val scale = minOf(boxW / shot.width, boxH / shot.height)
                val originX = (boxW - shot.width * scale) / 2
                val originY = (boxH - shot.height * scale) / 2
                Image(
                    shot.asImageBitmap(),
                    contentDescription = "Your home screen",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(scale) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                cx = (cx + drag.x / scale).coerceIn(0f, shot.width.toFloat())
                                cy = (cy + drag.y / scale).coerceIn(0f, shot.height.toFloat())
                            }
                        },
                ) {
                    val s = side * scale
                    val topLeft = Offset(originX + cx * scale - s / 2, originY + cy * scale - s / 2)
                    val corner = androidx.compose.ui.geometry.CornerRadius(s * 0.28f)
                    // Dark then light outline, so the square shows on any wallpaper.
                    drawRoundRect(Color.Black, topLeft, Size(s, s), corner, style = Stroke(with(density) { 4.dp.toPx() }))
                    drawRoundRect(Color.White, topLeft, Size(s, s), corner, style = Stroke(with(density) { 2.dp.toPx() }))
                }
            }
            Column(Modifier.fillMaxWidth().background(Color(0xFF111318)).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Size", color = Color.White, style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = side / shot.width,
                    onValueChange = { side = it * shot.width },
                    valueRange = 0.07f..0.3f,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Switch(checked = glass, onCheckedChange = { glass = it })
                    Text(
                        if (glass) "  Glass effect (frosted, with a soft edge)" else "  Glass effect off (exact wallpaper)",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Cancel", color = Color.White) }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = { onDone(wallpaperIcon(shot, cx, cy, side, glass)) }) { Text("Make the shortcut") }
                }
            }
        }
    }
}
