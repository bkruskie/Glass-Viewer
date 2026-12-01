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
    /** Moves already-saved public files into the app; returns a one-line summary. */
    val movePrivate: suspend () -> String,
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
    var current by remember { mutableStateOf(actions.current()) }
    var confirm by remember { mutableStateOf<DisguiseOption?>(null) }
    var picture by remember { mutableStateOf<Uri?>(null) }
    var naming by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        picture = uri
        naming = true
    }

    switchRow(
        "Keep downloads private",
        "Saved inside the app: not in Gallery, file managers or other apps. They're deleted if you uninstall the app, so copy out anything you want to keep first.",
        privateStorage,
        onPrivateStorage,
    )
    clickRow(
        if (moving) "Moving…" else "Move saved videos into the app",
        "Hides videos you saved before from Gallery. Files you added from elsewhere stay where they are.",
    ) {
        if (moving) return@clickRow
        moving = true
        scope.launch {
            val summary = actions.movePrivate()
            moving = false
            Toast.makeText(context, summary, Toast.LENGTH_LONG).show()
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
                    if (o.id == "Blank") "Invisible" else o.label,
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
    clickRow(
        "Home-screen shortcut with your own picture",
        "Pick any photo and name (or no name). Pair it with Invisible above so only your shortcut shows.",
    ) {
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    confirm?.let { o ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (o.id == "Blank") "Make the app invisible?" else "Show the app as “${o.label}”?") },
            text = {
                Text(
                    (
                        if (o.id == "Blank") "The app gets a see-through icon and no name. "
                        else "The app's icon and name change to ${o.label}. "
                        ) +
                        "Your current home-screen icon will be removed; add the new one from the app drawer. " +
                        "Some phones draw a faint outline around see-through icons. Change it back here any time.",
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
