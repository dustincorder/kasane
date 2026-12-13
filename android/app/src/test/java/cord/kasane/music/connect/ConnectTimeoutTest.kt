package cord.kasane.music.connect

import android.content.pm.ServiceInfo
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ConnectTimeoutTest {
    @Test fun dataSyncTimeoutStopsServiceImmediately() {
        val controller = Robolectric.buildService(ConnectForegroundService::class.java).create()
        val service = controller.get()
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertTrue(shadowOf(service).isStoppedBySelf)
        controller.destroy()
    }
}
