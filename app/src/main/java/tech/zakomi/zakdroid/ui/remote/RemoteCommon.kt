package tech.zakomi.zakdroid.ui.remote

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import tech.zakomi.zakdroid.R
import tech.zakomi.zakdroid.core.designsystem.WorkbenchTheme
import tech.zakomi.zakdroid.remote.net.CloseReason

/** The user-facing text for why a Remote Control connection ended. */
@Composable
fun closeReasonText(reason: CloseReason): String? = when (reason) {
    is CloseReason.VersionMismatch -> stringResource(R.string.remote_error_version, reason.localVersion, reason.remoteVersion)
    CloseReason.WrongCode -> stringResource(R.string.remote_error_wrong_code)
    CloseReason.Expired -> stringResource(R.string.remote_error_expired)
    CloseReason.Busy -> stringResource(R.string.remote_error_busy)
    CloseReason.NotTrusted -> stringResource(R.string.remote_error_not_trusted)
    CloseReason.Declined -> stringResource(R.string.remote_error_declined)
    CloseReason.Untrusted -> stringResource(R.string.remote_error_untrusted)
    CloseReason.NotFound -> stringResource(R.string.remote_error_not_found)
    CloseReason.ConnectionLost -> stringResource(R.string.remote_error_lost)
    CloseReason.Idle -> stringResource(R.string.remote_error_idle)
    CloseReason.PeerLeft -> stringResource(R.string.remote_error_left)
    CloseReason.Protocol -> stringResource(R.string.remote_error_protocol)
    CloseReason.Local -> null
}

@Composable
fun RemoteError(text: String, modifier: Modifier = Modifier) {
    val colors = WorkbenchTheme
    Text(
        text,
        color = colors.textPrimary,
        modifier = modifier
            .fillMaxWidth()
            .background(colors.error.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
            .padding(12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Manual pairing: the words both screens must show, and the two answers. */
@Composable
fun CompareWords(words: List<String>, onAnswer: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val colors = WorkbenchTheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.remote_compare_title), style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
        Text(
            words.joinToString("  "),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
            color = colors.accentText,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(stringResource(R.string.remote_compare_hint), color = colors.textSecondary, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onAnswer(true) }) { Text(stringResource(R.string.remote_words_match)) }
            OutlinedButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.remote_words_differ)) }
        }
    }
}

/** Android 17+ asks before an app may reach devices on the local network. */
private const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
private const val LOCAL_NETWORK_SDK = 37

@Composable
fun rememberLocalNetworkGranted(): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    fun granted() = Build.VERSION.SDK_INT < LOCAL_NETWORK_SDK ||
        ContextCompat.checkSelfPermission(context, LOCAL_NETWORK_PERMISSION) == PackageManager.PERMISSION_GRANTED
    var isGranted by remember { mutableStateOf(granted()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted = granted() }
    return isGranted to { launcher.launch(LOCAL_NETWORK_PERMISSION) }
}

@Composable
fun LocalNetworkCard(onAllow: () -> Unit, modifier: Modifier = Modifier) {
    val colors = WorkbenchTheme
    Column(
        modifier.fillMaxWidth().background(colors.sideBar, RoundedCornerShape(6.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.remote_local_network_title), color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.remote_local_network_hint), color = colors.textSecondary, fontSize = 13.sp)
        Button(onClick = onAllow) { Text(stringResource(R.string.remote_allow)) }
    }
}
