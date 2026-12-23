package ir.pakchoob.inventory.util

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.net.NetworkInterface
import java.security.MessageDigest

class AppPrefs(private val context: Context) {
    private val prefs = context.getSharedPreferences("pakchoob_prefs", Context.MODE_PRIVATE)

    var activeCompanyCode: String
        get() = prefs.getString("active_company", "CO01") ?: "CO01"
        set(value) = prefs.edit().putString("active_company", value).apply()

    var activeUserId: Long
        get() = prefs.getLong("active_user_id", 1L)
        set(value) = prefs.edit().putLong("active_user_id", value).apply()

    var sessionNo: String
        get() = prefs.getString("session_no", "1405-01") ?: "1405-01"
        set(value) = prefs.edit().putString("session_no", value).apply()

    var sessionDate: String
        get() = prefs.getString("session_date", JalaliDateUtil.todayShamsi()) ?: JalaliDateUtil.todayShamsi()
        set(value) = prefs.edit().putString("session_date", value).apply()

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
    }
}
