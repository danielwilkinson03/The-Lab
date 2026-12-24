package com.thelab.claude

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the phone's key for the relay, so that a copy of the app's files is not enough to use it. */
interface KeyLock {
    fun lock(key: String): String

    /** `null` when it can never be opened again, such as after moving to another phone. */
    fun open(locked: String): String?
}

/** Uses a secret that Android keeps in the phone's security chip and never hands out. */
object PhoneKeyLock : KeyLock {
    private const val NAME = "claude_relay_key"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    private fun secret(): SecretKey? =
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(NAME, null) as SecretKey?

    private fun newSecret(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    override fun lock(key: String): String {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, secret() ?: newSecret()) }
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(key.toByteArray()))
    }

    override fun open(locked: String): String? {
        val secret = secret() ?: return null
        val bytes = Base64.getDecoder().decode(locked)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, bytes, 0, IV_BYTES))
        return try {
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
        } catch (_: AEADBadTagException) {
            null
        }
    }
}

/** 32 random bytes in the form the relay wants: 43 letters, digits, - and _. */
internal fun newPhoneKey(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))
