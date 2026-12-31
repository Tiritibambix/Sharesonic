package com.tiritibambix.sharesonic.data.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the password and the session token before they are written to disk, with an
 * AES-GCM key that lives in the Android Keystore and never leaves the device. A copy of the
 * settings file (backup, another phone) can't be decrypted: the user signs in again there.
 */
internal object SecretBox {
    private const val TAG = "SecretBox"
    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "sharesonic_secrets"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val MAX_CACHED = 8

    /** Sealed → clear. The settings are read again on every preference change, and a
     *  Keystore call is too slow to repeat each time. */
    private val opened = ConcurrentHashMap<String, String>()

    /** Null when the device's Keystore fails; the caller decides what to do then. */
    fun seal(clear: String): String? = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyOrCreate())
        val iv = cipher.iv
        val sealed = Base64.encodeToString(
            iv + cipher.doFinal(clear.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP
        )
        remember(sealed, clear)
        sealed
    } catch (e: Exception) {
        Log.w(TAG, "could not encrypt: ${e.javaClass.simpleName}")
        null
    }

    /** Null when [sealed] was not encrypted by this device's key. */
    fun open(sealed: String): String? = opened[sealed] ?: try {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyOrCreate(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        val clear = String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
        remember(sealed, clear)
        clear
    } catch (e: Exception) {
        Log.w(TAG, "could not decrypt: ${e.javaClass.simpleName}")
        null
    }

    private fun remember(sealed: String, clear: String) {
        if (opened.size >= MAX_CACHED) opened.clear()
        opened[sealed] = clear
    }

    @Synchronized
    private fun keyOrCreate(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}
