package cord.kasane.music.diagnostics

import android.os.SystemClock
import androidx.compose.runtime.withFrameNanos
import cord.kasane.music.BuildConfig
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Response

internal object NightlyTrace {
    fun active() = BuildConfig.UPDATE_CHANNEL == "nightly" && AndroidDiagnostics.traceEnabled()

    fun record(message: String) {
        if (active()) DiagLog.i("nightly", message)
    }

    fun network(call: Call): EventListener {
        if (!active()) return EventListener.NONE
        val host = call.request().url.host
        val service = when {
            host.endsWith(".googlevideo.com") -> "audio"
            host == "music.youtube.com" || host == "www.youtube.com" ||
                host == "youtubei.googleapis.com" -> "youtube"
            else -> return EventListener.NONE
        }
        return object : EventListener() {
            val start = SystemClock.elapsedRealtime()
            var headers = -1L
            var code = 0
            override fun responseHeadersEnd(call: Call, response: Response) {
                headers = SystemClock.elapsedRealtime() - start
                code = response.code
            }
            override fun callEnd(call: Call) = finish("ok")
            override fun callFailed(call: Call, ioe: IOException) = finish(when {
                call.isCanceled() -> "cancelled"
                ioe is UnknownHostException -> "dns"
                ioe is SSLException -> "tls"
                ioe is SocketTimeoutException -> "timeout"
                else -> "io"
            })
            private fun finish(result: String) {
                val elapsed = SystemClock.elapsedRealtime() - start
                if (result != "ok" || code >= 400 || headers >= 1000 || elapsed >= 5000)
                    record("network service=$service result=$result http=$code headersMs=$headers totalMs=$elapsed")
            }
        }
    }

    // Sample only the transition, never log individual frames.
    suspend fun transition(expanded: Boolean) {
        if (!active()) return
        val start = withFrameNanos { it }
        var last = start
        var worst = 0L
        var slow = 0
        var frames = 0
        while (last - start < 750_000_000L && active()) {
            val now = withFrameNanos { it }
            val gap = now - last
            worst = maxOf(worst, gap)
            if (gap > 32_000_000L) slow++
            frames++
            last = now
        }
        record("sheet expanded=$expanded frames=$frames over32ms=$slow maxGapMs=${worst / 1000000}")
    }
}
