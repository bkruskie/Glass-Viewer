package app.universalmedia.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Pick a resolution for a lower-quality copy. Useful for playing or casting a 2K/4K video on a
 * device that can't handle the full resolution (many TVs, older phones). The original is kept.
 */
@Composable
fun LowerQualityDialog(onPick: (maxHeight: Int) -> Unit, onDismiss: () -> Unit) {
    val options = listOf(1080 to "1080p (Full HD)", 720 to "720p (HD)", 480 to "480p (smaller)")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Make a lower-quality copy") },
        text = {
            Column {
                Text(
                    "A new copy is saved to your library; the original is kept. Good for TVs or phones that can't play the full resolution.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                options.forEach { (h, label) ->
                    Text(
                        label,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(h) }.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
