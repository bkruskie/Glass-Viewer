package app.universalmedia.navigation

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.universalmedia.core.ui.LocalDecoyMode
import app.universalmedia.core.database.DownloadEntity
import app.universalmedia.core.model.DownloadStatus
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.universalmedia.media.playback.PlayRequest
import app.universalmedia.media.cast.CastItem
import app.universalmedia.core.model.DetectedMedia
import app.universalmedia.core.model.MediaVariant
import app.universalmedia.media.download.MediaDownloadManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.universalmedia.AppContainer
import app.universalmedia.CrashReporter
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import app.universalmedia.BuildConfig
import app.universalmedia.feature.browser.BrowserScreen
import app.universalmedia.feature.browser.BrowserViewModel
import app.universalmedia.feature.browser.FullscreenVideoHost
import app.universalmedia.feature.browser.WebViewPool
import app.universalmedia.feature.connect.ConnectScreen
import app.universalmedia.feature.downloads.DownloadsScreen
import app.universalmedia.feature.library.LibraryScreen
import app.universalmedia.feature.library.LibraryViewModel
import app.universalmedia.feature.player.PlayerScreen
import app.universalmedia.feature.settings.SettingsScreen

enum class TopDestination(val route: String, val label: String, val icon: ImageVector) {
    BROWSER("browser", "Browser", Icons.Rounded.Language),
    DOWNLOADS("downloads", "Downloads", Icons.Rounded.Download),
    PLAYER("player", "Player", Icons.Rounded.PlayCircle),
    LIBRARY("library", "Library", Icons.Rounded.VideoLibrary),
    CONNECT("connect", "Connect", Icons.Rounded.Cast),
}

private const val SETTINGS_ROUTE = "settings"
private const val SHORTS_ROUTE = "shorts"
private const val CAMERA_ROUTE = "camera"
private const val MULTIVIEW_ROUTE = "multiview"

