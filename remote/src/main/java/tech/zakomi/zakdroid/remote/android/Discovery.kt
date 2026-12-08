package tech.zakomi.zakdroid.remote.android

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.util.concurrent.Executor

/** A Runner found on the local network. Discovery is only a convenience: pairing still needs the QR code or code. */
data class FoundRunner(val name: String, val host: String, val port: Int, val fingerprintHex: String)

/**
 * mDNS service discovery (`_zakdroid._tcp`). The Runner advertises while its screen is in the
 * foreground; the Developer searches while its Connect screen is open, holding a multicast lock
 * only for that time. Networks that isolate clients (common on university Wi-Fi) block it.
 */
class Discovery(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { main.post(it) }

    private var registration: NsdManager.RegistrationListener? = null
    private var browsing: NsdManager.DiscoveryListener? = null
    private var lock: WifiManager.MulticastLock? = null
    private val resolving = mutableListOf<Any>()

    private val _found = MutableStateFlow<List<FoundRunner>>(emptyList())
    val found: StateFlow<List<FoundRunner>> = _found.asStateFlow()

    fun advertise(name: String, port: Int, fingerprintHex: String) {
        stopAdvertising()
        val info = NsdServiceInfo().apply {
            serviceName = name.take(MAX_NAME).ifBlank { "zakdroid-code" }
            serviceType = SERVICE_TYPE
            this.port = port
            setAttribute("fp", fingerprintHex)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registration = listener
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stopAdvertising() {
        registration?.let { runCatching { nsd.unregisterService(it) } }
        registration = null
    }

    fun startSearching() {
        if (browsing != null) return
        _found.value = emptyList()
        lock = wifi?.createMulticastLock("zakdroid-remote")?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) = resolve(serviceInfo)
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                main.post { _found.value = _found.value.filterNot { it.name == serviceInfo.serviceName } }
            }
        }
        browsing = listener
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stopSearching() {
        browsing?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        browsing = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolving.forEach { runCatching { nsd.unregisterServiceInfoCallback(it as NsdManager.ServiceInfoCallback) } }
        }
        resolving.clear()
        lock?.let { runCatching { it.release() } }
        lock = null
    }

    private fun resolve(info: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolveModern(info)
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val host = (serviceInfo.host as? Inet4Address)?.hostAddress ?: return
                        add(serviceInfo, host)
                    }
                })
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun resolveModern(info: NsdServiceInfo) {
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
            override fun onServiceLost() = Unit
            override fun onServiceInfoCallbackUnregistered() = Unit
            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                val host = serviceInfo.hostAddresses.filterIsInstance<Inet4Address>().firstOrNull()?.hostAddress ?: return
                add(serviceInfo, host)
            }
        }
        resolving += callback
        runCatching { nsd.registerServiceInfoCallback(info, mainExecutor, callback) }
    }

    private fun add(info: NsdServiceInfo, host: String) {
        val fingerprint = info.attributes["fp"]?.toString(Charsets.US_ASCII).orEmpty()
        val runner = FoundRunner(info.serviceName, host, info.port, fingerprint)
        main.post { _found.value = (_found.value.filterNot { it.name == runner.name } + runner).sortedBy { it.name } }
    }

    private companion object {
        const val SERVICE_TYPE = "_zakdroid._tcp"
        const val MAX_NAME = 63
    }
}
