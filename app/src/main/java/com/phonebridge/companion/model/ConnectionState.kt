package com.phonebridge.companion.model

/** Mirrors PhoneBridgeLauncher.Models.ConnectionState on the Windows side. */
enum class ConnectionState {
    DISCONNECTED,
    DISCOVERING,
    PAIRING,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}
