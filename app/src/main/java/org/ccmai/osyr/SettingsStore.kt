package org.ccmai.osyr

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The provider settings in private preferences. The API key is encrypted with an AES-GCM key that never
 *  leaves the Android Keystore (no user authentication needed); only ciphertext and IV are stored. */
class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("provider", Context.MODE_PRIVATE)

    fun hasProvider(): Boolean = prefs.getString("url", null) != null

    fun load(): ProviderConfig? {
        val url = prefs.getString("url", null) ?: return null
        return ProviderConfig(
            url = url,
            apiKey = decryptKey(),
            model = prefs.getString("model", "") ?: "",
            keyHeader = prefs.getString("key_header", "Authorization") ?: "Authorization",
            context = prefs.getInt("context", ProviderConfig.DEFAULT_CONTEXT),
        )
    }

    /** Key shown in the settings screen is never read back: only whether one is set. */
    fun hasKey(): Boolean = prefs.getString("key", null) != null

    fun save(p: ProviderConfig) {
        val e = prefs.edit().putString("url", p.url).putString("model", p.model).putString("key_header", p.keyHeader).putInt("context", p.context)
        if (p.apiKey.isEmpty()) {
            e.remove("key").remove("iv")
        } else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            e.putString("key", Base64.encodeToString(c.doFinal(p.apiKey.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP))
            e.putString("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP))
        }
        e.apply()
    }

    private fun decryptKey(): String {
        val ct = prefs.getString("key", null) ?: return ""
        val iv = prefs.getString("iv", null) ?: return ""
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(c.doFinal(Base64.decode(ct, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            ""  // the Keystore key is gone (e.g. restored phone): the person types the key again
        }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private companion object { const val ALIAS = "osyr-provider" }
}
