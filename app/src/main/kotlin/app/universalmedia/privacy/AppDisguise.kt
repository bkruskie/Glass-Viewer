package app.universalmedia.privacy

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.universalmedia.MainActivity
import app.universalmedia.R
import app.universalmedia.feature.settings.DisguiseOption

/**
 * The app's icon and name on the home screen and in the app drawer. Each choice is an
 * <activity-alias> in the manifest; exactly one is enabled at a time.
 */
object AppDisguise {
    val options = listOf(
        DisguiseOption("Default", "Universal Media", R.drawable.ic_launcher_foreground, 0xFF1E2A44),
        DisguiseOption("Calculator", "Calculator", R.drawable.ic_disguise_calculator, 0xFF546E7A),
        DisguiseOption("Notes", "Notes", R.drawable.ic_disguise_notes, 0xFFFFEE58),
        DisguiseOption("Weather", "Weather", R.drawable.ic_disguise_weather, 0xFF42A5F5),
        DisguiseOption("Clock", "Clock", R.drawable.ic_disguise_clock, 0xFF26A69A),
        DisguiseOption("Blank", "Glass (see-through look, no name)", R.drawable.ic_disguise_blank, 0x40B0C4DE),
    )

    private fun component(context: Context, id: String) = ComponentName(context.packageName, "app.universalmedia.disguise.$id")

    fun current(context: Context): String {
        val pm = context.packageManager
        return options.firstOrNull { o ->
            when (pm.getComponentEnabledSetting(component(context, o.id))) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> o.id == "Default"
                else -> false
            }
        }?.id ?: "Default"
    }

    /** The name to show in Recent apps for the current choice. */
    fun label(context: Context): String = when (current(context)) {
        "Default" -> context.getString(R.string.app_name)
        "Blank" -> context.getString(R.string.disguise_blank)
        else -> options.first { it.id == current(context) }.label
    }

    fun apply(context: Context, id: String) {
        val pm = context.packageManager
        // Enable the new one first so the app always has a launcher entry.
        pm.setComponentEnabledSetting(component(context, id), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        options.filter { it.id != id }.forEach {
            pm.setComponentEnabledSetting(component(context, it.id), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }

    /**
     * Asks the home screen to add a shortcut with the user's own picture and name (blank name allowed).
     * Returns false when the home screen doesn't allow apps to add shortcuts.
     */
    fun pinShortcut(context: Context, picture: Uri?, name: String): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val icon = picture?.let { loadSquare(context, it) }?.let { IconCompat.createWithBitmap(it) }
            ?: IconCompat.createWithResource(context, R.drawable.ic_disguise_blank)
        val shortcut = ShortcutInfoCompat.Builder(context, "custom-" + System.currentTimeMillis())
            .setShortLabel(name.ifBlank { context.getString(R.string.disguise_blank) })
            .setIcon(icon)
            .setIntent(Intent(Intent.ACTION_MAIN).setClass(context, MainActivity::class.java))
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }

    /** A nameless shortcut whose icon is [fullBleed] (a piece of the wallpaper), drawn edge to edge. */
    fun pinWallpaperShortcut(context: Context, fullBleed: Bitmap): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val shortcut = ShortcutInfoCompat.Builder(context, "blend-" + System.currentTimeMillis())
            .setShortLabel(context.getString(R.string.disguise_blank))
            .setIcon(IconCompat.createWithAdaptiveBitmap(fullBleed))
            .setIntent(Intent(Intent.ACTION_MAIN).setClass(context, MainActivity::class.java))
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }

    private fun loadSquare(context: Context, uri: Uri): Bitmap? = runCatching {
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, _, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            @Suppress("DEPRECATION") MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
        }
        val side = minOf(bitmap.width, bitmap.height)
        val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        Bitmap.createScaledBitmap(square, 256, 256, true)
    }.getOrNull()
}
