package com.halunhaku.tingyu.ui.screens.sources

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.domain.model.ServerAiSettings
import com.halunhaku.tingyu.domain.model.ServerInfo
import com.halunhaku.tingyu.domain.model.ServerJob
import com.halunhaku.tingyu.domain.model.ServerQuarkFolder
import com.halunhaku.tingyu.domain.model.ServerSource
import com.halunhaku.tingyu.ui.components.TingyuEmptyState
import com.halunhaku.tingyu.ui.components.TingyuErrorState
import com.halunhaku.tingyu.ui.components.TingyuLoadingSkeleton
import com.halunhaku.tingyu.ui.screens.common.TingyuActionRow
import com.halunhaku.tingyu.ui.screens.common.TingyuChipButton
import com.halunhaku.tingyu.ui.screens.common.TingyuConfirmDialog
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.screens.common.TingyuProgressBar
import com.halunhaku.tingyu.ui.screens.common.TingyuSectionLabel
import com.halunhaku.tingyu.ui.screens.common.formatIsoToLocal
import com.halunhaku.tingyu.ui.screens.common.rememberNotifier
import com.halunhaku.tingyu.ui.screens.common.sourceKindIcon
import com.halunhaku.tingyu.ui.screens.common.sourceKindLabel
import com.halunhaku.tingyu.ui.screens.common.tingyuFieldColors
import com.halunhaku.tingyu.ui.screens.common.tingyuSwitchColors
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull


/**
 * Full-screen remote Tingyu Server management center hosted at the app root
 * (same root-overlay + `safeDrawingPadding` pattern as the Quark wizard so
 * MIUI gesture bars and IME never cover controls).
 */

// ---- Add local -------------------------------------------------------------

@Composable
internal fun AddRemoteLocalPage(
    onBack: () -> Unit,
    onSubmit: (path: String, name: String, onError: (String) -> Unit) -> Unit,
) {
    val colors = LocalTingyuColors.current
    var path by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = TingyuSpace.Space20)
            .padding(bottom = TingyuSpace.Space24),
    ) {
        Spacer(Modifier.height(TingyuSpace.Space8))
        Text(
            text = "填写软路由上的绝对目录路径，例如 /mnt/sda1/music。保存后可返回列表手动触发扫描。",
            style = TingyuType.Small,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(TingyuSpace.Space12))
        OutlinedTextField(
            value = path,
            onValueChange = {
                path = it
                error = null
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("目录路径") },
            placeholder = {
                Text("/mnt/sda1/music", style = TingyuType.Small, color = colors.textTertiary)
            },
            colors = tingyuFieldColors(),
        )
        Spacer(Modifier.height(TingyuSpace.Space8))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("显示名称（可选）") },
            placeholder = {
                Text("留空则使用目录名", style = TingyuType.Small, color = colors.textTertiary)
            },
            colors = tingyuFieldColors(),
        )
        val message = error
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(TingyuSpace.Space8))
            Text(text = message, style = TingyuType.Small, color = colors.danger)
        }
        Spacer(Modifier.height(TingyuSpace.Space16))
        Row(horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8)) {
            TingyuChipButton(label = "取消", onClick = onBack)
            TingyuChipButton(
                label = if (busy) "保存中…" else "保存来源",
                icon = Icons.Filled.Check,
                filled = true,
                enabled = !busy && path.isNotBlank(),
                onClick = {
                    if (busy) return@TingyuChipButton
                    busy = true
                    error = null
                    onSubmit(path.trim(), name.trim()) { messageText ->
                        busy = false
                        error = messageText
                    }
                },
            )
        }
    }
}

// ---- Add WebDAV ------------------------------------------------------------

