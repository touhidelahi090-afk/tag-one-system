package com.phonebridge.companion.net

import com.phonebridge.companion.model.PairedDevice
import com.phonebridge.companion.model.PcPairingInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket

sealed class PairingResult {
    data class Success(val device: PairedDevice) : PairingResult()
    data class Failure(val reason: String) : PairingResult()
}

/**
 * One-shot client side of the pairing handshake. Matches PairingService.cs on the PC:
 * we open a TCP connection to the host:port from the QR/manual entry, send one JSON
 * line with our deviceId/deviceName/pin, and read back one JSON line with the result.
 */
class PairingClient(
    private val deviceId: String,
    private val deviceName: String
) {
    suspend fun pair(pcInfo: PcPairingInfo): PairingResult = withContext(Dispatchers.IO) {
        try {
            withTimeout(8000) {
                Socket().use { socket ->
                    socket.connect(java.net.InetSocketAddress(pcInfo.host, pcInfo.port), 5000)

                    val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
                    val request = JSONObject().apply {
                        put("deviceId", deviceId)
                        put("deviceName", deviceName)
                        put("pin", pcInfo.pin)
                    }
                    writer.write(request.toString() + "\n")
                    writer.flush()

                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    val responseLine = reader.readLine()
                        ?: return@withTimeout PairingResult.Failure("PC closed the connection")

                    val response = JSONObject(responseLine)
                    val ok = response.optBoolean("ok", false)
                    if (!ok) {
                        return@withTimeout PairingResult.Failure(response.optString("reason", "pairing_rejected"))
                    }

                    val token = response.getString("token")
                    val now = System.currentTimeMillis()
                    PairingResult.Success(
                        PairedDevice(
                            deviceId = deviceId,
                            deviceName = deviceName,
                            pcHost = pcInfo.host,
                            pcSignalingPort = pcInfo.port,
                            sharedTokenBase64 = token,
                            pairedAtEpochMs = now,
                            lastConnectedEpochMs = now
                        )
                    )
                }
            }
        } catch (e: Exception) {
            PairingResult.Failure(e.message ?: e::class.java.simpleName)
        }
    }
}
