package com.ghostesp.companion.data

enum class TrackingKind { WifiAp, WifiStation, Ble }

data class TrackingTarget(
    val kind: TrackingKind,
    val index: Int,
    val label: String,
    val subLabel: String?,
)

data class RssiSample(val tMs: Long, val rssi: Int)
