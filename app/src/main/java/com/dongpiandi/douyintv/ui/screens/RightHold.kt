package com.dongpiandi.douyintv.ui.screens

internal class RightHold {
    var pressed: Boolean = false
        private set

    var fastForwarding: Boolean = false
        private set

    fun press(): Boolean {
        if (pressed) return false
        pressed = true
        return true
    }

    fun fire(): Boolean {
        if (!pressed || fastForwarding) return false
        fastForwarding = true
        return true
    }

    fun release(): Release {
        val result = Release(
            tap = pressed && !fastForwarding,
            wasFastForwarding = fastForwarding,
        )
        pressed = false
        fastForwarding = false
        return result
    }

    fun cancel(): Boolean {
        val wasFastForwarding = fastForwarding
        pressed = false
        fastForwarding = false
        return wasFastForwarding
    }

    fun speed(normalSpeed: Float): Float =
        if (fastForwarding) SPEED else normalSpeed

    data class Release(
        val tap: Boolean,
        val wasFastForwarding: Boolean,
    )

    companion object {
        const val DELAY_MS = 500L
        const val SPEED = 2f
    }
}
