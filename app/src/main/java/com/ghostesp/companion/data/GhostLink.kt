package com.ghostesp.companion.data

/**
 * GhostLink is GhostESP's wired board-to-board UART protocol
 * (`main/core/esp_comm_manager.c`). Two boards paired over configurable
 * TX/RX pins (default IO6/IO7 at 921600 baud) can forward commands to
 * each other via `commsend <cmd>`, which lets a board that lacks a
 * capability (e.g. the C5 has no USB-OTG for BadUSB, the S3 has no
 * 5 GHz radio) delegate to a peer that has it.
 *
 * The firmware already ships every command we need; this file just
 * models the state the Android companion tracks locally so the UI can
 * show a status chip and a management pane.
 */
enum class GhostLinkState(val label: String) {
    /** No link activity. `commstatus` reported IDLE / UNKNOWN. */
    Idle("Idle"),

    /** `commdiscovery` running; firmware is listening for peers on the UART. */
    Scanning("Scanning"),

    /** Handshake in progress -- transient, usually sub-second. */
    Handshake("Handshake"),

    /** Link up. `commsend` works, remote scans and attacks can be issued. */
    Connected("Connected"),

    /** Firmware reported COMM_STATE_ERROR. Discovery usually clears it. */
    Error("Error");

    companion object {
        /**
         * Map the string the firmware prints after "Communication Status: "
         * (see cmd_comm.c:handle_comm_status) to our enum. Unknown values
         * resolve to Idle so the UI shows something safe.
         */
        fun fromFirmware(token: String): GhostLinkState = when (token.trim().uppercase()) {
            "SCANNING" -> Scanning
            "HANDSHAKE" -> Handshake
            "CONNECTED" -> Connected
            "ERROR" -> Error
            else -> Idle
        }
    }
}

/**
 * Snapshot of the GhostLink link as the Android companion sees it.
 *
 * @param state current link state from the last `commstatus` poll or
 *   inferred from an event line (Discovered / Connected / Disconnected).
 * @param peerName peer we're currently paired with (or just discovered).
 *   null when idle. The firmware prints names like "ESP_A1B2C3"; we keep
 *   them verbatim.
 * @param discovered peers heard during the current discovery session.
 *   Cleared on `commdisconnect` and when the user starts a fresh discover.
 *   The firmware auto-connects to the lexicographically-smaller peer
 *   name, so these entries are often transient -- useful mainly when
 *   several boards are in the room and the user wants to pick one.
 */
data class GhostLinkStatus(
    val state: GhostLinkState = GhostLinkState.Idle,
    val peerName: String? = null,
    val discovered: Set<String> = emptySet(),
)
