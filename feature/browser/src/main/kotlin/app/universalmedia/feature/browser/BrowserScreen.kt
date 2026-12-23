package app.universalmedia.feature.browser

import android.app.Activity
import android.content.ClipDescription
import android.content.ClipboardManager
import app.universalmedia.feature.browser.otherapps.OtherAppsMedia
import android.widget.Toast
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color as AndroidColor
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.universalmedia.core.database.BookmarkEntity
import app.universalmedia.core.model.DetectedMedia
import app.universalmedia.core.model.MediaVariant
import app.universalmedia.media.detection.MediaGrouping
import app.universalmedia.core.ui.components.FeatureCard
import app.universalmedia.core.ui.components.GlowIcon
import app.universalmedia.core.ui.components.SectionHeader

internal enum class BrowserSheet { NONE, TABS, MEDIA, BOOKMARKS, HISTORY }

@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    pool: WebViewPool,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onSave: (DetectedMedia, MediaVariant?) -> Unit = { _, _ -> },
    onSaveAll: (List<DetectedMedia>) -> Unit = {},
    onPlay: (DetectedMedia, MediaVariant?) -> Unit = { _, _ -> },
) {
    val realState by viewModel.uiState.collectAsStateWithLifecycle()
    // Opened with the decoy PIN: no bookmarks or history anywhere.
    val state = if (app.universalmedia.core.ui.LocalDecoyMode.current) realState.copy(bookmarks = emptyList(), history = emptyList()) else realState
    val tab = state.activeTab
    var sheet by rememberSaveable { mutableStateOf(BrowserSheet.NONE) }
    val webView = remember(tab.id) {
        val fresh = pool.peek(tab.id) == null
        pool.obtain(tab.id, viewModel).also {
            // Restore a tab whose WebView was destroyed (e.g. process trimmed it) but whose URL we still know.
            if (fresh && tab.pendingLoad == null && tab.url.isNotBlank()) it.loadUrl(tab.url)
        }
    }

    // Pause timers and media of a page that is not on screen: another tab or section, the start
    // page on top of it, or the app left or locked.
    androidx.lifecycle.compose.LifecycleStartEffect(webView, tab.isStartPage) {
        if (tab.isStartPage) webView.onPause() else webView.onResume()
        onStopOrDispose { webView.onPause() }
    }

    // Keep WebViews in sync with open tabs and settings.
    LaunchedEffect(state.tabs.map { it.id }) { pool.retainOnly(state.tabs.map { it.id }.toSet()) }
    LaunchedEffect(webView, state.settings.javascriptEnabled, state.settings.blockThirdPartyCookies, state.settings.blockAds) {
        pool.applySettings(webView, state.settings)
    }
    LaunchedEffect(tab.id, tab.pendingLoad) {
        tab.pendingLoad?.let {
            webView.loadUrl(it)
            viewModel.consumePendingLoad(tab.id)
        }
    }

    // Back goes back through the page's history; if there's nowhere to go but this tab was opened
    // from another (common when a link opens a new tab), it closes this tab and returns instead of
    // leaving the app.
    BackHandler(enabled = (tab.canGoBack && !tab.isStartPage) || state.tabs.size > 1) {
        if (tab.canGoBack && !tab.isStartPage) webView.goBack() else viewModel.closeTab(tab.id)
    }

    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(viewModel) {
        viewModel.saveRequests.collect { media ->
            Toast.makeText(context, "Saving “${media.title ?: "video"}”…", Toast.LENGTH_SHORT).show()
            onSave(media, media.variants.firstOrNull())
        }
    }

    Column(modifier.fillMaxSize()) {
        // Toolbar is drawn above the page (zIndex) so web content can never cover it.
        Row(
            Modifier
                .zIndex(2f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .statusBarsPadding()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AddressBar(
                url = tab.url,
                isLoading = tab.isLoading,
                onSubmit = viewModel::submit,
                onReload = { webView.reload() },
                onStop = { webView.stopLoading() },
                modifier = Modifier.weight(1f),
            )
            TabCountButton(count = state.tabs.size, onClick = { sheet = BrowserSheet.TABS })
            BrowserMenu(
                tab = tab,
                isBookmarked = state.isBookmarked,
                onBack = { webView.goBack() },
                onForward = { webView.goForward() },
                onNewTab = viewModel::newTabAndSelect,
                onHome = viewModel::goHome,
                onToggleBookmark = viewModel::toggleBookmark,
                onBookmarks = { sheet = BrowserSheet.BOOKMARKS },
                onHistory = { sheet = BrowserSheet.HISTORY },
                onScan = { pool.scanForMedia(tab.id, viewModel) },
                onSettings = onOpenSettings,
                blockedCount = { viewModel.blockedOn(tab.id) },
                adsBlockingOn = state.settings.blockAds,
            )
        }

        Box(Modifier.zIndex(2f).fillMaxWidth().height(2.dp)) {
            if (tab.isLoading) {
                LinearProgressIndicator(
                    progress = { tab.progress / 100f },
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.secondary,
                    trackColor = Color.Transparent,
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            key(tab.id) {
                AndroidView(
                    factory = { webView.apply { (parent as? ViewGroup)?.removeView(this) } },
                    update = { view ->
                        // Behind the start page the WebView has nothing to show; keep it from drawing at all.
                        view.visibility = if (tab.isStartPage) View.INVISIBLE else View.VISIBLE
                    },
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                )
            }
            if (tab.isStartPage) {
                StartPage(
                    bookmarks = state.bookmarks,
                    onOpen = { viewModel.open(it) },
                    onOpenCopied = viewModel::openShared,
                    onSearch = viewModel::submit,
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                )
            }
            val organized = remember(tab.detected) { MediaGrouping.organize(tab.detected) }
            DetectedMediaButton(
                visible = organized.isNotEmpty() && !tab.isStartPage,
                count = organized.size,
                onClick = { sheet = BrowserSheet.MEDIA },
                modifier = Modifier.matchParentSize(),
            )
        }
    }

    BrowserSheets(
        sheet = sheet,
        state = state,
        onDismiss = { sheet = BrowserSheet.NONE },
        viewModel = viewModel,
        onSave = onSave,
        onSaveAll = onSaveAll,
        onPlay = { media, variant ->
            sheet = BrowserSheet.NONE
            onPlay(media, variant)
        },
    )
}

/** Kept outside any Row/Column scope so the plain AnimatedVisibility overload is used. */
@Composable
private fun DetectedMediaButton(visible: Boolean, count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // A small round button with the count on it. Drag it anywhere; it stays where you leave it.
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("browser_ui", android.content.Context.MODE_PRIVATE) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val sizePx = with(density) { 56.dp.toPx() }
        val marginPx = with(density) { 12.dp.toPx() }
        val maxX = (constraints.maxWidth - sizePx - marginPx).coerceAtLeast(marginPx)
        val maxY = (constraints.maxHeight - sizePx - marginPx).coerceAtLeast(marginPx)
        // Saved as fractions of the space, so it lands in the same place after rotating.
        var fx by remember { mutableStateOf(prefs.getFloat("media_x", 1f)) }
        var fy by remember { mutableStateOf(prefs.getFloat("media_y", 1f)) }
        val x = marginPx + (maxX - marginPx) * fx
        val y = marginPx + (maxY - marginPx) * fy
        AnimatedVisibility(
            visible = visible,
            enter = scaleIn() + fadeIn(),
            exit = scaleOut() + fadeOut(),
            modifier = Modifier.offset { androidx.compose.ui.unit.IntOffset(x.toInt(), y.toInt()) },
        ) {
            // Outer box is a little bigger than the circle so the count badge can sit on its edge uncut.
            Box(
                Modifier
                    .size(56.dp)
                    .pointerInput(maxX, maxY) {
                        detectDragGestures(
                            onDragEnd = { prefs.edit().putFloat("media_x", fx).putFloat("media_y", fy).apply() },
                        ) { change, drag ->
                            change.consume()
                            val span = (maxX - marginPx).coerceAtLeast(1f)
                            val spanY = (maxY - marginPx).coerceAtLeast(1f)
                            fx = (fx + drag.x / span).coerceIn(0f, 1f)
                            fy = (fy + drag.y / spanY).coerceIn(0f, 1f)
                        }
                    },
            ) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .size(48.dp)
                        .shadow(6.dp, CircleShape)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .clickable(onClickLabel = "Show media found on this page", onClick = onClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = if (count == 1) "1 media found" else "$count media found",
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(22.dp)
                        .shadow(2.dp, CircleShape)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (count > 99) "99+" else count.toString(),
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = if (count > 9) 9.sp else 11.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        style = androidx.compose.ui.text.TextStyle(
                            lineHeight = 11.sp,
                            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun AddressBar(
    url: String,
    isLoading: Boolean,
    onSubmit: (String) -> Unit,
    onReload: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(TextFieldValue(AddressBarResolver.display(url))) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(url, focused) {
        if (!focused) value = TextFieldValue(AddressBarResolver.display(url))
    }

    val leading = when {
        focused || url.isBlank() -> Icons.Rounded.Search
        url.startsWith("https://") -> Icons.Rounded.Lock
        else -> Icons.Rounded.Public
    }

    TextField(
        value = value,
        onValueChange = { value = it },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = {
            Text(
                "Search or enter address",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        leadingIcon = {
            Icon(leading, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        },
        trailingIcon = {
            when {
                focused && value.text.isNotEmpty() -> IconButton(onClick = { value = TextFieldValue("") }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Clear")
                }
                !focused && url.isNotBlank() -> IconButton(onClick = if (isLoading) onStop else onReload) {
                    Icon(
                        if (isLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                        contentDescription = if (isLoading) "Stop" else "Reload",
                    )
                }
            }
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Go,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(onGo = {
            onSubmit(value.text)
            focusManager.clearFocus()
            keyboard?.hide()
        }),
        shape = RoundedCornerShape(50),
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            cursorColor = MaterialTheme.colorScheme.primary,
        ),
        modifier = modifier
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = RoundedCornerShape(50),
            )
            .onFocusChanged { s ->
            if (s.isFocused && !focused) value = TextFieldValue(url, TextRange(0, url.length))
            focused = s.isFocused
        },
    )
}

@Composable
private fun TabCountButton(count: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Box(
            Modifier
                .size(22.dp)
                .border(1.6.dp, MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (count > 99) "99+" else count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun BrowserMenu(
    tab: BrowserTab,
    isBookmarked: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onNewTab: () -> Unit,
    onHome: () -> Unit,
    onToggleBookmark: () -> Unit,
    onBookmarks: () -> Unit,
    onHistory: () -> Unit,
    onScan: () -> Unit,
    onSettings: () -> Unit,
    blockedCount: () -> Int = { 0 },
    adsBlockingOn: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "Menu") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Row(Modifier.padding(horizontal = 8.dp)) {
                IconButton(onClick = { open = false; onBack() }, enabled = tab.canGoBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                IconButton(onClick = { open = false; onForward() }, enabled = tab.canGoForward) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Forward")
                }
                IconButton(onClick = { open = false; onToggleBookmark() }, enabled = tab.url.isNotBlank()) {
                    Icon(
                        if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        contentDescription = if (isBookmarked) "Remove bookmark" else "Add bookmark",
                    )
                }
                IconButton(onClick = { open = false; onHome() }) {
                    Icon(Icons.Rounded.Home, contentDescription = "Start page")
                }
            }
            HorizontalDivider()
            MenuItem("New tab", Icons.Rounded.Add) { open = false; onNewTab() }
            MenuItem("Scan page for media", Icons.Rounded.TravelExplore, enabled = tab.url.isNotBlank()) {
                open = false; onScan()
            }
            MenuItem("Bookmarks", Icons.Rounded.Bookmark) { open = false; onBookmarks() }
            MenuItem("History", Icons.Rounded.History) { open = false; onHistory() }
            MenuItem("Settings", Icons.Rounded.Settings) { open = false; onSettings() }
            if (adsBlockingOn && tab.url.isNotBlank()) {
                val n = remember(open) { blockedCount() }
                HorizontalDivider()
                Text(
                    if (n == 0) "No ads blocked on this page" else if (n == 1) "1 ad or pop-up blocked on this page" else "$n ads and pop-ups blocked on this page",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun MenuItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        enabled = enabled,
        onClick = onClick,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartPage(
    bookmarks: List<BookmarkEntity>,
    onOpen: (String) -> Unit,
    onOpenCopied: (String) -> Unit,
    onSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var otherAppsAllowed by remember { mutableStateOf(OtherAppsMedia.isAllowed(context)) }
    LifecycleResumeEffect(Unit) {
        otherAppsAllowed = OtherAppsMedia.isAllowed(context)
        onPauseOrDispose { }
    }
    val elsewhere by remember(otherAppsAllowed) { OtherAppsMedia.observe(context) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    var explainOtherApps by remember { mutableStateOf(false) }
    val clipboard = remember { context.getSystemService(ClipboardManager::class.java) }
    var hasCopiedText by remember { mutableStateOf(false) }
    // Only the clip's description is checked here, which doesn't read its contents.
    // The text itself is read only when the user taps the chip.
    LifecycleResumeEffect(clipboard) {
        hasCopiedText = clipboard?.primaryClipDescription?.let {
            it.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) || it.hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST)
        } == true
        onPauseOrDispose { }
    }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        GlowIcon(Icons.Rounded.PlayCircle, size = 80)
        Spacer(Modifier.height(16.dp))
        Text("Universal Media", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Browse, find and keep the media you care about.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (hasCopiedText) {
            Spacer(Modifier.height(16.dp))
            AssistChip(
                onClick = {
                    val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)?.coerceToText(context)?.toString()
                    val url = SharedTextParser.firstUrl(text)
                    if (url != null) onOpenCopied(url)
                    else Toast.makeText(context, "No link found in what you copied", Toast.LENGTH_SHORT).show()
                },
                label = { Text("Open copied link") },
                leadingIcon = { Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
        }

        if (otherAppsAllowed && elsewhere.isNotEmpty()) {
            SectionHeader("Playing in other apps", Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                elsewhere.forEach { item ->
                    val subtitle = listOfNotNull(item.appName, item.artist).joinToString(" · ")
                    FeatureCard(
                        Icons.Rounded.PlayCircle,
                        item.title,
                        if (item.webUrl != null) "$subtitle · tap to find the video" else "$subtitle · tap to search the web for it",
                        onClick = {
                            val link = item.webUrl
                            if (link != null) onOpenCopied(link)
                            else onSearch(listOfNotNull(item.title, item.artist).joinToString(" "))
                        },
                    )
                }
                Text(
                    "Android shares only the title with other apps, not the video itself. Open the page that has it and the media button will show what can be saved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (bookmarks.isNotEmpty()) {
            SectionHeader("Bookmarks", Modifier.fillMaxWidth())
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                bookmarks.take(12).forEach { b ->
                    AssistChip(onClick = { onOpen(b.url) }, label = { Text(b.title, maxLines = 1) })
                }
            }
        }

        SectionHeader("How it works", Modifier.fillMaxWidth())
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FeatureCard(
                Icons.Rounded.TravelExplore,
                "Automatic detection",
                "Videos and audio on the pages you visit appear behind the media button.",
            )
            FeatureCard(
                Icons.Rounded.Share,
                "Share from any app",
                "In another app, tap Share → Universal Media to open and analyse a link here.",
                tint = MaterialTheme.colorScheme.secondary,
            )
            if (!otherAppsAllowed) {
                FeatureCard(
                    Icons.Rounded.PlayCircle,
                    "See what other apps are playing",
                    "Optional. Shows the title playing in other apps here, so you can find it in one tap.",
                    onClick = { explainOtherApps = true },
                )
            }
            FeatureCard(
                Icons.Rounded.Shield,
                "Private by design",
                "No accounts, ads or analytics. History and files stay on this phone.",
                tint = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
    if (explainOtherApps) {
        OtherAppsDialog(onAllow = { OtherAppsMedia.openSettings(context) }, onDismiss = { explainOtherApps = false })
    }
}

@Composable
private fun OtherAppsDialog(onAllow: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("See what other apps are playing") },
        text = {
            Text(
                "Android calls this permission \"Notification access\". Universal Media uses it only to read the title of what " +
                    "other apps are playing, so it can offer to find it. It doesn't read, keep or send your notifications. " +
                    "You can turn it off at any time in the same place.",
            )
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { onDismiss(); onAllow() }) { Text("Open settings") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}

/** Shows a page's fullscreen video above the whole app. Place at the root of the UI. */
@Composable
fun FullscreenVideoHost(pool: WebViewPool) {
    val fullscreen = pool.fullscreen ?: return
    val activity = LocalContext.current.findActivity()

    DisposableEffect(fullscreen) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    BackHandler { pool.exitFullscreen() }

    key(fullscreen) {
        AndroidView(
            factory = { ctx ->
                FrameLayout(ctx).apply {
                    setBackgroundColor(AndroidColor.BLACK)
                    (fullscreen.view.parent as? ViewGroup)?.removeView(fullscreen.view)
                    addView(
                        fullscreen.view,
                        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                    )
                }
            },
            modifier = Modifier.fillMaxSize().background(Color.Black),
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
