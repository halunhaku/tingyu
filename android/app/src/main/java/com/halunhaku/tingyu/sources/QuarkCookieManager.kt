package com.halunhaku.tingyu.sources

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Quark Cookie handling, ported from the desktop client's
 * internal/sources/quark_cookie.go (itself a port of the Flutter client's
 * quark_cookie_store.dart and quark_session.dart).
 *
 * Login methods (QR scan, web login, manual paste) only produce a raw Cookie
 * header; parsing, de-duplication and the merge of Set-Cookie responses all
 * happen here, so every path ends with the same session state.
 */
class QuarkCookieJar(
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val order = mutableListOf<String>()
    private val values = LinkedHashMap<String, String>()

    /**
     * Stores one name=value pair, dropping attributes, empty values and names
     * that are not valid RFC 6265 tokens. Insertion order is preserved when an
     * existing name is updated so the Cookie header stays stable.
     */
    internal fun putPair(rawPair: String) {
        val pair = rawPair.trim()
        val equals = pair.indexOf('=')
        if (equals <= 0) return
        val name = pair.substring(0, equals).trim()
        val value = pair.substring(equals + 1).trim()
        if (!COOKIE_NAME_PATTERN.matches(name)) return
        if (SET_COOKIE_ATTRIBUTES.contains(name.lowercase())) return
        if (value.isEmpty()) return
        if (!values.containsKey(name)) order.add(name)
        values[name] = value
    }

    /** True when no cookie is set. */
    fun isEmpty(): Boolean = values.isEmpty()

    /** Renders the Cookie request header. */
    fun header(): String {
        if (values.isEmpty()) return ""
        return order.joinToString("; ") { name -> "$name=${values[name]}" }
    }

    /**
     * Renders the Cookie header without the named cookies, keeping insertion
     * order (the ticket exchange drops two housekeeping cookies).
     */
    fun headerExcept(vararg excluded: String): String {
        val skip = excluded.toSet()
        return order.filter { it !in skip }.joinToString("; ") { name -> "$name=${values[name]}" }
    }

    /** Cookie names in insertion order. */
    fun names(): List<String> = order.toList()

    /** A copy of the stored cookies. */
    fun cookies(): Map<String, String> = LinkedHashMap(values)

    /** True when [name] is present. */
    fun has(name: String): Boolean = values.containsKey(name)

    /**
     * Applies Set-Cookie response headers and reports whether the session
     * changed. Expired or emptied cookies are removed (max-age<=0, or an
     * Expires in the past), matching the desktop jar's rules.
     */
    fun mergeSetCookie(headers: List<String>): Boolean {
        var changed = false
        for (header in headers) {
            val parts = header.split(';')
            val pair = parts.firstOrNull()?.trim().orEmpty()
            val equals = pair.indexOf('=')
            if (equals <= 0) continue
            val name = pair.substring(0, equals).trim()
            if (!COOKIE_NAME_PATTERN.matches(name)) continue
            val value = pair.substring(equals + 1).trim()
            if (value.isEmpty() || deletesCookie(parts.drop(1))) {
                if (remove(name)) changed = true
                continue
            }
            val existing = values[name]
            if (existing == null || existing != value) {
                putPair("$name=$value")
                changed = true
            }
        }
        return changed
    }

    private fun remove(name: String): Boolean {
        if (!values.containsKey(name)) return false
        values.remove(name)
        val index = order.indexOf(name)
        if (index >= 0) order.removeAt(index)
        return true
    }

    private fun deletesCookie(attributes: List<String>): Boolean {
        for (attribute in attributes) {
            val trimmed = attribute.trim()
            val equals = trimmed.indexOf('=')
            if (equals <= 0) continue
            val name = trimmed.substring(0, equals).trim().lowercase()
            val value = trimmed.substring(equals + 1).trim()
            when (name) {
                "max-age" -> {
                    if (STRICT_INTEGER.matches(value)) {
                        val seconds = value.toLongOrNull()
                        if (seconds != null && seconds <= 0) return true
                    }
                }
                "expires" -> {
                    // Quark sends non-RFC dates such as `Mon, 14-Sep-2026 …`;
                    // an unparsable Expires must not interrupt polling or
                    // delete a live session.
                    val expiresAt = parseHttpDate(value)
                    if (expiresAt != null && expiresAt <= nowMillis()) return true
                }
            }
        }
        return false
    }

    private fun parseHttpDate(value: String): Long? {
        val text = value.trim()
        if (text.isEmpty()) return null
        tryParseZoned(text, DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.US))?.let { return it }
        tryParseZoned(text, RFC850_FORMATTER)?.let { return it }
        try {
            return LocalDateTime.parse(text, ANSIC_FORMATTER).toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (_: Exception) {
            // Unparsable date: not expired.
        }
        return null
    }

    private fun tryParseZoned(text: String, formatter: DateTimeFormatter): Long? = try {
        ZonedDateTime.parse(text, formatter).toInstant().toEpochMilli()
    } catch (_: Exception) {
        null
    }

    companion object {
        /** The RFC 6265 token rule the Flutter client enforces. */
        private val COOKIE_NAME_PATTERN = Regex("""^[!#$%&'*+.^_`|~0-9A-Za-z-]+$""")

        /** Names that appear on the right side of Set-Cookie but are not cookies. */
        private val SET_COOKIE_ATTRIBUTES = setOf(
            "domain", "expires", "httponly", "max-age", "partitioned", "path", "samesite", "secure",
        )

        private val STRICT_INTEGER = Regex("""^[+-]?\d+$""")
        private val RFC850_FORMATTER = DateTimeFormatter.ofPattern("EEEE, dd-MMM-yy HH:mm:ss zzz", Locale.US)
        private val ANSIC_FORMATTER = DateTimeFormatter.ofPattern("EEE MMM d HH:mm:ss yyyy", Locale.US)

        /** Parses a browser Cookie request header. */
        fun parse(raw: String, nowMillis: () -> Long = { System.currentTimeMillis() }): QuarkCookieJar {
            val jar = QuarkCookieJar(nowMillis)
            var value = raw.trim()
            if (value.startsWith("cookie:", ignoreCase = true)) {
                val index = value.indexOf(':')
                if (index >= 0) value = value.substring(index + 1).trim()
            }
            value = value.replace("\r\n", ";").replace("\n", ";").replace("\r", ";")
            for (part in value.split(';')) jar.putPair(part)
            return jar
        }
    }
}