@Composable
internal fun AddRemoteWebDavPage(
    onBack: () -> Unit,
    onSubmit: (
        name: String,
        url: String,
        username: String,
        password: String,
        rootPath: String,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val colors = LocalTingyuColors.current
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var rootPath by remember { mutableStateOf("/") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = TingyuSpace.Space20)
            .padding(bottom = TingyuSpace.Space24),
    ) {
        Spacer(Modifier.height(TingyuSpace.Space8))
        Text(
            text = "凭据会由软路由加密保存并在添加前校验连接；密码不会回传或展示。",
            style = TingyuType.Small,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(TingyuSpace.Space12))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("显示名称（可选）") },
            colors = tingyuFieldColors(),
        )
        Spacer(Modifier.height(TingyuSpace.Space8))
        OutlinedTextField(
            value = url,
            onValueChange = {
                url = it
                error = null
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("WebDAV 地址") },
            placeholder = {
                Text("https://dav.example.com/dav", style = TingyuType.Small, color = colors.textTertiary)
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            colors = tingyuFieldColors(),
        )
        Spacer(Modifier.height(TingyuSpace.Space8))
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("用户名") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            colors = tingyuFieldColors(),
        )
        Spacer(Modifier.height(TingyuSpace.Space8))
        OutlinedTextField(
            value = password,
            onValueChange = {
                password = it
                error = null
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("密码 / 应用专用密码") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
            colors = tingyuFieldColors(),
        )
        Spacer(Modifier.height(TingyuSpace.Space8))
        OutlinedTextField(
            value = rootPath,
            onValueChange = { rootPath = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("音乐根路径") },
            placeholder = { Text("/", style = TingyuType.Small, color = colors.textTertiary) },
            colors = tingyuFieldColors(),
        )
        val message = error
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(TingyuSpace.Space8))
            Text(text = message, style = TingyuType.Small, color = colors.danger)
        }
        Spacer(Modifier.height(TingyuSpace.Space16))
        Row(horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8)) {
            TingyuChipButton(label = "取消", onClick = onBack)
            TingyuChipButton(
                label = if (busy) "保存中…" else "保存来源",
                icon = Icons.Filled.Check,
                filled = true,
                enabled = !busy && url.isNotBlank() && password.isNotBlank(),
                onClick = {
                    if (busy) return@TingyuChipButton
                    busy = true
                    error = null
                    onSubmit(name.trim(), url.trim(), username.trim(), password, rootPath.trim()) { messageText ->
                        busy = false
                        error = messageText
                    }
                },
            )
        }
    }
}

// ---- Remote Quark folder picker -------------------------------------------

