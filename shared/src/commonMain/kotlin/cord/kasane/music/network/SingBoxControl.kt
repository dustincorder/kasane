package cord.kasane.music.network

import kotlinx.coroutines.flow.StateFlow

data class SingBoxState(
    val supported: Boolean,
    val installed: Boolean = false,
    val bundled: Boolean = false,
    val running: Boolean = false,
    val busy: Boolean = false,
    val progress: Float? = null,
    val version: String? = null,
    val activePort: Int? = null,
    val outboundSummary: String? = null,
    val error: String? = null,
    val unsupportedReason: String? = null,
)

interface SingBoxControl {
    val state: StateFlow<SingBoxState>
    fun install()
    fun removeCore()
    fun apply(config: ProxyConfig)
    fun restart()
    fun stop()
}
