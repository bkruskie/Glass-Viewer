package app.universalmedia.feature.library

import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.universalmedia.core.database.MediaItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shows a photo or GIF from the library full screen, inside the app. Pinch to zoom, drag to move. */
@Composable
internal fun PictureViewer(item: MediaItemEntity, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // null = loading; failure = the file can't be shown.
    val picture by produceState<Result<Drawable>?>(null, item.uri) {
        value = withContext(Dispatchers.IO) { runCatching { decode(context, Uri.parse(item.uri)) } }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val drawable = picture?.getOrNull()
            if (drawable != null) {
                AndroidView(
                    factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                    update = { view ->
                        if (view.drawable !== drawable) {
                            view.setImageDrawable(drawable)
                            if (Build.VERSION.SDK_INT >= 28 && drawable is AnimatedImageDrawable) drawable.start()
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, change, _ ->
                                zoom = (zoom * change).coerceIn(1f, 6f)
                                shift = if (zoom == 1f) Offset.Zero else shift + pan
                            }
                        }
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            translationX = shift.x
                            translationY = shift.y
                        },
                )
            } else if (picture != null) {
                Text("This picture can't be shown.", color = Color.White, modifier = Modifier.align(Alignment.Center))
            }
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).systemBarsPadding()) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
        }
    }
}

/** Decodes with the right way up, scaled down so very large photos can always be drawn. */
private fun decode(context: Context, uri: Uri): Drawable =
    if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            var sample = 1
            while (maxOf(info.size.width, info.size.height) / sample > 4096) sample *= 2
            decoder.setTargetSampleSize(sample)
        }
    } else {
        context.contentResolver.openInputStream(uri).use { input ->
            val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
            val bitmap = android.graphics.BitmapFactory.decodeStream(input, null, options) ?: error("unreadable")
            android.graphics.drawable.BitmapDrawable(context.resources, bitmap)
        }
    }