@Composable
internal fun RemoteQuarkFolderStep(
    container: AppContainer,
    localSourceId: String,
    remoteSourceId: String,
    accountName: String?,
    initialSourceName: String,
    onSaved: (ServerSource) -> Unit,
    onError: (String) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val manager = container.tingyuServerSync
    val scope = rememberCoroutineScope()

    var stack by remember { mutableStateOf(listOf("0" to "根目录")) }
    val currentFid = stack.last().first
    val folderPath = if (stack.size <= 1) "/" else "/" + stack.drop(1).joinToString("/") { it.second }

    var folders by remember { mutableStateOf<List<ServerQuarkFolder>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retryKey by remember { mutableIntStateOf(0) }
    var sourceName by remember { mutableStateOf(initialSourceName) }
    var nameTouched by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(currentFid, retryKey) {
        loading = true
        error = null
        manager.listQuarkFolders(localSourceId, remoteSourceId, currentFid)
            .onSuccess { list ->
                folders = list
                error = null
            }
            .onFailure {
                folders = null
                error = it.message?.takeIf { message -> message.isNotBlank() } ?: "无法读取软路由夸克目录"
            }
        loading = false
    }

    LaunchedEffect(stack) {
        if (!nameTouched) {
            sourceName = if (stack.size <= 1) {
                initialSourceName
            } else {
                "夸克网盘 · " + stack.drop(1).joinToString(" / ") { it.second }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "已推送账号：${accountName?.takeIf { it.isNotBlank() } ?: "夸克账号"}（Cookie 由软路由加密保存）",
            style = TingyuType.Small,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = TingyuSpace.Space20, vertical = TingyuSpace.Space4),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = TingyuSpace.Space12, vertical = TingyuSpace.Space4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            stack.forEachIndexed { index, entry ->
                if (index > 0) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                val isLast = index == stack.lastIndex
                Text(
                    text = entry.second,
                    style = TingyuType.Label,
                    color = if (isLast) colors.accent else colors.textSecondary,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(TingyuRadii.SM))
                        .clickable { stack = stack.take(index + 1) }
                        .padding(horizontal = TingyuSpace.Space8, vertical = 10.dp),
                )
            }
        }
        if (loading) {
            TingyuProgressBar(
                progress = null,
                modifier = Modifier.padding(horizontal = TingyuSpace.Space16),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val list = folders
            val currentError = error
            if (currentError != null) {
                TingyuErrorState(
                    title = "无法读取软路由夸克目录",
                    message = currentError,
                    onRetry = { retryKey += 1 },
                    modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
                )
            } else if (list == null) {
                TingyuLoadingSkeleton(rows = 4, modifier = Modifier.padding(top = TingyuSpace.Space8))
            } else if (list.isEmpty()) {
                TingyuEmptyState(
                    title = "此文件夹下没有子文件夹",
                    message = "可以直接选择当前文件夹作为软路由曲库目录。",
                    icon = Icons.Filled.FolderOpen,
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(list, key = { it.fid }) { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable { stack = stack + (folder.fid to folder.name) }
                                .padding(horizontal = TingyuSpace.Space20),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Folder,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(TingyuSpace.Space12))
                            Text(
                                text = folder.name,
                                style = TingyuType.Body,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = colors.textTertiary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = TingyuSpace.Space20,
                    end = TingyuSpace.Space20,
                    top = TingyuSpace.Space12,
                    bottom = TingyuSpace.Space16,
                ),
        ) {
            Text(
                text = "当前目录：$folderPath",
                style = TingyuType.NumSm,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(TingyuSpace.Space8))
            OutlinedTextField(
                value = sourceName,
                onValueChange = {
                    sourceName = it
                    nameTouched = true
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("软路由来源名称") },
                colors = tingyuFieldColors(),
            )
            Spacer(Modifier.height(TingyuSpace.Space10))
            TingyuChipButton(
                label = if (saving) "正在保存…" else "选择此目录并保存到软路由",
                icon = Icons.Filled.Check,
                filled = true,
                enabled = !saving && !loading && error == null,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    saving = true
                    scope.launch {
                        manager.saveQuarkFolder(
                            localSourceId = localSourceId,
                            remoteSourceId = remoteSourceId,
                            folderFid = currentFid,
                            folderPath = folderPath,
                            name = sourceName.trim().ifBlank { "夸克网盘" },
                        )
                            .onSuccess { saved ->
                                saving = false
                                onSaved(saved)
                            }
                            .onFailure {
                                saving = false
                                onError("保存软路由夸克来源失败：${it.message ?: "未知错误"}")
                            }
                    }
                },
            )
        }
    }
}

// ---- Helpers ---------------------------------------------------------------

internal fun isJobActive(job: ServerJob?): Boolean =
    job != null && job.status in setOf("queued", "running")

internal fun jobStatusLabel(status: String): String = when (status) {
    "queued" -> "排队中"
    "running" -> "进行中"
    "succeeded" -> "已完成"
    "failed" -> "失败"
    "cancelled" -> "已取消"
    else -> status.ifBlank { "未知" }
}

internal fun jobMessage(job: ServerJob): String? {
    val result = job.result
    if (result is JsonObject) {
        val message = (result["message"] as? JsonPrimitive)?.contentOrNull
        if (!message.isNullOrBlank()) return message
        val sources = result["sources"] as? kotlinx.serialization.json.JsonArray
        if (sources != null) {
            val failures = sources.mapNotNull { element ->
                val source = element as? JsonObject ?: return@mapNotNull null
                val note = (source["message"] as? JsonPrimitive)?.contentOrNull
                if (!note.isNullOrBlank()) note else null
            }
            if (failures.isNotEmpty()) return "扫描 ${sources.size} 个来源，发现 ${failures.size} 个问题：${failures.first()}"
            return "扫描完成（共 ${sources.size} 个来源）"
        }
    }
    val error = job.error?.message
    if (!error.isNullOrBlank()) return error
    return null
}
