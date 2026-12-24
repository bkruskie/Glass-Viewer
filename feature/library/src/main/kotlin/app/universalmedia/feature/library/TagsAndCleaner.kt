package app.universalmedia.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import app.universalmedia.core.model.formatBytes

/** Edit the comma-separated tags and the free-text note on one item. */
@Composable
fun TagsNoteDialog(
    item: MediaItemEntity,
    onSave: (tags: String?, note: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var tags by remember { mutableStateOf(item.tags.orEmpty()) }
    var note by remember { mutableStateOf(item.note.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tags & note") },
        text = {
            Column {
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text("Tags") },
                    placeholder = { Text("comma, separated, labels") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp),
                )
                Text(
                    "Tags and notes are searchable from the Library.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(tags, note); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Storage cleaner: the biggest files first, each with its size and whether you've watched it.
 * Tick any and remove them from the phone in one step.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun StorageCleanerSheet(
    viewModel: LibraryViewModel,
    onDeleteFiles: (List<MediaItemEntity>) -> Unit,
    onDismiss: () -> Unit,
) {
    val decoy = app.universalmedia.core.ui.LocalDecoyMode.current
    val rows by androidx.compose.runtime.produceState<List<MediaItemEntity>?>(null) { value = if (decoy) emptyList() else viewModel.largest(60) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var confirm by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Free up space", style = MaterialTheme.typography.titleLarge)
            val list = rows
            if (list == null) {
                Text("Measuring…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 16.dp))
            } else {
                val selectedBytes = list.filter { it.id in selected }.sumOf { it.sizeBytes ?: 0L }
                Text(
                    if (selected.isEmpty()) "Biggest files first. Tick any to delete for good." else "${selected.size} selected · ${formatBytes(selectedBytes)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list, key = { it.id }) { item ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = item.id in selected,
                                onCheckedChange = { on -> selected = if (on) selected + item.id else selected - item.id },
                            )
                            Column(Modifier.weight(1f)) {
                                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    buildString {
                                        append(formatBytes(item.sizeBytes ?: 0L))
                                        append(if (item.lastPlayedAt != null) " · watched" else " · not watched")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss) { Text("Close") }
                    Spacer(Modifier.width(8.dp))
                    TextButton(enabled = selected.isNotEmpty(), onClick = { confirm = true }) {
                        Text("Delete from phone")
                    }
                }
            }
        }
    }

    if (confirm) {
        val chosen = (rows ?: emptyList()).filter { it.id in selected }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete ${chosen.size} ${if (chosen.size == 1) "file" else "files"}?") },
            text = { Text("This permanently removes the selected files from the phone. It can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteFiles(chosen)
                    confirm = false
                    onDismiss()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}
