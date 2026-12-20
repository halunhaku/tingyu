package com.halunhaku.tingyu.data.prefs

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Account names of the secrets the app stores. They mirror the desktop
 * client's Keychain accounts (sources/creds.go, metadata/ai.go) so the naming
 * stays one scheme across clients.
 */
object CredentialKeys {
    const val WEBDAV_PASSWORD_PREFIX = "webdav_password_"
    const val QUARK_COOKIE_PREFIX = "quark_cookie_"
    const val TINGYU_SERVER_TOKEN_PREFIX = "tingyu_server_token_"
    const val AI_API_KEY = "tingyu_ai_api_key"

    fun webDavPassword(sourceId: String): String = WEBDAV_PASSWORD_PREFIX + sourceId
    fun quarkCookie(sourceId: String): String = QUARK_COOKIE_PREFIX + sourceId
    fun tingyuServerToken(sourceId: String): String = TINGYU_SERVER_TOKEN_PREFIX + sourceId
}

/**
 * Where ciphertext lives. SharedPreferences on device, a map in tests.
 */
interface CredentialStorage {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
    fun keys(): Set<String>
}

/**
 * Symmetric cipher for one credential blob. The on-device implementation is
 * [KeystoreAesGcmCipher] (Android Keystore AES-256/GCM); tests use a fake.
 */
interface SecretCipher {
    fun encrypt(plain: String): String
    fun decrypt(payload: String): String
}

/** Plain SharedPreferences-backed storage of already-encrypted blobs. */
class SharedPreferencesCredentialStorage(
    private val prefs: SharedPreferences,
) : CredentialStorage {
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    override fun keys(): Set<String> = prefs.all.keys.toSet()
}

/**
 * AES-256/GCM encryption backed by Android Keystore.
 *
 * Chosen over the deprecated EncryptedSharedPreferences API: the key material
 * never leaves the Keystore, each encryption gets a fresh IV, and the blob is
 * stored as `v1:<base64(iv)>:<base64(ciphertext)>`.
 */
class KeystoreAesGcmCipher(
    private val alias: String = DEFAULT_KEY_ALIAS,
) : SecretCipher {
    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    private fun getOrCreateKey(): SecretKey {
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return "$VERSION_PREFIX:${encoder.encodeToString(iv)}:${encoder.encodeToString(ciphertext)}"
    }

    override fun decrypt(payload: String): String {
        val parts = payload.split(':')
        require(parts.size == 3 && parts[0] == VERSION_PREFIX) { "无法识别的凭据格式" }
        val decoder = Base64.getDecoder()
        val iv = decoder.decode(parts[1])
        val ciphertext = decoder.decode(parts[2])
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "tingyu_credentials_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val VERSION_PREFIX = "v1"
    }
}

/**
 * Encrypted credential store for WebDAV passwords, Quark cookies and the AI
 * API key. Values are encrypted with [SecretCipher] before they reach
 * [CredentialStorage]; nothing sensitive is ever written in clear.
 */
class CredentialStore(
    private val storage: CredentialStorage,
    private val cipher: SecretCipher,
) {
    constructor(context: Context) : this(
        storage = SharedPreferencesCredentialStorage(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        ),
        cipher = KeystoreAesGcmCipher(),
    )

    /** Plaintext memory cache so hot paths (Coil interceptor) avoid disk IO. */
    private val memoryCache = ConcurrentHashMap<String, String>()

    // ---- WebDAV -----------------------------------------------------------

    suspend fun saveWebDavPassword(sourceId: String, password: String) {
        putSecret(CredentialKeys.webDavPassword(sourceId), password)
    }

    suspend fun getWebDavPassword(sourceId: String): String? =
        getSecret(CredentialKeys.webDavPassword(sourceId))

    suspend fun clearWebDavPassword(sourceId: String) {
        removeSecret(CredentialKeys.webDavPassword(sourceId))
    }

    // ---- Quark ------------------------------------------------------------

    suspend fun saveQuarkCookie(sourceId: String, cookie: String) {
        putSecret(CredentialKeys.quarkCookie(sourceId), cookie)
    }

    suspend fun getQuarkCookie(sourceId: String): String? =
        getSecret(CredentialKeys.quarkCookie(sourceId))

    suspend fun clearQuarkCookie(sourceId: String) {
        removeSecret(CredentialKeys.quarkCookie(sourceId))
    }

    // ---- Tingyu Server ----------------------------------------------------

    suspend fun saveTingyuServerToken(sourceId: String, token: String) {
        putSecret(CredentialKeys.tingyuServerToken(sourceId), token)
    }

    suspend fun getTingyuServerToken(sourceId: String): String? =
        getSecret(CredentialKeys.tingyuServerToken(sourceId))

    /**
     * Synchronous variant safe to call from an OkHttp interceptor thread
     * (never the main thread); reads through the same memory cache.
     */
    fun getTingyuServerTokenBlocking(sourceId: String): String? =
        getSecret(CredentialKeys.tingyuServerToken(sourceId))

    suspend fun clearTingyuServerToken(sourceId: String) {
        removeSecret(CredentialKeys.tingyuServerToken(sourceId))
    }

    // ---- AI ---------------------------------------------------------------

    suspend fun saveAiApiKey(apiKey: String) {
        putSecret(CredentialKeys.AI_API_KEY, apiKey)
    }

    suspend fun getAiApiKey(): String? = getSecret(CredentialKeys.AI_API_KEY)

    suspend fun clearAiApiKey() {
        removeSecret(CredentialKeys.AI_API_KEY)
    }

    // ---- Source lifecycle -------------------------------------------------

    /** Drops every secret belonging to a source when the source is deleted. */
    suspend fun clearForSource(sourceId: String) {
        removeSecret(CredentialKeys.webDavPassword(sourceId))
        removeSecret(CredentialKeys.quarkCookie(sourceId))
        removeSecret(CredentialKeys.tingyuServerToken(sourceId))
    }

    /** True when an encrypted value exists for [key] (used by diagnostics). */
    fun hasSecret(key: String): Boolean = storage.get(key) != null

    private fun putSecret(key: String, value: String) {
        if (value.isEmpty()) {
            removeSecret(key)
            return
        }
        storage.put(key, cipher.encrypt(value))
        memoryCache[key] = value
    }

    private fun removeSecret(key: String) {
        memoryCache.remove(key)
        storage.remove(key)
    }

    private fun getSecret(key: String): String? {
        memoryCache[key]?.let { return it }
        val payload = storage.get(key) ?: return null
        return try {
            cipher.decrypt(payload).also { memoryCache[key] = it }
        } catch (_: Exception) {
            // A blob encrypted with a lost/rotated key is unreadable: drop it
            // rather than crashing playback or sync, so the user can re-enter.
            removeSecret(key)
            null
        }
    }

    companion object {
        const val PREFS_NAME = "tingyu_credentials"
    }
}
