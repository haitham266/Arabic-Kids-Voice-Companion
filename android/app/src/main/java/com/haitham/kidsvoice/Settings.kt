package com.haitham.kidsvoice

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Everything the parent sets. It stays on this phone (allowBackup is false); the API key is encrypted with the Android Keystore. */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("lulu", Context.MODE_PRIVATE)
    val photoFile = File(context.filesDir, "character_photo")

    var smart: Boolean get() = android.os.Build.VERSION.SDK_INT >= 23 && p.getBoolean("smart", false); set(v) = p.edit().putBoolean("smart", v).apply()
    var endpoint: String get() = p.getString("endpoint", "")!!; set(v) = p.edit().putString("endpoint", v.trim()).apply()
    var deployment: String get() = p.getString("deployment", "")!!; set(v) = p.edit().putString("deployment", v.trim()).apply()
    var childName: String get() = p.getString("childName", "")!!; set(v) = p.edit().putString("childName", v.trim()).apply()
    var voice: String get() = p.getString("voice", "shimmer")!!; set(v) = p.edit().putString("voice", v).apply()
    var pitch: Float get() = p.getFloat("pitch", 1.2f); set(v) = p.edit().putFloat("pitch", v).apply()
    var character: Int get() = p.getInt("character", AvatarView.LULU); set(v) = p.edit().putInt("character", v).apply()
    var dailyMinutes: Int get() = p.getInt("dailyMinutes", 0); set(v) = p.edit().putInt("dailyMinutes", v).apply()
    var bedtimeHour: Int get() = p.getInt("bedtimeHour", 24); set(v) = p.edit().putInt("bedtimeHour", v).apply()

    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    var usedSeconds: Int
        get() = if (p.getString("usedDay", "") == today()) p.getInt("usedSeconds", 0) else 0
        set(v) = p.edit().putString("usedDay", today()).putInt("usedSeconds", v).apply()

    var apiKey: String
        get() {
            val stored = p.getString("key", null) ?: return ""
            return runCatching {
                val raw = Base64.decode(stored, Base64.NO_WRAP)
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, raw, 0, 12))
                String(c.doFinal(raw, 12, raw.size - 12))
            }.getOrDefault("")
        }
        set(v) {
            if (v.isBlank()) { p.edit().remove("key").apply(); return }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, secret())
            p.edit().putString("key", Base64.encodeToString(c.iv + c.doFinal(v.trim().toByteArray()), Base64.NO_WRAP)).apply()
        }

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("lulu_api", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("lulu_api", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    /** Host of the Azure resource, accepting whatever the parent pasted from the portal. Only Azure hosts get the key. */
    fun host(): String? {
        val h = endpoint.substringAfter("://").substringBefore('/').substringBefore('?').lowercase(Locale.US)
        val ok = listOf(".openai.azure.com", ".services.ai.azure.com", ".cognitiveservices.azure.com").any { h.endsWith(it) }
        return if (ok && h.matches(Regex("[a-z0-9.-]+"))) h else null
    }

    fun ready() = host() != null && deployment.isNotEmpty() && apiKey.isNotEmpty()
}
