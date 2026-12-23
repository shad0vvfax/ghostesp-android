package com.ghostesp.companion.flash

sealed class FlashState {
    object Idle : FlashState()
    data class Preparing(val message: String) : FlashState()
    object Resetting : FlashState()
    object Syncing : FlashState()
    object Erasing : FlashState()
    data class Writing(val written: Long, val total: Long) : FlashState() {
        val percent: Int get() = if (total <= 0) 0 else ((written * 100) / total).toInt()
    }
    object Verifying : FlashState()
    object Finishing : FlashState()
    data class Done(
        val wroteBytes: Long,
        val tookMs: Long,
        val verified: Boolean,
        val verifyNote: String? = null,
    ) : FlashState()
    data class Error(val message: String) : FlashState()
}
