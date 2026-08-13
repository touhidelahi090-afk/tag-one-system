package com.phonebridge.companion.model

import com.phonebridge.companion.Constants
import org.json.JSONObject

/**
 * What the QR code (or manually-entered host/port/PIN) gives us. Matches the JSON
 * PairingService.cs on the Windows side renders into the QR:
 *
 * { "type": "phonebridge-pair", "protocolVersion": 1, "host": "192.168.1.23",
 *   "port": 47602, "pin": "123456" }
 */
data class PcPairingInfo(
    val host: String,
    val port: Int,
    val pin: String,
    val protocolVersion: Int
) {
    companion object {
        /** Returns null if [raw] isn't a well-formed phonebridge-pair payload. */
        fun parseQrPayload(raw: String): PcPairingInfo? {
            return try {
                val json = JSONObject(raw)
                if (json.optString("type") != "phonebridge-pair") return null
                PcPairingInfo(
                    host = json.getString("host"),
                    port = json.getInt("port"),
                    pin = json.getString("pin"),
                    protocolVersion = json.optInt("protocolVersion", 1)
                )
            } catch (_: Exception) {
                null
            }
        }

        /** Used when the user types the PIN manually instead of scanning; host/port come
         * from a discovery announcement or manual entry, since the PIN alone doesn't carry them. */
        fun manual(host: String, port: Int, pin: String) =
            PcPairingInfo(host = host, port = port, pin = pin, protocolVersion = Constants.PROTOCOL_VERSION)
    }
}
