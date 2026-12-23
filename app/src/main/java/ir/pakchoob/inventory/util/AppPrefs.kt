package ir.pakchoob.inventory.util

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.net.NetworkInterface
import java.security.MessageDigest

class AppPrefs(private val context: Context) {
    private val prefs = context.getSharedPreferences("pakchoob_prefs_v3", Context.MODE_PRIVATE)

    var customDeviceMac: String
        get() = prefs.getString("custom_device_mac", "") ?: ""
        set(value) = prefs.edit().putString("custom_device_mac", value.trim()).apply()

    @SuppressLint("HardwareIds")
    fun getDeviceUid(): String {
        return try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
                ?.uppercase()
                ?: "UNKNOWN-UID"
        } catch (_: Exception) {
            "UNKNOWN-UID"
        }
    }

    fun getEffectiveDeviceMac(): String {
        val manual = customDeviceMac
        if (manual.isNotBlank()) return manual
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (nif in interfaces) {
                if (nif.name.equals("wlan0", ignoreCase = true)) {
                    val macBytes = nif.hardwareAddress ?: continue
                    if (macBytes.isNotEmpty()) {
                        val mac = macBytes.joinToString(":") { "%02X".format(it) }
                        if (mac != "02:00:00:00:00:00") return mac
                    }
                }
            }
        } catch (_: Exception) {
            // Restricted on Android 11+
        }
        return "DEV-${getDeviceUid().takeLast(6)}"
    }

    companion object {
        fun sha256(input: String): String {
            return MessageDigest.getInstance("SHA-256")
                .digest(input.trim().toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }

        fun stripLeadingZeros(code: String): String {
            val trimmed = code.trim()
            if (trimmed.isEmpty()) return ""
            val stripped = trimmed.trimStart('0')
            return if (stripped.isEmpty()) "0" else stripped
        }
    }
}
