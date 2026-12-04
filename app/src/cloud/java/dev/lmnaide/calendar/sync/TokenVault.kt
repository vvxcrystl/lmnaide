package dev.lmnaide.calendar.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Tokens are encrypted with a non-exportable, app-specific Android Keystore AES-256-GCM key.
 * Legacy ciphertexts created before the 256-bit key alias remain readable so existing sessions
 * survive upgrades.
 */
internal object TokenVault {
    internal const val LEGACY_ALIAS = "calendar-cloud-session"
    internal const val AES256_ALIAS = "calendar-cloud-session-aes256"
    internal const val AES256_KEY_BITS = 256
    internal const val V2_PREFIX = "v2:"

    internal data class Envelope(val alias: String, val payload: String)

    internal fun encodeEnvelope(payload: String): String = V2_PREFIX + payload

    internal fun decodeEnvelope(value: String): Envelope =
        if (value.startsWith(V2_PREFIX)) {
            Envelope(AES256_ALIAS, value.removePrefix(V2_PREFIX))
        } else {
            Envelope(LEGACY_ALIAS, value)
        }

    private fun existingKey(alias: String): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey(alias, null) as? SecretKey)
            ?: throw IllegalStateException("Android Keystore key $alias is missing")
    }

    private fun getOrCreateAes256Key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(AES256_ALIAS, null) as? SecretKey)?.let {
            return it
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                            AES256_ALIAS,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setKeySize(AES256_KEY_BITS)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
            }
            .generateKey()
    }

    fun encrypt(token: String): String {
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, getOrCreateAes256Key())
            }
        return encodeEnvelope(
            Base64.encodeToString(
                cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8)),
                Base64.NO_WRAP,
            )
        )
    }

    fun decrypt(value: String): String {
        val envelope = decodeEnvelope(value)
        val bytes = Base64.decode(envelope.payload, Base64.NO_WRAP)
        return Cipher.getInstance("AES/GCM/NoPadding")
            .apply {
                init(
                    Cipher.DECRYPT_MODE,
                    existingKey(envelope.alias),
                    GCMParameterSpec(128, bytes.copyOfRange(0, 12)),
                )
            }
            .doFinal(bytes.copyOfRange(12, bytes.size))
            .toString(Charsets.UTF_8)
    }
}
