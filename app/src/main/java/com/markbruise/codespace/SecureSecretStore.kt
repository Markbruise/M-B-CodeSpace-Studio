package com.markbruise.codespace

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretStore {
    @Throws(IOException::class)
    fun get(name: String): String?

    @Throws(IOException::class)
    fun put(name: String, value: String)

    @Throws(IOException::class)
    fun remove(name: String)
}

class AndroidKeystoreSecretStore(context: Context) : SecretStore {
    private val preferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override fun get(name: String): String? {
        validateName(name)
        val encoded = preferences.getString(storageKey(name), null) ?: return null
        return try {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            if (payload.size <= IV_LENGTH) throw IOException("The saved credential is invalid.")
            val iv = payload.copyOfRange(0, IV_LENGTH)
            val ciphertext = payload.copyOfRange(IV_LENGTH, payload.size)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, loadOrCreateKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: AEADBadTagException) {
            throw IOException("The saved credential cannot be decrypted. Reconnect the provider.")
        } catch (error: GeneralSecurityException) {
            throw IOException("Could not decrypt the saved credential.", error)
        } catch (error: IllegalArgumentException) {
            throw IOException("The saved credential encoding is invalid.", error)
        }
    }

    override fun put(name: String, value: String) {
        validateName(name)
        if (value.isBlank() || value.length > MAX_SECRET_LENGTH) {
            throw IOException("The provider credential is empty or too large.")
        }
        try {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
            cipher.updateAAD(name.toByteArray(Charsets.UTF_8))
            val payload = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            if (!preferences.edit()
                    .putString(storageKey(name), Base64.encodeToString(payload, Base64.NO_WRAP))
                    .commit()
            ) {
                throw IOException("Could not securely save the provider credential.")
            }
        } catch (error: GeneralSecurityException) {
            throw IOException("Could not encrypt the provider credential.", error)
        }
    }

    override fun remove(name: String) {
        validateName(name)
        if (!preferences.edit().remove(storageKey(name)).commit()) {
            throw IOException("Could not remove the saved provider credential.")
        }
    }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE)
        keyStore.load(null)
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        keyGenerator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return keyGenerator.generateKey()
    }

    private fun storageKey(name: String): String = "$CREDENTIAL_PREFIX$name"

    private fun validateName(name: String) {
        if (!name.matches(Regex("[a-z][a-z0-9_.-]{0,63}"))) {
            throw IOException("Invalid credential identifier.")
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "secure_credentials"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "codespace.provider.credentials.v1"
        const val CREDENTIAL_PREFIX = "encrypted."
        const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val GCM_TAG_LENGTH_BITS = 128
        const val MAX_SECRET_LENGTH = 16_384
    }
}
