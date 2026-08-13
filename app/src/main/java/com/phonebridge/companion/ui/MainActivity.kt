package com.phonebridge.companion.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.phonebridge.companion.data.SecureStorage
import com.phonebridge.companion.model.ConnectionState
import com.phonebridge.companion.model.PairedDevice
import com.phonebridge.companion.model.PcPairingInfo
import com.phonebridge.companion.net.PairingClient
import com.phonebridge.companion.net.PairingResult
import com.phonebridge.companion.service.BridgeForegroundService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var storage: SecureStorage

    private val qrScanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val raw = result.data?.getStringExtra(QrScannerActivity.EXTRA_RESULT) ?: return@registerForActivityResult
        onQrScanned(raw)
    }

    private val permissionsLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.all { it }) startStreamingService()
    }

    private var onQrScannedCallback: ((String) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storage = SecureStorage(applicationContext)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PhoneBridgeScreen(
                        initiallyPaired = storage.loadPairedDevice(),
                        onScanQr = { callback ->
                            onQrScannedCallback = callback
                            qrScanLauncher.launch(Intent(this, QrScannerActivity::class.java))
                        },
                        onManualPair = { host, port, pin, onDone -> manualPair(host, port, pin, onDone) },
                        onUnpair = {
                            storage.clearPairedDevice()
                            stopService(Intent(this, BridgeForegroundService::class.java))
                        },
                        onStartStreaming = { requestPermissionsThenStart() },
                        onStopStreaming = { stopService(Intent(this, BridgeForegroundService::class.java)) }
                    )
                }
            }
        }
    }

    private fun onQrScanned(raw: String) {
        val info = PcPairingInfo.parseQrPayload(raw)
        val callback = onQrScannedCallback
        if (info != null && callback != null) {
            lifecycleScope.launch {
                val device = pair(info)
                if (device != null) callback(device.deviceName)
            }
        }
    }

    private fun manualPair(host: String, port: Int, pin: String, onDone: (String?) -> Unit) {
        lifecycleScope.launch {
            val device = pair(PcPairingInfo.manual(host, port, pin))
            onDone(device?.deviceName)
        }
    }

    private suspend fun pair(info: PcPairingInfo): PairedDevice? {
        val deviceId = storage.getOrCreateDeviceId()
        val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android phone" }
        return when (val result = PairingClient(deviceId, deviceName).pair(info)) {
            is PairingResult.Success -> {
                storage.savePairedDevice(result.device)
                result.device
            }
            is PairingResult.Failure -> null
        }
    }

    private fun requestPermissionsThenStart() {
        val needed = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isEmpty()) startStreamingService() else permissionsLauncher.launch(needed.toTypedArray())
    }

    private fun startStreamingService() {
        val intent = Intent(this, BridgeForegroundService::class.java)
        ContextCompat.startForegroundService(this, intent)
    }
}

@Composable
private fun PhoneBridgeScreen(
    initiallyPaired: PairedDevice?,
    onScanQr: ((String) -> Unit) -> Unit,
    onManualPair: (String, Int, String, (String?) -> Unit) -> Unit,
    onUnpair: () -> Unit,
    onStartStreaming: () -> Unit,
    onStopStreaming: () -> Unit
) {
    var paired by remember { mutableStateOf(initiallyPaired != null) }
    var pairedName by remember { mutableStateOf(initiallyPaired?.deviceName ?: "") }
    var pairingInProgress by remember { mutableStateOf(false) }
    var pairingError by remember { mutableStateOf<String?>(null) }

    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("47602") }
    var manualPin by remember { mutableStateOf("") }

    val connectionState by BridgeForegroundService.connectionState.collectAsState()
    val isStreaming by BridgeForegroundService.isStreaming.collectAsState()

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Phone Bridge", style = MaterialTheme.typography.headlineMedium)

        if (!paired) {
            Text("Pair with your PC to get started.")

            Button(
                onClick = {
                    pairingError = null
                    pairingInProgress = true
                    onScanQr { name ->
                        pairingInProgress = false
                        paired = true
                        pairedName = name
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Scan QR on PC") }

            Text("— or enter the PIN shown on your PC manually —")

            OutlinedTextField(value = manualHost, onValueChange = { manualHost = it },
                label = { Text("PC IP address") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = manualPort, onValueChange = { manualPort = it },
                label = { Text("Port") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = manualPin, onValueChange = { manualPin = it },
                label = { Text("6-digit PIN") }, modifier = Modifier.fillMaxWidth())

            Button(
                onClick = {
                    val port = manualPort.toIntOrNull()
                    if (manualHost.isBlank() || port == null || manualPin.length != 6) {
                        pairingError = "Enter a valid IP, port, and 6-digit PIN."
                        return@Button
                    }
                    pairingError = null
                    pairingInProgress = true
                    onManualPair(manualHost, port, manualPin) { name ->
                        pairingInProgress = false
                        if (name != null) {
                            paired = true
                            pairedName = name
                        } else {
                            pairingError = "Pairing failed. Check the PIN and try again."
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Pair with PIN") }

            if (pairingInProgress) Text("Pairing…")
            pairingError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } else {
            Text("Paired with: $pairedName")
            Text("Status: ${connectionState.readable()}")
            Text(if (isStreaming) "Streaming camera + mic to PC" else "Not streaming")

            Button(onClick = onStartStreaming, modifier = Modifier.fillMaxWidth(), enabled = !isStreaming) {
                Text("Start streaming")
            }
            Button(onClick = onStopStreaming, modifier = Modifier.fillMaxWidth(), enabled = isStreaming) {
                Text("Stop streaming")
            }
            Button(onClick = onUnpair, modifier = Modifier.fillMaxWidth()) {
                Text("Unpair")
            }
        }
    }
}

private fun ConnectionState.readable(): String = when (this) {
    ConnectionState.DISCONNECTED -> "Disconnected"
    ConnectionState.DISCOVERING -> "Waiting for PC…"
    ConnectionState.PAIRING -> "Pairing…"
    ConnectionState.CONNECTING -> "Connecting…"
    ConnectionState.CONNECTED -> "Connected"
    ConnectionState.RECONNECTING -> "Reconnecting…"
    ConnectionState.ERROR -> "Error"
}
