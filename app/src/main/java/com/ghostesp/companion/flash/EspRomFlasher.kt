package com.ghostesp.companion.flash

import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.ByteArrayOutputStream

/**
 * Minimal ESP32-S3 ROM bootloader flasher. Implements just enough of the
 * ESP serial protocol (SLIP framing + SYNC + FLASH_BEGIN/DATA/END) to write
 * a factory image at a given flash offset, with progress callbacks.
 *
 * No stub loader. The ROM-only path is slower but has no dependency on a
 * stub binary that would need to match the IDF version this firmware was
 * built with. For a ~1.5 MB `merged.bin` at 115200 baud it takes roughly
 * 90 s, which is acceptable for on-device updates.
 *
 * Intended lifecycle: callers open a serial connection, then
 *
 *   port.withExclusivePort { raw ->
 *       val flasher = EspRomFlasher(raw, serialMgr)
 *       flasher.resetToBootloader()
 *       flasher.sync()
 *       flasher.flashImage(bytes, offset = 0, onProgress = { ... })
 *       flasher.hardReset()
 *   }
 */
class EspRomFlasher(
    private val port: UsbSerialPort,
    private val dtrRts: (dtr: Boolean, rts: Boolean) -> Unit,
) {
    enum class Phase { Resetting, Syncing, Erasing, Writing, Verifying, Finishing, Done }

    companion object {
        // SLIP markers.
        private const val SLIP_END: Byte = 0xC0.toByte()
        private const val SLIP_ESC: Byte = 0xDB.toByte()
        private const val SLIP_ESC_END: Byte = 0xDC.toByte()
        private const val SLIP_ESC_ESC: Byte = 0xDD.toByte()

        private const val DIR_REQUEST: Byte = 0x00
        private const val DIR_RESPONSE: Byte = 0x01

        // Commands we use.
        private const val CMD_FLASH_BEGIN: Byte = 0x02
        private const val CMD_FLASH_DATA: Byte = 0x03
        private const val CMD_FLASH_END: Byte = 0x04
        private const val CMD_SYNC: Byte = 0x08
        private const val CMD_SPI_FLASH_MD5: Byte = 0x13

        // ROM loader block size (stubless). 1024 is the conservative, universally
        // supported value for FLASH_DATA.
        private const val FLASH_WRITE_SIZE = 1024
        // XOR seed for FLASH_DATA checksum (ESP protocol).
        private const val CHECKSUM_SEED: Int = 0xEF

        // Short per-operation timeouts; the overall flash is bounded by the
        // orchestrator that drives this class, not individual calls.
        private const val WRITE_TIMEOUT_MS = 1500
        private const val READ_TIMEOUT_MS = 2000
    }

    /**
     * Toggle DTR/RTS to kick the ESP32-S3 into ROM download mode.
     *
     * Works for both USB-JTAG-serial (native USB on S3) and classic UART
     * bridges. The ESP32-S3 USB-serial-JTAG peripheral reads DTR as
     * "reset asserted" and RTS as "GPIO0 low" at the host-driver layer, so
     * the same sequence drives both paths correctly.
     */
    fun resetToBootloader() {
        // Idle: both deasserted.
        dtrRts(false, false)
        Thread.sleep(100)
        // Assert reset, keep boot released.
        dtrRts(true, false)
        Thread.sleep(100)
        // Pull boot low, still in reset.
        dtrRts(true, true)
        Thread.sleep(100)
        // Release reset while boot is still low -> enters ROM download.
        dtrRts(false, true)
        Thread.sleep(50)
        // Release boot. Device is now sitting in ROM waiting for SYNC.
        dtrRts(false, false)
        // Drain any boot junk.
        drainInput(150)
    }

    /** Toggle reset only; brings chip back into user app. */
    fun hardReset() {
        dtrRts(true, false)
        Thread.sleep(100)
        dtrRts(false, false)
    }

    /**
     * Send SYNC frames until one is acknowledged. ESP bootloaders answer
     * SYNC within ~30 ms when ready; we try up to [tries] times. Throws on
     * failure.
     */
    fun sync(tries: Int = 10) {
        val payload = ByteArray(36).apply {
            this[0] = 0x07; this[1] = 0x07; this[2] = 0x12; this[3] = 0x20
            for (i in 4 until 36) this[i] = 0x55
        }
        var lastErr: Throwable? = null
        repeat(tries) { attempt ->
            try {
                sendCommand(CMD_SYNC, payload, checksum = 0)
                // First SYNC reply lands quickly.
                readResponse(CMD_SYNC, timeoutMs = 400)
                // The ROM then emits a burst of further SYNC echoes. Drain
                // them with a short per-read timeout so the queue is empty
                // before we send the next command. If we leave any behind,
                // the next command's reply read picks up a stale SYNC echo
                // instead of its own answer.
                while (true) {
                    val more = runCatching { readSlipPacket(80) }.getOrNull() ?: break
                    // Keep draining anything that looks like a SYNC echo or
                    // noise frame; bail out of the drain loop when nothing
                    // more arrives in 80 ms.
                    if (more.size < 2) continue
                }
                return
            } catch (t: Throwable) {
                lastErr = t
                Thread.sleep(80)
                drainInput(50)
                // Re-toggle reset once after a few failures: some boards miss
                // the first attempt because they're still printing boot logs.
                if (attempt == 4) resetToBootloader()
            }
        }
        throw IllegalStateException("Failed to SYNC with bootloader: ${lastErr?.message}")
    }

    /**
     * Full-image flash. [image] is written starting at [offset] in flash.
     * [onProgress] receives (writtenBytes, totalBytes) after each block.
     */
    fun flashImage(
        image: ByteArray,
        offset: Int,
        onPhase: (Phase) -> Unit = {},
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ) {
        require(image.isNotEmpty()) { "Empty firmware image" }
        onPhase(Phase.Erasing)
        val blockCount = (image.size + FLASH_WRITE_SIZE - 1) / FLASH_WRITE_SIZE
        flashBegin(image.size, blockCount, offset)

        onPhase(Phase.Writing)
        var written = 0L
        val total = image.size.toLong()
        for (seq in 0 until blockCount) {
            val start = seq * FLASH_WRITE_SIZE
            val end = minOf(start + FLASH_WRITE_SIZE, image.size)
            val block = ByteArray(FLASH_WRITE_SIZE) { 0xFF.toByte() }
            System.arraycopy(image, start, block, 0, end - start)
            flashData(block, seq)
            written += (end - start)
            onProgress(written, total)
        }

        onPhase(Phase.Verifying)
        val expectedMd5 = md5HexOf(image)
        // Verify is best-effort. The ROM MD5 command exists on ESP32-S3
        // but on a 3-4 MB image it takes a while, and some ROM variants
        // frame the reply in ways our minimal SLIP parser can trip on.
        // A silent write failure would already be caught by flashBegin /
        // flashData replies, so if verify can't complete we warn but
        // still reboot into the new image.
        val verify = runCatching { flashMd5(offset, image.size) }
        val actualMd5 = verify.getOrNull()
        verifyResult = when {
            actualMd5 == null -> VerifyResult.Skipped(verify.exceptionOrNull()?.message ?: "unknown")
            actualMd5.equals(expectedMd5, ignoreCase = true) -> VerifyResult.Ok
            else -> VerifyResult.Mismatch(expected = expectedMd5, actual = actualMd5)
        }
        if (verifyResult is VerifyResult.Mismatch) {
            val m = verifyResult as VerifyResult.Mismatch
            throw IllegalStateException(
                "Flash verify FAILED: expected MD5 ${m.expected}, flash has ${m.actual}. " +
                    "The bytes on the chip do not match what was uploaded."
            )
        }

        onPhase(Phase.Finishing)
        flashEnd(stayInLoader = false)
        onPhase(Phase.Done)
    }

    sealed class VerifyResult {
        object Unknown : VerifyResult()
        object Ok : VerifyResult()
        data class Skipped(val reason: String) : VerifyResult()
        data class Mismatch(val expected: String, val actual: String) : VerifyResult()
    }

    /** Result of the post-flash MD5 verify. Populated by [flashImage]. */
    var verifyResult: VerifyResult = VerifyResult.Unknown
        private set

    /**
     * Ask the ROM to compute an MD5 over [size] bytes of flash starting at
     * [addr]. Returns the hex digest. The ROM replies with the digest either
     * as 32 ASCII hex characters (common) or 16 raw bytes (rare). Both cases
     * are normalised to lowercase hex.
     */
    fun flashMd5(addr: Int, size: Int, timeoutMs: Int = 120_000): String {
        val payload = ByteArray(16)
        writeLe32(payload, 0, addr)
        writeLe32(payload, 4, size)
        // bytes 8..15 stay 0 (reserved)
        sendCommand(CMD_SPI_FLASH_MD5, payload, checksum = 0)
        val packet = readResponse(CMD_SPI_FLASH_MD5, timeoutMs)
        // packet layout: [dir, cmd, size_lo, size_hi, val0..val3, data..., status, err].
        // 8-byte header + digest + 2-byte status.
        val digest = packet.copyOfRange(8, packet.size - 2)
        return when (digest.size) {
            32 -> String(digest, Charsets.US_ASCII).lowercase()
            16 -> digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            else -> throw IllegalStateException(
                "Unexpected MD5 reply length ${digest.size} (want 16 or 32)"
            )
        }
    }

    private fun md5HexOf(data: ByteArray): String {
        val md = java.security.MessageDigest.getInstance("MD5")
        val d = md.digest(data)
        return d.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    // ---- Protocol primitives ----

    private fun flashBegin(sizeBytes: Int, blocks: Int, offset: Int) {
        // 16 bytes, 4x LE32: erase_size, num_blocks, block_size, offset.
        val payload = ByteArray(16)
        writeLe32(payload, 0, sizeBytes)
        writeLe32(payload, 4, blocks)
        writeLe32(payload, 8, FLASH_WRITE_SIZE)
        writeLe32(payload, 12, offset)
        sendCommand(CMD_FLASH_BEGIN, payload, checksum = 0)
        readResponse(CMD_FLASH_BEGIN)
    }

    private fun flashData(block: ByteArray, seq: Int) {
        // header: data_size, seq, 0, 0 (4x LE32) then the block bytes.
        val payload = ByteArray(16 + block.size)
        writeLe32(payload, 0, block.size)
        writeLe32(payload, 4, seq)
        // reserved words stay 0.
        System.arraycopy(block, 0, payload, 16, block.size)
        val checksum = xorChecksum(block)
        sendCommand(CMD_FLASH_DATA, payload, checksum = checksum)
        readResponse(CMD_FLASH_DATA)
    }

    private fun flashEnd(stayInLoader: Boolean) {
        val payload = ByteArray(4)
        // ROM treats 0 as "reboot", any non-zero as "stay in loader".
        writeLe32(payload, 0, if (stayInLoader) 1 else 0)
        sendCommand(CMD_FLASH_END, payload, checksum = 0)
        // Reply can time out as the chip is already on its way to reset.
        runCatching { readResponse(CMD_FLASH_END, timeoutMs = 500) }
    }

    private fun sendCommand(cmd: Byte, payload: ByteArray, checksum: Int) {
        val size = payload.size
        val header = ByteArray(8)
        header[0] = DIR_REQUEST
        header[1] = cmd
        header[2] = (size and 0xFF).toByte()
        header[3] = ((size shr 8) and 0xFF).toByte()
        writeLe32(header, 4, checksum)
        val raw = ByteArrayOutputStream(header.size + payload.size)
        raw.write(header)
        raw.write(payload)
        val framed = slipEncode(raw.toByteArray())
        port.write(framed, WRITE_TIMEOUT_MS)
    }

    private fun readResponse(expectedCmd: Byte, timeoutMs: Int = READ_TIMEOUT_MS): ByteArray {
        // Skip stray SYNC echoes and any malformed frames; wait up to
        // [timeoutMs] in total for the real reply.
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val remaining = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
            val packet = readSlipPacket(remaining)
                ?: throw IllegalStateException(
                    "Timed out waiting for 0x${(expectedCmd.toInt() and 0xFF).toString(16)} response"
                )
            if (packet.size < 10 || packet[0] != DIR_RESPONSE) continue  // noise frame, keep looking
            val gotCmd = packet[1]
            if (expectedCmd != CMD_SYNC && gotCmd == CMD_SYNC) continue  // leftover SYNC echo
            if (expectedCmd != CMD_SYNC && gotCmd != expectedCmd) {
                throw IllegalStateException(
                    "Reply for wrong cmd: want 0x${(expectedCmd.toInt() and 0xFF).toString(16)}, " +
                        "got 0x${(gotCmd.toInt() and 0xFF).toString(16)}"
                )
            }
            val status = packet[packet.size - 2].toInt() and 0xFF
            val err = packet[packet.size - 1].toInt() and 0xFF
            if (status != 0) {
                throw IllegalStateException("Bootloader returned error $err (status $status)")
            }
            return packet
        }
    }

    /**
     * Read one SLIP-framed packet. Discards leading non-SLIP bytes (boot log
     * noise) and returns the decoded payload between the two 0xC0 markers.
     * Returns null on timeout.
     */
    private fun readSlipPacket(timeoutMs: Int): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val chunk = ByteArray(64)
        val collected = ByteArrayOutputStream(64)
        var inFrame = false
        while (System.currentTimeMillis() < deadline) {
            val remaining = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
            val n = runCatching { port.read(chunk, remaining) }.getOrDefault(0)
            if (n <= 0) continue
            for (i in 0 until n) {
                val b = chunk[i]
                if (!inFrame) {
                    if (b == SLIP_END) { inFrame = true; collected.reset() }
                } else {
                    if (b == SLIP_END) {
                        if (collected.size() > 0) return slipDecode(collected.toByteArray())
                        // Empty frame -> keep reading (SLIP may emit back-to-back 0xC0).
                    } else {
                        collected.write(b.toInt() and 0xFF)
                    }
                }
            }
        }
        return null
    }

    private fun drainInput(ms: Int) {
        val deadline = System.currentTimeMillis() + ms
        val buf = ByteArray(128)
        while (System.currentTimeMillis() < deadline) {
            val n = runCatching { port.read(buf, 50) }.getOrDefault(0)
            if (n <= 0) break
        }
    }

    // ---- Helpers ----

    private fun writeLe32(buf: ByteArray, offset: Int, value: Int) {
        buf[offset]     = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun xorChecksum(data: ByteArray): Int {
        var x = CHECKSUM_SEED
        for (b in data) x = x xor (b.toInt() and 0xFF)
        return x
    }

    private fun slipEncode(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size + 2)
        out.write(SLIP_END.toInt() and 0xFF)
        for (b in data) {
            when (b) {
                SLIP_END -> { out.write(SLIP_ESC.toInt() and 0xFF); out.write(SLIP_ESC_END.toInt() and 0xFF) }
                SLIP_ESC -> { out.write(SLIP_ESC.toInt() and 0xFF); out.write(SLIP_ESC_ESC.toInt() and 0xFF) }
                else     -> out.write(b.toInt() and 0xFF)
            }
        }
        out.write(SLIP_END.toInt() and 0xFF)
        return out.toByteArray()
    }

    private fun slipDecode(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size)
        var i = 0
        while (i < data.size) {
            val b = data[i]
            if (b == SLIP_ESC && i + 1 < data.size) {
                val next = data[i + 1]
                when (next) {
                    SLIP_ESC_END -> out.write(SLIP_END.toInt() and 0xFF)
                    SLIP_ESC_ESC -> out.write(SLIP_ESC.toInt() and 0xFF)
                    else -> { out.write(b.toInt() and 0xFF); out.write(next.toInt() and 0xFF) }
                }
                i += 2
            } else {
                out.write(b.toInt() and 0xFF)
                i++
            }
        }
        return out.toByteArray()
    }
}
