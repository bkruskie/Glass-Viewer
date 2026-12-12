package app.universalmedia.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.universalmedia.core.datastore.PinHasher
import app.universalmedia.core.model.AppSettings

/**
 * Settings for the app lock. Hashing happens here before anything is stored, so a PIN is never
 * saved in readable form. The real and decoy PINs must differ, and the decoy opens the app with
 * an empty-looking library.
 */
@Composable
fun AppLockSection(
    settings: AppSettings,
    update: ((AppSettings) -> AppSettings) -> Unit,
    canBiometric: Boolean,
    switchRow: @Composable (String, String, Boolean, (Boolean) -> Unit) -> Unit,
    clickRow: @Composable (String, String, () -> Unit) -> Unit,
) {
    var setPinFor by remember { mutableStateOf<String?>(null) } // "real" | "decoy" | null
    val hasPin = settings.appLockPin != null

    switchRow(
        "App lock",
        if (hasPin) "A PIN or fingerprint is needed to open the app" else "Set a PIN to lock the app",
        settings.appLockEnabled && hasPin,
    ) { on ->
        if (on) {
            if (hasPin) update { it.copy(appLockEnabled = true) } else setPinFor = "real"
        } else {
            update { it.copy(appLockEnabled = false) }
        }
    }

    if (hasPin) {
        clickRow("Change PIN", "Set a new unlock PIN") { setPinFor = "real" }
        if (canBiometric) {
            switchRow(
                "Use device unlock",
                "Also unlock with your phone's fingerprint, face or PIN",
                settings.appLockBiometric,
            ) { v -> update { it.copy(appLockBiometric = v) } }
        }
        clickRow(
            "Decoy PIN",
            if (settings.decoyPin != null) "On — opens an empty-looking library" else "Optional second PIN that opens an empty-looking library",
        ) { setPinFor = "decoy" }
        switchRow(
            "Turn face-down to hide",
            "Lay the phone face-down to leave and re-lock the app",
            settings.faceDownHide,
        ) { v -> update { it.copy(faceDownHide = v) } }
    }

    switchRow(
        "Block screenshots and recordings",
        "Stops this app's own screens being captured or shared",
        settings.secureScreen,
    ) { v -> update { it.copy(secureScreen = v) } }

    val target = setPinFor
    if (target != null) {
        val isDecoy = target == "decoy"
        SetPinDialog(
            title = if (isDecoy) "Set decoy PIN" else if (hasPin) "Change PIN" else "Set PIN",
            allowRemove = isDecoy && settings.decoyPin != null,
            validate = { pin ->
                when {
                    pin.length < 4 -> "Use at least 4 digits"
                    isDecoy && PinHasher.verify(pin, settings.appLockPin) -> "Must differ from your unlock PIN"
                    !isDecoy && settings.decoyPin != null && PinHasher.verify(pin, settings.decoyPin) -> "Must differ from your decoy PIN"
                    else -> null
                }
            },
            onRemove = { update { it.copy(decoyPin = null) }; setPinFor = null },
            onConfirm = { pin ->
                val hash = PinHasher.hash(pin)
                if (isDecoy) update { it.copy(decoyPin = hash) }
                else update { it.copy(appLockPin = hash, appLockEnabled = true) }
                setPinFor = null
            },
            onDismiss = { setPinFor = null },
        )
    }
}

@Composable
private fun SetPinDialog(
    title: String,
    allowRemove: Boolean,
    validate: (String) -> String?,
    onRemove: () -> Unit,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter(Char::isDigit).take(12); error = null },
                    label = { Text("PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it.filter(Char::isDigit).take(12); error = null },
                    label = { Text("Confirm PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(error!!, color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val problem = validate(pin) ?: if (pin != confirm) "PINs don't match" else null
                if (problem != null) error = problem else onConfirm(pin)
            }) { Text("Save") }
        },
        dismissButton = {
            if (allowRemove) TextButton(onClick = onRemove) { Text("Remove") }
            else TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
