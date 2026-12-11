package app.universalmedia.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.universalmedia.core.database.MediaItemEntity
import app.universalmedia.core.ui.components.MediaThumbnail
import app.universalmedia.media.download.Mp4Converter

/**
 * Pick any number of saved videos that aren't MP4 yet (.ts, .webm, .mkv, .mov…) and convert
 * them. They convert one after another; more can be added while it runs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConvertSheet(viewModel: LibraryViewModel, onDismiss: () -> Unit) {
    val all by viewModel.allItems.collectAsStateWithLifecycle()
    val queue by viewModel.conversion.collectAsStateWithLifecycle()
    val result by viewModel.conversionResult.collectAsStateWithLifecycle()
    // Remember what was shown, so finished ones stay listed (as Done) after they become MP4.
    var shownIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    val convertible = all.filter { Mp4Converter.needsConversion(it) }
    shownIds = (shownIds + convertible.map { it.id }).distinct()
    val rows = shownIds.mapNotNull { id -> all.firstOrNull { it.id == id } }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val selectable = rows.filter { Mp4Converter.needsConversion(it) && it.id != queue.current && it.id !in queue.waiting }
    selected = selected.filter { id -> selectable.any { it.id == id } }.toSet()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Convert to MP4", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Same quality when possible. TVs (Roku) can then pause and skip. Each original is replaced only after its MP4 checks out.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (rows.isEmpty()) {
                Text(
                    "All your saved videos are MP4 already.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(20.dp),
                )
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { selected = if (selected.size == selectable.size) emptySet() else selectable.map { it.id }.toSet() },
                        enabled = selectable.isNotEmpty(),
                    ) { Text(if (selected.size == selectable.size && selectable.isNotEmpty()) "Select none" else "Select all") }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = {
                            viewModel.convertToMp4(selectable.filter { it.id in selected })
                            selected = emptySet()
                        },
                        enabled = selected.isNotEmpty(),
                        modifier = Modifier.padding(end = 12.dp),
                    ) { Text(if (selected.size <= 1) "Convert" else "Convert ${selected.size}") }
                }
                result?.takeIf { !queue.busy }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 20.dp))
                }
                LazyColumn(Modifier.heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(rows, key = { it.id }) { item -> ConvertRow(item, queue, item.id in selected) { pick ->
                        selected = if (pick) selected + item.id else selected - item.id
                    } }
                }
            }
        }
    }
}

@Composable
private fun ConvertRow(item: MediaItemEntity, queue: Mp4Converter.Queue, checked: Boolean, onCheck: (Boolean) -> Unit) {
    val state = when {
        item.id == queue.current -> "converting"
        item.id in queue.waiting -> "waiting"
        item.id in queue.failed -> "failed"
        item.id in queue.done -> "done"
        else -> "idle"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = state == "idle" || state == "failed") { onCheck(!checked) }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (state) {
            "idle", "failed" -> Checkbox(checked = checked, onCheckedChange = onCheck)
            "done" -> Icon(Icons.Rounded.CheckCircle, contentDescription = "Converted", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(12.dp))
            else -> Spacer(Modifier.size(48.dp))
        }
        MediaThumbnail(app.universalmedia.core.database.picturePath(item), false, Modifier.size(width = 80.dp, height = 45.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            val format = item.mimeType?.substringAfter('/')?.uppercase()?.replace("MP2T", "TS")?.replace("X-MATROSKA", "MKV")?.replace("QUICKTIME", "MOV") ?: "Video"
            when (state) {
                "converting" -> {
                    Text("Converting… ${queue.percent}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    LinearProgressIndicator(progress = { queue.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                }
                "waiting" -> Text("Waiting…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                "done" -> Text("Now MP4", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                "failed" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Couldn't convert: ${queue.failed[item.id]}. Kept as is.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                else -> Text(
                    listOfNotNull(format, item.sizeBytes?.let { android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, it) }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
