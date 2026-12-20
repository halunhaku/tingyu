package com.halunhaku.tingyu.ui.screens.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.halunhaku.tingyu.data.db.TrackEntity
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.sources.SourceOperationException
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.launch

/**
 * Manual metadata editor for a `tingyu_server` track. Calls
 * `PATCH /api/v1/tracks/{id}` and immediately applies the returned row to
 * Room so the library and player reflect the edit without waiting for a sync.
 */
@Composable
fun EditRemoteTrackDialog(
    container: AppContainer,
    track: TrackEntity,
    onDismiss: () -> Unit,
    onSaved: (TrackEntity) -> Unit = {},
) {
    val colors = LocalTingyuColors.current
    val scope = rememberCoroutineScope()
    var title by remember(track.id) { mutableStateOf(track.title) }
    var artist by remember(track.id) { mutableStateOf(track.artist) }
    var album by remember(track.id) { mutableStateOf(track.album) }
    var coverUrl by remember(track.id) { mutableStateOf(track.coverArtUrl.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        containerColor = colors.surfaceRaised,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textPrimary,
        shape = RoundedCornerShape(TingyuRadii.LG),
        title = { Text(text = "编辑歌曲信息", style = TingyuType.H3, color = colors.textPrimary) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("歌名") },
                    colors = tingyuFieldColors(),
                )
                Spacer(Modifier.height(TingyuSpace.Space8))
                OutlinedTextField(
                    value = artist,
                    onValueChange = {
                        artist = it
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("歌手") },
                    colors = tingyuFieldColors(),
                )
                Spacer(Modifier.height(TingyuSpace.Space8))
                OutlinedTextField(
                    value = album,
                    onValueChange = {
                        album = it
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("专辑") },
                    colors = tingyuFieldColors(),
                )
                Spacer(Modifier.height(TingyuSpace.Space8))
                OutlinedTextField(
                    value = coverUrl,
                    onValueChange = {
                        coverUrl = it
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("封面 URL（http/https，留空清除）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    colors = tingyuFieldColors(),
                )
                val message = error
                if (!message.isNullOrBlank()) {
                    Spacer(Modifier.height(TingyuSpace.Space8))
                    Text(text = message, style = TingyuType.Small, color = colors.danger)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && title.isNotBlank(),
                onClick = {
                    if (saving) return@TextButton
                    val trimmedTitle = title.trim()
                    if (trimmedTitle.isEmpty()) {
                        error = "歌名不能为空"
                        return@TextButton
                    }
                    saving = true
                    error = null
                    scope.launch {
                        container.sourceCoordinator.updateRemoteTrack(
                            track = track,
                            title = trimmedTitle,
                            artist = artist.trim(),
                            album = album.trim(),
                            coverArtUrl = coverUrl.trim(),
                        )
                            .onSuccess { updated ->
                                saving = false
                                onSaved(updated)
                            }
                            .onFailure { failure ->
                                saving = false
                                val sourceError = failure as? SourceOperationException
                                error = when (sourceError?.kind) {
                                    com.halunhaku.tingyu.sources.SourceErrorKind.READ_ONLY ->
                                        "服务端当前为只读模式，无法修改歌曲信息"
                                    com.halunhaku.tingyu.sources.SourceErrorKind.AUTH ->
                                        "访问令牌无效或已过期，请更新服务端 Token"
                                    else ->
                                        "保存失败：${failure.message ?: "未知错误"}"
                                }
                            }
                    }
                },
            ) {
                Text(
                    text = if (saving) "保存中…" else "保存",
                    style = TingyuType.Label,
                    color = if (saving || title.isBlank()) colors.textTertiary else colors.accent,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) {
                Text(text = "取消", style = TingyuType.Label, color = colors.textSecondary)
            }
        },
    )
}
