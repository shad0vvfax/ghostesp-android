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

    enum class ChipType(val displayName: String, val extendedFlashBegin: Boolean) {
        Esp32("ESP32",          extendedFlashBegin = false),
        Esp32S2("ESP32-S2",     extendedFlashBegin = true),
        Esp32S3("ESP32-S3",     extendedFlashBegin = true),
        Esp32C3("ESP32-C3",     extendedFlashBegin = true),
        Esp32C5("ESP32-C5",     extendedFlashBegin = true),
        Esp32C6("ESP32-C6",     extendedFlashBegin = true),
        Esp8266("ESP8266",      extendedFlashBegin = false),
        // Fallback for an unknown post-2020 chip. Extended FLASH_BEGIN
        // works on every non-ESP32/ESP8266 ROM; defaulting to it here
        // is safer than guessing 16 bytes and silently dropping writes.
        Unknown("ESP32-like",   extendedFlashBegin = true),
    }

    /** Last chip detected by [detectChip]; null until detected. */
    var chip: ChipType? = null
        private set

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
        private const val CMD_READ_REG: Byte = 0x0A
        private const val CMD_SPI_SET_PARAMS: Byte = 0x0B
        private const val CMD_SPI_ATTACH: Byte = 0x0D
        private const val CMD_WRITE_REG: Byte = 0x09
        private const val CMD_ERASE_FLASH: Byte = 0xD0.toByte()
        private const val CMD_SPI_FLASH_MD5: Byte = 0x13

        // RTC "force download mode" bit (ESP32-S3). Entry via the USB-JTAG
        // ROM handler or our reboot_dl command sets it, and it SURVIVES
        // software resets -- so a plain FLASH_END + reboot can leave the
        // chip stuck in download mode on the next boot. esptool clears
        // this before every hard_reset (see esp32s3.py:347, workaround
        // for arduino-esp32#6762). We do the same after FLASH_DATA.
        private const val RTC_CNTL_OPTION1_REG = 0x6000812C.toInt()
        private const val RTC_CNTL_FORCE_DOWNLOAD_BOOT_MASK = 0x1

        // Register the ROM stamps with a per-family magic word at boot.
        // Reading this via READ_REG is the standard esptool chip-detect
        // trick (loader.py:detect_chip). Enough values to distinguish
        // classic ESP32 (which uses 16-byte FLASH_BEGIN) from the newer
        // S2/S3/C3/C6 family (which uses the 20-byte extended form).
        private const val CHIP_DETECT_MAGIC_REG = 0x40001000
        // Known magics from esptool's ROM descriptors. Not exhaustive --
        // anything we don't recognize is treated as "extended" since all
        // post-2020 chips use the 20-byte form; only the original ESP32
        // and ESP8266 want the 16-byte one.
        private const val MAGIC_ESP32    = 0x00F01D83
        private const val MAGIC_ESP8266  = 0xFFF0C101.toInt()
        private val MAGIC_ESP32_S2 = intArrayOf(0x000007C6)
        private val MAGIC_ESP32_S3 = intArrayOf(0x9, 0x000007C7, 0xDD2BD6F7.toInt())
        private val MAGIC_ESP32_C3 = intArrayOf(0x6921506F, 0x1B31506F, 0x4881606F, 0x4361606F)
        private val MAGIC_ESP32_C5 = intArrayOf(0x1101406F, 0x9AC1816F.toInt())
        private val MAGIC_ESP32_C6 = intArrayOf(0x2CE0806F)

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

    /**
     * USB-serial-JTAG-specific reset sequence for the ESP32-S3 (and
     * C3/C6/H2) native USB port. Mirrors esptool's `UsbJtagSerialReset`
     * from esptool/reset.py: a different pattern than the classic UART
     * bridge dance, which the S3's ROM USB-serial-JTAG interrupt
     * handler recognizes and turns into
     *     RTC_CNTL_FORCE_DOWNLOAD_BOOT = 1
     *     esp_restart()
     * -- the exact same thing the `reboot_dl` command does, but
     * triggered by DTR/RTS line-state changes instead of a text
     * command. Works for ANY firmware built with ESP-IDF's
     * CONFIG_ESP_CONSOLE_USB_SERIAL_JTAG console (GhostESP, stock
     * ESP-IDF apps, Arduino with native USB CDC), because the ROM
     * handler stays live even after firmware boots.
     *
     * Order matters: the comment in esptool/reset.py says
     *   "dtr/rts calls are inverted to go through RTS&DTR CDC control"
     * so don't collapse pairs of setDTR/setRTS into a single
     * [dtrRts] call -- we want the two state changes delivered as
     * separate USB SET_CONTROL_LINE_STATE transactions, same as
     * esptool-js and the web flasher at ghostesp.net do.
     */
    fun resetToBootloaderUsbJtag() {
        // Helpers so the sequence reads like esptool/reset.py line-for-line.
        // Each call issues its own SET_CONTROL_LINE_STATE via the current
        // DTR/RTS state of the port.
        var curDtr = false
        var curRts = false
        fun setDtr(v: Boolean) { curDtr = v; dtrRts(curDtr, curRts) }
        fun setRts(v: Boolean) { curRts = v; dtrRts(curDtr, curRts) }

        setRts(false); setDtr(false)         // idle
        Thread.sleep(100)
        setDtr(true);  setRts(false)         // set IO0
        Thread.sleep(100)
        setRts(true);  setDtr(false)         // reset
        setRts(true)                         // extra RTS (per esptool)
        Thread.sleep(100)
        setDtr(false); setRts(false)         // back to idle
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
    /** A single image + its flash offset, for [writeImages]. */
    data class FlashImage(val offset: Int, val data: ByteArray)

    /**
     * Flash a single image at [offset]. Convenience wrapper around
     * [prepareForWrites] + [writeImages] + [finish] that preserves the
     * original single-file API.
     */
    fun flashImage(
        image: ByteArray,
        offset: Int,
        onPhase: (Phase) -> Unit = {},
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ) {
        require(image.isNotEmpty()) { "Empty firmware image" }
        prepareForWrites()
        writeImages(
            images = listOf(FlashImage(offset, image)),
            onPhase = onPhase,
            onProgress = onProgress,
        )
        finish()
    }

    /**
     * Flash N images in one bootloader session: bootloader @ 0x0,
     * partitions @ 0x8000, app @ 0x10000, etc. Caller must have called
     * [prepareForWrites] first; call [finish] when done.
     *
     * Progress is reported as (bytesWrittenAcrossAllImages, totalBytes).
     */
    fun writeImages(
        images: List<FlashImage>,
        onPhase: (Phase) -> Unit = {},
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ) {
        require(images.isNotEmpty()) { "No images to flash" }
        images.forEachIndexed { i, img ->
            require(img.data.isNotEmpty()) { "Image #$i at offset 0x${img.offset.toString(16)} is empty" }
        }

        val total = images.sumOf { it.data.size.toLong() }
        var writtenAll = 0L
        val firstMd5Probes = mutableListOf<String>()

        for (img in images) {
            onPhase(Phase.Erasing)
            val blockCount = (img.data.size + FLASH_WRITE_SIZE - 1) / FLASH_WRITE_SIZE
            flashBegin(img.data.size, blockCount, img.offset)

            onPhase(Phase.Writing)
            for (seq in 0 until blockCount) {
                val start = seq * FLASH_WRITE_SIZE
                val end = minOf(start + FLASH_WRITE_SIZE, img.data.size)
                val block = ByteArray(FLASH_WRITE_SIZE) { 0xFF.toByte() }
                System.arraycopy(img.data, start, block, 0, end - start)
                flashData(block, seq)
                writtenAll += (end - start)
                onProgress(writtenAll, total)
            }

            // Per-image 4KB proof-of-write. Soft-fails individually.
            val probeLen = minOf(4096, img.data.size)
            val localMd5 = md5HexOf(img.data.copyOfRange(0, probeLen))
            val chipMd5 = runCatching { flashMd5(img.offset, probeLen, timeoutMs = 10_000) }
            firstMd5Probes += when {
                chipMd5.isFailure -> "0x${img.offset.toString(16)}: probe failed (${chipMd5.exceptionOrNull()?.message})"
                !chipMd5.getOrThrow().equals(localMd5, ignoreCase = true) ->
                    "0x${img.offset.toString(16)}: MISMATCH (expected $localMd5, chip has ${chipMd5.getOrThrow()})"
                else -> "0x${img.offset.toString(16)}: ok (${probeLen}B)"
            }
        }
        verifyProbe = firstMd5Probes.joinToString("; ")
    }

    /**
     * Run SPI_ATTACH + SPI_SET_PARAMS so the ROM is ready to accept
     * FLASH_DATA writes. Must be called once before [writeImages].
     * Without SPI_ATTACH the ROM happily acks every FLASH_DATA block
     * and silently drops the writes.
     */
    fun prepareForWrites(flashSizeBytes: Int = FLASH_TOTAL_SIZE) {
        spiAttach()
        spiSetParams(flashSizeBytes)
    }

    /** Send FLASH_END with reboot=true (chip boots the just-written app). */
    fun finish(stayInLoader: Boolean = false) {
        // Clear FORCE_DOWNLOAD_BOOT so the chip boots into firmware rather
        // than back into ROM. Soft-fail: if the register write times out
        // the FLASH_END still proceeds.
        if (!stayInLoader) {
            runCatching { clearForceDownloadBoot() }
        }
        flashEnd(stayInLoader = stayInLoader)
    }

    /**
     * Clear the `RTC_CNTL_FORCE_DOWNLOAD_BOOT` bit via WRITE_REG. Set when
     * entry to ROM happened through the USB-JTAG handler (DTR/RTS
     * sequence on native USB) or our `reboot_dl` command. Survives
     * software resets, so FLASH_END + reboot can boot the chip back
     * into download mode on the next cycle. esptool does this before
     * every hard_reset (esp32s3.py:347).
     */
    private fun clearForceDownloadBoot() {
        // WRITE_REG payload: addr, value, mask, delay_us (all LE32).
        val payload = ByteArray(16)
        writeLe32(payload, 0, RTC_CNTL_OPTION1_REG)
        writeLe32(payload, 4, 0)                           // value = 0
        writeLe32(payload, 8, RTC_CNTL_FORCE_DOWNLOAD_BOOT_MASK)
        writeLe32(payload, 12, 0)                          // no post-write delay
        sendCommand(CMD_WRITE_REG, payload, checksum = 0)
        readResponse(CMD_WRITE_REG, timeoutMs = 2_000)
    }

    /**
     * Full chip erase via the ROM's ERASE_FLASH command (0xD0). Takes
     * tens of seconds on a 16 MB chip. The ROM blocks for the whole
     * operation, so the timeout is generous.
     *
     * Call [prepareForWrites] before this; the SPI controller must be
     * attached for erase to land.
     */
    fun eraseFlash(timeoutMs: Int = 120_000, onPhase: (Phase) -> Unit = {}) {
        onPhase(Phase.Erasing)
        sendCommand(CMD_ERASE_FLASH, ByteArray(0), checksum = 0)
        readResponse(CMD_ERASE_FLASH, timeoutMs = timeoutMs)
        onPhase(Phase.Done)
    }

    /**
     * Identify the chip family by reading its ROM magic register. Needed
     * because classic ESP32 wants a 16-byte FLASH_BEGIN payload and
     * newer chips want a 20-byte extended form. Guesses safely when it
     * sees an unknown magic (treats as extended; worst case the chip is
     * an unknown ESP32-Sx or Cx and 20 bytes is still correct).
     */
    fun detectChip(): ChipType {
        val magic = readReg(CHIP_DETECT_MAGIC_REG)
        val detected = when (magic) {
            MAGIC_ESP32 -> ChipType.Esp32
            MAGIC_ESP8266 -> ChipType.Esp8266
            in MAGIC_ESP32_S2.toList() -> ChipType.Esp32S2
            in MAGIC_ESP32_S3.toList() -> ChipType.Esp32S3
            in MAGIC_ESP32_C3.toList() -> ChipType.Esp32C3
            in MAGIC_ESP32_C5.toList() -> ChipType.Esp32C5
            in MAGIC_ESP32_C6.toList() -> ChipType.Esp32C6
            else -> ChipType.Unknown
        }
        chip = detected
        return detected
    }

    private fun readReg(address: Int, timeoutMs: Int = 2_000): Int {
        val payload = ByteArray(4)
        writeLe32(payload, 0, address)
        sendCommand(CMD_READ_REG, payload, checksum = 0)
        // READ_REG stores the value in the response's `value` field
        // (header bytes 4..7), with payload empty. readResponse already
        // decodes that; grab it from the packet.
        val packet = readResponse(CMD_READ_REG, timeoutMs, respDataLen = 0)
        // packet layout: [dir 1][cmd 1][size 2][value 4][...body...]
        return (packet[4].toInt() and 0xFF) or
               ((packet[5].toInt() and 0xFF) shl 8) or
               ((packet[6].toInt() and 0xFF) shl 16) or
               ((packet[7].toInt() and 0xFF) shl 24)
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
        // Classic ESP32 and ESP8266 want the SHORT 16-byte form (4x LE32).
        // S2/S3/C3/C6/H2 and anything newer want the EXTENDED 20-byte
        // form with a 5th LE32 for `encrypted_write` (0 here). Picking
        // the wrong one silently drops writes (matches esptool
        // loader.py:1188 behavior). If we haven't detected the chip,
        // default to extended -- it's correct for every post-2020 part
        // and the only chips it breaks on are explicitly detected.
        val extended = (chip?.extendedFlashBegin ?: true)
        val payload = ByteArray(if (extended) 20 else 16)
        writeLe32(payload, 0, sizeBytes)
        writeLe32(payload, 4, blocks)
        writeLe32(payload, 8, FLASH_WRITE_SIZE)
        writeLe32(payload, 12, offset)
        if (extended) writeLe32(payload, 16, 0) // encrypted_write = 0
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
