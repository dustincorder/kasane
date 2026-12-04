package cord.kasane.music.connect

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Date
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.launch

// v1 keys only allowed SHA-256 digests; Conscrypt signs the TLS handshake with
// NONEwithECDSA over a precomputed hash, so they could never complete TLS.
private const val KEY_ALIAS = "kasane_connect_identity_v2"
private const val PREFS = "kasane_connect_profile"

private class PrefsProfileStore(context: Context) : DeviceProfileStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    override fun load(): Pair<String, String>? {
        val id = prefs.getString("device_id", null) ?: return null
        val name = prefs.getString("device_name", null) ?: return null
        return id to name
    }
    override fun save(deviceId: String, name: String) {
        prefs.edit().putString("device_id", deviceId).putString("device_name", name).apply()
    }
}

object AndroidConnect {
    /** EC P-256 key in AndroidKeyStore; the keystore self-signs the cert. */
    private fun keyMaterial(): Pair<java.security.PrivateKey, X509Certificate> {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getEntry(KEY_ALIAS, null)
        if (existing is KeyStore.PrivateKeyEntry) {
            return existing.privateKey to (existing.certificate as X509Certificate)
        }
        val now = System.currentTimeMillis()
        val spec = KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
            .setCertificateSubject(X500Principal("CN=Kasane Connect"))
            .setCertificateSerialNumber(BigInteger.ONE)
            .setCertificateNotBefore(Date(now))
            .setCertificateNotAfter(Date(now + 20L * 365 * 24 * 3600 * 1000))
            .build()
        KeyPairGenerator.getInstance("EC", "AndroidKeyStore")
            .apply { initialize(spec) }
            .generateKeyPair()
        val entry = store.getEntry(KEY_ALIAS, null) as KeyStore.PrivateKeyEntry
        return entry.privateKey to (entry.certificate as X509Certificate)
    }

    fun deviceName(context: Context): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: Build.MODEL

    /** Form factor as announced to peers: a tablet is not a phone (docs/connect/protocol.md §hello). */
    fun isTablet(context: Context): Boolean =
        context.resources.configuration.smallestScreenWidthDp >= 600

    fun connectPlatform(context: Context): String = if (isTablet(context)) "tablet" else "android"

    fun createIdentity(context: Context): ConnectIdentity =
        ConnectIdentities.load(PrefsProfileStore(context), deviceName(context)) { keyMaterial() }

    /** Builds the manager, server and mDNS registration/discovery for this device. */
    fun createService(
        context: Context,
        playback: cord.kasane.music.playback.PlaybackManager,
        appVersion: String,
        scope: kotlinx.coroutines.CoroutineScope,
    ): ConnectService {
        val identity = createIdentity(context)
        val app = context.applicationContext as? cord.kasane.music.KasaneApplication
        val adapter = AndroidPlayerAdapter(context.applicationContext, playback,
            prefetch = { id -> runCatching { app?.ytProvider?.hlsResolver?.prefetch(id) } })
        val config = ConnectConfig(
            identity = identity,
            adapter = adapter,
            trustFile = java.io.File(context.noBackupFilesDir, "connect/trusted.json"),
            appVersion = appVersion,
            platform = connectPlatform(context),
            scope = scope,
        )
        ConnectLog.warn = { tag, t -> android.util.Log.w("KasaneConnect", tag, t) }
        val manager = ConnectManager(config)
        return ConnectService(applicationContext = context.applicationContext, manager = manager,
            identity = identity, scope = scope)
    }
}

/**
 * Owns the ConnectManager, mDNS advertisement/discovery and the foreground service that keeps
 * the peer alive while the app is backgrounded. A default-network callback restarts mDNS on
 * network changes: Android silently drops the browse and the registered record across Wi-Fi
 * flaps, which leaves the device invisible and its sessions dead until the app is restarted.
 */
class ConnectService(
    private val applicationContext: Context,
    val manager: ConnectManager,
    identity: ConnectIdentity,
    private val scope: kotlinx.coroutines.CoroutineScope,
    discovery: ServiceDiscovery? = null,
) {
    private val discovery: ServiceDiscovery = discovery ?: NsdDiscovery(
        applicationContext,
        { id, name, platform, host, port -> manager.onServiceDiscovered(id, name, platform, host, port) },
        scope,
    )

    init {
        this.discovery.lost = { id, host, port -> manager.onServiceLost(id, host, port) }
    }

    private val connectivity =
        applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var rediscoveryJob: kotlinx.coroutines.Job? = null
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = scheduleRediscovery()
        // Interface/address reassignment on the same network: the mDNS record and browse are stale.
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
            scheduleRediscovery()
    }

    private val name = identity.deviceName
    private val txt = mapOf(
        "id" to identity.deviceId,
        "name" to identity.deviceName,
        "platform" to AndroidConnect.connectPlatform(applicationContext),
        "proto" to "1",
        "fp" to identity.fingerprintHex.take(16),
    )

    fun start() {
        manager.start()
        startForegroundService()
        discovery.register(name, manager.port, txt)
        discovery.discover()
        connectivity.registerDefaultNetworkCallback(networkCallback)
    }

    fun stop() {
        rediscoveryJob?.cancel()
        runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        discovery.stopDiscovery()
        discovery.stopRegister()
        manager.stop()
        stopForegroundService()
    }

    /** Network flap coalescing: several callbacks arrive for one real change. */
    private fun scheduleRediscovery() {
        rediscoveryJob?.cancel()
        rediscoveryJob = scope.launch {
            kotlinx.coroutines.delay(REDISCOVERY_DEBOUNCE_MS)
            runCatching { discovery.restart() }
        }
    }

    // A foreground service exempts the process from doze/app-standby network suspension;
    // without it the Connect peer vanishes whenever the UI is backgrounded long enough.
    private fun startForegroundService() = runCatching {
        androidx.core.content.ContextCompat.startForegroundService(applicationContext,
            Intent(applicationContext, ConnectForegroundService::class.java))
    }

    private fun stopForegroundService() = runCatching {
        applicationContext.stopService(Intent(applicationContext, ConnectForegroundService::class.java))
    }

    private companion object {
        const val REDISCOVERY_DEBOUNCE_MS = 1_000L
    }
}
