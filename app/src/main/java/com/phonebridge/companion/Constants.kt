package com.phonebridge.companion

/**
 * Mirrors PhoneBridgeLauncher/Constants.cs on the Windows side. Keep these in sync —
 * they define the wire protocol both apps speak.
 */
object Constants {
    /** UDP port we broadcast "I'm here" announcements on; the PC listens here. */
    const val DISCOVERY_BROADCAST_PORT = 47601

    /** TCP port the PC listens on for pairing and signaling (SDP/ICE ride the same connection). */
    const val SIGNALING_PORT = 47602

    const val PROTOCOL_VERSION = 1

    const val DISCOVERY_MESSAGE_TYPE = "phonebridge-announce"
    const val PAIR_MESSAGE_TYPE = "phonebridge-pair"

    /** How often we send discovery announcements while unpaired or disconnected. */
    const val DISCOVERY_ANNOUNCE_INTERVAL_MS = 3000L

    const val PREFS_FILE_NAME = "phonebridge_secure_prefs"
    const val PREF_KEY_PAIRED_DEVICE = "paired_device_json"

    const val NOTIFICATION_CHANNEL_ID = "phonebridge_streaming"
    const val NOTIFICATION_ID = 1001
}
