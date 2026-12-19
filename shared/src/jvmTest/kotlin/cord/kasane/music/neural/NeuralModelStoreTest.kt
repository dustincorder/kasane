package cord.kasane.music.neural

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NeuralModelStoreTest {
    private val root: File = createTempDirectory("neural-test").toFile()
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val payloads = mapOf("a.onnx" to ByteArray(3000) { 1 }, "b.onnx" to ByteArray(500) { 2 })
    private val pack = NeuralModelPack("t", "t", "1", "CC BY-NC-SA 4.0", "u", "n",
        payloads.map { (n, b) -> NeuralModelFile(n, "https://example.test/$n", b.size.toLong(), sha(b)) })

    private fun client(tamper: Boolean = false) = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val name = chain.request().url.pathSegments.last()
        val body = payloads.getValue(name).let { if (tamper && name == "b.onnx") it.copyOf().also { c -> c[0] = 9 } else it }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok").body(body.toResponseBody()).build()
    }).build()

    @Test fun downloadInstallsVerifiesAndWorksWithoutNetworkAfterwards() = runBlocking {
        val store = NeuralModelStore(client(), root, pack)
        assertFalse(store.isInstalled())
        var last = 0L
        store.download { done, total -> last = done; assertEquals(3500, total) }
        assertEquals(3500, last)
        assertTrue(store.isInstalled() && store.verifyInstalled())
        val offline = NeuralModelStore(OkHttpClient.Builder().addInterceptor(Interceptor { throw IOException("offline") }).build(), root, pack)
        assertTrue(offline.isInstalled() && offline.verifyInstalled())
    }

    @Test fun aCorruptFileInstallsNothingAndLeavesNoPartialFiles() = runBlocking {
        val store = NeuralModelStore(client(tamper = true), root, pack)
        assertFailsWith<IOException> { store.download() }
        assertFalse(store.isInstalled())
        assertFalse(File(root, "t").exists()); assertFalse(File(root, "t.part").exists())
    }

    @Test fun enableDisableAndDeleteAreExplicit() = runBlocking {
        val store = NeuralModelStore(client(), root, pack)
        store.setEnabled(true); assertFalse(store.isEnabled(), "cannot enable what is not installed")
        store.download(); assertFalse(store.isEnabled(), "downloading does not switch it on")
        store.setEnabled(true); assertTrue(store.isEnabled())
        store.setEnabled(false); assertFalse(store.isEnabled()); assertTrue(store.isInstalled())
        store.delete(); assertFalse(store.isInstalled()); assertEquals(0, store.installedBytes())
    }

    @Test fun theOfficialPackIsPinnedAndItsLicenseIsSeparateFromKasane() {
        val p = NeuralModelPack.ESSENTIA_DISCOGS_EFFNET
        assertEquals(2, p.files.size)
        assertTrue(p.files.all { it.url.startsWith("https://essentia.upf.edu/models/") && it.sha256.length == 64 })
        assertTrue(p.totalBytes in 20_000_000..22_000_000, "pack is about 20.8 MB: ${p.totalBytes}")
        assertTrue("NC" in p.license && "GPL" in p.licenseNote)
    }
}
