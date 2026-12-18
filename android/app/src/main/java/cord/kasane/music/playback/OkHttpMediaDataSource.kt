package cord.kasane.music.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import okhttp3.Call
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Media3 [HttpDataSource] backed by Kasane's shared [OkHttpClient] so ExoPlayer audio streams
 * and offline downloads honor the app's dynamic proxy and Offline Only interceptor.
 */
@UnstableApi
class OkHttpMediaDataSource(
    private val client: OkHttpClient,
    private val defaultRequestProperties: HttpDataSource.RequestProperties? = null,
) : BaseDataSource(/* isNetwork = */ true), HttpDataSource {

    class Factory(private val client: OkHttpClient) : HttpDataSource.Factory {
        private val defaultRequestProperties = HttpDataSource.RequestProperties()

        override fun setDefaultRequestProperties(defaultRequestProperties: MutableMap<String, String>): HttpDataSource.Factory {
            this.defaultRequestProperties.clearAndSet(defaultRequestProperties)
            return this
        }

        override fun createDataSource(): HttpDataSource =
            OkHttpMediaDataSource(client, defaultRequestProperties)
    }

    private val requestProperties = HttpDataSource.RequestProperties()
    private val lock = Any()
    @Volatile private var activeCall: Call? = null
    private var response: Response? = null
    private var inputStream: InputStream? = null
    private var dataSpec: DataSpec? = null
    private var bytesToRead: Long = 0
    private var bytesRead: Long = 0
    private var opened = false

    override fun setRequestProperty(name: String, value: String) {
        requestProperties.set(name, value)
    }

    override fun clearRequestProperty(name: String) {
        requestProperties.remove(name)
    }

    override fun clearAllRequestProperties() {
        requestProperties.clear()
    }

    override fun getResponseCode(): Int =
        response?.takeIf { it.code > 0 }?.code ?: -1

    override fun getResponseHeaders(): MutableMap<String, MutableList<String>> {
        val headers = response?.headers ?: return mutableMapOf()
        val out = ConcurrentHashMap<String, MutableList<String>>()
        for (i in 0 until headers.size) {
            val name = headers.name(i)
            out.getOrPut(name) { mutableListOf() }.add(headers.value(i))
        }
        return out
    }

    override fun getUri(): Uri? =
        response?.request?.url?.toString()?.let(Uri::parse) ?: dataSpec?.uri

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        bytesRead = 0
        bytesToRead = 0
        transferInitializing(dataSpec)

        val request = buildRequest(dataSpec)
        val call = client.newCall(request)
        activeCall = call
        val res = try {
            call.execute()
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }
        response = res
        val code = res.code
        val headersMap = responseHeaders
        val body = res.body
        if (!res.isSuccessful || body == null) {
            val bodyBytes = runCatching { body?.bytes() }.getOrNull() ?: ByteArray(0)
            closeConnectionQuietly()
            throw HttpDataSource.InvalidResponseCodeException(
                code,
                res.message,
                null,
                headersMap,
                dataSpec,
                bodyBytes,
            )
        }

        inputStream = body.byteStream()
        opened = true
        transferStarted(dataSpec)

        val contentLength = body.contentLength()
        bytesToRead = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            contentLength >= 0L -> contentLength
            else -> C.LENGTH_UNSET.toLong()
        }
        return bytesToRead
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val remaining = bytesToRead - bytesRead
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            val toRead = minOf(length.toLong(), remaining).toInt()
            return readInternal(buffer, offset, toRead)
        }
        return readInternal(buffer, offset, length)
    }

    private fun readInternal(buffer: ByteArray, offset: Int, length: Int): Int {
        val stream = inputStream ?: return C.RESULT_END_OF_INPUT
        val read = try {
            stream.read(buffer, offset, length)
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec!!,
                HttpDataSource.HttpDataSourceException.TYPE_READ,
            )
        }
        if (read == -1) return C.RESULT_END_OF_INPUT
        bytesRead += read
        bytesTransferred(read)
        return read
    }

    override fun close() {
        synchronized(lock) {
            if (opened) {
                opened = false
                transferEnded()
            }
            closeConnectionQuietly()
            dataSpec = null
        }
    }

    private fun closeConnectionQuietly() {
        activeCall?.cancel()
        activeCall = null
        runCatching { inputStream?.close() }
        inputStream = null
        runCatching { response?.close() }
        response = null
    }

    private fun buildRequest(dataSpec: DataSpec): Request {
        val builder = Request.Builder().url(dataSpec.uri.toString())
        val headersBuilder = Headers.Builder()
        defaultRequestProperties?.snapshot?.forEach { (k, v) -> headersBuilder.set(k, v) }
        requestProperties.snapshot.forEach { (k, v) -> headersBuilder.set(k, v) }
        dataSpec.httpRequestHeaders.forEach { (k, v) -> headersBuilder.set(k, v) }

        if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
            val range = buildString {
                append("bytes=")
                append(dataSpec.position)
                append('-')
                if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                    append(dataSpec.position + dataSpec.length - 1)
                }
            }
            headersBuilder.set("Range", range)
        }
        if (!dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)) {
            headersBuilder.set("Accept-Encoding", "identity")
        }
        builder.headers(headersBuilder.build())

        val method = dataSpec.httpMethodString
        val reqBody = when {
            dataSpec.httpBody != null -> dataSpec.httpBody!!.toRequestBody(null)
            method == "POST" || method == "PUT" -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        builder.method(method, reqBody)
        return builder.build()
    }
}
