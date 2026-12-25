package dev.adbbridge.app.data.update

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Arrays
import java.util.zip.InflaterInputStream

/**
 * Zero-dependency pure-Kotlin decoder for `ABDIFF1` binary patches.
 *
 * Reconstructs target APK byte-for-byte (preserving APK Signature Scheme v1/v2/v3)
 * using only JDK standard `InflaterInputStream` and `MessageDigest`.
 */
object BinaryPatchApplier {
    private val MAGIC = byteArrayOf(
        'A'.code.toByte(), 'B'.code.toByte(), 'D'.code.toByte(), 'I'.code.toByte(),
        'F'.code.toByte(), 'F'.code.toByte(), '1'.code.toByte(), 0
    )
    private const val HEADER_SIZE = 60
    private const val MAX_TARGET_SIZE = 128L * 1024L * 1024L // 128 MB safety bound

    private const val OP_COPY = 0
    private const val OP_LITERAL = 1
    private const val OP_ADD_DIFF = 2

    fun apply(oldFile: File, patchFile: File, outFile: File) {
        if (!oldFile.exists() || oldFile.length() <= 0L) {
            throw IOException("基线安装包不存在或不可读")
        }
        val patchLen = patchFile.length()
        if (!patchFile.exists() || patchLen < HEADER_SIZE) {
            throw IOException("增量补丁文件损坏或过短")
        }

        val header = ByteArray(HEADER_SIZE)
        FileInputStream(patchFile).use { inp ->
            readFully(inp, header, 0, HEADER_SIZE)
        }
        val hdrIn = DataInputStream(ByteArrayInputStream(header))
        val magic = ByteArray(8)
        hdrIn.readFully(magic)
        if (!Arrays.equals(magic, MAGIC)) {
            throw IOException("不支持的补丁格式")
        }
        val targetSize = hdrIn.readLong()
        val opCount = hdrIn.readInt()
        val opsZipLen = hdrIn.readInt().toLong() and 0xFFFFFFFFL
        val diffZipLen = hdrIn.readInt().toLong() and 0xFFFFFFFFL
        val expectedSha = ByteArray(32)
        hdrIn.readFully(expectedSha)

        if (targetSize <= 0L || targetSize > MAX_TARGET_SIZE) {
            throw IOException("补丁目标大小异常: $targetSize")
        }
        if (opCount < 0) {
            throw IOException("补丁操作数异常")
        }
        val diffOffset = HEADER_SIZE.toLong() + opsZipLen
        val litOffset = diffOffset + diffZipLen
        val litZipLen = patchLen - litOffset
        if (opsZipLen <= 0L || diffZipLen <= 0L || litZipLen <= 0L || litOffset > patchLen) {
            throw IOException("补丁载荷长度越界")
        }

        val oldBytes = oldFile.readBytes()
        val oldLen = oldBytes.size
        val digest = MessageDigest.getInstance("SHA-256")
        val chunkBuf = ByteArray(16 * 1024)
        var written = 0L

        outFile.parentFile?.mkdirs()
        try {
            openZlibSection(patchFile, HEADER_SIZE.toLong(), opsZipLen).use { opsIn ->
                openZlibSection(patchFile, diffOffset, diffZipLen).use { diffIn ->
                    openZlibSection(patchFile, litOffset, litZipLen).use { litIn ->
                        FileOutputStream(outFile).use { rawOut ->
                            BufferedOutputStream(rawOut, 32 * 1024).use { out ->
                                for (idx in 0 until opCount) {
                                    val op = opsIn.read()
                                    if (op < 0) throw EOFException("补丁指令流意外结束 (#$idx)")
                                    when (op) {
                                        OP_COPY -> {
                                            val oldOff = readVarintInt(opsIn)
                                            val len = readVarintInt(opsIn)
                                            if (oldOff < 0 || len < 0 || oldOff.toLong() + len.toLong() > oldLen.toLong()) {
                                                throw IOException("COPY 越界: off=$oldOff len=$len old=$oldLen")
                                            }
                                            out.write(oldBytes, oldOff, len)
                                            digest.update(oldBytes, oldOff, len)
                                            written += len
                                        }

                                        OP_LITERAL -> {
                                            var rem = readVarintInt(opsIn)
                                            if (rem < 0) throw IOException("LITERAL 长度非法: $rem")
                                            while (rem > 0) {
                                                val take = minOf(rem, chunkBuf.size)
                                                readFully(litIn, chunkBuf, 0, take)
                                                out.write(chunkBuf, 0, take)
                                                digest.update(chunkBuf, 0, take)
                                                written += take
                                                rem -= take
                                            }
                                        }

                                        OP_ADD_DIFF -> {
                                            var oldOff = readVarintInt(opsIn)
                                            var rem = readVarintInt(opsIn)
                                            if (oldOff < 0 || rem < 0 || oldOff.toLong() + rem.toLong() > oldLen.toLong()) {
                                                throw IOException("ADD_DIFF 越界: off=$oldOff len=$rem old=$oldLen")
                                            }
                                            while (rem > 0) {
                                                val take = minOf(rem, chunkBuf.size)
                                                readFully(diffIn, chunkBuf, 0, take)
                                                for (k in 0 until take) {
                                                    val sum = (oldBytes[oldOff + k].toInt() + chunkBuf[k].toInt()) and 0xFF
                                                    chunkBuf[k] = sum.toByte()
                                                }
                                                out.write(chunkBuf, 0, take)
                                                digest.update(chunkBuf, 0, take)
                                                oldOff += take
                                                written += take
                                                rem -= take
                                            }
                                        }

                                        else -> throw IOException("未知补丁指令: $op")
                                    }
                                    if (written > targetSize) {
                                        throw IOException("合成文件超出目标大小")
                                    }
                                }
                                out.flush()
                                rawOut.fd.sync()
                            }
                        }
                    }
                }
            }

            if (written != targetSize) {
                throw IOException("合成大小不匹配: actual=$written expected=$targetSize")
            }
            val actualSha = digest.digest()
            if (!Arrays.equals(actualSha, expectedSha)) {
                throw IOException("合成安装包 SHA-256 校验不匹配")
            }
        } catch (ex: Exception) {
            runCatching { outFile.delete() }
            throw ex
        }
    }

    private fun openZlibSection(file: File, offset: Long, length: Long): InputStream {
        val fis = FileInputStream(file)
        try {
            fis.channel.position(offset)
            val bounded = BoundedInputStream(fis, length)
            return BufferedInputStream(InflaterInputStream(bounded), 16 * 1024)
        } catch (ex: Exception) {
            runCatching { fis.close() }
            throw ex
        }
    }

    private fun readVarintInt(inp: InputStream): Int {
        var result = 0L
        var shift = 0
        while (shift <= 35) {
            val b = inp.read()
            if (b < 0) throw EOFException("读取 varint 意外结束")
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) {
                if (result > Int.MAX_VALUE) throw IOException("varint 溢出: $result")
                return result.toInt()
            }
            shift += 7
        }
        throw IOException("varint 编码非法")
    }

    private fun readFully(inp: InputStream, buf: ByteArray, off: Int, len: Int) {
        var done = 0
        while (done < len) {
            val n = inp.read(buf, off + done, len - done)
            if (n < 0) throw EOFException("补丁流提前结束 ($done/$len)")
            done += n
        }
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private var remaining: Long
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0L) return -1
            val v = delegate.read()
            if (v >= 0) remaining--
            return v
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val n = delegate.read(b, off, toRead)
            if (n > 0) remaining -= n
            return n
        }

        override fun close() = delegate.close()
    }
}
