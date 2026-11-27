package cord.kasane.music.connect

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.CoroutineScope

private const val SERVICE_TYPE = "_kasane._tcp."
private const val LOSS_GRACE_MS = 3_000L
private const val MULTICAST_LOCK_TAG = "kasane_connect_nsd"

/**
 * mDNS register + browse via Android NSD. Resolves are serialized. Holds a multicast lock
 * while browsing (mDNS packets are otherwise suppressed when the device idles) and debounces
 * loss events: `onServiceLost` fires on mere record churn, so a loss is only reported once the
 * name stays unresolved for [LOSS_GRACE_MS].
 */
class NsdDiscovery(
    context: Context,
    private val listener: DiscoveredListener,
    private val scope: CoroutineScope,
    private val lossGraceMs: Long = LOSS_GRACE_MS,
) : ServiceDiscovery {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var resolving = false
    private val pending = ArrayDeque<NsdServiceInfo>()
    private val registry = NsdRegistry()
    private val debouncer = LossDebouncer(scope, lossGraceMs) { name -> fireLoss(name) }
    private var lastRegister: Triple<String, Int, Map<String, String>>? = null
    override var lost: ((id: String?, host: String?, port: Int) -> Unit)? = null

    /** Advertise our Connect server. */
    override fun register(name: String, port: Int, txt: Map<String, String>) {
        lastRegister = Triple(name, port, txt)
        stopRegister()
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = SERVICE_TYPE
            this.port = port
            txt.forEach { (k, v) -> setAttribute(k, v) }
        }
        val reg = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(service: NsdServiceInfo?, error: Int) {}
            override fun onUnregistrationFailed(service: NsdServiceInfo?, error: Int) {}
            override fun onServiceRegistered(service: NsdServiceInfo?) {}
            override fun onServiceUnregistered(service: NsdServiceInfo?) {}
        }
        registration = reg
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, reg)
    }

    override fun stopRegister() {
        registration?.let { runCatching { nsd.unregisterService(it) } }
        registration = null
    }

    /** Re-announce + re-browse after a network change. */
    override fun restart() {
        lastRegister?.let { (name, port, txt) -> register(name, port, txt) }
        discover()
    }

    override fun discover() {
        stopDiscovery()
        acquireMulticastLock()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String?) {}
            override fun onDiscoveryStopped(type: String?) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                debouncer.found(service.serviceName)
                enqueueResolve(service)
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                debouncer.lost(service.serviceName)
            }
            override fun onStartDiscoveryFailed(type: String?, error: Int) {}
            override fun onStopDiscoveryFailed(type: String?, error: Int) {}
        }
        discovery = listener
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    override fun stopDiscovery() {
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
        pending.clear()
        resolving = false
        debouncer.clear()
        releaseMulticastLock()
    }

    private fun acquireMulticastLock() {
        if (multicastLock == null) {
            multicastLock = wifi.createMulticastLock(MULTICAST_LOCK_TAG).apply {
                setReferenceCounted(true)
                acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching { multicastLock?.release() }
        multicastLock = null
    }

    private fun fireLoss(name: String) {
        // Lost events carry only the service name (no TXT, no address): map it back to what it
        // resolved to, otherwise the record stays listed as available for ever. Skip it when the
        // same device re-announced under a different name during the grace window.
        val known = registry.unresolved(name) ?: return
        if (!registry.idStillKnown(known.id)) lost?.invoke(known.id, known.host, known.port)
    }

    private fun enqueueResolve(service: NsdServiceInfo) {
        synchronized(pending) {
            pending.addLast(service)
            if (resolving) return
            resolving = true
        }
        drainResolves()
    }

    private fun drainResolves() {
        val next = synchronized(pending) {
            val service = pending.removeFirstOrNull()
            if (service == null) resolving = false
            service
        } ?: return
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(service: NsdServiceInfo?, error: Int) {
                drainResolves()
            }
            override fun onServiceResolved(service: NsdServiceInfo) {
                val txt = service.attributes
                val host = service.host?.hostAddress ?: return drainResolves()
                val id = txt["id"]?.decode()
                if (id != null) registry.resolved(service.serviceName, id, host, service.port)
                listener.onService(
                    id,
                    // The display name travels in TXT; the instance name carries an id suffix to stay unique.
                    txt["name"]?.decode()?.takeIf { it.isNotBlank() } ?: service.serviceName,
                    txt["platform"]?.decode(),
                    host,
                    service.port,
                )
                drainResolves()
            }
        })
    }
}

private fun ByteArray.decode(): String = String(this, Charsets.UTF_8)
