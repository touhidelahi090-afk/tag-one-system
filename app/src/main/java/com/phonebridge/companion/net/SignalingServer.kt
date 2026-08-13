package com.phonebridge.companion.net

import com.phonebridge.companion.model.PairedDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket

/**
 * Listens for the PC's incoming signaling connection and speaks the same
 * newline-delimited JSON protocol as SignalingClient.cs / PairingService.cs on the
 * Windows side:
 *
 *  PC -> phone (first line): {"type":"auth","deviceId":"<pc-generated-id>","token":"<shared secret>"}
 *  phone -> PC:               {"ok":true} | {"ok":false}
 *  PC -> phone (anytime):     {"type":"control","command":"mic_mute","value":true}
 *  phone -> PC (anytime):     {"type":"webrtc-offer","sdp":"..."} / "webrtc-answer" / "webrtc-ice"
 *
 * The webrtc-* message types are this project's extension point — the Windows
 * SignalingClient.cs read loop already has a comment marking where it will dispatch
 * them once the PC-side media pipeline exists; the schema here is this skeleton's
 * proposal, not yet implemented on the PC.
 *
 * NOTE: the paired device's token here is what the *phone* issued during pairing —
 * wait, no: pairing is PC-issued (PairingService.cs on the PC hands out the token).
 * So authentication here means: the PC re-presents the token it was given, and we
 * check it matches what we recorded for this pairing. Only one PC is trusted at a
 * time, matching the "one authorized phone" MVP scope on the PC side, mirrored here
 * as "one authorized PC".
 */
class SignalingServer(
    private val listenPort: Int,
    private val listener: Listener
) {
    interface Listener {
        fun onPcConnected()
        fun onPcDisconnected()
        fun onControlMessage(command: String, value: Boolean)
        fun onWebRtcAnswer(sdp: String)
        fun onWebRtcIce(sdpMid: String?, sdpMLineIndex: Int, candidate: String)
        /** Return true if the presented token matches the paired device's token. */
        fun validateAuth(deviceId: String, token: String): Boolean
    }

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var sessionJob: Job? = null

    @Volatile
    private var activeWriter: OutputStreamWriter? = null

    @Volatile
    private var activeSocket: Socket? = null

    fun start(scope: CoroutineScope) {
        stop()
        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                val server = ServerSocket(listenPort)
                serverSocket = server
                while (true) {
                    val socket = server.accept()
                    // MVP scope: one connection at a time. A new incoming connection
                    // replaces whatever session (if any) is currently active.
                    sessionJob?.cancel()
                    sessionJob = launch(Dispatchers.IO) { handleSession(socket) }
                }
            } catch (_: Exception) {
                // ServerSocket closed via stop(), or a transient bind/accept failure.
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        sessionJob?.cancel()
        runCatching { activeSocket?.close() }
        runCatching { serverSocket?.close() }
        activeWriter = null
        activeSocket = null
        serverSocket = null
    }

    /** Send a line to the currently-connected PC, if any. No-op if nothing is connected. */
    fun send(message: JSONObject) {
        val writer = activeWriter ?: return
        try {
            synchronized(writer) {
                writer.write(message.toString() + "\n")
                writer.flush()
            }
        } catch (_: Exception) {
            // The accept-loop's read side will notice the same failure and fire onPcDisconnected.
        }
    }

    fun sendWebRtcOffer(sdp: String) = send(JSONObject().apply {
        put("type", "webrtc-offer")
        put("sdp", sdp)
    })

    fun sendWebRtcIce(sdpMid: String?, sdpMLineIndex: Int, candidate: String) = send(JSONObject().apply {
        put("type", "webrtc-ice")
        put("sdpMid", sdpMid)
        put("sdpMLineIndex", sdpMLineIndex)
        put("candidate", candidate)
    })

    private suspend fun handleSession(socket: Socket) {
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
        val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)

        try {
            val authLine = reader.readLine() ?: return
            val authMsg = JSONObject(authLine)
            if (authMsg.optString("type") != "auth") return

            val deviceId = authMsg.optString("deviceId")
            val token = authMsg.optString("token")
            val ok = listener.validateAuth(deviceId, token)

            withContext(Dispatchers.IO) {
                writer.write(JSONObject().put("ok", ok).toString() + "\n")
                writer.flush()
            }
            if (!ok) return

            activeSocket = socket
            activeWriter = writer
            listener.onPcConnected()

            while (true) {
                val line = reader.readLine() ?: break
                dispatchIncoming(line)
            }
        } catch (_: Exception) {
            // Falls through to onPcDisconnected below regardless of the reason.
        } finally {
            if (activeSocket === socket) {
                activeSocket = null
                activeWriter = null
            }
            runCatching { socket.close() }
            listener.onPcDisconnected()
        }
    }

    private fun dispatchIncoming(line: String) {
        val msg = try {
            JSONObject(line)
        } catch (_: Exception) {
            return
        }

        when (msg.optString("type")) {
            "control" -> {
                val command = msg.optString("command")
                val value = msg.optBoolean("value")
                listener.onControlMessage(command, value)
            }
            "webrtc-answer" -> listener.onWebRtcAnswer(msg.optString("sdp"))
            "webrtc-ice" -> listener.onWebRtcIce(
                sdpMid = msg.optString("sdpMid", null),
                sdpMLineIndex = msg.optInt("sdpMLineIndex", 0),
                candidate = msg.optString("candidate")
            )
            // Unknown message types are ignored, matching the PC read loop's tolerance.
        }
    }
}

fun PairedDevice.matchesAuth(presentedDeviceId: String, presentedToken: String): Boolean =
    presentedToken == sharedTokenBase64
