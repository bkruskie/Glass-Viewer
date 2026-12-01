package app.universalmedia.feature.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** One app icon + name the user can switch to. */
data class DisguiseOption(val id: String, val label: String, @DrawableRes val icon: Int, val background: Long)

/** What the Privacy settings can do; supplied by the app. */
class PrivacyActions(
    val options: List<DisguiseOption>,
    val current: () -> String,
    val setDisguise: (String) -> Unit,
    /** Adds a home-screen shortcut with this picture (null = none) and name; false if the home screen refuses. */
    val pinShortcut: (Uri?, String) -> Boolean,
    /** Adds a home-screen shortcut whose icon is this full-bleed picture (cut from the wallpaper), with no name. */
    val pinWallpaperShortcut: (android.graphics.Bitmap) -> Boolean,
    /** Moves visible files into the app; returns a summary and, if needed, Android's delete confirmation. */
    val movePrivate: suspend () -> Pair<String, android.content.IntentSender?>,
)

@Composable
internal fun PrivacySection(
    privateStorage: Boolean,
    onPrivateStorage: (Boolean) -> Unit,
    actions: PrivacyActions,
    switchRow: @Composable (String, String, Boolean, (Boolean) -> Unit) -> Unit,
    clickRow: @Composable (String, String, () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var moving by remember { mutableStateOf(false) }
    val confirmDelete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        Toast.makeText(
            context,
            if (r.resultCode == android.app.Activity.RESULT_OK) "Done. They no longer show in Gallery." else "The visible copies were kept; the private ones are in the app.",
            Toast.LENGTH_LONG,
        ).show()
    }
    var current by remember { mutableStateOf(actions.current()) }
    var confirm by remember { mutableStateOf<DisguiseOption?>(null) }
    var picture by remember { mutableStateOf<Uri?>(null) }
    var naming by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        picture = uri
        naming = true
    }
    var explainBlend by remember { mutableStateOf(false) }
    var shot by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val shotPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            shot = loadScreenshot(context, uri)
            if (shot == null) Toast.makeText(context, "Couldn't open that picture", Toast.LENGTH_SHORT).show()
        }
    }

    switchRow(
        "Keep downloads private",
        "Saved inside the app: not in Gallery, file managers or other apps. They're deleted if you uninstall the app, so copy out anything you want to keep first.",
        privateStorage,
        onPrivateStorage,
    )
    clickRow(
        if (moving) "Moving…" else "Move saved videos into the app",
        "Hides videos already in your library from Gallery, including ones you added from elsewhere. Android may ask once to let the app delete the visible copies.",
    ) {
        if (moving) return@clickRow
        moving = true
        scope.launch {
            val (summary, ask) = actions.movePrivate()
            moving = false
            Toast.makeText(context, summary, Toast.LENGTH_LONG).show()
            ask?.let { confirmDelete.launch(androidx.activity.result.IntentSenderRequest.Builder(it).build()) }
        }
    }

    Text(
        "App icon and name",
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
    )
    Text(
        "How the app appears on the home screen, in the app drawer and in Recent apps.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp),
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        actions.options.forEach { o ->
            val selected = o.id == current
            Column(
                Modifier.width(76.dp).clip(RoundedCornerShape(12.dp)).clickable { if (!selected) confirm = o }.padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (o.background == 0L) MaterialTheme.colorScheme.surfaceContainerHigh else Color(o.background))
                        .border(
                            BorderStroke(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                            RoundedCornerShape(16.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(painterResource(o.icon), contentDescription = null, modifier = Modifier.size(56.dp))
                }
                Text(
                    if (o.id == "Blank") "Glass" else o.label,
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
    clickRow(
        "Blend into your wallpaper (best for hiding)",
        "A nameless shortcut that shows the bit of wallpaper behind it, so it practically disappears. Pair with Glass above.",
    ) { explainBlend = true }
    clickRow(
        "Home-screen shortcut with your own picture",
        "Pick any photo and name (or no name). Pair it with Glass above so only your shortcut stands out.",
    ) {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    confirm?.let { o ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (o.id == "Blank") "Make the app glass?" else "Show the app as “${o.label}”?") },
            text = {
                Text(
                    (
                        if (o.id == "Blank") "The app gets a frosted-glass icon and no name. "
                        else "The app's icon and name change to ${o.label}. "
                        ) +
                        "Your current home-screen icon will be removed; add the new one from the app drawer. " +
                        "Some phones show see-through icons darker than intended. For a near-perfect match, use Blend into your wallpaper below. Change it back here any time.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    actions.setDisguise(o.id)
                    current = o.id
                    confirm = null
                }) { Text("Change") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }

    if (explainBlend) {
        AlertDialog(
            onDismissRequest = { explainBlend = false },
            title = { Text("Blend into your wallpaper") },
            text = {
                Text(
                    "1. Go to the home-screen page where you want the hidden icon, with an empty spot for it.\n" +
                        "2. Take a screenshot (power + volume down).\n" +
                        "3. Come back here, tap Pick screenshot, and put the square over that empty spot.\n\n" +
                        "Then drop the new shortcut on exactly that spot. If you change your wallpaper, make a new one.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    explainBlend = false
                    shotPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text("Pick screenshot") }
            },
            dismissButton = { TextButton(onClick = { explainBlend = false }) { Text("Cancel") } },
        )
    }
    shot?.let { bitmap ->
        WallpaperBlendDialog(
            shot = bitmap,
            onDone = { icon ->
                shot = null
                val ok = actions.pinWallpaperShortcut(icon)
                Toast.makeText(
                    context,
                    if (ok) "Confirm on the home screen, then drag it onto the spot you chose" else "This home screen doesn't let apps add shortcuts",
                    Toast.LENGTH_LONG,
                ).show()
            },
            onDismiss = { shot = null },
        )
    }

    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Shortcut name") },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(25) },
                        singleLine = true,
                        placeholder = { Text("Leave empty for no name") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (picture == null) {
                        Text("No picture picked: the shortcut will be see-through.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    naming = false
                    val ok = actions.pinShortcut(picture, name.trim())
                    Toast.makeText(
                        context,
                        if (ok) "Confirm on the home screen to add it" else "This home screen doesn't let apps add shortcuts",
                        Toast.LENGTH_LONG,
                    ).show()
                }) { Text("Add to home screen") }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
}
