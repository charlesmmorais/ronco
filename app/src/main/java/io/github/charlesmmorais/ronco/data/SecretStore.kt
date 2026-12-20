package io.github.charlesmmorais.ronco.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Guarda a chave da API cifrada com AES-GCM numa chave do Android Keystore (não sai do aparelho). */
class SecretStore(context: Context) {
    private val sp = context.getSharedPreferences("ronco_secrets", Context.MODE_PRIVATE)
    private val alias = "ronco_api_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    var apiKey: String?
        get() = runCatching {
            val iv = Base64.decode(sp.getString("iv", null) ?: return null, Base64.NO_WRAP)
            val ct = Base64.decode(sp.getString("ct", null) ?: return null, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(c.doFinal(ct))
        }.getOrNull()
        set(value) {
            if (value.isNullOrBlank()) { sp.edit().clear().apply(); return }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            sp.edit()
                .putString("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP))
                .putString("ct", Base64.encodeToString(c.doFinal(value.trim().toByteArray()), Base64.NO_WRAP))
                .apply()
        }
}
