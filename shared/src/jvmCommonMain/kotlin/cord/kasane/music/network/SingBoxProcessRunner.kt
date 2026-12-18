package cord.kasane.music.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * Supervises a `sing-box` child process for both Desktop (downloaded/custom/PATH binary) and
 * Android (read-only `nativeLibraryDir/libsingbox.so` in `+singbox` builds).
 */
class SingBoxProcessRunner(
    private val rootDir: File,
    private val scope: CoroutineScope,
    downloadClient: OkHttpClient? = null,
    private val offline: () -> Boolean = { false },
    private val bundledBinary: File? = null,
    private val canDownload: Boolean = true,
    private val unsupportedReason: String? = null,
    private val onReady: () -> Unit = {},
) : SingBoxControl, AutoCloseable {

    private val store = SingBoxCoreStore(downloadClient, rootDir)
    private val mutex = Mutex()
    private val runtimeConfigFile = File(store.dir, "runtime-config.json")

    private var process: Process? = null
    private var watchJob: Job? = null
    private var outputJob: Job? = null
    private var lastAppliedConfig: ProxyConfig? = null

    private val _state = MutableStateFlow(initialState())
    override val state: StateFlow<SingBoxState> = _state.asStateFlow()

    private fun initialState(): SingBoxState {
        val bin = resolvedBinary("")
        val isBundled = bundledBinary != null && bundledBinary.isFile && bundledBinary.canExecute()
        val isSupported = isBundled || (canDownload && store.supported) || bin != null
        return SingBoxState(
            supported = isSupported,
            installed = bin != null,
            bundled = isBundled,
            version = store.version,
            unsupportedReason = if (!isSupported) unsupportedReason else null,
        )
    }

    private fun resolvedBinary(customPath: String): File? =
        store.resolveBinary(customPath = customPath, bundledBinary = bundledBinary)

    override fun install() {
        if (!canDownload || !store.supported) return
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                if (offline()) {
                    _state.update { it.copy(error = "Disable Offline Only before downloading sing-box.") }
                    return@withLock
                }
                stopProcessLocked()
                _state.update { it.copy(busy = true, progress = 0f, error = null) }
                try {
                    store.download { done, total ->
                        val frac = if (total > 0L) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                        _state.update { it.copy(progress = frac) }
                    }
                    _state.update {
                        it.copy(
                            supported = true,
                            installed = true,
                            busy = false,
                            progress = null,
                            version = store.version,
                            error = null,
                        )
                    }
                    lastAppliedConfig?.takeIf { it.mode == ProxyMode.SING_BOX && it.isActive }?.let { cfg ->
                        startLocked(cfg)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update {
                        it.copy(
                            installed = resolvedBinary(lastAppliedConfig?.singBoxCustomBinary.orEmpty()) != null,
                            busy = false,
                            progress = null,
                            error = SingBoxConfigBuilder.redactSingBoxOutput(
                                e.message ?: "Failed to download sing-box."
                            ),
                        )
                    }
                }
            }
        }
    }

    override fun removeCore() {
        if (bundledBinary != null) return
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                stopProcessLocked()
                store.delete()
                val bin = resolvedBinary(lastAppliedConfig?.singBoxCustomBinary.orEmpty())
                _state.update {
                    it.copy(
                        installed = bin != null,
                        running = false,
                        activePort = null,
                        error = null,
                    )
                }
            }
        }
    }

    override fun apply(config: ProxyConfig) {
        val clean = config.sanitized()
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                lastAppliedConfig = clean
                if (clean.mode != ProxyMode.SING_BOX || offline()) {
                    stopProcessLocked()
                    _state.update {
                        it.copy(
                            installed = resolvedBinary(clean.singBoxCustomBinary) != null,
                            running = false,
                            activePort = null,
                            error = null,
                        )
                    }
                    return@withLock
                }
                if (clean.singBoxProfile.isEmpty()) {
                    stopProcessLocked()
                    _state.update {
                        it.copy(
                            installed = resolvedBinary(clean.singBoxCustomBinary) != null,
                            running = false,
                            activePort = null,
                            outboundSummary = null,
                            error = "Paste a sing-box share URI or JSON config.",
                        )
                    }
                    return@withLock
                }
                startLocked(clean)
            }
        }
    }

    override fun restart() {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                val cfg = lastAppliedConfig ?: return@withLock
                if (cfg.mode == ProxyMode.SING_BOX && !offline()) {
                    startLocked(cfg)
                }
            }
        }
    }

    override fun stop() {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                stopProcessLocked()
                _state.update { it.copy(running = false, activePort = null) }
            }
        }
    }

    private suspend fun startLocked(cfg: ProxyConfig) {
        stopProcessLocked()
        val binary = resolvedBinary(cfg.singBoxCustomBinary)
        if (binary == null) {
            _state.update {
                it.copy(
                    installed = false,
                    running = false,
                    activePort = null,
                    error = if (canDownload && store.supported) {
                        "sing-box core is not installed. Download it above first."
                    } else {
                        unsupportedReason ?: "sing-box core binary not found."
                    },
                )
            }
            return
        }

        val built = SingBoxConfigBuilder.buildConfig(
            profile = cfg.singBoxProfile,
            localPort = cfg.singBoxLocalPort,
            scope = cfg.scope,
            bypassHosts = cfg.bypassHosts,
        )
        if (built is SingBoxBuildResult.Error) {
            _state.update {
                it.copy(
                    installed = true,
                    running = false,
                    activePort = null,
                    outboundSummary = null,
                    error = built.message,
                )
            }
            return
        }
        built as SingBoxBuildResult.Success

        _state.update {
            it.copy(
                installed = true,
                busy = true,
                error = null,
                outboundSummary = built.outboundSummary,
            )
        }

        try {
            store.dir.mkdirs()
            runtimeConfigFile.writeText(built.configJson)
            runtimeConfigFile.setReadable(false, false)
            runtimeConfigFile.setReadable(true, true)
            runtimeConfigFile.setWritable(false, false)
            runtimeConfigFile.setWritable(true, true)

            val checkError = runConfigCheck(binary, runtimeConfigFile)
            if (checkError != null) {
                runtimeConfigFile.delete()
                _state.update {
                    it.copy(
                        busy = false,
                        running = false,
                        activePort = null,
                        error = checkError,
                    )
                }
                return
            }

            val proc = ProcessBuilder(binary.absolutePath, "run", "-c", runtimeConfigFile.absolutePath)
                .directory(store.dir)
                .redirectErrorStream(true)
                .start()
            process = proc

            val recentLines = ArrayDeque<String>(10)
            outputJob = scope.launch(Dispatchers.IO) {
                runCatching {
                    proc.inputStream.bufferedReader().use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            val redacted = SingBoxConfigBuilder.redactSingBoxOutput(line)
                            synchronized(recentLines) {
                                if (recentLines.size >= 10) recentLines.removeFirst()
                                recentLines.addLast(redacted)
                            }
                        }
                    }
                }
            }

            val ready = waitForPortOrExit(proc, built.localPort)
            if (!ready) {
                val tail = synchronized(recentLines) { recentLines.lastOrNull() }
                val alive = proc.isAlive
                stopProcessLocked()
                _state.update {
                    it.copy(
                        busy = false,
                        running = false,
                        activePort = null,
                        error = tail ?: if (alive) {
                            "sing-box did not bind 127.0.0.1:${built.localPort} in time."
                        } else {
                            "sing-box exited before opening local port ${built.localPort}."
                        },
                    )
                }
                return
            }

            _state.update {
                it.copy(
                    installed = true,
                    busy = false,
                    running = true,
                    activePort = built.localPort,
                    outboundSummary = built.outboundSummary,
                    error = null,
                )
            }
            onReady()

            watchJob = scope.launch(Dispatchers.IO) {
                val exitCode = runCatching { proc.waitFor() }.getOrElse { -1 }
                outputJob?.join()
                val tail = synchronized(recentLines) { recentLines.lastOrNull() }
                if (process === proc) {
                    process = null
                    runtimeConfigFile.delete()
                    _state.update {
                        it.copy(
                            running = false,
                            activePort = null,
                            error = tail ?: "sing-box stopped unexpectedly (exit $exitCode).",
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stopProcessLocked()
            _state.update {
                it.copy(
                    busy = false,
                    running = false,
                    activePort = null,
                    error = SingBoxConfigBuilder.redactSingBoxOutput(
                        e.message ?: "Failed to start sing-box."
                    ),
                )
            }
        }
    }

    private suspend fun runConfigCheck(binary: File, configFile: File): String? = withContext(Dispatchers.IO) {
        val checkProc = ProcessBuilder(binary.absolutePath, "check", "-c", configFile.absolutePath)
            .directory(store.dir)
            .redirectErrorStream(true)
            .start()
        val output = checkProc.inputStream.bufferedReader().readText()
        val finished = checkProc.waitFor(5, TimeUnit.SECONDS)
        if (!finished) {
            checkProc.destroyForcibly()
            return@withContext "sing-box config validation timed out."
        }
        if (checkProc.exitValue() == 0) null
        else SingBoxConfigBuilder.redactSingBoxOutput(
            output.lineSequence().lastOrNull { it.isNotBlank() } ?: "Invalid sing-box configuration."
        )
    }

    private suspend fun waitForPortOrExit(proc: Process, port: Int): Boolean {
        val deadline = System.currentTimeMillis() + 3_500L
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive) return false
            val bound = runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", port), 100)
                }
                true
            }.getOrDefault(false)
            if (bound) return true
            delay(50)
        }
        return false
    }

    private fun stopProcessLocked() {
        watchJob?.cancel()
        watchJob = null
        val proc = process
        process = null
        if (proc != null) {
            runCatching { proc.destroy() }
            if (!runCatching { proc.waitFor(300, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
                runCatching { proc.destroyForcibly() }
            }
        }
        outputJob?.cancel()
        outputJob = null
        runtimeConfigFile.delete()
    }

    override fun close() {
        watchJob?.cancel()
        watchJob = null
        val proc = process
        process = null
        if (proc != null) {
            runCatching { proc.destroy() }
            runCatching { proc.destroyForcibly() }
        }
        outputJob?.cancel()
        outputJob = null
        runtimeConfigFile.delete()
    }
}