@Composable
fun UniversalMediaRoot(
    container: AppContainer,
    webViewPool: WebViewPool,
    incomingUrl: String?,
    onIncomingConsumed: () -> Unit,
    inPictureInPicture: Boolean = false,
) {
    val navController = rememberNavController()
    val context = LocalContext.current

    // Activity-scoped state holders: they outlive switching between sections.
    val browserViewModel: BrowserViewModel = viewModel(
        factory = BrowserViewModel.factory(
            container.database.bookmarkDao(),
            container.database.historyDao(),
            container.settings,
            container.detectionEngine,
        ),
    )
    val libraryViewModel: LibraryViewModel = viewModel(
        factory = LibraryViewModel.factory(
            context.applicationContext as Application,
            container.database.mediaItemDao(),
            container.database.playlistDao(),
            container.mp4Converter,
            privateStorage = { container.settings.settings.first().privateStorage },
        ),
    )

    // Opened with the decoy PIN: the browser gets its own fresh tabs; the real ones come back later.
    val decoyMode = LocalDecoyMode.current
    remember(decoyMode) { browserViewModel.setDecoy(decoyMode); decoyMode }

    // ---- Saving media -------------------------------------------------------------
    val scope = rememberCoroutineScope()
    var duplicate by remember { mutableStateOf<Pair<DetectedMedia, MediaVariant?>?>(null) }
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val save: (DetectedMedia, MediaVariant?, Boolean) -> Unit = { media, variant, allowDuplicate ->
        scope.launch {
            when (val result = container.downloads.enqueue(media, variant, allowDuplicate)) {
                is MediaDownloadManager.EnqueueResult.Queued -> {
                    Toast.makeText(context, "Added to downloads", Toast.LENGTH_SHORT).show()
                    val needsPermission = Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    if (needsPermission && !askedNotifications) {
                        askedNotifications = true
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                MediaDownloadManager.EnqueueResult.Duplicate -> duplicate = media to variant
                is MediaDownloadManager.EnqueueResult.NotSupported ->
                    Toast.makeText(context, result.reason, Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---- Playing media ------------------------------------------------------------
    var playerFullscreen by remember { mutableStateOf(false) }
    val playback = container.playback
    val playAndShow: (PlayRequest) -> Unit = { request ->
        playback.play(request)
        navController.navigateTopLevel(TopDestination.PLAYER.route)
    }
    // Fullscreen video: no system bars; orientation follows the video unless the user rotated.
    val orientationLock by app.universalmedia.feature.player.PlayerOrientation.lock
    LaunchedEffect(playerFullscreen) {
        if (!playerFullscreen) app.universalmedia.feature.player.PlayerOrientation.lock.value = null
    }
    // "Turn with the phone": follow the motion sensor on every screen, even with Auto rotate off.
    val rotateWithPhone by remember(container) { container.settings.settings.map { it.rotateWithPhone } }
        .collectAsStateWithLifecycle(initialValue = true)
    val freeRotation = if (rotateWithPhone) ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    DisposableEffect(playerFullscreen, orientationLock, freeRotation) {
        val activity = context.findActivity()
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (playerFullscreen) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
            // Fullscreen follows the video: wide videos landscape, vertical videos portrait.
            val size = playback.player.videoSize
            activity?.requestedOrientation = when {
                orientationLock != null -> orientationLock!!
                size.width <= 0 || size.height <= 0 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                size.width * size.pixelWidthHeightRatio >= size.height * 1.1f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                size.height >= size.width * size.pixelWidthHeightRatio * 1.1f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                else -> freeRotation
            }
        } else {
            activity?.requestedOrientation = freeRotation
        }
        onDispose {
            if (playerFullscreen) {
                controller?.show(WindowInsetsCompat.Type.systemBars())
                activity?.requestedOrientation = freeRotation
            }
        }
    }

    // ---- Casting to a TV -----------------------------------------------------------
    var pendingCast by remember { mutableStateOf<CastItem?>(null) }
    val playingNow by playback.current.collectAsStateWithLifecycle()

    // When a download finishes while the app is open, ask how to watch it.
    val allDownloads by remember(container) { container.downloads.observe() }.collectAsStateWithLifecycle<List<DownloadEntity>?>(null)
    var seenCompleted by remember { mutableStateOf<Set<String>?>(null) }
    var finishedPrompt by remember { mutableStateOf<DownloadEntity?>(null) }
    val downloadSnackbar = remember { androidx.compose.material3.SnackbarHostState() }
    LaunchedEffect(allDownloads) {
        // Null until the list is read; treating that as "none" announced an old download at every start.
        val list = allDownloads ?: return@LaunchedEffect
        val done = list.filter { it.status == DownloadStatus.COMPLETED.name }.map { it.id }.toSet()
        val before = seenCompleted
        if (before != null && !decoyMode) {
            list.firstOrNull { it.id in done && it.id !in before && it.destinationUri != null }
                ?.let { finishedPrompt = it }
        }
        seenCompleted = done
    }

    LaunchedEffect(incomingUrl) {
        if (incomingUrl != null) {
            browserViewModel.openShared(incomingUrl)
            navController.navigateTopLevel(TopDestination.BROWSER.route)
            onIncomingConsumed()
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val showBottomBar = destination?.route != SETTINGS_ROUTE && destination?.route != SHORTS_ROUTE && destination?.route != CAMERA_ROUTE && destination?.route != MULTIVIEW_ROUTE && webViewPool.fullscreen == null &&
        !playerFullscreen && !inPictureInPicture
    val openSettings = { navController.navigate(SETTINGS_ROUTE) { launchSingleTop = true } }
    // Landscape phones and wide screens: tabs move to a side rail so content keeps its height.
    val configuration = LocalConfiguration.current
    val useRail = configuration.screenWidthDp > configuration.screenHeightDp && configuration.screenWidthDp >= 600

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { androidx.compose.material3.SnackbarHost(downloadSnackbar) },
            bottomBar = {
                Column {
                if (showBottomBar && !decoyMode && destination?.route != TopDestination.CONNECT.route) {
                    app.universalmedia.feature.connect.TvRemoteBar(container.cast) {
                        navController.navigateTopLevel(TopDestination.CONNECT.route)
                    }
                }
                if (showBottomBar && !useRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        TopDestination.entries.forEach { item ->
                            val selected = destination?.hierarchy?.any { it.route == item.route } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navController.navigateTopLevel(item.route) },
                                icon = { Icon(item.icon, contentDescription = null) },
                                label = { Text(item.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                ),
                            )
                        }
                    }
                }
                }
            },
        ) { padding ->
          Row(Modifier.fillMaxSize().padding(padding)) {
            if (showBottomBar && useRail) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Spacer(Modifier.weight(1f))
                    TopDestination.entries.forEach { item ->
                        NavigationRailItem(
                            selected = destination?.hierarchy?.any { it.route == item.route } == true,
                            onClick = { navController.navigateTopLevel(item.route) },
                            icon = { Icon(item.icon, contentDescription = null) },
                            label = { Text(item.label) },
                            colors = NavigationRailItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            ),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
            NavHost(
                navController = navController,
                startDestination = TopDestination.BROWSER.route,
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (useRail && showBottomBar) {
                            // Keep content clear of a navigation bar or camera cutout on the far side.
                            Modifier.windowInsetsPadding(
                                WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.End),
                            )
                        } else {
                            Modifier
                        },
                    ),
                enterTransition = { fadeIn(tween(160)) },
                exitTransition = { fadeOut(tween(160)) },
            ) {
                composable(TopDestination.BROWSER.route) {
                    BrowserScreen(
                        browserViewModel,
                        webViewPool,
                        onOpenSettings = openSettings,
                        onSave = { media, variant -> save(media, variant, false) },
                        onSaveAll = { list ->
                            scope.launch {
                                var queued = 0
                                var dupes = 0
                                for (m in list) {
                                    when (container.downloads.enqueue(m, m.variants.firstOrNull(), false)) {
                                        is MediaDownloadManager.EnqueueResult.Queued -> queued++
                                        MediaDownloadManager.EnqueueResult.Duplicate -> dupes++
                                        is MediaDownloadManager.EnqueueResult.NotSupported -> {}
                                    }
                                }
                                val msg = buildString {
                                    append(if (queued == 0) "Nothing new to add" else "Added $queued to downloads")
                                    if (dupes > 0) append(" · $dupes already saved")
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                if (queued > 0 && Build.VERSION.SDK_INT >= 33 &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                                    !askedNotifications
                                ) {
                                    askedNotifications = true
                                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                        },
                        onPlay = { media, variant ->
                            val format = variant?.format ?: media.format
                            playAndShow(
                                PlayRequest(
                                    uri = variant?.url ?: media.mediaUrl,
                                    title = media.title ?: "Video",
                                    mimeType = PlayRequest.mimeFor(format),
                                    referer = media.pageUrl,
                                ),
                            )
                        },
                    )
                }
                composable(TopDestination.DOWNLOADS.route) {
                    DownloadsScreen(
                        container.downloads,
                        onOpenBrowser = { navController.navigateTopLevel(TopDestination.BROWSER.route) },
                        onPlay = { item ->
                            item.destinationUri?.let { uri ->
                                playAndShow(PlayRequest(uri = uri, title = item.title, mimeType = item.mimeType))
                            }
                        },
                    )
                }
                composable(TopDestination.PLAYER.route) {
                    PlayerScreen(
                        playback = playback,
                        mediaItemDao = container.database.mediaItemDao(),
                        videoBookmarkDao = container.database.videoBookmarkDao(),
                        fullscreen = playerFullscreen,
                        inPictureInPicture = inPictureInPicture,
                        onFullscreenChange = { playerFullscreen = it },
                        onOpenLibrary = { navController.navigateTopLevel(TopDestination.LIBRARY.route) },
                        onCast = { request ->
                            pendingCast = CastItem(request.title, request.uri, request.mimeType)
                            navController.navigateTopLevel(TopDestination.CONNECT.route)
                        },
                        onSaveClip = { uri, title, a, b ->
                            android.widget.Toast.makeText(context, "Saving clip…", android.widget.Toast.LENGTH_SHORT).show()
                            scope.launch {
                                val r = container.mediaEditor.clip(android.net.Uri.parse(uri), title, a, b)
                                android.widget.Toast.makeText(
                                    context,
                                    if (r.isSuccess) "Clip saved to your library" else "Couldn't save the clip",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onSaveGif = { uri, title, a, b ->
                            android.widget.Toast.makeText(context, "Making a GIF…", android.widget.Toast.LENGTH_SHORT).show()
                            scope.launch {
                                val r = container.gifMaker.make(android.net.Uri.parse(uri), title, a, b)
                                android.widget.Toast.makeText(
                                    context,
                                    if (r.isSuccess) "GIF saved to your library" else "Couldn't make the GIF",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                }
                composable(TopDestination.LIBRARY.route) {
                    LibraryScreen(
                        libraryViewModel,
                        onOpenSettings = openSettings,
                        onPlay = { item ->
                            playAndShow(
                                PlayRequest(
                                    uri = item.uri,
                                    title = item.title,
                                    mimeType = item.mimeType,
                                    libraryItemId = item.id,
                                    startPositionMs = item.playbackPositionMs,
                                ),
                            )
                        },
                        onPlayList = { name, all, startAt ->
                            // Photos and GIFs live in the library too, but can't be played in a list.
                            val items = all.filter { it.mimeType?.startsWith("image") != true }
                            val start = items.indexOfFirst { it.id == all.getOrNull(startAt)?.id }.coerceAtLeast(0)
                            if (items.isEmpty()) {
                                Toast.makeText(context, "Nothing here to play", Toast.LENGTH_SHORT).show()
                                return@LibraryScreen
                            }
                            playback.playQueue(
                                name,
                                items.mapIndexed { i, item ->
                                    PlayRequest(
                                        uri = item.uri,
                                        title = item.title,
                                        mimeType = item.mimeType,
                                        libraryItemId = item.id,
                                        startPositionMs = if (i == start) item.playbackPositionMs else 0,
                                    )
                                },
                                start,
                            )
                            navController.navigateTopLevel(TopDestination.PLAYER.route)
                        },
                        onOpenShorts = {
                            playback.player.pause()
                            navController.navigate(SHORTS_ROUTE) { launchSingleTop = true }
                        },
                        onOpenCamera = {
                            playback.player.pause()
                            navController.navigate(CAMERA_ROUTE) { launchSingleTop = true }
                        },
                        onOpenMultiView = {
                            playback.player.pause()
                            navController.navigate(MULTIVIEW_ROUTE) { launchSingleTop = true }
                        },
                        onMakeTvVersion = { item ->
                            container.tvVersions.make(listOf(item))
                            Toast.makeText(context, "Making a TV version. Progress is in Connect.", Toast.LENGTH_LONG).show()
                        },
                        onMakeLowerQuality = { item, maxHeight ->
                            android.widget.Toast.makeText(context, "Making a ${maxHeight}p copy…", android.widget.Toast.LENGTH_SHORT).show()
                            scope.launch {
                                val r = container.mediaEditor.compress(android.net.Uri.parse(item.uri), item.title, maxHeight)
                                android.widget.Toast.makeText(
                                    context,
                                    if (r.isSuccess) "${maxHeight}p copy saved to your library" else "Couldn't make the copy",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onCompressShare = { item ->
                            android.widget.Toast.makeText(context, "Making a smaller copy…", android.widget.Toast.LENGTH_SHORT).show()
                            scope.launch {
                                val r = container.mediaEditor.compress(android.net.Uri.parse(item.uri), item.title)
                                r.onSuccess { uri ->
                                    val share = android.content.Intent(android.content.Intent.ACTION_SEND)
                                        .setType("video/mp4")
                                        .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    runCatching {
                                        context.startActivity(
                                            android.content.Intent.createChooser(share, "Share").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                }.onFailure {
                                    android.widget.Toast.makeText(context, "Couldn't make a smaller copy", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                }
                composable(MULTIVIEW_ROUTE) {
                    val decoyNow = LocalDecoyMode.current
                    val all by remember { container.database.mediaItemDao().observeAll() }.collectAsStateWithLifecycle(emptyList())
                    val videos = remember(all, decoyNow) {
                        if (decoyNow) emptyList() else all.filter { it.mimeType?.startsWith("audio") != true && it.mimeType?.startsWith("image") != true }
                    }
                    app.universalmedia.feature.player.GridPlayerScreen(
                        videos = videos,
                        onClose = { navController.popBackStack() },
                    )
                }
                composable(CAMERA_ROUTE) {
                    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
                    app.universalmedia.feature.camera.CameraScreen(
                        onClose = { navController.popBackStack() },
                        onCaptured = { capture ->
                            // App-wide scope: a recording can finish just after this screen closes, and must still be kept.
                            container.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val dao = container.database.mediaItemDao()
                                val now = System.currentTimeMillis()
                                val size = runCatching {
                                    appContext.contentResolver.openFileDescriptor(capture.uri, "r")?.use { it.statSize }
                                }.getOrNull()
                                val thumb = runCatching {
                                    app.universalmedia.media.download.Thumbnails.create(appContext, capture.uri, "cam-" + now, isAudio = false)
                                }.getOrNull()
                                dao.insertAll(
                                    listOf(
                                        app.universalmedia.core.database.MediaItemEntity(
                                            uri = capture.uri.toString(),
                                            title = capture.title,
                                            mimeType = capture.mimeType,
                                            sizeBytes = size,
                                            durationMs = null,
                                            addedAt = now,
                                            folder = "Camera",
                                            thumbnailPath = thumb,
                                        ),
                                    ),
                                )
                            }
                        },
                    )
                }
                composable(SHORTS_ROUTE) {
                    val decoyNow = LocalDecoyMode.current
                    val settingsNow by container.settings.settings.collectAsStateWithLifecycle(app.universalmedia.core.model.AppSettings())
                    val all by remember { container.database.mediaItemDao().observeAll() }.collectAsStateWithLifecycle(emptyList())
                    val maxMs = settingsNow.shortsMaxSeconds * 1000L
                    val shorts = remember(all, maxMs, decoyNow) {
                        if (decoyNow) emptyList() else all.filter { item ->
                            val d = item.durationMs ?: 0L
                            item.mimeType?.startsWith("audio") != true && d in 1..maxMs
                        }.sortedByDescending { it.addedAt }
                    }
                    val scope = rememberCoroutineScope()
                    app.universalmedia.feature.player.ShortsScreen(
                        items = shorts,
                        maxSeconds = settingsNow.shortsMaxSeconds,
                        onMaxSecondsChange = { s -> scope.launch { container.settings.update { it.copy(shortsMaxSeconds = s) } } },
                        onBack = { navController.popBackStack() },
                        onOpenInPlayer = { list, start ->
                            playback.playQueue(
                                "Shorts",
                                list.map { PlayRequest(uri = it.uri, title = it.title, mimeType = it.mimeType, libraryItemId = it.id) },
                                start,
                            )
                            navController.navigateTopLevel(TopDestination.PLAYER.route)
                        },
                    )
                }
                composable(TopDestination.CONNECT.route) {
                    ConnectScreen(
                        cast = container.cast,
                        mirrorDiscovery = container.mirrorDiscovery,
                        transfer = container.transfer,
                        libraryShare = container.libraryShare,
                        converter = container.mp4Converter,
                        tvVersions = container.tvVersions,
                        mediaItemDao = container.database.mediaItemDao(),
                        nowPlaying = playingNow?.let { CastItem(it.title, it.uri, it.mimeType) },
                        pendingItem = pendingCast,
                        onPendingConsumed = {
                            pendingCast = null
                            playback.player.pause()
                        },
                        onOpenSettings = openSettings,
                    )
                }
                composable(SETTINGS_ROUTE) {
                    SettingsScreen(
                        privacy = remember(container) {
                            app.universalmedia.feature.settings.PrivacyActions(
                                options = app.universalmedia.privacy.AppDisguise.options,
                                current = { app.universalmedia.privacy.AppDisguise.current(context) },
                                setDisguise = { app.universalmedia.privacy.AppDisguise.apply(context, it) },
                                pinShortcut = { uri, name -> app.universalmedia.privacy.AppDisguise.pinShortcut(context, uri, name) },
                                pinWallpaperShortcut = { icon -> app.universalmedia.privacy.AppDisguise.pinWallpaperShortcut(context, icon) },
                                movePrivate = {
                                    val items = container.database.mediaItemDao().observeAll().first()
                                    val lib = app.universalmedia.media.download.PrivateLibrary
                                    val r = lib.moveIn(container.downloadEnvironment, items)
                                    val ask = lib.deleteRequest(context, r.stillVisible)
                                    val text = when {
                                        r.moved == 0 && r.failed == 0 -> "Everything is already private."
                                        r.stillVisible.isEmpty() && r.failed == 0 -> "Moved ${r.moved} into the app. They no longer show in Gallery."
                                        r.stillVisible.isNotEmpty() && ask != null -> "Moved ${r.moved} into the app. Allow the next step to remove the visible copies."
                                        r.stillVisible.isNotEmpty() -> "Moved ${r.moved}. ${r.stillVisible.size} visible copies couldn't be removed; delete them in your Files app."
                                        else -> "Moved ${r.moved}. ${r.failed} couldn't be read and stayed where they are."
                                    }
                                    text to ask
                                },
                            )
                        },
                        repository = container.settings,
                        versionName = BuildConfig.VERSION_NAME,
                        onBack = { navController.popBackStack() },
                        onClearBrowsingData = {
                            webViewPool.clearBrowsingData()
                            browserViewModel.clearHistory()
                            Toast.makeText(context, "Browsing data cleared", Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
          }
        }
        FullscreenVideoHost(webViewPool)
    }

    // A finished download shows a small, non-blocking bubble (snackbar) with a quick Play action,
    // instead of a dialog that interrupts.
    LaunchedEffect(finishedPrompt) {
        val item = finishedPrompt ?: return@LaunchedEffect
        finishedPrompt = null
        val uri = item.destinationUri
        val result = downloadSnackbar.showSnackbar(
            message = "Saved: ${item.title.take(40)}${if (item.title.length > 40) "…" else ""}",
            actionLabel = if (uri != null) "Play" else null,
            withDismissAction = true,
            duration = androidx.compose.material3.SnackbarDuration.Short,
        )
        if (result == androidx.compose.material3.SnackbarResult.ActionPerformed && uri != null) {
            playAndShow(PlayRequest(uri = uri, title = item.title, mimeType = item.mimeType))
        }
    }

    // Offer the report from a previous crash (stored on this device only).
    var crashReport by remember { mutableStateOf(CrashReporter.lastCrash(context)) }
    crashReport?.let { report ->
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = {
                CrashReporter.clear(context)
                crashReport = null
            },
            title = { Text("The app closed unexpectedly") },
            text = {
                Text(
                    "Universal Media stopped last time. You can copy the technical details and send them " +
                        "to whoever maintains the app. Nothing has been sent anywhere.\n\n" +
                        report.lineSequence().take(8).joinToString("\n"),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(report))
                    Toast.makeText(context, "Details copied", Toast.LENGTH_SHORT).show()
                    CrashReporter.clear(context)
                    crashReport = null
                }) { Text("Copy details") }
            },
            dismissButton = {
                TextButton(onClick = {
                    CrashReporter.clear(context)
                    crashReport = null
                }) { Text("Dismiss") }
            },
        )
    }

    duplicate?.let { (media, variant) ->
        AlertDialog(
            onDismissRequest = { duplicate = null },
            title = { Text("Already downloaded") },
            text = { Text("“${media.title ?: "This media"}” is already in your downloads. Download it again?") },
            confirmButton = {
                TextButton(onClick = {
                    duplicate = null
                    save(media, variant, true)
                }) { Text("Download again") }
            },
            dismissButton = { TextButton(onClick = { duplicate = null }) { Text("Cancel") } },
        )
    }
}

/** Lets the user pick any installed player (VLC, MX Player, gallery…) for a saved file. */
private fun openWithChooser(context: Context, uri: String, mimeType: String?, title: String) {
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(Uri.parse(uri), mimeType ?: "video/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(view, title))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No other app can play this file", Toast.LENGTH_SHORT).show()
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun NavHostController.navigateTopLevel(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
