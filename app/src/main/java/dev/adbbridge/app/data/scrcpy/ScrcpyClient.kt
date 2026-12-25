package dev.adbbridge.app.data.scrcpy

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import androidx.compose.runtime.Immutable
import dev.adbbridge.app.data.adb.AdbByteChannel
import dev.adbbridge.app.data.adb.AdbEngine
import dev.adbbridge.app.data.adb.AdbSocketClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

enum class ScrcpyStatus {
    IDLE,
    CONNECTING,
    LIVE,
    ERROR
}

@Immutable
data class ScrcpyStreamConfig(
    val maxSize: Int = 1280,
    val bitRateMbps: Int = 4,
    val maxFps: Int = 60,
    val stayAwake: Boolean = true
)

@Immutable
data class ScrcpySessionState(
    val status: ScrcpyStatus = ScrcpyStatus.IDLE,
    val serial: String = "",
    val deviceName: String = "",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val fps: Int = 0,
    val bitRateMbps: Int = 4,
    val latencyMs: Long = 0L,
    val displayPowerOn: Boolean = true,
    val errorMessage: String = ""
)

/**
 * Native Android MediaCodec hardware-accelerated Scrcpy v3.3.1 client over zero-fork ADB 5038 socket.
 * Automatically manages server deployment, H.264 decoding onto a Surface, and binary control events.
 */
