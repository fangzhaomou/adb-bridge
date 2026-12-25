package dev.adbbridge.app

import dev.adbbridge.app.data.update.BinaryPatchApplier
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.Deflater

class BinaryPatchApplierTest {

    private fun putVarint(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while (v >= 0x80) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v)
    }

    private fun zlibCompress(raw: ByteArray): ByteArray {
        val def = Deflater(Deflater.BEST_COMPRESSION)
        def.setInput(raw)
        def.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!def.finished()) {
            val n = def.deflate(buf)
            out.write(buf, 0, n)
        }
        def.end()
        return out.toByteArray()
    }

    private fun buildSyntheticPatch(oldBytes: ByteArray, newBytes: ByteArray): ByteArray {
        // Construct a patch exercising all 3 opcodes: COPY + ADD_DIFF + LITERAL
        val ops = ByteArrayOutputStream()
        val diffs = ByteArrayOutputStream()
        val lits = ByteArrayOutputStream()

        // Op 0: COPY first 100 bytes verbatim from oldBytes[0..100)
        ops.write(0)
        putVarint(ops, 0)
        putVarint(ops, 100)

        // Op 1: ADD_DIFF next 80 bytes against oldBytes[100..180)
        ops.write(2)
        putVarint(ops, 100)
        putVarint(ops, 80)
        for (i in 0 until 80) {
            diffs.write((newBytes[100 + i].toInt() - oldBytes[100 + i].toInt()) and 0xFF)
        }

        // Op 2: LITERAL tail bytes
        val tailLen = newBytes.size - 180
        ops.write(1)
        putVarint(ops, tailLen)
        lits.write(newBytes, 180, tailLen)

        val opsZip = zlibCompress(ops.toByteArray())
        val diffZip = zlibCompress(diffs.toByteArray())
        val litZip = zlibCompress(lits.toByteArray())
        val sha = MessageDigest.getInstance("SHA-256").digest(newBytes)

        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.write("ABDIFF1\u0000".toByteArray(Charsets.US_ASCII))
            d.writeLong(newBytes.size.toLong())
            d.writeInt(3)
            d.writeInt(opsZip.size)
            d.writeInt(diffZip.size)
            d.write(sha)
            d.write(opsZip)
            d.write(diffZip)
            d.write(litZip)
        }
        return out.toByteArray()
    }

    @Test
    fun apply_reconstructsTargetBytesExactlyAcrossAllOpcodes() {
        val oldBytes = ByteArray(256) { (it * 7 + 13).toByte() }
        val newBytes = ByteArray(280) { idx ->
            when {
                idx < 100 -> oldBytes[idx]
                idx < 180 -> if (idx % 10 == 0) (oldBytes[idx] + 5).toByte() else oldBytes[idx]
                else -> (idx xor 0x5A).toByte()
            }
        }
        val patchBytes = buildSyntheticPatch(oldBytes, newBytes)

        val oldFile = File.createTempFile("abdiff-old-", ".bin")
        val patchFile = File.createTempFile("abdiff-patch-", ".abdiff")
        val outFile = File.createTempFile("abdiff-out-", ".bin")
        try {
            oldFile.writeBytes(oldBytes)
            patchFile.writeBytes(patchBytes)
            BinaryPatchApplier.apply(oldFile, patchFile, outFile)
            assertArrayEquals(newBytes, outFile.readBytes())
        } finally {
            oldFile.delete()
            patchFile.delete()
            outFile.delete()
        }
    }

    @Test
    fun apply_rejectsTamperedBaselineAndDeletesCorruptOutput() {
        val oldBytes = ByteArray(256) { (it * 7 + 13).toByte() }
        val newBytes = ByteArray(280) { idx ->
            when {
                idx < 100 -> oldBytes[idx]
                idx < 180 -> (oldBytes[idx] + 1).toByte()
                else -> (idx and 0xFF).toByte()
            }
        }
        val patchBytes = buildSyntheticPatch(oldBytes, newBytes)
        val wrongOld = oldBytes.copyOf().also { it[5] = (it[5] + 1).toByte() }

        val oldFile = File.createTempFile("abdiff-bad-old-", ".bin")
        val patchFile = File.createTempFile("abdiff-bad-patch-", ".abdiff")
        val outFile = File.createTempFile("abdiff-bad-out-", ".bin")
        try {
            oldFile.writeBytes(wrongOld)
            patchFile.writeBytes(patchBytes)
            var threw = false
            try {
                BinaryPatchApplier.apply(oldFile, patchFile, outFile)
            } catch (_: IOException) {
                threw = true
            }
            assertTrue("Expected SHA-256 verification failure on wrong baseline", threw)
            assertTrue("Output file must be deleted on patch failure", !outFile.exists())
        } finally {
            oldFile.delete()
            patchFile.delete()
            outFile.delete()
        }
    }

    @Test
    fun apply_roundTripsRealPatchGeneratedByPythonScriptIfPresent() {
        val projectRoot = File(System.getProperty("user.dir") ?: ".").let { dir ->
            if (File(dir, "scripts/abdiff.py").exists()) dir else dir.parentFile
        }
        val script = File(projectRoot, "scripts/abdiff.py")
        if (!script.exists()) return

        val oldFile = File.createTempFile("abdiff-py-old-", ".bin")
        val newFile = File.createTempFile("abdiff-py-new-", ".bin")
        val patchFile = File.createTempFile("abdiff-py-patch-", ".abdiff")
        val rebuiltFile = File.createTempFile("abdiff-py-out-", ".bin")
        try {
            val base = ByteArray(64 * 1024) { ((it * 31 + 17) and 0xFF).toByte() }
            val modified = base.copyOf(65 * 1024)
            // Keep first 32KB identical (COPY), perturb a middle region (ADD_DIFF), append new tail (LITERAL)
            for (k in 33_000 until 36_000 step 17) modified[k] = (modified[k] + 3).toByte()
            for (k in 64 * 1024 until 65 * 1024) modified[k] = ((k * 13) and 0xFF).toByte()
            oldFile.writeBytes(base)
            newFile.writeBytes(modified)

            val proc = ProcessBuilder(
                "python3",
                script.absolutePath,
                "diff",
                oldFile.absolutePath,
                newFile.absolutePath,
                patchFile.absolutePath
            ).redirectErrorStream(true).start()
            val exitCode = proc.waitFor()
            if (exitCode != 0) return

            BinaryPatchApplier.apply(oldFile, patchFile, rebuiltFile)
            assertArrayEquals(modified, rebuiltFile.readBytes())
            assertTrue("Patch should be significantly smaller than 65KB target", patchFile.length() < 12 * 1024)
        } finally {
            oldFile.delete()
            newFile.delete()
            patchFile.delete()
            rebuiltFile.delete()
        }
    }
}
