package ir.se1.monitor.companion.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts each server's API bearer token with an AES-256-GCM key held in Android Keystore.
 * Only the ciphertext + IV is persisted in private SharedPreferences, keyed per server ID.
 */
class SecureTokenStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun saveToken(serverId: String, token: String) {
        val key = blobKey(serverId)
        if (token.isEmpty()) {
            prefs.edit().remove(key).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val blob = ByteArray(1 + iv.size + encrypted.size)
        blob[0] = iv.size.toByte()
        System.arraycopy(iv, 0, blob, 1, iv.size)
        System.arraycopy(encrypted, 0, blob, 1 + iv.size, encrypted.size)
        prefs.edit()
            .putString(key, Base64.encodeToString(blob, Base64.NO_WRAP))
            .apply()
    }

    @Synchronized
    fun getToken(serverId: String): String? = decryptBlobKey(blobKey(serverId))

    @Synchronized
    fun hasToken(serverId: String): Boolean = !getToken(serverId).isNullOrBlank()

    @Synchronized
    fun deleteToken(serverId: String) {
        prefs.edit().remove(blobKey(serverId)).apply()
    }

    /**
     * Moves the legacy single-server token (v0.1/v0.2 key) to a per-server key using the same
     * Android Keystore master key. Safe to call repeatedly.
     */
    @Synchronized
    fun migrateLegacyToken(serverId: String): Boolean {
        val token = decryptBlobKey(KEY_TOKEN_BLOB_LEGACY) ?: return false
        saveToken(serverId, token)
        prefs.edit().remove(KEY_TOKEN_BLOB_LEGACY).apply()
        return true
    }

    private fun decryptBlobKey(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        return try {
            val blob = Base64.decode(encoded, Base64.NO_WRAP)
            if (blob.size < 2) throw IllegalArgumentException("truncated token blob")
            val ivSize = blob[0].toInt() and 0xFF
            if (ivSize <= 0 || blob.size <= 1 + ivSize) throw IllegalArgumentException("bad IV length")
            val iv = blob.copyOfRange(1, 1 + ivSize)
            val encrypted = blob.copyOfRange(1 + ivSize, blob.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plain = cipher.doFinal(encrypted)
            String(plain, Charsets.UTF_8)
        } catch (_: Exception) {
            prefs.edit().remove(key).apply()
            null
        }
    }

    private fun blobKey(serverId: String): String = "$KEY_TOKEN_BLOB_PREFIX$serverId"

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val PREFS_NAME = "se1_secure"
        private const val KEY_TOKEN_BLOB_LEGACY = "api_token_blob"
        private const val KEY_TOKEN_BLOB_PREFIX = "api_token_blob_"
        private const val KEY_ALIAS = "se1_monitor_api_token_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
