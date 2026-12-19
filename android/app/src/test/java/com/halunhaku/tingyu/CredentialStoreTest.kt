package com.halunhaku.tingyu

import com.halunhaku.tingyu.data.prefs.CredentialKeys
import com.halunhaku.tingyu.data.prefs.CredentialStorage
import com.halunhaku.tingyu.data.prefs.CredentialStore
import com.halunhaku.tingyu.data.prefs.SecretCipher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CredentialStore behaviour on the JVM: key names match the desktop Keychain
 * accounts, values never sit in storage in clear, and unreadable blobs are
 * dropped instead of throwing.
 */
class CredentialStoreTest {

    private class InMemoryStorage : CredentialStorage {
        val map = mutableMapOf<String, String>()
        override fun get(key: String): String? = map[key]
        override fun put(key: String, value: String) {
            map[key] = value
        }

        override fun remove(key: String) {
            map.remove(key)
        }

        override fun keys(): Set<String> = map.keys.toSet()
    }

    /** Reversible fake cipher that makes clear text recognisable in assertions. */
    private class FakeCipher : SecretCipher {
        override fun encrypt(plain: String): String = "v1:fake:" + plain.reversed()
        override fun decrypt(payload: String): String {
            require(payload.startsWith("v1:fake:")) { "bad payload" }
            return payload.removePrefix("v1:fake:").reversed()
        }
    }

    @Test
    fun credentialKeysMatchDesktopAccounts() {
        assertEquals("webdav_password_src-webdav", CredentialKeys.webDavPassword("src-webdav"))
        assertEquals("quark_cookie_src-quark", CredentialKeys.quarkCookie("src-quark"))
        assertEquals("tingyu_server_token_src-server", CredentialKeys.tingyuServerToken("src-server"))
        assertEquals("tingyu_ai_api_key", CredentialKeys.AI_API_KEY)
    }

    @Test
    fun secretsRoundTripAndAreEncryptedAtRest() = runTest {
        val storage = InMemoryStorage()
        val store = CredentialStore(storage, FakeCipher())

        store.saveWebDavPassword("src-webdav", "s3cret-password")
        assertEquals("s3cret-password", store.getWebDavPassword("src-webdav"))
        assertEquals("s3cret-password".reversed().let { "v1:fake:$it" }, storage.get("webdav_password_src-webdav"))
        assertFalse(storage.get("webdav_password_src-webdav")!!.contains("s3cret-password"))

        store.saveQuarkCookie("src-quark", "__pus=abc; __kps=def")
        assertEquals("__pus=abc; __kps=def", store.getQuarkCookie("src-quark"))
        assertTrue(storage.map.containsKey("quark_cookie_src-quark"))

        store.saveTingyuServerToken("src-server", "tok-secret")
        assertEquals("tok-secret", store.getTingyuServerToken("src-server"))
        assertTrue(storage.map.containsKey("tingyu_server_token_src-server"))
        assertFalse(storage.get("tingyu_server_token_src-server")!!.contains("tok-secret"))

        store.saveAiApiKey("sk-test-123")
        assertEquals("sk-test-123", store.getAiApiKey())
        assertTrue(storage.map.containsKey("tingyu_ai_api_key"))
    }

    @Test
    fun clearingRemovesValues() = runTest {
        val storage = InMemoryStorage()
        val store = CredentialStore(storage, FakeCipher())
        store.saveWebDavPassword("src-1", "pw")
        store.saveQuarkCookie("src-1", "cookie")
        store.saveAiApiKey("sk")

        store.clearWebDavPassword("src-1")
        assertNull(store.getWebDavPassword("src-1"))
        assertTrue(store.hasSecret("quark_cookie_src-1"))

        store.clearQuarkCookie("src-1")
        assertNull(store.getQuarkCookie("src-1"))

        store.saveWebDavPassword("src-2", "pw2")
        store.saveQuarkCookie("src-2", "cookie2")
        store.saveTingyuServerToken("src-2", "tok2")
        store.clearForSource("src-2")
        assertNull(store.getWebDavPassword("src-2"))
        assertNull(store.getQuarkCookie("src-2"))
        assertNull(store.getTingyuServerToken("src-2"))
        assertEquals("sk", store.getAiApiKey())

        store.clearAiApiKey()
        assertNull(store.getAiApiKey())
    }

    @Test
    fun unreadableBlobIsDroppedNotThrown() = runTest {
        val storage = InMemoryStorage()
        storage.put("webdav_password_bad", "garbage")
        val store = CredentialStore(storage, FakeCipher())
        assertNull(store.getWebDavPassword("bad"))
        assertFalse(storage.map.containsKey("webdav_password_bad"))
    }

    @Test
    fun savingEmptyValueRemovesTheSecret() = runTest {
        val storage = InMemoryStorage()
        val store = CredentialStore(storage, FakeCipher())
        store.saveWebDavPassword("src-x", "pw")
        assertTrue(store.hasSecret(CredentialKeys.webDavPassword("src-x")))
        store.saveWebDavPassword("src-x", "")
        assertFalse(store.hasSecret(CredentialKeys.webDavPassword("src-x")))
    }
}
