package app.universalmedia.feature.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.universalmedia.core.database.MediaItemEntity
import app.universalmedia.core.model.formatBytes
import app.universalmedia.media.download.TvVersions
import kotlinx.coroutines.launch

/** Lists shared videos a TV may refuse ("codec not supported") and makes versions it can play. */
@Composable
internal fun TvVersionsCard(items: List<MediaItemEntity>, versions: TvVersions, sharing: Boolean) {
    val state by versions.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showList by remember { mutableStateOf(false) }
    val key = items.map { it.id to it.uri }
    LaunchedEffect(key, sharing) { if (sharing) versions.check(items) }
    val waiting = items.filter { it.id in state.problems }
    if (!state.busy && state.count == 0 && state.result == null && (!sharing || waiting.isEmpty())) return

    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val small = MaterialTheme.typography.bodySmall
        val quiet = MaterialTheme.colorScheme.onSurfaceVariant
        if (state.busy) {
            Text("Making a TV version: ${state.currentTitle.orEmpty()}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${state.percent}%" + (if (state.waiting.isNotEmpty()) " · ${state.waiting.size} more waiting" else "") + ". Keep the app open.",
                    style = small, color = quiet, modifier = Modifier.weight(1f).padding(top = 12.dp),
                )
                TextButton(onClick = versions::stop) { Text("Stop") }
            }
        } else if (sharing && waiting.isNotEmpty()) {
            Text(
                if (waiting.size == 1) "1 video may not play on your TV" else "${waiting.size} videos may not play on your TV",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "They use formats only some TVs support. The app can make a version for the TV; your original stays as it is. " +
                    "Long or 4K videos take a while.",
                style = small, color = quiet,
            )
            if (showList) {
                waiting.take(50).forEach { item ->
                    Row(Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                            Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(state.problems[item.id].orEmpty(), style = small, color = quiet)
                        }
                        TextButton(onClick = { versions.make(listOf(item)) }) { Text("Make") }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { versions.make(waiting) }) { Text(if (waiting.size == 1) "Make TV version" else "Make all ${waiting.size}") }
                TextButton(onClick = { showList = !showList }) { Text(if (showList) "Hide list" else "Choose") }
            }
        }
        state.result?.let { Text(it, style = small) }
        if (state.count > 0 && !state.busy) {
            Row(Modifier.fillMaxWidth()) {
                Text(
                    "${state.count} TV ${if (state.count == 1) "version" else "versions"} · ${formatBytes(state.bytes)}",
                    style = small, color = quiet, modifier = Modifier.weight(1f).padding(top = 14.dp),
                )
                TextButton(onClick = { scope.launch { versions.removeAll(); versions.check(items) } }) { Text("Remove") }
            }
        }
    }
}
