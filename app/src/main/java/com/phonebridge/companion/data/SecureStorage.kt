package com.phonebridge.companion.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.phonebridge.companion.Constants
import com.phonebridge.companion.model.PairedDevice
import java.util.UUID

/**
 * Encrypted-at-rest storage for the paired PC's shared token, analogous to the
 * Windows side's DPAPI-backed SecureStorage.cs. Uses Jetpack Security's
 * EncryptedSharedPreferences (AES256-GCM, key in the Android Keystore).
 */
class SecureStorage(context: Context) {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context,
            Constants.PREFS_FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun loadPairedDevice(): PairedDevice? =
        prefs.getString(Constants.PREF_KEY_PAIRED_DEVICE, null)?.let(PairedDevice::fromJson)

    fun savePairedDevice(device: PairedDevice) {
        prefs.edit().putString(Constants.PREF_KEY_PAIRED_DEVICE, device.toJson()).apply()
    }

    fun clearPairedDevice() {
        prefs.edit().remove(Constants.PREF_KEY_PAIRED_DEVICE).apply()
    }

    /** Stable per-install UUID identifying this phone to the PC. Generated once, then persisted. */
    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString("device_id", null)
        if (existing != null) return existing
        val fresh = UUID.randomUUID().toString()
        prefs.edit().putString("device_id", fresh).apply()
        return fresh
    }
}
