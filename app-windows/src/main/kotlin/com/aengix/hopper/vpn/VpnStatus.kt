package com.aengix.hopper.vpn

enum class VpnStatus {
    Disconnected,
    Connecting,
    Connected,
    Disconnecting,
}

object VpnStatusBus {
    private val listeners = mutableSetOf<(VpnStatus, String?) -> Unit>()

    @Volatile
    var current: VpnStatus = VpnStatus.Disconnected
        private set

    @Volatile
    var lastError: String? = null
        private set

    fun update(status: VpnStatus, error: String? = null) {
        current = status
        if (error != null) lastError = error
        listeners.toList().forEach { it(status, error) }
    }

    fun addListener(listener: (VpnStatus, String?) -> Unit) {
        listeners += listener
        listener(current, lastError)
    }

    fun removeListener(listener: (VpnStatus, String?) -> Unit) {
        listeners -= listener
    }
}