/**
 * Stateful wrapper around one [QuarkCookieJar] used by [QuarkClient]: it owns
 * the current Cookie header for a single operation (validate, list, download,
 * QR login) and merges every Set-Cookie response so a rotated `__puus` is
 * picked up immediately.
 */
class QuarkCookieManager(
    rawCookie: String = "",
    nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val cookieJar: QuarkCookieJar = QuarkCookieJar.parse(rawCookie, nowMillis)

    fun header(): String = cookieJar.header()

    fun headerExcept(vararg excluded: String): String = cookieJar.headerExcept(*excluded)

    fun isEmpty(): Boolean = cookieJar.isEmpty()

    fun has(name: String): Boolean = cookieJar.has(name)

    fun names(): List<String> = cookieJar.names()

    fun cookies(): Map<String, String> = cookieJar.cookies()

    /** Merges Set-Cookie headers and returns true when the cookie set changed. */
    fun mergeSetCookie(headers: List<String>): Boolean = cookieJar.mergeSetCookie(headers)

    fun jar(): QuarkCookieJar = cookieJar
}

/**
 * Merges cookie headers read from several Quark domains (pan, drive, drive-pc,
 * passport, uop) into one canonical Cookie request header. Later values win
 * while the first-seen order is kept; blank, malformed and attribute segments
 * are dropped by [QuarkCookieJar].
 */
fun mergeCookieHeaders(rawHeaders: List<String?>): String {
    val jar = QuarkCookieJar()
    for (raw in rawHeaders) {
        if (raw.isNullOrBlank()) continue
        val parsed = QuarkCookieJar.parse(raw)
        val values = parsed.cookies()
        for (name in parsed.names()) {
            val value = values[name] ?: continue
            jar.putPair("$name=$value")
        }
    }
    return jar.header()
}

/**
 * True when [cookie] carries a Quark login session cookie (`__pus` or
 * `__puus`). Anonymous browser cookies alone do not count.
 */
fun hasQuarkSessionCookie(cookie: String): Boolean {
    if (cookie.isBlank()) return false
    val jar = QuarkCookieJar.parse(cookie)
    return jar.has("__pus") || jar.has("__puus")
}
