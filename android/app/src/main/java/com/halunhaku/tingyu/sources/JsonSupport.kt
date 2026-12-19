package com.halunhaku.tingyu.sources

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * JSON helpers for the source clients. kotlinx.serialization is used instead of
 * org.json because the latter is an Android stub on the JVM unit-test classpath.
 */
internal val SOURCE_JSON: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

internal fun parseJsonElement(body: String): JsonElement? {
    if (body.isBlank()) return null
    return try {
        SOURCE_JSON.parseToJsonElement(body)
    } catch (_: Exception) {
        null
    }
}

internal fun parseJsonObject(body: String): JsonObject? = parseJsonElement(body) as? JsonObject

internal fun JsonElement?.asStringOrEmpty(): String {
    val primitive = this as? JsonPrimitive ?: return ""
    if (primitive is JsonNull) return ""
    return primitive.content.trim()
}

internal fun JsonElement?.asLongOrZero(): Long {
    val primitive = this as? JsonPrimitive ?: return 0L
    if (primitive is JsonNull) return 0L
    val content = primitive.content.trim()
    return content.toLongOrNull() ?: content.toDoubleOrNull()?.toLong() ?: 0L
}

internal fun JsonElement?.asIntOrZero(): Int = asLongOrZero().toInt()

internal fun JsonElement?.asDoubleOrZero(): Double {
    val primitive = this as? JsonPrimitive ?: return 0.0
    if (primitive is JsonNull) return 0.0
    return primitive.content.trim().toDoubleOrNull() ?: 0.0
}

internal fun JsonElement?.asBooleanOrFalse(): Boolean {
    val primitive = this as? JsonPrimitive ?: return false
    if (primitive is JsonNull) return false
    return primitive.content.equals("true", ignoreCase = true)
}

internal fun JsonObject.string(key: String): String = this[key].asStringOrEmpty()

internal fun JsonObject.long(key: String): Long = this[key].asLongOrZero()

internal fun JsonObject.int(key: String): Int = this[key].asIntOrZero()

internal fun JsonObject.double(key: String): Double = this[key].asDoubleOrZero()

internal fun JsonObject.bool(key: String): Boolean = this[key].asBooleanOrFalse()

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
