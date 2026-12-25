package io.github.mrp1xel.epistola2

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import io.github.mrp1xel.epistola2.core.SecretVault
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Mots de passe chiffrés par une clé qui ne quitte pas le Keystore du téléphone. */
class Vault(context: Context) : SecretVault {
    private val saved = context.getSharedPreferences("coffre", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    override fun get(key: String): String? =
        if (key.startsWith(Google.PREFIX)) Google.token(key.removePrefix(Google.PREFIX)) else read(key)

    @Synchronized
    private fun read(key: String): String? = runCatching {
        val data = Base64.decode(saved.getString(key, null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(MODE)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, NONCE))
        cipher.updateAAD(key.toByteArray())
        String(cipher.doFinal(data, NONCE, data.size - NONCE))
    }.onFailure { Log.w("Epistola", "coffre illisible : ${it.javaClass.simpleName}") }.getOrNull()

    @Synchronized
    override fun set(key: String, secret: String): Boolean = runCatching {
        val cipher = Cipher.getInstance(MODE)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == NONCE)
        cipher.updateAAD(key.toByteArray())
        val data = cipher.iv + cipher.doFinal(secret.toByteArray())
        saved.edit().putString(key, Base64.encodeToString(data, Base64.NO_WRAP)).commit()
    }.onFailure { Log.w("Epistola", "coffre indisponible : ${it.javaClass.simpleName}") }.getOrDefault(false)

    @Synchronized
    override fun delete(key: String) {
        if (key.startsWith(Google.PREFIX)) Google.forget(key.removePrefix(Google.PREFIX)) else saved.edit(commit = true) { remove(key) }
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "epistola"
        const val MODE = "AES/GCM/NoPadding"
        const val NONCE = 12
    }
}
