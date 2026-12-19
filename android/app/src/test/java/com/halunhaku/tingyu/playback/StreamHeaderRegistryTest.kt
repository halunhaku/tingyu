package com.halunhaku.tingyu.playback

import com.halunhaku.tingyu.domain.model.StreamSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamHeaderRegistryTest {

    @Test
    fun headersAreOnlyReturnedForTheirRegisteredUri() {
        val registry = StreamHeaderRegistry()
        registry.register(
            uri = "https://quark.example/a.flac?sign=1",
            headers = mapOf("Cookie" to "quark-cookie", "Referer" to "https://pan.quark.cn"),
            sourceId = "quark-src",
            key = "quark-src::quark://fid-1",
        )
        registry.register(
            uri = "https://dav.example/b.flac",
            headers = mapOf("Authorization" to "Basic xyz"),
            sourceId = "webdav-src",
            key = "webdav-src::https://dav.example/b.flac",
        )

        val quark = registry.lookup("https://quark.example/a.flac?sign=1")
        assertEquals("quark-src", quark?.sourceId)
        assertEquals("quark-cookie", quark?.headers?.get("Cookie"))
        assertNull(quark?.headers?.get("Authorization"))

        val webdav = registry.lookup("https://dav.example/b.flac")
        assertEquals("webdav-src", webdav?.sourceId)
        assertEquals("Basic xyz", webdav?.headers?.get("Authorization"))
        assertNull(webdav?.headers?.get("Cookie"))

        // MediaId / key lookups resolve to the same per-source entry.
        assertEquals("quark-src", registry.lookup(null, "quark-src::quark://fid-1")?.sourceId)
        assertEquals("webdav-src", registry.sourceIdFor(null, "webdav-src::https://dav.example/b.flac"))

        // Unknown URIs and keys get no headers at all.
        assertNull(registry.lookup("https://evil.example/c.flac"))
        assertTrue(registry.headersFor("https://evil.example/c.flac").isEmpty())
        assertNull(registry.lookup(null, "unknown-key"))
        assertEquals(2, registry.size)
    }

    @Test
    fun reRegisteringMovesAMediaIdToTheNewUri() {
        val registry = StreamHeaderRegistry()
        registry.register("https://quark.example/old", mapOf("Cookie" to "old"), "quark-src", key = "track-1")
        registry.register("https://quark.example/new", mapOf("Cookie" to "new"), "quark-src", key = "track-1")

        assertEquals("new", registry.lookup(null, "track-1")?.headers?.get("Cookie"))
        assertEquals("new", registry.headersFor("https://quark.example/new", "track-1")["Cookie"])
    }

    @Test
    fun specRegistrationCopiesInputHeaders() {
        val registry = StreamHeaderRegistry()
        val mutable = mutableMapOf("Cookie" to "first")
        registry.register(StreamSpec(uri = "https://quark.example/a", headers = mutable, sourceId = "quark-src"))
        mutable["Cookie"] = "mutated"
        mutable["Authorization"] = "leaked"

        val entry = registry.lookup("https://quark.example/a")
        assertEquals("first", entry?.headers?.get("Cookie"))
        assertNull(entry?.headers?.get("Authorization"))
    }

    @Test
    fun pruneExceptAndRemoveDropStaleLinks() {
        val registry = StreamHeaderRegistry()
        registry.register("https://quark.example/current", mapOf("Cookie" to "c1"), "s", key = "track-1")
        registry.register("https://quark.example/stale", mapOf("Cookie" to "c2"), "s", key = "track-2")

        registry.pruneExcept(setOf("https://quark.example/current"))
        assertEquals(1, registry.size)
        assertNull(registry.lookup("https://quark.example/stale"))
        assertNull(registry.lookup(null, "track-2"))
        assertEquals("c1", registry.lookup(null, "track-1")?.headers?.get("Cookie"))

        registry.remove("https://quark.example/current")
        assertEquals(0, registry.size)
        assertNull(registry.lookup("https://quark.example/current"))

        registry.register("https://quark.example/a", emptyMap(), "s")
        registry.clear()
        assertEquals(0, registry.size)
        assertTrue(registry.headersFor("https://quark.example/a").isEmpty())
    }
}
