package tech.zakomi.zakdroid.remote.android

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Devices paired before, for both roles. Shown, and removable, in Settings → Remote Control. */
@Singleton
class RemoteDevices @Inject constructor(@ApplicationContext context: Context) {
    /** Runners this device (as Developer) may reconnect to without a new QR code. */
    val runners = PrefsTrustStore(context, "remote_trusted_runners")
    /** Developers this device (as Runner) lets in without a new QR code. */
    val coders = PrefsTrustStore(context, "remote_trusted_coders")
}
