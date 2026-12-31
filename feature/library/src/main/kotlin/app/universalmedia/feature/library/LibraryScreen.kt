package app.universalmedia.feature.library

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.universalmedia.core.database.MediaItemEntity
import app.universalmedia.core.model.formatBytes
import app.universalmedia.core.model.formatDuration
import app.universalmedia.core.ui.components.EmptyState
import app.universalmedia.core.ui.components.MediaThumbnail
import androidx.compose.foundation.layout.size

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenSettings: () -> Unit,
    onPlay: (MediaItemEntity) -> Unit = {},
    onPlayList: (name: String, items: List<MediaItemEntity>, startIndex: Int) -> Unit = { _, _, _ -> },
    onOpenShorts: () -> Unit = {},
    onOpenCamera: () -> Unit = {},
    onOpenMultiView: () -> Unit = {},
    onCompressShare: (MediaItemEntity) -> Unit = {},
    onMakeTvVersion: (MediaItemEntity) -> Unit = {},
    onMakeLowerQuality: (item: MediaItemEntity, maxHeight: Int) -> Unit = { _, _ -> },
) {
    val realState by viewModel.uiState.collectAsStateWithLifecycle()
    // Opened with the decoy PIN: show nothing, so the library looks empty.
    val decoy = app.universalmedia.core.ui.LocalDecoyMode.current
    val state = if (decoy) LibraryUiState(folder = realState.folder, filter = realState.filter, sort = realState.sort) else realState
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.import(uris)
    }
    val deleteRequest by viewModel.deleteRequest.collectAsStateWithLifecycle()
    val systemDelete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        viewModel.onDeleteConfirmed(result.resultCode == android.app.Activity.RESULT_OK)
    }
    LaunchedEffect(deleteRequest) {
        deleteRequest?.let { (_, sender) ->
            systemDelete.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
        }
    }
    val hideRequest by viewModel.hideRequest.collectAsStateWithLifecycle()
    val hideLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        viewModel.onHideAnswered(result.resultCode == android.app.Activity.RESULT_OK)
    }
    LaunchedEffect(hideRequest) {
        hideRequest?.let { hideLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(it).build()) }
    }
    var renaming by remember { mutableStateOf<MediaItemEntity?>(null) }
    var showPlaylists by rememberSaveable { mutableStateOf(false) }
    var openPlaylist by remember { mutableStateOf<app.universalmedia.core.database.PlaylistSummary?>(null) }
    var addingToPlaylist by remember { mutableStateOf<MediaItemEntity?>(null) }
    var detailsFor by remember { mutableStateOf<MediaItemEntity?>(null) }
    var tagsFor by remember { mutableStateOf<MediaItemEntity?>(null) }
    var lowerQualityFor by remember { mutableStateOf<MediaItemEntity?>(null) }
    var viewing by remember { mutableStateOf<MediaItemEntity?>(null) }
    var cleaning by remember { mutableStateOf(false) }
    var converting by remember { mutableStateOf(false) }
    var foldering by remember { mutableStateOf<MediaItemEntity?>(null) }
    var folderMenu by remember { mutableStateOf<String?>(null) }
    var renamingFolder by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var showDeleted by remember { mutableStateOf(false) }
    val deletedItems by viewModel.recentlyDeleted.collectAsStateWithLifecycle()
    val canOpenDeleted = deletedItems.isNotEmpty() && !decoy
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    // Copy / move to a folder on the phone: remember what and how until the folder is picked.
    var exporting by remember { mutableStateOf<Pair<MediaItemEntity, Boolean>?>(null) }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val job = exporting
        exporting = null
        if (tree != null && job != null) viewModel.copyToFolder(job.first, tree, move = job.second)
    }
    var newPlaylist by remember { mutableStateOf(false) }
    val playlists by if (app.universalmedia.core.ui.LocalDecoyMode.current) remember { androidx.compose.runtime.mutableStateOf(emptyList<app.universalmedia.core.database.PlaylistSummary>()) } else viewModel.playlists.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<MediaItemEntity?>(null) }

    LaunchedEffect(message) {
        message?.let {
            val undo = viewModel.takeUndoable()
            val answer = snackbar.showSnackbar(it, actionLabel = if (undo != null) "Undo" else null, duration = androidx.compose.material3.SnackbarDuration.Short)
            viewModel.consumeMessage()
            if (undo != null && answer == androidx.compose.material3.SnackbarResult.ActionPerformed) viewModel.restore(listOf(undo))
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Library")
                        if (state.totalCount > 0) {
                            Text(
                                "${state.totalCount} items · ${formatBytes(state.totalBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenCamera) { Icon(Icons.Rounded.PhotoCamera, contentDescription = "Private camera") }
                    IconButton(onClick = onOpenMultiView) { Icon(Icons.Rounded.GridView, contentDescription = "Multi-view") }
                    IconButton(onClick = { cleaning = true }) { Icon(Icons.Rounded.CleaningServices, contentDescription = "Free up space") }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Rounded.Settings, contentDescription = "Settings") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { picker.launch(arrayOf("video/*", "audio/*")) },
                icon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
                text = { Text("Add files") },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            if (state.totalCount == 0) {
                EmptyState(
                    icon = Icons.Rounded.VideoLibrary,
                    title = "Your library is empty",
                    message = "Downloads land here automatically. You can also add videos and music already on your phone. " +
                        "Nothing is uploaded anywhere.",
                    action = if (canOpenDeleted) {
                        { androidx.compose.material3.TextButton(onClick = { showDeleted = true }) { Text("Recently deleted (${deletedItems.size})") } }
                    } else {
                        null
                    },
                )
                return@Column
            }

            TextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                singleLine = true,
                placeholder = { Text("Search your library") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                shape = RoundedCornerShape(50),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = false,
                    onClick = onOpenShorts,
                    label = { Text("Shorts") },
                    leadingIcon = { Icon(Icons.Rounded.Swipe, contentDescription = null, modifier = Modifier.size(16.dp)) },
                )
                FilterChip(selected = showPlaylists, onClick = { showPlaylists = !showPlaylists }, label = { Text("Playlists") })
                if (!showPlaylists) {
                    SortChip(state.sort, viewModel::setSort)
                    LibraryFilter.entries.forEach { f ->
                        FilterChip(selected = state.filter == f, onClick = { viewModel.setFilter(f) }, label = { Text(f.label) })
                    }
                }
                if (canOpenDeleted) {
                    FilterChip(selected = false, onClick = { showDeleted = true }, label = { Text("Recently deleted (${deletedItems.size})") })
                }
            }

            busy?.let { text ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
            if (!showPlaylists && state.folders.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = state.folder == null,
                        onClick = { viewModel.showFolder(null) },
                        label = { Text("All folders") },
                        leadingIcon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    )
                    state.folders.forEach { name ->
                        Box {
                            FilterChip(
                                selected = state.folder == name,
                                onClick = { if (state.folder == name) folderMenu = name else viewModel.showFolder(name) },
                                label = { Text(name) },
                            )
                            DropdownMenu(expanded = folderMenu == name, onDismissRequest = { folderMenu = null }) {
                                DropdownMenuItem(text = { Text("Rename folder") }, onClick = { folderMenu = null; renamingFolder = name })
                                DropdownMenuItem(text = { Text("Remove folder") }, onClick = { folderMenu = null; viewModel.deleteFolder(name) })
                            }
                        }
                    }
                }
            }
            if (showPlaylists) {
                PlaylistList(playlists, onNew = { newPlaylist = true }, onOpen = { openPlaylist = it })
                return@Column
            }
            if (state.items.size > 1) {
                androidx.compose.material3.TextButton(
                    onClick = { onPlayList(if (state.filter == LibraryFilter.ALL) "Library" else state.filter.label, state.items, 0) },
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Icon(Icons.Rounded.PlaylistPlay, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Play all ${state.items.size}")
                }
            }
            val everything by if (decoy) remember { androidx.compose.runtime.mutableStateOf(emptyList<MediaItemEntity>()) } else viewModel.allItems.collectAsStateWithLifecycle()
            if (everything.any { viewModel.canConvert(it) }) {
                androidx.compose.material3.TextButton(onClick = { converting = true }, modifier = Modifier.padding(start = 8.dp)) {
                    Text("Convert to MP4…")
                }
            }

            if (state.items.isEmpty()) {
                Text(
                    "Nothing matches.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(state.items, key = { it.id }) { item ->
                        MediaRow(
                            item = item,
                            onPlay = { if (item.mimeType?.startsWith("image") == true) viewing = item else onPlay(item) },
                            onOpen = { openExternally(context, item) },
                            onFavorite = { viewModel.toggleFavorite(item) },
                            // A private file can only be reached through the library, so removing just the
                            // entry would leave it lost inside the app: offer Delete only.
                            onRemove = if (viewModel.canRestoreAfterDelete(item)) null else ({ viewModel.remove(item) }),
                            onRename = { renaming = item },
                            onShare = { shareFile(context, item) },
                            onDelete = { deleting = item },
                            onAddToPlaylist = { addingToPlaylist = item },
                            onDetails = { detailsFor = item },
                            onTags = { tagsFor = item },
                            onFolder = { foldering = item },
                            onCopy = { exporting = item to false; treePicker.launch(null) },
                            onMove = { exporting = item to true; treePicker.launch(null) },
                            onConvert = if (viewModel.canConvert(item)) ({ converting = true }) else null,
                            onCompressShare = if (item.mimeType?.startsWith("video") == true) ({ onCompressShare(item) }) else null,
                            onLowerQuality = if (item.mimeType?.startsWith("video") == true) ({ lowerQualityFor = item }) else null,
                            onTvVersion = if (item.mimeType?.startsWith("video") == true) ({ onMakeTvVersion(item) }) else null,
                        )
                    }
                }
            }
        }
    }

    renaming?.let { item -> RenameDialog(item, onRename = { viewModel.rename(item, it) }, onDismiss = { renaming = null }) }
    deleting?.let { item -> DeleteDialog(item, viewModel.canRestoreAfterDelete(item), onDelete = { viewModel.delete(item) }, onDismiss = { deleting = null }) }
    foldering?.let { item ->
        FolderSheet(
            item = item,
            folders = state.folders,
            onPick = { viewModel.moveToFolder(item, it); foldering = null },
            onNew = { newFolder = true },
            onDismiss = { foldering = null },
        )
    }
    if (newFolder) {
        NameDialog("New folder", "Create", initial = "", onDone = { name ->
            viewModel.createFolder(name, foldering)
            foldering = null
        }, onDismiss = { newFolder = false })
    }
    renamingFolder?.let { old ->
        NameDialog("Rename folder", "Rename", initial = old, onDone = { viewModel.renameFolder(old, it) }, onDismiss = { renamingFolder = null })
    }
    if (converting) ConvertSheet(viewModel, onDismiss = { converting = false })
    detailsFor?.let { item -> DetailsDialog(item, viewModel, onDismiss = { detailsFor = null }) }
    tagsFor?.let { item ->
        TagsNoteDialog(item, onSave = { tags, note -> viewModel.setTagsAndNote(item, tags, note) }, onDismiss = { tagsFor = null })
    }
    lowerQualityFor?.let { item ->
        LowerQualityDialog(
            onPick = { h -> onMakeLowerQuality(item, h); lowerQualityFor = null },
            onDismiss = { lowerQualityFor = null },
        )
    }
    if (showDeleted && !decoy) {
        RecentlyDeletedSheet(deletedItems, onRestore = viewModel::restore, onErase = viewModel::erase, onDismiss = { showDeleted = false })
    }
    viewing?.let { item -> PictureViewer(item, onDismiss = { viewing = null }) }
    if (cleaning) {
        StorageCleanerSheet(
            viewModel = viewModel,
            onDeleteFiles = { items -> items.forEach { viewModel.deleteFile(it) } },
            onDismiss = { cleaning = false },
        )
    }
    addingToPlaylist?.let { item -> AddToPlaylistSheet(item, viewModel, onDismiss = { addingToPlaylist = null }) }
    openPlaylist?.let { p ->
        PlaylistSheet(
            playlist = p,
            viewModel = viewModel,
            onPlay = { items, index -> openPlaylist = null; onPlayList(p.name, items, index) },
            onDismiss = { openPlaylist = null },
        )
    }
    if (newPlaylist) {
        NameDialog("New playlist", "Create", initial = "", onDone = { viewModel.createPlaylist(it) }, onDismiss = { newPlaylist = false })
    }
}

