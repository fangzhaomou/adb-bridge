package dev.adbbridge.app.data.scrcpy

import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.hypot

/**
 * Pure-Kotlin binary codec for Genymobile `scrcpy-server` v3.3.1 wire protocol
 * (`tunnel_forward=true`, `send_dummy_byte=true`, `send_device_meta=true`,
 * `send_codec_meta=true`, `send_frame_meta=true`).
 */
object ScrcpyProtocol {
    const val SERVER_VERSION = "3.3.1"
    const val REMOTE_SERVER_PATH = "/data/local/tmp/scrcpy-server.jar"

    const val PACKET_FLAG_CONFIG: Long = 1L shl 63
    const val PACKET_FLAG_KEY_FRAME: Long = 1L shl 62
    const val PTS_MASK: Long = 0x3FFFFFFFFFFFFFFFL

    const val TYPE_INJECT_KEYCODE: Byte = 0
    const val TYPE_INJECT_TOUCH_EVENT: Byte = 2
    const val TYPE_EXPAND_NOTIFICATION_PANEL: Byte = 5
    const val TYPE_EXPAND_SETTINGS_PANEL: Byte = 6
    const val TYPE_COLLAPSE_PANELS: Byte = 7
    const val TYPE_SET_CLIPBOARD: Byte = 9
    const val TYPE_SET_DISPLAY_POWER: Byte = 10
    const val TYPE_ROTATE_DEVICE: Byte = 11

    const val ACTION_DOWN = 0
    const val ACTION_UP = 1
    const val ACTION_MOVE = 2

    data class VideoHeader(
        val deviceName: String,
        val codecId: Int,
        val width: Int,
        val height: Int
    )

    data class FrameMeta(
        val ptsUs: Long,
        val isConfig: Boolean,
        val isKeyFrame: Boolean,
        val packetSize: Int
    )

    fun readExact(input: InputStream, size: Int): ByteArray {
        val buf = ByteArray(size)
        readExactInto(input, buf, size)
        return buf
    }

    fun readExactInto(input: InputStream, dst: ByteArray, size: Int) {
        var off = 0
        while (off < size) {
            val n = input.read(dst, off, size - off)
            if (n < 0) throw EOFException("Scrcpy stream EOF ($off/$size)")
            off += n
        }
    }

    fun readVideoHeader(input: InputStream, expectDummyByte: Boolean = true): VideoHeader {
        if (expectDummyByte) {
            val dummy = input.read()
            if (dummy < 0) throw EOFException("Scrcpy dummy byte EOF")
        }
        val nameBytes = readExact(input, 64)
        val zeroIdx = nameBytes.indexOf(0.toByte()).let { if (it < 0) nameBytes.size else it }
        val deviceName = String(nameBytes, 0, zeroIdx, Charsets.UTF_8).trim()

        val codecMeta = ByteBuffer.wrap(readExact(input, 12)).order(ByteOrder.BIG_ENDIAN)
        val codecId = codecMeta.int
        val width = codecMeta.int
        val height = codecMeta.int
        return VideoHeader(
            deviceName = deviceName,
            codecId = codecId,
            width = width,
            height = height
        )
    }

    fun readFrameMetaOrNull(input: InputStream): FrameMeta? {
        val first = input.read()
        if (first < 0) return null
        val header = ByteArray(12)
        header[0] = first.toByte()
        var off = 1
        while (off < 12) {
            val n = input.read(header, off, 12 - off)
            if (n < 0) return null
            off += n
        }
        val bb = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val ptsAndFlags = bb.long
        val size = bb.int
        return FrameMeta(
            ptsUs = ptsAndFlags and PTS_MASK,
            isConfig = (ptsAndFlags and PACKET_FLAG_CONFIG) != 0L,
            isKeyFrame = (ptsAndFlags and PACKET_FLAG_KEY_FRAME) != 0L,
            packetSize = size
        )
    }

    /**
     * Scrcpy v2/v3 INJECT_TOUCH_EVENT packet (32 bytes big-endian).
     */
    fun encodeTouchEvent(
        action: Int,
        pointerId: Long,
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        pressure: Float = if (action == ACTION_UP) 0f else 1f
    ): ByteArray {
        val u16Pressure = ((pressure.coerceIn(0f, 1f) * 65535f).toInt() and 0xFFFF).toShort()
        val bb = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
        bb.put(TYPE_INJECT_TOUCH_EVENT)
        bb.put(action.toByte())
        bb.putLong(pointerId)
        bb.putInt(x)
        bb.putInt(y)
        bb.putShort(screenWidth.coerceIn(1, 65535).toShort())
        bb.putShort(screenHeight.coerceIn(1, 65535).toShort())
        bb.putShort(u16Pressure)
        bb.putInt(0) // actionButton
        bb.putInt(0) // buttons
        return bb.array()
    }

