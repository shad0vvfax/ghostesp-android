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
    enum class Phase { Resetting, Syncing, Erasing, Writing, Finishing, Done }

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
        private const val CMD_SPI_SET_PARAMS: Byte = 0x0B
        private const val CMD_SPI_ATTACH: Byte = 0x0D
        private const val CMD_SPI_FLASH_MD5: Byte = 0x13

        // ESP32-S3 Lonely Binary S3 Gold: 16 MB external SPI flash.
        private const val FLASH_TOTAL_SIZE = 0x1000000 // 16 MB
        private const val FLASH_BLOCK_SIZE = 64 * 1024
        private const val FLASH_SECTOR_SIZE = 4 * 1024
        private const val FLASH_PAGE_SIZE = 256
        private const val FLASH_STATUS_MASK = 0xFFFF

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

        // ESP32-S3 ROM needs these two before FLASH_BEGIN. Without
        // SPI_ATTACH the ROM accepts FLASH_DATA and acks every block
        // but silently discards the writes (the SPI controller is not
        // hooked up to the ROM download path by default). Without
        // SPI_SET_PARAMS, SPI_FLASH_MD5 times out because the ROM
        // doesn't know the flash geometry.
        spiAttach()
        spiSetParams(FLASH_TOTAL_SIZE)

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

        // Tiny proof-of-write: ask the ROM to hash just the first 4 KB
        // of what we claim we wrote. This is nearly instant and tells us
        // definitively whether the FLASH_DATA blocks actually landed in
        // SPI flash (vs. being acked by something else that isn't the
        // ROM). Soft-fail: if the ROM parse hiccups, log but don't abort.
        val probeLen = minOf(4096, image.size)
        val localMd5 = md5HexOf(image.copyOfRange(0, probeLen))
        val chipMd5 = runCatching { flashMd5(offset, probeLen, timeoutMs = 10_000) }
        verifyProbe = when {
            chipMd5.isFailure -> "probe failed: ${chipMd5.exceptionOrNull()?.message}"
            !chipMd5.getOrThrow().equals(localMd5, ignoreCase = true) ->
                "MISMATCH (expected $localMd5, chip has ${chipMd5.getOrThrow()})"
            else -> "ok (first ${probeLen}B match)"
        }

        onPhase(Phase.Finishing)
        flashEnd(stayInLoader = false)
        onPhase(Phase.Done)
    }

    /** Result of the tiny first-4KB verify probe, set by flashImage. */
    var verifyProbe: String = "not run"
        private set

    private fun flashMd5(addr: Int, size: Int, timeoutMs: Int = 10_000): String {
        val payload = ByteArray(16)
        writeLe32(payload, 0, addr)
        writeLe32(payload, 4, size)
        sendCommand(CMD_SPI_FLASH_MD5, payload, checksum = 0)
        val packet = readResponse(CMD_SPI_FLASH_MD5, timeoutMs, respDataLen = 32)
        // ROM response payload layout: [8-byte header][32 ASCII hex digest]
        // [2 status][2 reserved]. Stub form: [header][16 raw][2 status].
        // Don't guess by total length -- take the first N bytes of payload.
        val body = packet.copyOfRange(8, packet.size)
        fun isAsciiHex(b: Byte): Boolean {
            val c = b.toInt() and 0xFF
            return (c in 0x30..0x39) || (c in 0x61..0x66) || (c in 0x41..0x46)
        }
        return when {
            body.size >= 32 && (0 until 32).all { isAsciiHex(body[it]) } ->
                String(body, 0, 32, Charsets.US_ASCII).lowercase()
            body.size >= 16 ->
                body.copyOfRange(0, 16).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            else -> throw IllegalStateException("MD5 reply too short (${body.size}B)")
        }
    }

    private fun md5HexOf(data: ByteArray): String {
        val md = java.security.MessageDigest.getInstance("MD5")
        return md.digest(data).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    // ---- Protocol primitives ----

    private fun spiAttach() {
        // ESP32-S3 (and every other non-ESP8266 ROM) wants 8-byte payload:
        // first 4 bytes = hspi_arg (0 for the default SPI pins), next 4 = 0.
        val payload = ByteArray(8)
        sendCommand(CMD_SPI_ATTACH, payload, checksum = 0)
        readResponse(CMD_SPI_ATTACH, timeoutMs = 3_000)
    }

    private fun spiSetParams(totalSize: Int) {
        val payload = ByteArray(24)
        writeLe32(payload, 0, 0)                     // fl_id (unused)
        writeLe32(payload, 4, totalSize)             // total size
        writeLe32(payload, 8, FLASH_BLOCK_SIZE)
        writeLe32(payload, 12, FLASH_SECTOR_SIZE)
        writeLe32(payload, 16, FLASH_PAGE_SIZE)
        writeLe32(payload, 20, FLASH_STATUS_MASK)
        sendCommand(CMD_SPI_SET_PARAMS, payload, checksum = 0)
        readResponse(CMD_SPI_SET_PARAMS, timeoutMs = 3_000)
    }

    private fun flashBegin(sizeBytes: Int, blocks: Int, offset: Int) {
        // ESP32-S3 ROM (and every non-ESP32/ESP8266 chip) wants the
        // EXTENDED 20-byte form: the 4x LE32 header + a 5th LE32 for
        // `encrypted_write` (0 here). Sending only 16 bytes made the
        // S3 ROM ack each FLASH_DATA block but silently drop the
        // writes -- matches esptool/loader.py:1188 behavior.
        val payload = ByteArray(20)
        writeLe32(payload, 0, sizeBytes)
        writeLe32(payload, 4, blocks)
        writeLe32(payload, 8, FLASH_WRITE_SIZE)
        writeLe32(payload, 12, offset)
        writeLe32(payload, 16, 0) // encrypted_write = 0
        sendCommand(CMD_FLASH_BEGIN, payload, checksum = 0)
        readResponse(CMD_FLASH_BEGIN, timeoutMs = 30_000) // ROM erases up front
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

    private fun readResponse(
        expectedCmd: Byte,
        timeoutMs: Int = READ_TIMEOUT_MS,
        respDataLen: Int = 0,
    ): ByteArray {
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
            // Response body layout on ESP32-S3 ROM:
            //   [8-byte header][respDataLen bytes][2 status][2 reserved]
            // Status is AFTER respDataLen, not at the end of the packet
            // (the trailing 2 reserved bytes come after). For commands
            // with no response data respDataLen = 0 and status is at
            // packet[8..9].
            val statusOffset = 8 + respDataLen
            if (packet.size < statusOffset + 2) {
                throw IllegalStateException(
                    "Short reply (${packet.size}B, need ${statusOffset + 2})"
                )
            }
            val status = packet[statusOffset].toInt() and 0xFF
            val err = packet[statusOffset + 1].toInt() and 0xFF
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
