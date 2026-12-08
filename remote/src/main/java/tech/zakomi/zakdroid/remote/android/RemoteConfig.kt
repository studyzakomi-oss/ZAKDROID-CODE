package tech.zakomi.zakdroid.remote.android

import android.content.Context
import android.os.Build
import android.provider.Settings

/**
 * Provided by the app: its versionCode (both devices must run the same one) and whether
 * Remote Control is built in (BuildConfig.REMOTE_CONTROL).
 */
data class RemoteConfig(val appVersionCode: Int, val enabled: Boolean)

/** The name other devices see: the user's device name if set, else the model. */
object DeviceName {
    fun of(context: Context): String =
        runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Android" }
}
