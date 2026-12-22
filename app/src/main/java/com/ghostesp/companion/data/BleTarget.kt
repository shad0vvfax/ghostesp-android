package com.ghostesp.companion.data

enum class BleKind(val label: String) {
    Advertiser("Advertiser"),
    AirTag("AirTag"),
    Tracker("Tracker"),
    Skimmer("Skimmer"),
    Beacon("Beacon"),
    Flipper("Flipper"),
    Gatt("GATT"),
    Unknown("BLE"),
}

data class BleDevice(
    val index: Int,
    val name: String?,
    val mac: String,
    val rssi: Int?,
    val vendor: String?,
    val kind: BleKind,
)

enum class BleSpamType(val flag: String, val label: String) {
    Apple("-apple", "Apple"),
    Microsoft("-ms", "MS Swift Pair"),
    Samsung("-samsung", "Samsung"),
    Google("-google", "Google Fast Pair"),
    Random("-random", "Random cycle"),
}