@Composable
private fun SortChip(current: LibrarySort, onSort: (LibrarySort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = current != LibrarySort.NEWEST,
            onClick = { open = true },
            label = { Text("Sort: ${current.label}") },
            leadingIcon = { Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(18.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            LibrarySort.entries.forEach { s ->
                DropdownMenuItem(text = { Text(s.label) }, onClick = { open = false; onSort(s) })
            }
        }
    }
}

@Composable
private fun RenameDialog(item: MediaItemEntity, onRename: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember(item.id) { mutableStateOf(item.title) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = {
            androidx.compose.material3.OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onRename(text); onDismiss() }, enabled = text.isNotBlank()) { Text("Rename") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun DeleteDialog(item: MediaItemEntity, restorable: Boolean, onDelete: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (restorable) "Delete?" else "Delete from phone?") },
        text = {
            Text(
                if (restorable) {
                    "“${item.title}” moves to Recently deleted. You can restore it for ${app.universalmedia.core.model.RecentlyDeleted.KEEP_DAYS} days."
                } else {
                    "“${item.title}” will be deleted from this phone. This can't be undone."
                },
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onDelete(); onDismiss() }) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun shareFile(context: Context, item: MediaItemEntity) {
    val intent = Intent(Intent.ACTION_SEND)
        .setType(item.mimeType ?: "video/*")
        .putExtra(Intent.EXTRA_STREAM, Uri.parse(item.uri))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(intent, "Share “${item.title}”"))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app can share this file", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun MediaRow(
    item: MediaItemEntity,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
    onRemove: (() -> Unit)?,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDetails: () -> Unit,
    onTags: () -> Unit,
    onFolder: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onConvert: (() -> Unit)? = null,
    onCompressShare: (() -> Unit)? = null,
    onLowerQuality: (() -> Unit)? = null,
    onTvVersion: (() -> Unit)? = null,
) {
    val isAudio = item.mimeType?.startsWith("audio") == true
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onPlay)
            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MediaThumbnail(app.universalmedia.core.database.picturePath(item), isAudio, Modifier.size(width = 96.dp, height = 54.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(item.durationMs?.let(::formatDuration), item.sizeBytes?.let(::formatBytes))
            if (meta.isNotEmpty()) {
                Text(
                    meta.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onFavorite) {
            Icon(
                if (item.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (item.isFavorite) "Remove favorite" else "Add favorite",
                tint = if (item.isFavorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Add to playlist…") }, onClick = { menu = false; onAddToPlaylist() })
                DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text("Details") }, onClick = { menu = false; onDetails() })
                DropdownMenuItem(text = { Text(if (item.tags == null && item.note == null) "Add tags or note…" else "Edit tags & note…") }, onClick = { menu = false; onTags() })
                DropdownMenuItem(text = { Text(if (item.folder == null) "Put in folder…" else "Change folder…") }, onClick = { menu = false; onFolder() })
                onConvert?.let { convert ->
                    DropdownMenuItem(text = { Text("Convert to MP4…") }, onClick = { menu = false; convert() })
                }
                DropdownMenuItem(text = { Text("Copy to phone folder…") }, onClick = { menu = false; onCopy() })
                DropdownMenuItem(text = { Text("Move to phone folder…") }, onClick = { menu = false; onMove() })
                DropdownMenuItem(text = { Text("Share") }, onClick = { menu = false; onShare() })
                if (onCompressShare != null) {
                    DropdownMenuItem(text = { Text("Make smaller copy to share…") }, onClick = { menu = false; onCompressShare() })
                }
                if (onTvVersion != null) {
                    DropdownMenuItem(text = { Text("Make a version for TV") }, onClick = { menu = false; onTvVersion() })
                }
                if (onLowerQuality != null) {
                    DropdownMenuItem(text = { Text("Make a lower-quality copy…") }, onClick = { menu = false; onLowerQuality() })
                }
                DropdownMenuItem(text = { Text("Open with…") }, onClick = { menu = false; onOpen() })
                if (onRemove != null) {
                    DropdownMenuItem(text = { Text("Remove from library") }, onClick = { menu = false; onRemove() })
                }
                DropdownMenuItem(
                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}

/** Hands the file to another app (e.g. to cast or edit it). */
private fun openExternally(context: Context, item: MediaItemEntity) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(item.uri), item.mimeType ?: "video/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(intent, item.title))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun DetailsDialog(item: MediaItemEntity, viewModel: LibraryViewModel, onDismiss: () -> Unit) {
    val rows by androidx.compose.runtime.produceState<List<Pair<String, String>>?>(null, item.id) { value = viewModel.details(item) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Details") },
        text = {
            val list = rows
            if (list == null) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                Column(
                    Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                ) {
                    list.forEach { (label, value) ->
                        Column {
                            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(value, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun FolderSheet(
    item: MediaItemEntity,
    folders: List<String>,
    onPick: (String?) -> Unit,
    onNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text("Folder", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
            Text(
                "Folders organise your library. The file stays where it is on the phone; use Move to phone folder for that.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            @Composable
            fun Option(label: String, selected: Boolean, onClick: () -> Unit) {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Text(label, color = if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified, modifier = Modifier.weight(1f))
                }
            }
            Option("New folder", false, onNew)
            folders.forEach { name -> Option(name, item.folder == name) { onPick(name) } }
            if (item.folder != null) Option("No folder", false) { onPick(null) }
        }
    }
}
