# Phone Bridge — Android Companion (skeleton)

Native Kotlin, Android-only. Pairs with the Windows tray app (`PhoneBridgeLauncher`)
and streams camera + mic to it over WebRTC. This is a full skeleton — it should
build and run end-to-end for pairing + signaling, with a real (if unpolished)
WebRTC offer/answer/ICE pipeline wired to the camera and mic. Treat the WebRTC
message schema as a proposal, since the PC side hasn't implemented its half yet
(see "What's genuinely new here" below).

## Project layout

```
app/src/main/java/com/phonebridge/companion/
  Constants.kt                  Ports/protocol constants — kept in sync with PC's Constants.cs
  PhoneBridgeApp.kt
  model/
    ConnectionState.kt          Mirrors PC's ConnectionState enum
    PcPairingInfo.kt            Parsed QR payload (or manual host/port/PIN entry)
    PairedDevice.kt             Our persisted pairing record
  data/
    SecureStorage.kt            EncryptedSharedPreferences (Keystore-backed), phone's analog of PC's DPAPI storage
  net/
    PairingClient.kt            One-shot TCP client: dials the PC, sends {deviceId,deviceName,pin}, gets a token back
    DiscoveryAnnouncer.kt       UDP broadcast of "phonebridge-announce" so the PC can re-find us after an IP change
    SignalingServer.kt          Persistent TCP *server* — the PC dials back in for reconnect/signaling (see below)
    ConnectionManager.kt        State machine tying pairing + signaling + discovery together
  webrtc/
    WebRtcClient.kt             PeerConnectionFactory, camera (Camera2Enumerator) + mic capture, offer/answer/ICE
  service/
    BridgeForegroundService.kt  Foreground service (type camera|microphone) that owns the live pipeline
  ui/
    MainActivity.kt             Compose UI: pair (QR or manual PIN), status, start/stop streaming
    QrScannerActivity.kt        CameraX + ML Kit barcode scan, hands the raw QR string back to MainActivity
```

## Important: who connects to whom (read this before touching signaling)

The PC-side `README.md` describes reconnect as "phone opens a TCP connection to the
last-known host:port." **The actual PC code does the opposite.** In
`ConnectionManager.cs`, `ConnectAsync` builds a `SignalingClient` that dials
*out* to `device.LastKnownIp : device.SignalingPort` — i.e. after the initial
pairing handshake (where the PC listens and the phone connects in), the PC
becomes the client for every subsequent reconnect, and the phone needs to be
listening.

This skeleton follows the **actual code**, not the README prose:

- `PairingClient.kt` — phone dials the PC (matches both README and code: PC's
  `PairingService.cs` runs a `TcpListener` during pairing).
- `SignalingServer.kt` — after pairing, the **phone** listens, and the PC dials
  back in. `DiscoveryAnnouncer.kt` broadcasts the port we're listening on so the
  PC can find us if our IP changes.

One thing worth checking against the real PC binary before you rely on this:
`PairingService.cs` sets `device.SignalingPort = Constants.SignalingPort` (the
PC's *own* constant, 47602) rather than a port the phone reported — so today
the PC will always try to reconnect on port 47602 regardless of what the phone
actually listens on. This skeleton's `SignalingServer` also listens on
`Constants.SIGNALING_PORT` for consistency, which happens to make that line
work, but it's a coincidence worth flagging rather than relying on — if you
ever want the phone to listen on a different/dynamic port, you'll need to fix
the PC side to actually thread the discovered port through.

## Wire protocol implemented here

Matches `PhoneBridgeLauncher/README.md` exactly for discovery, pairing, and
auth/control:

```
UDP  phone -> LAN, port 47601, every 3s while unpaired/disconnected:
     {"type":"phonebridge-announce","deviceId":"...","deviceName":"...","port":47602,"protocolVersion":1}

TCP  phone -> PC (pairing), one line each way:
     -> {"deviceId":"...","deviceName":"...","pin":"123456"}
     <- {"ok":true,"token":"<base64>"}  |  {"ok":false,"reason":"pin_mismatch"}

TCP  PC -> phone (signaling, phone listening), newline-delimited JSON:
     -> {"type":"auth","deviceId":"...","token":"<base64>"}
     <- {"ok":true} | {"ok":false}
     -> {"type":"control","command":"mic_mute","value":true}
     -> {"type":"control","command":"camera_pause","value":false}
```

### New: WebRTC signaling (this project's proposal — PC side not implemented yet)

The PC README explicitly marks the SDP/ICE exchange as a future extension of
the same connection, with the read loop already commented for it. This
skeleton defines the shape so both sides have something concrete to build to:

```
phone -> PC:  {"type":"webrtc-offer","sdp":"..."}
PC -> phone:  {"type":"webrtc-answer","sdp":"..."}
either way:   {"type":"webrtc-ice","sdpMid":"...","sdpMLineIndex":0,"candidate":"..."}
```

Offer originates from the phone (it's the media sender), sent right after the
PC authenticates. `BridgeForegroundService` wires `WebRtcClient` <->
`ConnectionManager` <-> `SignalingServer` to do this automatically on
`onPcConnected()`.

## What's real vs. stubbed in this skeleton

**Implemented and wired end-to-end:**
- QR scan (ML Kit) and manual PIN entry, both driving `PairingClient`
- Encrypted local storage of the shared token
- UDP discovery announcements
- TCP signaling server with auth + control-message dispatch
- Camera2 + mic capture, PeerConnection creation, offer generation, remote
  answer/ICE ingestion, local ICE candidate emission
- Foreground service so capture survives the screen turning off
- `mic_mute` / `camera_pause` control commands actually enable/disable the
  local tracks

**Stubbed / TODO, on purpose, for a first pass:**
- No TURN server configured — only a public STUN server. Fine on the same LAN
  (the common case here); add TURN before trusting this off-LAN.
- No UI error surface (`WebRtcClient.Listener.onError` just has a `// TODO`)
- No ICE-restart-on-failure logic
- Single-PC pairing only (matches the PC's "one authorized phone" MVP scope)
- No app icon asset — manifest points at a stock system icon
- The plaintext-TCP caveat from the PC README applies here too: no TLS on the
  signaling channel yet, so don't treat this as production-secure on
  untrusted networks.

## Build

**No Android Studio / SDK / Gradle installed locally?** See
[`BUILD_WITHOUT_INSTALLING.md`](./BUILD_WITHOUT_INSTALLING.md) — a GitHub
Actions workflow (`.github/workflows/build.yml`) builds the APK in the
cloud and hands you a download link. No local install required.

**Building locally instead:** needs Android Studio (Koala+) or the
`gradle` CLI, JDK 17, Android SDK 34. There's no `gradlew` checked into
this repo (no network access was available when it was generated to fetch
the wrapper jar) — either let Android Studio generate one on first open
(File ▸ Sync Project with Gradle Files), or with a system-installed
Gradle 8.7+:

```
cd PhoneBridgeCompanion
gradle assembleDebug
```

The WebRTC dependency (`io.github.webrtc-sdk:android`) is a maintained
prebuilt fork of `org.webrtc:google-webrtc`; swap it for whichever build you
standardize on if you have a preference — the `org.webrtc.*` API surface used
here is the same either way.
