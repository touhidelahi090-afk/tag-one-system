package com.phonebridge.companion.webrtc

import android.content.Context
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * Owns the WebRTC side: capturing the phone's camera + mic and exchanging SDP/ICE
 * with the PC over whatever signaling channel the caller wires up (SignalingServer).
 *
 * This class deliberately does not know about TCP/JSON — ConnectionManager /
 * BridgeForegroundService glue its callbacks to SignalingServer.send*(). That keeps
 * the media pipeline testable independent of the signaling transport.
 *
 * Threading: PeerConnectionFactory callbacks (SdpObserver, PeerConnection.Observer)
 * fire on WebRTC's own signaling thread — hop to Main before touching UI state.
 */
class WebRtcClient(
    private val context: Context,
    private val eglBase: EglBase,
    private val listener: Listener
) {
    interface Listener {
        fun onLocalIceCandidate(candidate: IceCandidate)
        fun onLocalDescriptionReady(description: SessionDescription)
        fun onIceConnectionChange(state: PeerConnection.IceConnectionState)
        fun onError(message: String)
    }

    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var audioSource: AudioSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null

    private val iceServers = listOf(
        // TODO: point at a real STUN/TURN server before relying on this off the LAN.
        // For same-Wi-Fi phone<->PC use (the common case here) host candidates alone
        // are often enough and this list can stay empty.
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
    )

    fun initialize() {
        val initOptions = PeerConnectionFactory.InitializationOptions.builder(context)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(initOptions)

        val encoderFactory = DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)

        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
    }

    /** Starts camera + mic capture and creates local tracks. Call after camera/mic permissions are granted. */
    fun startLocalMedia(useFrontCamera: Boolean) {
        val factory = this.factory ?: error("call initialize() first")

        val enumerator = Camera2Enumerator(context)
        val deviceName = enumerator.deviceNames.firstOrNull {
            if (useFrontCamera) enumerator.isFrontFacing(it) else enumerator.isBackFacing(it)
        } ?: enumerator.deviceNames.firstOrNull() ?: run {
            listener.onError("No camera available")
            return
        }

        surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", eglBase.eglBaseContext)
        videoCapturer = enumerator.createCapturer(deviceName, null)
        videoSource = factory.createVideoSource(videoCapturer?.isScreencast ?: false)
        videoCapturer?.initialize(surfaceTextureHelper, context, videoSource?.capturerObserver)
        // 720p30 is a reasonable default for a webcam substitute; expose this as a setting later.
        videoCapturer?.startCapture(1280, 720, 30)
        localVideoTrack = factory.createVideoTrack("phonebridge-video0", videoSource)

        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
        }
        audioSource = factory.createAudioSource(audioConstraints)
        localAudioTrack = factory.createAudioTrack("phonebridge-audio0", audioSource)
    }

    /** Creates the RTCPeerConnection, attaches local tracks, and kicks off offer creation. */
    fun createPeerConnectionAndOffer() {
        val factory = this.factory ?: error("call initialize() first")

        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }

        peerConnection = factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) = listener.onLocalIceCandidate(candidate)
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) =
                listener.onIceConnectionChange(state)

            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onAddStream(p0: MediaStream?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: org.webrtc.DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(p0: org.webrtc.RtpReceiver?, p1: Array<out MediaStream>?) {}
        }) ?: run {
            listener.onError("Failed to create PeerConnection")
            return
        }

        val streamIds = listOf("phonebridge-stream0")
        localVideoTrack?.let { peerConnection?.addTrack(it, streamIds) }
        localAudioTrack?.let { peerConnection?.addTrack(it, streamIds) }

        val offerConstraints = MediaConstraints()
        peerConnection?.createOffer(object : SdpObserver by NoOpSdpObserver {
            override fun onCreateSuccess(description: SessionDescription) {
                peerConnection?.setLocalDescription(NoOpSdpObserver, description)
                listener.onLocalDescriptionReady(description)
            }

            override fun onCreateFailure(error: String) {
                listener.onError("createOffer failed: $error")
            }
        }, offerConstraints)
    }

    /** Feed in the PC's answer once it arrives over signaling. */
    fun setRemoteAnswer(sdp: String) {
        val description = SessionDescription(SessionDescription.Type.ANSWER, sdp)
        peerConnection?.setRemoteDescription(object : SdpObserver by NoOpSdpObserver {
            override fun onSetFailure(error: String) {
                listener.onError("setRemoteDescription(answer) failed: $error")
            }
        }, description)
    }

    /** Feed in an ICE candidate the PC sent us. */
    fun addRemoteIceCandidate(sdpMid: String?, sdpMLineIndex: Int, candidate: String) {
        peerConnection?.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
    }

    fun setMicEnabled(enabled: Boolean) {
        localAudioTrack?.setEnabled(enabled)
    }

    fun setCameraEnabled(enabled: Boolean) {
        localVideoTrack?.setEnabled(enabled)
        try {
            if (enabled) videoCapturer?.startCapture(1280, 720, 30) else videoCapturer?.stopCapture()
        } catch (_: Exception) {
            // stopCapture()/startCapture() can throw if called out of order; the track's
            // enabled flag above is the source of truth the PC-side UI reflects regardless.
        }
    }

    fun close() {
        runCatching { videoCapturer?.stopCapture() }
        videoCapturer?.dispose()
        localVideoTrack?.dispose()
        localAudioTrack?.dispose()
        videoSource?.dispose()
        audioSource?.dispose()
        surfaceTextureHelper?.dispose()
        peerConnection?.close()
        peerConnection?.dispose()
        factory?.dispose()

        videoCapturer = null
        localVideoTrack = null
        localAudioTrack = null
        videoSource = null
        audioSource = null
        surfaceTextureHelper = null
        peerConnection = null
        factory = null
    }
}

/** SdpObserver has 4 methods; most call sites only care about one or two. */
private object NoOpSdpObserver : SdpObserver {
    override fun onCreateSuccess(p0: SessionDescription?) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(p0: String?) {}
    override fun onSetFailure(p0: String?) {}
}
