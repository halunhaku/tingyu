package com.halunhaku.tingyu.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cookie jar mirrors internal/sources/quark_cookie.go: insertion-ordered
 * de-duplication, attribute filtering, and the MergeSetCookie rules that keep
 * a rotated __puus alive and drop expired cookies.
 */
class QuarkCookieManagerTest {

    @Test
    fun parseKeepsInsertionOrderAndDropsAttributesAndEmptyValues() {
        val jar = QuarkCookieJar.parse("Cookie: a=1; b=2; Path=/; bad=; domain=x; a=3\nc=4")
        assertEquals(listOf("a", "b", "c"), jar.names())
        assertEquals("a=3; b=2; c=4", jar.header())
        assertEquals("3", jar.cookies()["a"])
        assertFalse(jar.isEmpty())
    }

    @Test
    fun parseIgnoresInvalidNamesAndEmptyInput() {
        val jar = QuarkCookieJar.parse("  in valid=1; =x; ok=1; weird; __puus=abc")
        assertEquals(listOf("ok", "__puus"), jar.names())
        assertEquals("ok=1; __puus=abc", jar.header())
        assertTrue(QuarkCookieJar.parse("   ").isEmpty())
        assertEquals("", QuarkCookieJar.parse("").header())
    }

    @Test
    fun mergeSetCookieRotatesValueAndKeepsOrder() {
        val jar = QuarkCookieJar.parse("a=1; __puus=old; b=2")
        assertTrue(jar.mergeSetCookie(listOf("__puus=new; Path=/; HttpOnly")))
        assertEquals("a=1; __puus=new; b=2", jar.header())
        // Identical value again: nothing changed.
        assertFalse(jar.mergeSetCookie(listOf("__puus=new; Path=/; HttpOnly")))
    }

    @Test
    fun mergeSetCookieAddsNewCookiesAtEnd() {
        val jar = QuarkCookieJar.parse("a=1")
        assertTrue(jar.mergeSetCookie(listOf("c=3; Max-Age=3600")))
        assertEquals("a=1; c=3", jar.header())
    }

    @Test
    fun mergeSetCookieDeletesEmptiedMaxAgeAndExpiredCookies() {
        val jar = QuarkCookieJar.parse("keep=1; empty=2; zero=3; past=4; future=5; weird=6")
        val changed = jar.mergeSetCookie(
            listOf(
                "empty=; Path=/",
                "zero=3; Max-Age=0",
                "past=4; Expires=Thu, 01 Jan 1970 00:00:00 GMT",
                "future=5; Expires=Thu, 31 Dec 2099 23:59:59 GMT",
                // Quark sends non-RFC dates; an unparsable Expires must not
                // interrupt polling or delete a live session.
                "weird=6; Expires=Mon, 14-Sep-2026 12:00:00 GMT",
            ),
        )
        assertTrue(changed)
        assertEquals(listOf("keep", "future", "weird"), jar.names())
        assertEquals("keep=1; future=5; weird=6", jar.header())
    }

    @Test
    fun mergeSetCookieIgnoresInvalidNamesAndUnchangedValues() {
        val jar = QuarkCookieJar.parse("a=1")
        assertFalse(jar.mergeSetCookie(listOf("in valid=2; a=1; ; =x")))
        assertEquals("a=1", jar.header())
        assertTrue(jar.mergeSetCookie(listOf("b=2")))
        assertTrue(jar.has("b"))
    }

    @Test
    fun headerExceptDropsHousekeepingCookiesInOrder() {
        val jar = QuarkCookieJar.parse("push_vurl=x; a=1; logout_id=y; __pus=z; b=2")
        assertEquals("a=1; __pus=z; b=2", jar.headerExcept("push_vurl", "logout_id"))
    }

    @Test
    fun managerWrapsJarAndReportsRotation() {
        val manager = QuarkCookieManager("a=1; __puus=old")
        assertFalse(manager.isEmpty())
        assertTrue(manager.mergeSetCookie(listOf("__puus=new; Path=/")))
        assertEquals("a=1; __puus=new", manager.header())
        assertTrue(manager.has("__puus"))
        assertEquals("1", manager.cookies()["a"])
        val jar = manager.jar()
        assertTrue(jar.mergeSetCookie(listOf("__puus=third; Path=/")))
        assertEquals("a=1; __puus=third", jar.header())
    }

    @Test
    fun expiredJudgeUsesInjectedClock() {
        // Thu, 01 Jan 1970 00:16:40 GMT == 1_000_000 ms.
        val jar = QuarkCookieJar.parse("a=1; session=old", nowMillis = { 1_000_000L })
        assertTrue(jar.mergeSetCookie(listOf("session=old; Expires=Thu, 01 Jan 1970 00:16:40 GMT")))
        assertFalse(jar.has("session"))
        assertEquals("a=1", jar.header())
    }

    @Test
    fun mergeCookieHeadersCombinesDomainsAndLetsLaterValuesWin() {
        val merged = mergeCookieHeaders(
            listOf(
                "__pus=from-pan; b=1",
                null,
                "__puus=from-drive; b=2; c=3",
                "   ",
                "__pus=from-uop; d=4",
            ),
        )
        assertEquals("__pus=from-uop; b=2; __puus=from-drive; c=3; d=4", merged)
        assertEquals("", mergeCookieHeaders(listOf(null, "", "   ")))
        assertEquals("", mergeCookieHeaders(emptyList()))
    }

    @Test
    fun mergeCookieHeadersFiltersBlankInvalidAndAttributeSegments() {
        val merged = mergeCookieHeaders(
            listOf(
                "Cookie: good=1; bad=; in valid=2; Path=/; domain=pan.quark.cn; weird",
                "good=3; other=4\r\n",
                "=oops; =;",
            ),
        )
        assertEquals("good=3; other=4", merged)
    }

    @Test
    fun hasQuarkSessionCookieDetectsPusAndPuusOnly() {
        assertTrue(hasQuarkSessionCookie("a=1; __pus=token; b=2"))
        assertTrue(hasQuarkSessionCookie("__puus=token"))
        assertTrue(hasQuarkSessionCookie("Cookie: __pus=token"))
        assertFalse(hasQuarkSessionCookie("a=1; b=2"))
        assertFalse(hasQuarkSessionCookie("__pus=; __puus=  "))
        assertFalse(hasQuarkSessionCookie(""))
        assertFalse(hasQuarkSessionCookie("   "))
    }
}