class ScrcpyClient(
    private val engine: AdbEngine
) {
    private val socketClient = AdbSocketClient(port = AdbEngine.ADB_SERVER_PORT)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clipboardSeq = AtomicLong(1L)

    private val _state = MutableStateFlow(ScrcpySessionState())
    val state: StateFlow<ScrcpySessionState> = _state.asStateFlow()

    @Volatile private var sessionJob: Job? = null
    @Volatile private var serverChannel: AdbByteChannel? = null
    @Volatile private var videoChannel: AdbByteChannel? = null
    @Volatile private var controlChannel: AdbByteChannel? = null
    @Volatile private var controlQueue: Channel<ByteArray>? = null
    private val decoderRef = AtomicReference<MediaCodec?>(null)

    fun start(
        serial: String,
        surface: Surface,
        config: ScrcpyStreamConfig = ScrcpyStreamConfig()
    ) {
        stop()
        if (serial.isBlank() || !surface.isValid) return

        _state.value = ScrcpySessionState(
            status = ScrcpyStatus.CONNECTING,
            serial = serial,
            bitRateMbps = config.bitRateMbps
        )

        sessionJob = scope.launch {
            val tStart = System.currentTimeMillis()
            try {
                // 1. Deploy embedded 89KB scrcpy-server v3.3.1 to target if needed
                val pushRes = engine.ensureScrcpyServerPushed(serial)
                if (!pushRes.isSuccess) {
                    throw IllegalStateException("推送 scrcpy-server 失败：${pushRes.combined}")
                }

                // 2. Launch scrcpy-server in tunnel_forward mode on abstract socket
                val scid = String.format(Locale.US, "%08x", Random.nextInt(0x10000000, 0x7FFFFFFF))
                val serverCmd = buildString {
                    append("CLASSPATH=${ScrcpyProtocol.REMOTE_SERVER_PATH} ")
                    append("app_process / com.genymobile.scrcpy.Server ${ScrcpyProtocol.SERVER_VERSION} ")
                    append("scid=$scid log_level=info tunnel_forward=true audio=false ")
                    append("video_codec=h264 max_size=${config.maxSize} ")
                    append("video_bit_rate=${config.bitRateMbps * 1_000_000} ")
                    append("max_fps=${config.maxFps} stay_awake=${config.stayAwake}")
                }
                val srvCh = socketClient.openDeviceService(serial, "shell:$serverCmd", timeoutMs = 0)
                serverChannel = srvCh

                // Drain server logs asynchronously so pipe never stalls
                val serverLogBuf = StringBuilder()
                val logDrainJob = launch {
                    runCatching {
                        srvCh.input.bufferedReader().forEachLine { line ->
                            if (serverLogBuf.length < 1024) serverLogBuf.appendLine(line)
                        }
                    }
                }

                // 3. Connect BOTH video & control sockets BEFORE reading video header!
                //    In scrcpy tunnel_forward=true, server accepts videoSocket then blocks on
                //    controlSocket.accept() before emitting deviceMeta (64B) + codecMeta (12B).
                //    Opening both sockets first guarantees zero deadlock in every scrcpy v2/v3 build.
                val abstractName = "localabstract:scrcpy_$scid"
                var vCh: AdbByteChannel? = null
                var lastErr: Exception? = null
                for (attempt in 1..48) {
                    if (!isActive) break
                    delay(if (attempt == 1) 40L else 30L)
                    try {
                        vCh = socketClient.openDeviceService(serial, abstractName, timeoutMs = 15_000)
                        break
                    } catch (ex: Exception) {
                        lastErr = ex
                    }
                }
                val activeVideo = vCh ?: throw IllegalStateException(
                    "连接 scrcpy 视频通道失败：${serverLogBuf.toString().trim().ifBlank { lastErr?.message ?: "超时" }}"
                )
                videoChannel = activeVideo
                val activeVideoIn = BufferedInputStream(activeVideo.input, 64 * 1024)

                // 4. Immediately connect control socket so scrcpy-server unblocks DesktopConnection.open()
                var cCh: AdbByteChannel? = null
                var ctrlErr: Exception? = null
                for (attempt in 1..10) {
                    if (!isActive) break
                    try {
                        cCh = socketClient.openDeviceService(serial, abstractName, timeoutMs = 0)
                        break
                    } catch (ex: Exception) {
                        ctrlErr = ex
                        delay(80L)
                    }
                }
                val ctrlCh = cCh ?: throw IllegalStateException(
                    "连接 scrcpy 控制通道失败：${serverLogBuf.toString().trim().ifBlank { ctrlErr?.message ?: "超时" }}"
                )
                controlChannel = ctrlCh
                val ctrlQueue = Channel<ByteArray>(capacity = 256)
                controlQueue = ctrlQueue

                // Single dedicated FIFO control writer — guarantees strict chronological order
                // for ACTION_DOWN / ACTION_MOVE / ACTION_UP and key events with zero thread races
                val ctrlWriteJob = launch {
                    val out: OutputStream = ctrlCh.output
                    for (pkt in ctrlQueue) {
                        val ok = runCatching {
                            out.write(pkt)
                            out.flush()
                        }.isSuccess
                        if (!ok) break
                    }
                }

                // Drain inbound device messages on control channel so socket buffer never stalls
                val ctrlDrainJob = launch {
                    runCatching {
                        val buf = ByteArray(1024)
                        while (isActive) {
                            if (ctrlCh.input.read(buf) < 0) break
                        }
                    }
                }

                // 5. Read 1B dummy byte + 64B device name + 12B codec/size header
                val header = try {
                    ScrcpyProtocol.readVideoHeader(activeVideoIn, expectDummyByte = true)
                } catch (ex: Exception) {
                    val srvLog = serverLogBuf.toString().trim()
                    throw IllegalStateException(if (srvLog.isNotEmpty()) srvLog else (ex.message ?: "读取视频头失败"), ex)
                }
                if (header.width <= 0 || header.height <= 0) {
                    throw IllegalStateException("无效的 Scrcpy 视频分辨率：${header.width}x${header.height}")
                }

                // Static screens emit 0 frames until pixels change — disable read timeout after handshake!
                activeVideo.setReadTimeout(0)

                // 6. Configure MediaCodec H.264 hardware decoder directly onto Surface
                val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                val format = MediaFormat.createVideoFormat(
                    MediaFormat.MIMETYPE_VIDEO_AVC,
                    header.width,
                    header.height
                ).apply {
                    setInteger(MediaFormat.KEY_PRIORITY, 0)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                    }
                }
                codec.configure(format, surface, null, 0)
                codec.start()
                decoderRef.getAndSet(codec)?.let { stale ->
                    runCatching { stale.stop() }
                    runCatching { stale.release() }
                }

                val handshakeMs = (System.currentTimeMillis() - tStart).coerceAtLeast(1L)
                _state.update {
                    it.copy(
                        status = ScrcpyStatus.LIVE,
                        deviceName = header.deviceName,
                        videoWidth = header.width,
                        videoHeight = header.height,
                        latencyMs = handshakeMs.coerceAtMost(999L),
                        displayPowerOn = true,
                        errorMessage = ""
                    )
                }

                // 7. Output buffer drain loop + real-time FPS telemetry
                val frameCounter = AtomicLong(0L)
                val drainJob = launch {
                    val info = MediaCodec.BufferInfo()
                    var lastFpsTs = System.currentTimeMillis()
                    while (isActive) {
                        val outIdx = runCatching { codec.dequeueOutputBuffer(info, 20_000L) }.getOrDefault(-1)
                        when {
                            outIdx >= 0 -> {
                                runCatching { codec.releaseOutputBuffer(outIdx, true) }
                                val frames = frameCounter.incrementAndGet()
                                val now = System.currentTimeMillis()
                                val dt = now - lastFpsTs
                                if (dt >= 1000L) {
                                    val measuredFps = ((frames * 1000L) / dt).toInt().coerceIn(0, 120)
                                    frameCounter.set(0L)
                                    lastFpsTs = now
                                    _state.update { s -> s.copy(fps = measuredFps) }
                                }
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val fmt = codec.outputFormat
                                val hasCrop = fmt.containsKey("crop-left") && fmt.containsKey("crop-right") &&
                                    fmt.containsKey("crop-top") && fmt.containsKey("crop-bottom")
                                val w = if (hasCrop) {
                                    fmt.getInteger("crop-right") - fmt.getInteger("crop-left") + 1
                                } else {
                                    fmt.getInteger(MediaFormat.KEY_WIDTH)
                                }
                                val h = if (hasCrop) {
                                    fmt.getInteger("crop-bottom") - fmt.getInteger("crop-top") + 1
                                } else {
                                    fmt.getInteger(MediaFormat.KEY_HEIGHT)
                                }
                                if (w > 0 && h > 0) {
                                    _state.update { s -> s.copy(videoWidth = w, videoHeight = h) }
                                }
                            }
                        }
                    }
                }

                // 8. Input NAL packet read loop (reusable buffer -> zero per-frame ByteArray churn at 60fps!)
                var firstFrameTimeMs = 0L
                var nalBuffer = ByteArray(128 * 1024)
                while (isActive) {
                    val meta = ScrcpyProtocol.readFrameMetaOrNull(activeVideoIn) ?: break
                    val pktSize = meta.packetSize
                    if (pktSize <= 0 || pktSize > 16 * 1024 * 1024) continue
                    if (nalBuffer.size < pktSize) {
                        nalBuffer = ByteArray(maxOf(pktSize, nalBuffer.size * 2))
                    }
                    ScrcpyProtocol.readExactInto(activeVideoIn, nalBuffer, pktSize)
                    val feedT0 = System.nanoTime()

                    var fed = false
                    var retries = 0
                    while (!fed && isActive && retries < 20) {
                        val inIdx = codec.dequeueInputBuffer(15_000L)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)
                            if (buf != null) {
                                buf.clear()
                                buf.put(nalBuffer, 0, pktSize)
                                var flags = 0
                                if (meta.isConfig) flags = flags or MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                                if (meta.isKeyFrame) flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                                codec.queueInputBuffer(inIdx, 0, pktSize, meta.ptsUs, flags)
                            }
                            fed = true
                        } else {
                            retries++
                        }
                    }
                    if (!meta.isConfig && firstFrameTimeMs == 0L) {
                        firstFrameTimeMs = System.currentTimeMillis()
                        val frameDelay = ((System.nanoTime() - feedT0) / 1_000_000L).coerceIn(1L, 99L)
                        android.util.Log.i("AdbPerf", "SCRCPY_FIRST_FRAME_MS=${firstFrameTimeMs - tStart}")
                        _state.update { s -> s.copy(latencyMs = frameDelay) }
                    }
                }

                drainJob.cancel()
                ctrlQueue.close()
                ctrlWriteJob.cancel()
                ctrlDrainJob.cancel()
                logDrainJob.cancel()
                if (isActive) {
                    _state.update { it.copy(status = ScrcpyStatus.IDLE, fps = 0) }
                }
            } catch (ex: Exception) {
                if (isActive) {
                    _state.update {
                        it.copy(
                            status = ScrcpyStatus.ERROR,
                            fps = 0,
                            errorMessage = ex.message ?: "Scrcpy 投屏连接中断"
                        )
                    }
                }
            } finally {
                releaseResources()
            }
        }
    }

    fun stop() {
        val job = sessionJob
        sessionJob = null
        job?.cancel()
        releaseResources()
        _state.update {
            it.copy(status = ScrcpyStatus.IDLE, fps = 0, errorMessage = "")
        }
    }

    fun close() {
        stop()
        scope.cancel()
    }

    fun sendTouch(action: Int, pointerId: Long, x: Int, y: Int) {
        val st = _state.value
        if (st.status != ScrcpyStatus.LIVE || st.videoWidth <= 0 || st.videoHeight <= 0) return
        val packet = ScrcpyProtocol.encodeTouchEvent(
            action = action,
            pointerId = pointerId,
            x = x.coerceIn(0, st.videoWidth),
            y = y.coerceIn(0, st.videoHeight),
            screenWidth = st.videoWidth,
            screenHeight = st.videoHeight
        )
        sendControlPacket(packet)
    }

    fun sendKeyClick(keycode: Int) {
        if (_state.value.status != ScrcpyStatus.LIVE) return
        scope.launch {
            sendControlPacket(ScrcpyProtocol.encodeKeyEvent(ScrcpyProtocol.ACTION_DOWN, keycode))
            delay(25)
            sendControlPacket(ScrcpyProtocol.encodeKeyEvent(ScrcpyProtocol.ACTION_UP, keycode))
        }
    }

    fun sendClipboard(text: String, paste: Boolean = true): Boolean {
        if (_state.value.status != ScrcpyStatus.LIVE || text.isEmpty()) return false
        val pkt = ScrcpyProtocol.encodeSetClipboard(clipboardSeq.getAndIncrement(), text, paste)
        sendControlPacket(pkt)
        return true
    }

    fun toggleDisplayPower() {
        val nextOn = !_state.value.displayPowerOn
        if (_state.value.status != ScrcpyStatus.LIVE) return
        sendControlPacket(ScrcpyProtocol.encodeSetDisplayPower(nextOn))
        _state.update { it.copy(displayPowerOn = nextOn) }
    }

    fun rotateDevice() {
        if (_state.value.status != ScrcpyStatus.LIVE) return
        sendControlPacket(ScrcpyProtocol.encodeRotateDevice())
    }

    fun expandNotificationPanel() {
        if (_state.value.status != ScrcpyStatus.LIVE) return
        sendControlPacket(ScrcpyProtocol.encodeExpandNotificationPanel())
    }

    fun expandSettingsPanel() {
        if (_state.value.status != ScrcpyStatus.LIVE) return
        sendControlPacket(ScrcpyProtocol.encodeExpandSettingsPanel())
    }

    fun collapsePanels() {
        if (_state.value.status != ScrcpyStatus.LIVE) return
        sendControlPacket(ScrcpyProtocol.encodeCollapsePanels())
    }

    private fun sendControlPacket(bytes: ByteArray) {
        controlQueue?.trySend(bytes)
    }

    private fun releaseResources() {
        runCatching { controlQueue?.close() }
        controlQueue = null
        runCatching { controlChannel?.close() }
        controlChannel = null
        runCatching { videoChannel?.close() }
        videoChannel = null
        runCatching { serverChannel?.close() }
        serverChannel = null
        // AtomicReference + separate runCatching guarantees MediaCodec.release() ALWAYS runs even if stop() throws!
        val codec = decoderRef.getAndSet(null)
        if (codec != null) {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    }
}
