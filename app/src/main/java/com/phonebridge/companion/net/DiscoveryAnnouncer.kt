package com.phonebridge.companion.net

import com.phonebridge.companion.Constants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Broadcasts "I'm here" UDP announcements on the LAN so the PC can find us again after
 * a DHCP renewal or Wi-Fi switch without repeating the PIN/QR pairing flow. Matches the
 * packet shape DiscoveryService.cs on the PC listens for.
 *
 * Note: on Android this only reaches devices on the same Wi-Fi subnet, and some routers
 * with AP/client isolation enabled will block it entirely — that's a real limitation to
 * flag to users, not just this skeleton.
 */
class DiscoveryAnnouncer(
    private val deviceId: String,
    private val deviceName: String,
    private val myListenPort: Int
) {
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            val socket = DatagramSocket().apply { broadcast = true }
            val payload = JSONObject().apply {
                put("type", Constants.DISCOVERY_MESSAGE_TYPE)
                put("deviceId", deviceId)
                put("deviceName", deviceName)
                put("port", myListenPort)
                put("protocolVersion", Constants.PROTOCOL_VERSION)
            }.toString().toByteArray(Charsets.UTF_8)

            val broadcastAddress = InetAddress.getByName("255.255.255.255")

            try {
                while (isActive) {
                    try {
                        val packet = DatagramPacket(
                            payload, payload.size, broadcastAddress, Constants.DISCOVERY_BROADCAST_PORT
                        )
                        socket.send(packet)
                    } catch (_: Exception) {
                        // Best-effort; network may be momentarily unavailable. Just retry next tick.
                    }
                    delay(Constants.DISCOVERY_ANNOUNCE_INTERVAL_MS)
                }
            } finally {
                socket.close()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
