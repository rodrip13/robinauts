// SPDX-License-Identifier: Apache-2.0
// Copyright The Robinauts Authors

package com.robinauts.client.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.robinauts.client.domain.DeviceSession
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Where the phone keeps the secret it was paired with.
 *
 * **The secret is never written down as it is.** It is encrypted with a key
 * that lives in the Android Keystore, which is not readable by anything but
 * this application on this device, and what is written to disk is the
 * ciphertext and the nonce it was encrypted with.
 *
 * **The address of the deployment is not a secret** and is kept as it is: it
 * says where the phone talks to, which the person can read on their own
 * screen, and encrypting it would only make it harder to see what the phone
 * talks to.
 *
 * A secret that cannot be read — a key that was invalidated, a backup that
 * was restored onto another device — is a session that cannot be used: it is
 * erased and the phone asks to be paired again. Nothing here logs the
 * secret, and nothing here holds it for longer than the session lives.
 */
class DeviceSecretStore(context: Context) {

    private val preferences = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** The session this phone has, or nothing when it has none. */
    fun read(): DeviceSession? {
        val baseUrl = preferences.getString(BASE_URL, null) ?: return null
        val cipherText = preferences.getString(SECRET, null) ?: return null
        val nonce = preferences.getString(NONCE, null) ?: return null
        val secret = try {
            decrypt(cipherText, nonce)
        } catch (_: Exception) {
            // The key is gone or the ciphertext is not what it was: the
            // session cannot be used, so it is not kept either.
            clear()
            return null
        }
        return DeviceSession(baseUrl = baseUrl, secret = secret)
    }

    /** Keeps that session: the secret encrypted, the address as it is. */
    fun write(session: DeviceSession) {
        val sealed = try {
            encrypt(session.secret)
        } catch (_: Exception) {
            // Without a key there is nowhere safe to keep it, so it is not
            // kept at all.
            clear()
            return
        }
        preferences.edit()
            .putString(BASE_URL, session.baseUrl)
            .putString(SECRET, sealed.first)
            .putString(NONCE, sealed.second)
            .apply()
    }

    /** Gives the session up: the secret is erased. */
    fun clear() {
        preferences.edit()
            .remove(BASE_URL)
            .remove(SECRET)
            .remove(NONCE)
            .apply()
    }

    /** That secret, encrypted: the ciphertext and the nonce, both in base64. */
    private fun encrypt(secret: String): Pair<String, String> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(sealed, Base64.NO_WRAP) to
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
    }

    /** That secret, as it was. */
    private fun decrypt(cipherText: String, nonce: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(),
            GCMParameterSpec(TAG_BITS, Base64.decode(nonce, Base64.NO_WRAP)),
        )
        val opened = cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP))
        return opened.toString(Charsets.UTF_8)
    }

    /**
     * The key of the Keystore, made once.
     *
     * **It needs no user action to be used.** The secret has to be there
     * while the screen is on and the phone is answering, and a key that
     * asked for a fingerprint would mean an answer that stops in the middle
     * of somebody's question.
     */
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        val held = store.getKey(ALIAS, null)
        if (held is SecretKey) return held
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val NAME = "com.robinauts.client.session"
        const val BASE_URL = "base_url"
        const val SECRET = "secret"
        const val NONCE = "nonce"
        const val ALIAS = "com.robinauts.client.device"
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG_BITS = 128
    }
}
