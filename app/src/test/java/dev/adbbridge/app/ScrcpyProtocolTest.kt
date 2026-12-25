package dev.adbbridge.app

import dev.adbbridge.app.data.scrcpy.ScrcpyProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ScrcpyProtocolTest {

    @Test
    fun readVideoHeaderParsesDummyByteDeviceNameAndResolution() {
        val buf = ByteBuffer.allocate(1 + 64 + 12).order(ByteOrder.BIG_ENDIAN)
        buf.put(0.toByte()) // dummy byte
        val name = "rk3326_mid".toByteArray(Charsets.UTF_8)
        val nameField = ByteArray(64)
        System.arraycopy(name, 0, nameField, 0, name.size)
        buf.put(nameField)
        buf.putInt(0x68323634) // "h264"
        buf.putInt(1280)
        buf.putInt(510)

        val header = ScrcpyProtocol.readVideoHeader(ByteArrayInputStream(buf.array()), expectDummyByte = true)
        assertEquals("rk3326_mid", header.deviceName)
        assertEquals(0x68323634, header.codecId)
        assertEquals(1280, header.width)
        assertEquals(510, header.height)
    }

    @Test
    fun readFrameMetaParsesConfigKeyframeFlagsAndEof() {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN)
        buf.putLong(ScrcpyProtocol.PACKET_FLAG_CONFIG or 0L)
        buf.putInt(38)
        buf.putLong(ScrcpyProtocol.PACKET_FLAG_KEY_FRAME or 123_456L)
        buf.putInt(4096)

        val stream = ByteArrayInputStream(buf.array())
        val first = ScrcpyProtocol.readFrameMetaOrNull(stream)
        assertNotNull(first)
        assertTrue(first!!.isConfig)
        assertFalse(first.isKeyFrame)
        assertEquals(38, first.packetSize)

        val second = ScrcpyProtocol.readFrameMetaOrNull(stream)
        assertNotNull(second)
        assertFalse(second!!.isConfig)
        assertTrue(second.isKeyFrame)
        assertEquals(123_456L, second.ptsUs)
        assertEquals(4096, second.packetSize)

        assertNull(ScrcpyProtocol.readFrameMetaOrNull(stream))
    }

    @Test
    fun encodeTouchKeyClipboardAndPowerPacketsMatchScrcpyV3Spec() {
        val touch = ScrcpyProtocol.encodeTouchEvent(
            action = ScrcpyProtocol.ACTION_DOWN,
            pointerId = 0x1001L,
            x = 640,
            y = 255,
            screenWidth = 1280,
            screenHeight = 510
        )
        assertEquals(32, touch.size)
        val tb = ByteBuffer.wrap(touch).order(ByteOrder.BIG_ENDIAN)
        assertEquals(ScrcpyProtocol.TYPE_INJECT_TOUCH_EVENT, tb.get())
        assertEquals(ScrcpyProtocol.ACTION_DOWN.toByte(), tb.get())
        assertEquals(0x1001L, tb.long)
        assertEquals(640, tb.int)
        assertEquals(255, tb.int)
        assertEquals(1280.toShort(), tb.short)
        assertEquals(510.toShort(), tb.short)

        val key = ScrcpyProtocol.encodeKeyEvent(ScrcpyProtocol.ACTION_DOWN, keycode = 4)
        assertEquals(14, key.size)
        val kb = ByteBuffer.wrap(key).order(ByteOrder.BIG_ENDIAN)
        assertEquals(ScrcpyProtocol.TYPE_INJECT_KEYCODE, kb.get())
        assertEquals(0.toByte(), kb.get())
        assertEquals(4, kb.int)

        val clipText = "你好 Scrcpy 3.3.1"
        val clip = ScrcpyProtocol.encodeSetClipboard(sequence = 7L, text = clipText, paste = true)
        val expectedUtf8 = clipText.toByteArray(Charsets.UTF_8)
        assertEquals(14 + expectedUtf8.size, clip.size)
        val cb = ByteBuffer.wrap(clip).order(ByteOrder.BIG_ENDIAN)
        assertEquals(ScrcpyProtocol.TYPE_SET_CLIPBOARD, cb.get())
        assertEquals(7L, cb.long)
        assertEquals(1.toByte(), cb.get())
        assertEquals(expectedUtf8.size, cb.int)

        assertEquals(2, ScrcpyProtocol.encodeSetDisplayPower(false).size)
        assertEquals(0.toByte(), ScrcpyProtocol.encodeSetDisplayPower(false)[1])
        assertEquals(1, ScrcpyProtocol.encodeRotateDevice().size)
        assertEquals(ScrcpyProtocol.TYPE_ROTATE_DEVICE, ScrcpyProtocol.encodeRotateDevice()[0])
        assertEquals(ScrcpyProtocol.TYPE_EXPAND_NOTIFICATION_PANEL, ScrcpyProtocol.encodeExpandNotificationPanel()[0])
        assertEquals(ScrcpyProtocol.TYPE_EXPAND_SETTINGS_PANEL, ScrcpyProtocol.encodeExpandSettingsPanel()[0])
        assertEquals(ScrcpyProtocol.TYPE_COLLAPSE_PANELS, ScrcpyProtocol.encodeCollapsePanels()[0])
    }

    @Test
    fun touchMappingDeadzoneDedupAndMultiTouchPointerIdsBehaveCorrectly() {
        // Multi-touch pointer IDs must be strictly positive and distinct (never -1 mouse / -2 generic finger)
        val p0 = ScrcpyProtocol.toTouchPointerId(0L)
        val p1 = ScrcpyProtocol.toTouchPointerId(1L)
        val pNeg = ScrcpyProtocol.toTouchPointerId(-1L)
        assertTrue(p0 > 0L)
        assertTrue(p1 > 0L)
        assertTrue(pNeg > 0L)
        assertFalse(p0 == p1)

        // Coordinate mapping clamps cleanly to video bounds (0 deg)
        assertEquals(640 to 256, ScrcpyProtocol.mapTouchPoint(500f, 250f, 1000, 500, 1280, 512))
        assertEquals(0 to 0, ScrcpyProtocol.mapTouchPoint(-20f, -10f, 1000, 500, 1280, 512))
        assertEquals(1280 to 512, ScrcpyProtocol.mapTouchPoint(1500f, 900f, 1000, 500, 1280, 512))

        // Rotated viewport dimensions & touch inverse mapping across 90 / 180 / 270 deg
        assertEquals(512 to 1280, ScrcpyProtocol.rotatedVideoDimensions(1280, 512, 90))
        assertEquals(1280 to 512, ScrcpyProtocol.rotatedVideoDimensions(1280, 512, 180))
        assertEquals(512 to 1280, ScrcpyProtocol.rotatedVideoDimensions(1280, 512, 270))

        // 90 deg CW: top-right of rotated view (viewW, 0) maps to video origin (0, 0); bottom-right maps to (videoW, 0)
        assertEquals(0 to 0, ScrcpyProtocol.mapTouchPoint(300f, 0f, 300, 750, 1280, 512, rotationDegrees = 90))
        assertEquals(1280 to 0, ScrcpyProtocol.mapTouchPoint(300f, 750f, 300, 750, 1280, 512, rotationDegrees = 90))
        assertEquals(0 to 512, ScrcpyProtocol.mapTouchPoint(0f, 0f, 300, 750, 1280, 512, rotationDegrees = 90))

        // 180 deg: bottom-right maps to (0, 0)
        assertEquals(0 to 0, ScrcpyProtocol.mapTouchPoint(1000f, 500f, 1000, 500, 1280, 512, rotationDegrees = 180))
        assertEquals(1280 to 512, ScrcpyProtocol.mapTouchPoint(0f, 0f, 1000, 500, 1280, 512, rotationDegrees = 180))

        // 270 deg CW: bottom-left (0, viewH) maps to video origin (0, 0); top-left maps to (videoW, 0)
        assertEquals(0 to 0, ScrcpyProtocol.mapTouchPoint(0f, 750f, 300, 750, 1280, 512, rotationDegrees = 270))
        assertEquals(1280 to 0, ScrcpyProtocol.mapTouchPoint(0f, 0f, 300, 750, 1280, 512, rotationDegrees = 270))
        assertEquals(1280 to 512, ScrcpyProtocol.mapTouchPoint(300f, 0f, 300, 750, 1280, 512, rotationDegrees = 270))

        // Within 12px deadzone during long-press: suppresses micro-jitter MOVE events
        assertFalse(
            ScrcpyProtocol.shouldEmitTouchMove(
                downX = 100f, downY = 100f,
                curX = 105f, curY = 104f,
                deadzonePx = 12f,
                movedPastDeadzone = false,
                mappedX = 505, mappedY = 504,
                lastSentX = 500, lastSentY = 500
            )
        )

        // Beyond deadzone: immediately emits MOVE for smooth drag/swipe
        assertTrue(
            ScrcpyProtocol.shouldEmitTouchMove(
                downX = 100f, downY = 100f,
                curX = 120f, curY = 100f,
                deadzonePx = 12f,
                movedPastDeadzone = false,
                mappedX = 520, mappedY = 500,
                lastSentX = 500, lastSentY = 500
            )
        )

        // Once dragging, identical mapped coordinates are deduplicated
        assertFalse(
            ScrcpyProtocol.shouldEmitTouchMove(
                downX = 100f, downY = 100f,
                curX = 120.2f, curY = 100.1f,
                deadzonePx = 12f,
                movedPastDeadzone = true,
                mappedX = 520, mappedY = 500,
                lastSentX = 520, lastSentY = 500
            )
        )
    }
}
