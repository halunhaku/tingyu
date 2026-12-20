package com.halunhaku.tingyu.sources

import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.domain.model.SourceKind

/**
 * Friendly non-blocking hints shown after adding a source that overlaps an
 * existing one (same server URL, or same Quark account/folder). We never block
 * the add: users may legitimately keep two sources, but duplicate libraries
 * are surprising enough to deserve a heads-up.
 */
object SourceDuplicateHints {

    fun hintForAddedSource(
        added: MusicSourceEntity,
        allSources: List<MusicSourceEntity>,
    ): String? {
        val others = allSources.filter { it.id != added.id }
        return when (SourceKind.fromWire(added.kind)) {
            SourceKind.TINGYU_SERVER -> {
                val url = normalizeUrl(added.webdavUrl)
                if (url.isEmpty()) return null
                val duplicate = others.firstOrNull { other ->
                    SourceKind.fromWire(other.kind) == SourceKind.TINGYU_SERVER &&
                        normalizeUrl(other.webdavUrl) == url
                }
                duplicate?.let {
                    "提示：已存在相同地址的听屿服务端来源「${it.name}」，可能会重复显示曲目，如有重复可在来源页删除旧来源"
                }
            }

            SourceKind.QUARK -> {
                val account = added.quarkAccountName?.trim().orEmpty()
                val fid = added.quarkFolderFid?.trim().orEmpty()
                val path = added.quarkFolderPath?.trim().orEmpty()
                val duplicate = others.firstOrNull { other ->
                    if (SourceKind.fromWire(other.kind) != SourceKind.QUARK) return@firstOrNull false
                    val otherAccount = other.quarkAccountName?.trim().orEmpty()
                    val otherFid = other.quarkFolderFid?.trim().orEmpty()
                    val otherPath = other.quarkFolderPath?.trim().orEmpty()
                    when {
                        account.isNotEmpty() && otherAccount.isNotEmpty() ->
                            account == otherAccount && (fid.isEmpty() || fid == otherFid)
                        fid.isNotEmpty() -> fid == otherFid && path == otherPath
                        else -> false
                    }
                }
                duplicate?.let {
                    "提示：检测到已有重叠的夸克网盘来源「${it.name}」，可能会重复显示曲目，如有重复可在来源页删除旧来源"
                }
            }

            else -> null
        }
    }

    private fun normalizeUrl(raw: String?): String =
        raw?.trim().orEmpty().trimEnd('/').lowercase()
}
