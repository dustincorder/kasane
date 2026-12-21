package cord.kasane.desktop.auth

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import cord.kasane.music.auth.AccountSession
import cord.kasane.music.auth.SessionStore
import org.json.JSONObject
import java.io.IOException

/**
 * The YouTube Music session in the OS Secret Service (GNOME Keyring / KWallet via libsecret,
 * called through JNA — nothing bundled). [probe] decides at startup whether the service is
 * reachable; when it is not, the caller keeps the session in memory only and the UI says so.
 * Cookie and tokens are never written to a plain file or logged.
 */
class SecretServiceStore(
    schemaName: String = SCHEMA_NAME,
    private val item: String = ITEM,
) : SessionStore {
    enum class Availability { READY, EMPTY, UNAVAILABLE }

    private val lib = NativeLibrary.getInstance("secret-1")
    private val glib = NativeLibrary.getInstance("glib-2.0")
    private fun f(name: String): Function = lib.getFunction(name)

    /**
     * Only the non-variadic `...v` entry points of libsecret are used: the variadic ones cannot be called safely through JNA
     * (the caller must declare the vector-register count, and an undeclared one crashed the JVM intermittently).
     */
    private val keepAlive = ArrayList<Memory>()
    private fun cstr(value: String): Pointer {
        val bytes = value.toByteArray(Charsets.UTF_8)
        return Memory(bytes.size + 1L).also { it.write(0, bytes, 0, bytes.size); it.setByte(bytes.size.toLong(), 0); keepAlive += it }
    }
    private fun table(vararg entries: Pair<String, Pointer?>): Pointer {
        val t = glib.getFunction("g_hash_table_new").invokePointer(arrayOf<Any?>(glib.getFunction("g_str_hash"), glib.getFunction("g_str_equal")))
            ?: throw IOException("glib could not allocate an attribute table")
        entries.forEach { (k, v) -> glib.getFunction("g_hash_table_insert").invokeInt(arrayOf<Any?>(t, cstr(k), v)) }
        return t
    }

    // SECRET_SCHEMA_NONE with one attribute, "service", of type SECRET_SCHEMA_ATTRIBUTE_STRING (0).
    private val schema: Pointer = f("secret_schema_newv").invokePointer(arrayOf<Any?>(cstr(schemaName), 0, table("service" to null)))
        ?: throw IOException("libsecret rejected the session schema")
    private val attributes: Pointer = table("service" to cstr(item))

    @Synchronized
    fun probe(): Availability {
        val error = Memory(8).apply { clear() }
        val raw = f("secret_password_lookupv_sync").invokePointer(
            arrayOf<Any?>(schema, attributes, null, error))
        val gerr = error.getPointer(0)
        if (raw == null) {
            if (gerr != null) return Availability.UNAVAILABLE.also { gerrorFree(gerr) }
            return Availability.EMPTY
        }
        free(raw)
        return Availability.READY
    }

    @Synchronized
    override fun read(): AccountSession? {
        val error = Memory(8).apply { clear() }
        val raw = f("secret_password_lookupv_sync").invokePointer(
            arrayOf<Any?>(schema, attributes, null, error))
        val gerr = error.getPointer(0)
        if (raw == null) {
            if (gerr != null) {
                val message = gerror(gerr)
                gerrorFree(gerr)
                throw IOException("The saved YouTube Music session could not be read ($message). Sign in again.")
            }
            return null
        }
        val json = try { JSONObject(raw.getString(0, "UTF-8")) } finally { free(raw) }
        return try {
            AccountSession(
                cookie = json.getString("cookie"),
                authUser = json.optInt("authUser", 0),
                channelId = json.optNullable("channelId"),
                delegatedSessionId = json.optNullable("delegatedSessionId"),
                visitorData = json.optNullable("visitorData"),
                dataSyncId = json.optNullable("dataSyncId"),
            )
        } catch (e: Exception) {
            clear()
            throw IOException("The saved YouTube Music session could not be restored. Sign in again.")
        }
    }

    @Synchronized
    override fun write(session: AccountSession) {
        val json = JSONObject().put("cookie", session.cookie).put("authUser", session.authUser)
            .put("channelId", session.channelId).put("delegatedSessionId", session.delegatedSessionId)
            .put("visitorData", session.visitorData).put("dataSyncId", session.dataSyncId).toString()
        val error = Memory(8).apply { clear() }
        val ok = f("secret_password_storev_sync").invokeInt(
            arrayOf<Any?>(schema, attributes, "default", LABEL, json, null, error))
        val gerr = error.getPointer(0)
        if (ok != 1) {
            val message = if (gerr != null) gerror(gerr).also { gerrorFree(gerr) } else "unknown error"
            throw IOException("The Secret Service refused to store the YouTube Music session ($message).")
        }
    }

    @Synchronized
    override fun clear() {
        val error = Memory(8).apply { clear() }
        f("secret_password_clearv_sync").invokeInt(arrayOf<Any?>(schema, attributes, null, error))
        error.getPointer(0)?.let(::gerrorFree)
    }

    /** GError: gint domain, gint code, gchar* message — message sits at offset 8 on 64-bit. */
    private fun gerror(error: Pointer): String = error.getPointer(8)?.getString(0) ?: "unknown error"
    private fun gerrorFree(error: Pointer) = glib.getFunction("g_error_free").invokeVoid(arrayOf(error))
    private fun free(value: Pointer) = f("secret_password_free").invokeVoid(arrayOf(value))

    private fun JSONObject.optNullable(key: String) = optString(key).takeIf { it.isNotBlank() && it != "null" }

    private companion object {
        const val SCHEMA_NAME = "cord.kasane.compose.session"
        const val ITEM = "youtube-session"
        const val LABEL = "Kasane YouTube Music session"
    }
}
