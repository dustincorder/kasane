package cord.kasane.music.connect

import android.app.NotificationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

private class StubAdapter : ConnectPlayerAdapter {
    private val _changed = MutableStateFlow(0L)
    override val changed: StateFlow<Long> = _changed
    override suspend fun snapshot() = PlayerSnapshot()
    override suspend fun execute(action: String, args: JsonObject) {}
    override suspend fun handoff(request: Frame.Handoff) {}
    override fun capabilities() = emptyList<String>()
}

private class FakeDiscovery : ServiceDiscovery {
    override var lost: ((id: String?, host: String?, port: Int) -> Unit)? = null
    val calls = CopyOnWriteArrayList<String>()
    override fun register(name: String, port: Int, txt: Map<String, String>) { calls += "register" }
    override fun discover() { calls += "discover" }
    override fun restart() { calls += "restart" }
    override fun stopDiscovery() { calls += "stopDiscovery" }
    override fun stopRegister() { calls += "stopRegister" }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class ConnectStabilityTest {

    private val ioScope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var service: ConnectService? = null

    @After
    fun tearDown() {
        runCatching { service?.stop() }
        ioScope.cancel()
    }

    private fun fixture(name: String): ConnectIdentity =
        ConnectIdentities.fromPkcs12(
            requireNotNull(javaClass.getResource("/connect/$name")).readBytes(),
            "kasane".toCharArray(),
            UUID.randomUUID().toString(),
            name,
        )

    private fun newService(discovery: FakeDiscovery, scope: CoroutineScope): ConnectService {
        val identity = fixture("test-identity.p12")
        val manager = ConnectManager(
            ConnectConfig(
                identity = identity,
                adapter = StubAdapter(),
                trustFile = java.io.File.createTempFile("trust", ".json")
                    .apply { delete() }, // TrustStore creates the file lazily.
                appVersion = "test",
                platform = "android",
                scope = ioScope,
                listenPort = 0,
            )
        )
        return ConnectService(RuntimeEnvironment.getApplication(), manager, identity, scope, discovery)
            .also { service = it }
    }

    @Test
    fun `start registers discovery and raises the foreground service`() {
        val discovery = FakeDiscovery()
        val svc = newService(discovery, ioScope)
        svc.start()
        assertTrue(discovery.calls.containsAll(listOf("register", "discover")))
        val started = shadowOf(RuntimeEnvironment.getApplication()).allStartedServices
        assertTrue(started.any {
            it.component?.className == ConnectForegroundService::class.java.name
        })
    }

    @Test
    fun `a network change re-announces and re-browses discovery once`() = runTest {
        val discovery = FakeDiscovery()
        val svc = newService(discovery, this)
        svc.start()
        val callbacks = shadowOf(
            RuntimeEnvironment.getApplication()
                .getSystemService(ConnectivityManager::class.java)
        ).networkCallbacks
        assertTrue("default network callback must be registered", callbacks.isNotEmpty())

        // A Wi-Fi flap fires several callbacks (available + link properties): the restart coalesces.
        val network = org.robolectric.shadows.ShadowNetwork.newInstance(1)
        callbacks.forEach { cb ->
            cb.onAvailable(network)
            cb.onLinkPropertiesChanged(network, LinkProperties())
        }
        advanceTimeBy(1_500)
        assertEquals(listOf("restart"), discovery.calls.filter { it == "restart" })
    }

    @Test
    fun `stop unregisters the network callback and discovery`() {
        val discovery = FakeDiscovery()
        val svc = newService(discovery, ioScope)
        svc.start()
        svc.stop()
        val callbacks = shadowOf(
            RuntimeEnvironment.getApplication()
                .getSystemService(ConnectivityManager::class.java)
        ).networkCallbacks
        assertTrue(callbacks.isEmpty())
        assertTrue(discovery.calls.containsAll(listOf("stopDiscovery", "stopRegister")))
    }

    @Test
    fun `foreground service goes foreground with a quiet channel`() {
        val svc = Robolectric.buildService(ConnectForegroundService::class.java).create().get()
        val shadow = shadowOf(svc)
        assertNotNull(shadow.lastForegroundNotification)
        val nm = svc.getSystemService(NotificationManager::class.java)
        val channel = nm.getNotificationChannel("kasane_connect")
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_MIN, channel!!.importance)
        svc.onDestroy()
        assertTrue(shadow.isForegroundStopped)
    }

    // ---- pure-JVM pieces ---------------------------------------------------

    @Test
    fun `loss fires only after the grace window`() = runTest {
        val fired = CopyOnWriteArrayList<String>()
        val debouncer = LossDebouncer(this, 3_000) { fired += it }
        debouncer.lost("phone-123")
        advanceTimeBy(2_999)
        assertTrue(fired.isEmpty())
        advanceTimeBy(2)
        assertEquals(listOf("phone-123"), fired)
    }

    @Test
    fun `a re-found name cancels the pending loss`() = runTest {
        val fired = CopyOnWriteArrayList<String>()
        val debouncer = LossDebouncer(this, 3_000) { fired += it }
        debouncer.lost("phone-123")
        advanceTimeBy(1_000)
        debouncer.found("phone-123")
        advanceUntilIdle()
        assertTrue(fired.isEmpty())
    }

    @Test
    fun `a second loss re-arms the grace window`() = runTest {
        val fired = CopyOnWriteArrayList<String>()
        val debouncer = LossDebouncer(this, 3_000) { fired += it }
        debouncer.lost("phone-123")
        advanceTimeBy(2_000)
        debouncer.lost("phone-123")
        advanceTimeBy(2_999)
        assertTrue(fired.isEmpty())
        advanceTimeBy(2)
        assertEquals(listOf("phone-123"), fired)
    }

    @Test
    fun `clear cancels every pending loss`() = runTest {
        val fired = CopyOnWriteArrayList<String>()
        val debouncer = LossDebouncer(this, 3_000) { fired += it }
        debouncer.lost("a"); debouncer.lost("b")
        debouncer.clear()
        advanceUntilIdle()
        assertTrue(fired.isEmpty())
    }

    @Test
    fun `registry keeps a device alive when it re-announces under a new name`() {
        val registry = NsdRegistry()
        registry.resolved("pixel-123", "dev-1", "10.0.0.2", 47650)
        registry.resolved("pixel-456", "dev-1", "10.0.0.2", 47650)
        registry.unresolved("pixel-123")
        assertTrue(registry.idStillKnown("dev-1"))
        registry.unresolved("pixel-456")
        assertFalse(registry.idStillKnown("dev-1"))
    }

    @Test
    fun `an unresolved lost name reports nothing`() {
        val registry = NsdRegistry()
        assertNull(registry.unresolved("never-seen"))
    }
}