    /**
     * Scrcpy INJECT_KEYCODE packet (14 bytes big-endian).
     */
    fun encodeKeyEvent(
        action: Int,
        keycode: Int,
        repeat: Int = 0,
        metaState: Int = 0
    ): ByteArray {
        val bb = ByteBuffer.allocate(14).order(ByteOrder.BIG_ENDIAN)
        bb.put(TYPE_INJECT_KEYCODE)
        bb.put(action.toByte())
        bb.putInt(keycode)
        bb.putInt(repeat)
        bb.putInt(metaState)
        return bb.array()
    }

    /**
     * Scrcpy SET_CLIPBOARD packet (14 + UTF-8 bytes) — enables native Chinese text paste!
     */
    fun encodeSetClipboard(sequence: Long, text: String, paste: Boolean): ByteArray {
        val utf8 = text.toByteArray(Charsets.UTF_8)
        val bb = ByteBuffer.allocate(14 + utf8.size).order(ByteOrder.BIG_ENDIAN)
        bb.put(TYPE_SET_CLIPBOARD)
        bb.putLong(sequence)
        bb.put(if (paste) 1.toByte() else 0.toByte())
        bb.putInt(utf8.size)
        bb.put(utf8)
        return bb.array()
    }

    fun encodeExpandNotificationPanel(): ByteArray = byteArrayOf(TYPE_EXPAND_NOTIFICATION_PANEL)

    fun encodeExpandSettingsPanel(): ByteArray = byteArrayOf(TYPE_EXPAND_SETTINGS_PANEL)

    fun encodeCollapsePanels(): ByteArray = byteArrayOf(TYPE_COLLAPSE_PANELS)

    fun encodeSetDisplayPower(on: Boolean): ByteArray =
        byteArrayOf(TYPE_SET_DISPLAY_POWER, if (on) 1.toByte() else 0.toByte())

    fun encodeRotateDevice(): ByteArray = byteArrayOf(TYPE_ROTATE_DEVICE)

    /**
     * Converts a Compose pointer id into a strictly positive Scrcpy touch pointerId,
     * never colliding with Scrcpy's reserved POINTER_ID_MOUSE (-1L) or POINTER_ID_GENERIC_FINGER (-2L).
     */
    fun toTouchPointerId(rawPointerId: Long): Long {
        return (rawPointerId and 0x3FFF_FFFF_FFFF_FFFFL) + 1L
    }

    /**
     * Normalizes an arbitrary degree value into one of {0, 90, 180, 270}.
     */
    fun normalizeRotationDegrees(rotationDegrees: Int): Int {
        val mod = ((rotationDegrees % 360) + 360) % 360
        return when {
            mod in 45..134 -> 90
            mod in 135..224 -> 180
            mod in 225..314 -> 270
            else -> 0
        }
    }

    /**
     * Visual dimensions of the video frame after applying a local viewport rotation (0/90/180/270 deg).
     */
    fun rotatedVideoDimensions(videoW: Int, videoH: Int, rotationDegrees: Int): Pair<Int, Int> {
        val rot = normalizeRotationDegrees(rotationDegrees)
        return if (rot == 90 || rot == 270) videoH to videoW else videoW to videoH
    }

    /**
     * Maps controller view coordinates (accounting for local viewport rotation 0/90/180/270 deg)
     * into clamped remote video pixel coordinates.
     */
    fun mapTouchPoint(
        posX: Float,
        posY: Float,
        viewW: Int,
        viewH: Int,
        videoW: Int,
        videoH: Int,
        rotationDegrees: Int = 0
    ): Pair<Int, Int> {
        if (viewW <= 0 || viewH <= 0 || videoW <= 0 || videoH <= 0) return 0 to 0
        val nx = (posX / viewW.toFloat()).coerceIn(0f, 1f)
        val ny = (posY / viewH.toFloat()).coerceIn(0f, 1f)
        val (ux, uy) = when (normalizeRotationDegrees(rotationDegrees)) {
            90 -> ny to (1f - nx)
            180 -> (1f - nx) to (1f - ny)
            270 -> (1f - ny) to nx
            else -> nx to ny
        }
        return (ux * videoW).toInt().coerceIn(0, videoW) to (uy * videoH).toInt().coerceIn(0, videoH)
    }

    /**
     * Anti-jitter deadzone + duplicate-coordinate filter for Scrcpy ACTION_MOVE events:
     * suppresses high-DPI finger micro-jitter during long-press until movement exceeds [deadzonePx],
     * then deduplicates identical mapped coordinates to minimize Wi-Fi control traffic.
     */
    fun shouldEmitTouchMove(
        downX: Float,
        downY: Float,
        curX: Float,
        curY: Float,
        deadzonePx: Float,
        movedPastDeadzone: Boolean,
        mappedX: Int,
        mappedY: Int,
        lastSentX: Int,
        lastSentY: Int
    ): Boolean {
        if (!movedPastDeadzone) {
            val dist = hypot((curX - downX).toDouble(), (curY - downY).toDouble()).toFloat()
            if (dist < deadzonePx.coerceAtLeast(0f)) return false
        }
        return mappedX != lastSentX || mappedY != lastSentY
    }
}
