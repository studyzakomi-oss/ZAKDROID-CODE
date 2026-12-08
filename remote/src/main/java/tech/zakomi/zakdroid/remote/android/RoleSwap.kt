package tech.zakomi.zakdroid.remote.android

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hands a role swap from one side of the app to the other: the Developer ([RemoteCoder]) and
 * the Runner screen ([RunnerSession]) never exist at the same time on one device.
 */
@Singleton
class RoleSwap @Inject constructor() {
    private val _runnerMode = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)

    /** After a swap the app shows Runner mode (true) or the workbench as the Developer (false). */
    val runnerMode: SharedFlow<Boolean> = _runnerMode.asSharedFlow()

    /** Set while the old Developer starts listening as the Runner; receives the port. Main thread. */
    internal var onListening: ((port: Int) -> Unit)? = null

    /** Set when the Runner could not start listening: the swap is abandoned. */
    internal var onListenFailed: (() -> Unit)? = null

    internal fun switchTo(runner: Boolean) {
        _runnerMode.tryEmit(runner)
    }

    /** The Runner screen is listening on [port]; the waiting peer is told where to connect. */
    internal fun listening(port: Int) {
        onListenFailed = null
        onListening?.also { onListening = null }?.invoke(port)
    }

    internal fun listenFailed() {
        onListening = null
        onListenFailed?.also { onListenFailed = null }?.invoke()
    }
}

/** Where a swap is, on either device. */
sealed interface SwapState {
    data object None : SwapState
    /** This device asked; the other device has not answered yet. */
    data object Asking : SwapState
    /** The other device asks; this device must confirm or decline. */
    data object Incoming : SwapState
    /** The other device declined, or cannot become the Developer ([toolchainMissing]). */
    data class Refused(val toolchainMissing: Boolean) : SwapState
    /** This device would become the Developer but has no toolchain: offer to install it. */
    data object NeedsToolchain : SwapState
    /** Agreed: reconnecting in the new direction. */
    data object Switching : SwapState
}
