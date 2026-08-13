package com.phonebridge.companion.net

import com.phonebridge.companion.data.SecureStorage
import com.phonebridge.companion.model.ConnectionState
import com.phonebridge.companion.model.PairedDevice
import com.phonebridge.companion.model.PcPairingInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Phone-side counterpart to ConnectionManager.cs. Owns the paired-device record,
 * runs the signaling server that the PC dials into, and exposes state + callbacks
 * for the UI and the WebRTC layer.
 */
class ConnectionManager(
    private val storage: SecureStorage,
    private val deviceName: String,
    private val scope: CoroutineScope,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        /** PC connected and authenticated — good time to (re)create the peer connection and send an offer. */
        fun onPcConnected()
        fun onPcDisconnected()
        fun onMicMuteRequested(muted: Boolean)
        fun onCameraPauseRequested(paused: Boolean)
        fun onRemoteAnswer(sdp: String)
        fun onRemoteIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String)
    }

    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    val state: StateFlow<ConnectionState> = _state

    val deviceId: String by lazy { storage.getOrCreateDeviceId() }

    private var pairedDevice: PairedDevice? = null
    private var signalingServer: SignalingServer? = null
    private var discoveryAnnouncer: DiscoveryAnnouncer? = null

    private val listenPort = com.phonebridge.companion.Constants.SIGNALING_PORT

    /** Call once at process/service start. Resumes listening if we're already paired. */
    fun start() {
        pairedDevice = storage.loadPairedDevice()
        if (pairedDevice != null) {
            beginListening()
        } else {
            _state.value = ConnectionState.DISCONNECTED
        }
    }

    fun isPaired(): Boolean = pairedDevice != null

    suspend fun pairWith(pcInfo: PcPairingInfo): PairingResult {
        _state.value = ConnectionState.PAIRING
        val result = PairingClient(deviceId, deviceName).pair(pcInfo)
        if (result is PairingResult.Success) {
            pairedDevice = result.device
            storage.savePairedDevice(result.device)
            beginListening()
        } else {
            _state.value = ConnectionState.ERROR
        }
        return result
    }

    fun unpair() {
        signalingServer?.stop()
        discoveryAnnouncer?.stop()
        storage.clearPairedDevice()
        pairedDevice = null
        _state.value = ConnectionState.DISCONNECTED
    }

    fun sendWebRtcOffer(sdp: String) = signalingServer?.sendWebRtcOffer(sdp)

    fun sendWebRtcIce(sdpMid: String?, sdpMLineIndex: Int, candidate: String) =
        signalingServer?.sendWebRtcIce(sdpMid, sdpMLineIndex, candidate)

    private fun beginListening() {
        val device = pairedDevice ?: return

        _state.value = ConnectionState.DISCOVERING

        signalingServer?.stop()
        signalingServer = SignalingServer(listenPort, object : SignalingServer.Listener {
            override fun onPcConnected() {
                _state.value = ConnectionState.CONNECTED
                discoveryAnnouncer?.stop() // no need to keep shouting once someone's listening
                callbacks.onPcConnected()
            }

            override fun onPcDisconnected() {
                _state.value = ConnectionState.RECONNECTING
                discoveryAnnouncer?.start(scope) // start advertising again for the next reconnect
                callbacks.onPcDisconnected()
            }

            override fun onControlMessage(command: String, value: Boolean) {
                when (command) {
                    "mic_mute" -> callbacks.onMicMuteRequested(value)
                    "camera_pause" -> callbacks.onCameraPauseRequested(value)
                }
            }

            override fun onWebRtcAnswer(sdp: String) = callbacks.onRemoteAnswer(sdp)

            override fun onWebRtcIce(sdpMid: String?, sdpMLineIndex: Int, candidate: String) =
                callbacks.onRemoteIceCandidate(sdpMid, sdpMLineIndex, candidate)

            override fun validateAuth(deviceId: String, token: String): Boolean =
                device.matchesAuth(deviceId, token)
        }).also { it.start(scope) }

        discoveryAnnouncer = DiscoveryAnnouncer(
            deviceId = device.deviceId,
            deviceName = deviceName,
            myListenPort = listenPort
        ).also { it.start(scope) }
    }
}
