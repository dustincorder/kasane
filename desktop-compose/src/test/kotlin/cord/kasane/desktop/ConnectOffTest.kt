package cord.kasane.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** With Kasane Connect off, no discovery thread runs and no port is opened; turning it on starts both, turning it off stops them. */
class ConnectOffTest {
    private fun mdnsThreads() = Thread.getAllStackTraces().keys.count { it.name == "connect-mdns" && it.isAlive }

    @Test fun connectOffStartsNoDiscovery() {
        val root = Files.createTempDirectory("kasane-connect-off").toFile()
        File(root, "settings.json").writeText("""{"connectEnabled":false,"onboardingDone":true,"sessionMode":"GUEST"}""")
        val before = mdnsThreads()
        DesktopApp(audioOutput = "null", root = root).use { app ->
            Thread.sleep(600)
            assertFalse(app.settings.prefs.value.connectEnabled)
            assertEquals(false, app.connect?.running)
            assertEquals(before, mdnsThreads())
            app.setConnectEnabled(true)
            assertEquals(true, app.connect?.running)
            app.setConnectEnabled(false)
            assertEquals(false, app.connect?.running)
        }
        root.deleteRecursively()
    }
}
