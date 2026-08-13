package com.phonebridge.companion.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.phonebridge.companion.Constants
import com.phonebridge.companion.data.SecureStorage
import com.phonebridge.companion.model.ConnectionState
import com.phonebridge.companion.net.ConnectionManager
import com.phonebridge.companion.webrtc.WebRtcClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import android.os.Build.VERSION_CODES

/**
 * Foreground service that owns the whole pipeline once the phone is paired:
 * signaling (listen for the PC, auth, control commands) + WebRTC (camera/mic
 * capture, offer/answer, ICE). A foreground service (rather than doing this from
 * an Activity) is what lets streaming survive the screen turning off or the user
 * switching apps — camera/mic capture from a background Activity gets killed by
 * Android fairly quickly otherwise.
 *
 * Start this once camera + RECORD_AUDIO permissions are granted and the phone is
 * paired (see MainActivity). It self-stops if unpaired.
 */
class BridgeForegroundService : Service(), ConnectionManager.Callbacks, WebRtcClient.Listener {

    companion object {
        /** Read from MainActivity/a ViewModel to reflect status without binding, if desired. */
        val connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
        val isStreaming: StateFlow<Boolean> get() = _isStreaming
        private val _isStreaming = MutableStateFlow(false)
    }

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)

    private lateinit var connectionManager: ConnectionManager
    private lateinit var webRtcClient: WebRtcClient
    private lateinit var eglBase: EglBase

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(Constants.NOTIFICATION_ID, buildNotification("Waiting for your PC…"))

        eglBase = EglBase.create()
        webRtcClient = WebRtcClient(applicationContext, eglBase, this)
        webRtcClient.initialize()

        val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android phone" }
        connectionManager = ConnectionManager(
            storage = SecureStorage(applicationContext),
            deviceName = deviceName,
            scope = serviceScope,
            callbacks = this
        )

        serviceScope.launch {
            connectionManager.state.collect { state ->
                connectionState.value = state
                updateNotification(state)
                if (state == ConnectionState.DISCONNECTED && !connectionManager.isPaired()) {
                    stopSelf()
                }
            }
        }

        connectionManager.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Nothing extra to parse today — pairing happens in the Activity before this
        // service is started. Sticky so the system tries to restart us after a kill,
        // matching the PC side's own auto-reconnect posture.
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        webRtcClient.close()
        eglBase.release()
        serviceScope.cancel()
        _isStreaming.value = false
        super.onDestroy()
    }

    // ---- ConnectionManager.Callbacks ----

    override fun onPcConnected() {
        webRtcClient.startLocalMedia(useFrontCamera = false)
        webRtcClient.createPeerConnectionAndOffer()
        _isStreaming.value = true
    }

    override fun onPcDisconnected() {
        _isStreaming.value = false
        // Tear down and rebuild the peer connection on the next connect rather than
        // trying to resume an old one — simpler, and matches ConnectionManager.cs
        // treating every reconnect as a fresh ConnectAsync().
        webRtcClient.close()
        webRtcClient.initialize()
    }

    override fun onMicMuteRequested(muted: Boolean) = webRtcClient.setMicEnabled(!muted)

    override fun onCameraPauseRequested(paused: Boolean) = webRtcClient.setCameraEnabled(!paused)

    override fun onRemoteAnswer(sdp: String) = webRtcClient.setRemoteAnswer(sdp)

    override fun onRemoteIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String) =
        webRtcClient.addRemoteIceCandidate(sdpMid, sdpMLineIndex, candidate)

    // ---- WebRtcClient.Listener ----

    override fun onLocalIceCandidate(candidate: IceCandidate) {
        connectionManager.sendWebRtcIce(candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp)
    }

    override fun onLocalDescriptionReady(description: SessionDescription) {
        connectionManager.sendWebRtcOffer(description.description)
    }

    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
        // Hook point: reflect ICE state (e.g. DISCONNECTED/FAILED) in the notification
        // or trigger an ICE restart. Left as a TODO for the first real integration pass.
    }

    override fun onError(message: String) {
        // TODO: surface to the UI (e.g. via a shared StateFlow<String?>) instead of just dropping it.
    }

    // ---- Notification plumbing ----

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= VERSION_CODES.O) {
            val channel = NotificationChannel(
                Constants.NOTIFICATION_CHANNEL_ID,
                "Phone Bridge streaming",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, Constants.NOTIFICATION_CHANNEL_ID)
            .setContentTitle("Phone Bridge")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()

    private fun updateNotification(state: ConnectionState) {
        val text = when (state) {
            ConnectionState.CONNECTED -> "Streaming to PC"
            ConnectionState.DISCOVERING -> "Waiting for your PC…"
            ConnectionState.RECONNECTING -> "Reconnecting…"
            ConnectionState.ERROR -> "Connection error"
            else -> "Phone Bridge"
        }
        getSystemService(NotificationManager::class.java)
            .notify(Constants.NOTIFICATION_ID, buildNotification(text))
    }
}
