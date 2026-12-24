package app.universalmedia.feature.library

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
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import app.universalmedia.core.database.MediaItemEntity
import app.universalmedia.core.database.picturePath
import app.universalmedia.core.model.RecentlyDeleted
import app.universalmedia.core.model.formatBytes
import app.universalmedia.core.ui.components.MediaThumbnail

/** Deleted items that can still be brought back, newest first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecentlyDeletedSheet(
    items: List<MediaItemEntity>,
    onRestore: (List<MediaItemEntity>) -> Unit,
    onErase: (List<MediaItemEntity>) -> Unit,
    onDismiss: () -> Unit,
) {
    var erasing by remember { mutableStateOf<List<MediaItemEntity>?>(null) }
    val now = remember(items) { System.currentTimeMillis() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Recently deleted", style = MaterialTheme.typography.titleLarge)
            Text(
                if (items.isEmpty()) {
                    "Nothing here. Deleted items stay for ${RecentlyDeleted.KEEP_DAYS} days in case you change your mind."
                } else {
                    "Kept for ${RecentlyDeleted.KEEP_DAYS} days, then erased. Still using ${formatBytes(items.sumOf { it.sizeBytes ?: 0L })}."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(items, key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        MediaThumbnail(
                            picturePath(item),
                            item.mimeType?.startsWith("audio") == true,
                            Modifier.size(width = 72.dp, height = 40.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val days = RecentlyDeleted.daysLeft(item.deletedAt ?: now, now)
                            Text(
                                listOfNotNull(if (days == 1) "1 day left" else "$days days left", item.sizeBytes?.let(::formatBytes)).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { onRestore(listOf(item)) }) { Text("Restore") }
                        IconButton(onClick = { erasing = listOf(item) }) {
                            Icon(Icons.Rounded.DeleteForever, contentDescription = "Erase now", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (items.size > 1) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    TextButton(onClick = { onRestore(items) }) { Text("Restore all") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { erasing = items }) { Text("Erase all", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    erasing?.let { chosen ->
        AlertDialog(
            onDismissRequest = { erasing = null },
            title = { Text(if (chosen.size == 1) "Erase for good?" else "Erase ${chosen.size} items for good?") },
            text = { Text(if (chosen.size == 1) "“${chosen.first().title}” can't be brought back after this." else "They can't be brought back after this.") },
            confirmButton = {
                TextButton(onClick = { onErase(chosen); erasing = null }) { Text("Erase", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { erasing = null }) { Text("Cancel") } },
        )
    }
}
