package com.phonebridge.companion.model

import org.json.JSONObject

/**
 * Our side of the pairing record. Mirrors PhoneBridgeLauncher.Models.PairedDevice,
 * but from the phone's point of view: the "remote" here is the PC.
 */
data class PairedDevice(
    val deviceId: String,       // stable per-install UUID for *this phone*
    val deviceName: String,     // this phone's display name, e.g. "Alex's Pixel"
    val pcHost: String,         // last-known LAN IP of the PC
    val pcSignalingPort: Int,
    val sharedTokenBase64: String,
    val pairedAtEpochMs: Long,
    val lastConnectedEpochMs: Long
) {
    fun toJson(): String = JSONObject().apply {
        put("deviceId", deviceId)
        put("deviceName", deviceName)
        put("pcHost", pcHost)
        put("pcSignalingPort", pcSignalingPort)
        put("sharedTokenBase64", sharedTokenBase64)
        put("pairedAtEpochMs", pairedAtEpochMs)
        put("lastConnectedEpochMs", lastConnectedEpochMs)
    }.toString()

    companion object {
        fun fromJson(raw: String): PairedDevice? = try {
            val j = JSONObject(raw)
            PairedDevice(
                deviceId = j.getString("deviceId"),
                deviceName = j.getString("deviceName"),
                pcHost = j.getString("pcHost"),
                pcSignalingPort = j.getInt("pcSignalingPort"),
                sharedTokenBase64 = j.getString("sharedTokenBase64"),
                pairedAtEpochMs = j.optLong("pairedAtEpochMs"),
                lastConnectedEpochMs = j.optLong("lastConnectedEpochMs")
            )
        } catch (_: Exception) {
            null
        }
    }
}
