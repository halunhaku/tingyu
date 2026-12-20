package com.halunhaku.tingyu.sources

/**
 * Pure planning logic for editing an existing `tingyu_server` source's base
 * URL / bearer token in place (without deleting the source or its library).
 */
object TingyuServerSourceEditor {
    data class Plan(
        val normalizedUrl: String,
        val token: String,
        val tokenRotated: Boolean,
    )

    fun plan(
        baseUrl: String,
        newToken: String?,
        existingToken: String?,
    ): Plan {
        val normalized = TingyuServerClient.normalizeBaseUrl(baseUrl)
        val trimmedNew = newToken?.trim().orEmpty()
        val rotated = trimmedNew.isNotEmpty()
        val effective = if (rotated) trimmedNew else existingToken?.trim().orEmpty()
        if (effective.isEmpty()) {
            throw SourceOperationException(
                SourceErrorKind.AUTH,
                SourceErrorMessages.TINGYU_SERVER_UNAUTHORIZED,
            )
        }
        return Plan(
            normalizedUrl = normalized,
            token = effective,
            tokenRotated = rotated,
        )
    }
}
