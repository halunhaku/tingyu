package com.halunhaku.tingyu.ui.screens.sources

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.domain.model.QuarkFolderEntry
import com.halunhaku.tingyu.domain.model.QuarkQrPollResult
import com.halunhaku.tingyu.domain.model.QuarkQrSession
import com.halunhaku.tingyu.ui.components.TingyuEmptyState
import com.halunhaku.tingyu.ui.components.TingyuErrorState
import com.halunhaku.tingyu.ui.components.TingyuLoadingSkeleton
import com.halunhaku.tingyu.ui.screens.common.TingyuActionRow
import com.halunhaku.tingyu.ui.screens.common.TingyuChipButton
import com.halunhaku.tingyu.ui.screens.common.TingyuFormDialogShell
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.screens.common.TingyuProgressBar
import com.halunhaku.tingyu.ui.screens.common.TingyuSegmentedTabs
import com.halunhaku.tingyu.ui.screens.common.rememberNotifier
import com.halunhaku.tingyu.ui.screens.common.tingyuFieldColors
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Bottom sheet offering the four ways to add a music source.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSourceChooserSheet(
    onDismiss: () -> Unit,
    onLocalFolder: () -> Unit,
    onWebDav: () -> Unit,
    onQuark: () -> Unit,
    onTingyuServer: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        shape = RoundedCornerShape(topStart = TingyuRadii.XL, topEnd = TingyuRadii.XL),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.borderStrong) },
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = TingyuSpace.Space12)
                .padding(bottom = TingyuSpace.Space12),
        ) {
            Text(
                text = "添加音乐来源",
                style = TingyuType.H3,
                color = colors.textPrimary,
                modifier = Modifier.padding(start = TingyuSpace.Space8, bottom = TingyuSpace.Space4),
            )
            TingyuActionRow(
                icon = Icons.Filled.Folder,
                label = "本地文件夹",
                supportingText = "通过系统文件选择器授权设备上的音乐文件夹",
                tint = colors.accent,
                onClick = onLocalFolder,
            )
            TingyuActionRow(
                icon = Icons.Filled.Cloud,
                label = "WebDAV",
                supportingText = "连接 NAS 或网盘提供的 WebDAV 服务",
                tint = colors.accent,
                onClick = onWebDav,
            )
            TingyuActionRow(
                icon = Icons.Filled.CloudQueue,
                label = "夸克网盘",
                supportingText = "夸克 App 一键授权、短信登录或导入 Cookie，再选择音乐目录",
                tint = colors.accent,
                onClick = onQuark,
            )
            TingyuActionRow(
                icon = Icons.Filled.Dns,
                label = "听屿服务端",
                supportingText = "连接软路由或 Tailscale 上自建的听屿服务",
                tint = colors.accent,
                onClick = onTingyuServer,
            )
            Spacer(Modifier.height(TingyuSpace.Space8))
        }
    }
}

// ---- WebDAV dialog --------------------------------------------------------

@Composable
fun WebDavSourceDialog(
    container: AppContainer,
    onDismiss: () -> Unit,
    onAdded: (MusicSourceEntity) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("WebDAV") }
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var rootPath by remember { mutableStateOf("/") }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var resultIsError by remember { mutableStateOf(false) }
    val busy = testing || saving

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        TingyuFormDialogShell(onDismiss = onDismiss) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(TingyuSpace.Space20),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "添加 WebDAV",
                        style = TingyuType.H3,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TingyuIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "关闭添加 WebDAV 对话框",
                        onClick = onDismiss,
                        enabled = !saving,
                        tint = colors.textSecondary,
                    )
                }
                Spacer(Modifier.height(TingyuSpace.Space8))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("显示名称") },
                    colors = tingyuFieldColors(),
                )
                Spacer(Modifier.height(TingyuSpace.Space8))
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        resultMessage = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("服务器地址") },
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
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("密码") },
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
                    label = { Text("音乐根目录") },
                    placeholder = { Text("/", style = TingyuType.Small, color = colors.textTertiary) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    colors = tingyuFieldColors(),
                )
                val message = resultMessage
                if (!message.isNullOrBlank()) {
                    Spacer(Modifier.height(TingyuSpace.Space8))
                    Text(
                        text = message,
                        style = TingyuType.Small,
                        color = if (resultIsError) colors.danger else colors.success,
                    )
                }
                Spacer(Modifier.height(TingyuSpace.Space16))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
                ) {
                    TingyuChipButton(
                        label = if (testing) "测试中…" else "测试连接",
                        enabled = !busy && url.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            resultMessage = null
                            testing = true
                            scope.launch {
                                val root = normalizedWebDavRoot(rootPath)
                                container.sourceCoordinator
                                    .testWebDav(url.trim(), username.trim(), password, root)
                                    .onSuccess {
                                        resultIsError = false
                                        resultMessage = "连接成功，可以保存该来源。"
                                    }
                                    .onFailure {
                                        resultIsError = true
                                        resultMessage = "连接失败：${it.message ?: "未知错误"}"
                                    }
                                testing = false
                            }
                        },
                    )
                    TingyuChipButton(
                        label = if (saving) "保存中…" else "保存并同步",
                        filled = true,
                        enabled = !busy && url.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            resultMessage = null
                            saving = true
                            scope.launch {
                                val root = normalizedWebDavRoot(rootPath)
                                container.sourceCoordinator
                                    .addWebDavSource(
                                        name.trim().ifBlank { "WebDAV" },
                                        url.trim(),
                                        username.trim(),
                                        password,
                                        root,
                                    )
                                    .onSuccess { source ->
                                        saving = false
                                        onAdded(source)
                                        onDismiss()
                                    }
                                    .onFailure {
                                        saving = false
                                        resultIsError = true
                                        resultMessage = "保存失败：${it.message ?: "未知错误"}"
                                    }
                            }
                        },
                    )
                }
            }
        }
    }
}

private fun normalizedWebDavRoot(raw: String): String {
    val trimmed = raw.trim()
    return when {
        trimmed.isEmpty() -> "/"
        trimmed.startsWith("/") -> trimmed
        else -> "/$trimmed"
    }
}

// ---- Tingyu Server dialog ------------------------------------------------

@Composable
fun TingyuServerSourceDialog(
    container: AppContainer,
    onDismiss: () -> Unit,
    onAdded: (MusicSourceEntity) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var resultIsError by remember { mutableStateOf(false) }
    val busy = testing || saving
    val inputsReady = baseUrl.isNotBlank() && token.isNotBlank()

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            // Let the dialog window reach the real screen edges so the shell's
            // safeDrawingPadding (status bar + gesture bar + IME) is accurate.
            decorFitsSystemWindows = false,
        ),
    ) {
        TingyuFormDialogShell(onDismiss = onDismiss) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(TingyuSpace.Space20),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "添加听屿服务端",
                        style = TingyuType.H3,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TingyuIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "关闭添加听屿服务端对话框",
                        onClick = onDismiss,
                        enabled = !saving,
                        tint = colors.textSecondary,
                    )
                }
                Spacer(Modifier.height(TingyuSpace.Space4))
                Text(
                    text = "连接运行在软路由、NAS 或 Tailscale 内网中的听屿无头服务端，曲库与歌词都从服务端读取。",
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
                    placeholder = {
                        Text(
                            "留空则使用地址中的主机名",
                            style = TingyuType.Small,
                            color = colors.textTertiary,
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    colors = tingyuFieldColors(),
                )
                Spacer(Modifier.height(TingyuSpace.Space8))
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        baseUrl = it
                        resultMessage = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("服务器地址") },
                    placeholder = {
                        Text(
                            "http://100.x.y.z:8787 或 http://tingyu-router:8787",
                            style = TingyuType.Small,
                            color = colors.textTertiary,
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    colors = tingyuFieldColors(),
                )
                Spacer(Modifier.height(TingyuSpace.Space8))
                OutlinedTextField(
                    value = token,
                    onValueChange = {
                        token = it
                        resultMessage = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("访问令牌（Bearer Token）") },
                    placeholder = {
                        Text(
                            "服务端 TINGYU_AUTH_TOKEN 的值",
                            style = TingyuType.Small,
                            color = colors.textTertiary,
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    colors = tingyuFieldColors(),
                )
                val message = resultMessage
                if (!message.isNullOrBlank()) {
                    Spacer(Modifier.height(TingyuSpace.Space8))
                    Text(
                        text = message,
                        style = TingyuType.Small,
                        color = if (resultIsError) colors.danger else colors.success,
                    )
                }
                Spacer(Modifier.height(TingyuSpace.Space16))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
                ) {
                    TingyuChipButton(
                        label = if (testing) "测试中…" else "测试连接",
                        enabled = !busy && inputsReady,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            resultMessage = null
                            testing = true
                            scope.launch {
                                container.sourceCoordinator
                                    .testTingyuServer(baseUrl.trim(), token.trim())
                                    .onSuccess { info ->
                                        resultIsError = false
                                        val version = formatTingyuServerVersion(info.version)
                                        resultMessage = "连接成功：服务端 $version · 曲库 ${info.counts.tracks} 首"
                                    }
                                    .onFailure {
                                        resultIsError = true
                                        resultMessage = "连接失败：${it.message ?: "未知错误"}"
                                    }
                                testing = false
                            }
                        },
                    )
                    TingyuChipButton(
                        label = if (saving) "保存中…" else "添加并同步",
                        filled = true,
                        enabled = !busy && inputsReady,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            resultMessage = null
                            saving = true
                            scope.launch {
                                container.sourceCoordinator
                                    .addTingyuServerSource(name.trim(), baseUrl.trim(), token.trim())
                                    .onSuccess { source ->
                                        saving = false
                                        onAdded(source)
                                        onDismiss()
                                    }
                                    .onFailure {
                                        saving = false
                                        resultIsError = true
                                        resultMessage = "保存失败：${it.message ?: "未知错误"}"
                                    }
                            }
                        },
                    )
                }
                // Keep the action row clear of the gesture bar / soft keyboard
                // edge on compact screens.
                Spacer(Modifier.height(TingyuSpace.Space8))
            }
        }
    }
}

/**
 * In-place editor for an existing `tingyu_server` source: updates the server
 * base URL and/or rotates the encrypted bearer token without deleting the
 * source or losing the local library.
 */
@Composable
fun TingyuServerEditDialog(
    container: AppContainer,
    source: MusicSourceEntity,
    onDismiss: () -> Unit,
    onUpdated: (MusicSourceEntity) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val scope = rememberCoroutineScope()
    var baseUrl by remember(source.id) { mutableStateOf(source.webdavUrl.orEmpty()) }
    var token by remember(source.id) { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var resultIsError by remember { mutableStateOf(false) }
    val busy = testing || saving

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        TingyuFormDialogShell(onDismiss = onDismiss) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(TingyuSpace.Space20),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "编辑听屿服务端",
                        style = TingyuType.H3,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TingyuIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "关闭编辑听屿服务端对话框",
                        onClick = onDismiss,
                        enabled = !saving,
                        tint = colors.textSecondary,
                    )
                }
                Spacer(Modifier.height(TingyuSpace.Space4))
                Text(
                    text = "原地更新服务端地址或访问令牌，保留已有曲目与歌单映射。",
                    style = TingyuType.Small,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(TingyuSpace.Space12))
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        baseUrl = it
                        resultMessage = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("服务器地址") },
                    placeholder = {
                        Text(
                            "http://100.x.y.z:8787 或 http://tingyu-router:8787",
                            style = TingyuType.Small,
                            color = colors.textTertiary,
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    colors = tingyuFieldColors(),
                )
                Spacer(Modifier.height(TingyuSpace.Space8))
                OutlinedTextField(
                    value = token,
                    onValueChange = {
                        token = it
                        resultMessage = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("新访问令牌（Bearer Token）") },
                    placeholder = {
                        Text(
                            "留空则保持当前已保存的 Token 不变",
                            style = TingyuType.Small,
                            color = colors.textTertiary,
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    colors = tingyuFieldColors(),
                )
                val message = resultMessage
                if (!message.isNullOrBlank()) {
                    Spacer(Modifier.height(TingyuSpace.Space8))
                    Text(
                        text = message,
                        style = TingyuType.Small,
                        color = if (resultIsError) colors.danger else colors.success,
                    )
                }
                Spacer(Modifier.height(TingyuSpace.Space16))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
                ) {
                    TingyuChipButton(
                        label = if (testing) "测试中…" else "测试连接",
                        enabled = !busy && baseUrl.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            resultMessage = null
                            testing = true
                            scope.launch {
                                val effectiveToken = token.trim().takeIf { it.isNotEmpty() }
                                    ?: container.credentialStore.getTingyuServerToken(source.id).orEmpty()
                                container.sourceCoordinator
                                    .testTingyuServer(baseUrl.trim(), effectiveToken)
                                    .onSuccess { info ->
                                        resultIsError = false
                                        val version = formatTingyuServerVersion(info.version)
                                        resultMessage = "连接成功：服务端 $version · 曲库 ${info.counts.tracks} 首"
                                    }
                                    .onFailure {
                                        resultIsError = true
                                        resultMessage = "连接失败：${it.message ?: "未知错误"}"
                                    }
                                testing = false
                            }
                        },
                    )
                    TingyuChipButton(
                        label = if (saving) "保存中…" else "保存修改",
                        filled = true,
                        enabled = !busy && baseUrl.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            resultMessage = null
                            saving = true
                            scope.launch {
                                container.sourceCoordinator
                                    .updateTingyuServerSource(
                                        sourceId = source.id,
                                        baseUrl = baseUrl.trim(),
                                        token = token.trim().takeIf { it.isNotEmpty() },
                                    )
                                    .onSuccess { updated ->
                                        saving = false
                                        onUpdated(updated)
                                        onDismiss()
                                    }
                                    .onFailure {
                                        saving = false
                                        resultIsError = true
                                        resultMessage = "保存失败：${it.message ?: "未知错误"}"
                                    }
                            }
                        },
                    )
                }
                Spacer(Modifier.height(TingyuSpace.Space8))
            }
        }
    }
}

// ---- Quark wizard ---------------------------------------------------------

private sealed interface QrStatus {
    data object Waiting : QrStatus
    data object Scanned : QrStatus
    data object Confirmed : QrStatus
    data object Expired : QrStatus
    data class Error(val message: String) : QrStatus
}

/**
 * Full-screen Quark Netdisk wizard: step 1 login (QR code or Cookie import),
 * step 2 folder picker with breadcrumb navigation.
 */
internal fun formatTingyuServerVersion(raw: String?): String {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return "未知版本"
    if (trimmed.startsWith("v", ignoreCase = true) || trimmed.contains("-v", ignoreCase = true)) {
        return trimmed
    }
    return "v$trimmed"
}

@Composable
fun QuarkSourceWizard(
    container: AppContainer,
    onDismiss: () -> Unit,
    onAdded: (MusicSourceEntity) -> Unit,
) {
    val colors = LocalTingyuColors.current
    var step by remember { mutableIntStateOf(0) }
    var cookie by remember { mutableStateOf("") }
    var accountName by remember { mutableStateOf<String?>(null) }

    // Hosted as an in-app full-screen overlay at the TingyuApp root instead
    // of a separate Dialog window: MIUI/Android 17 constrains dialog windows
    // to the inset content area while still measuring the Compose root at
    // display height, so bottom controls were clipped behind the gesture bar.
    // The overlay shares the activity's edge-to-edge window and real insets.
    BackHandler {
        if (step == 1) step = 0 else onDismiss()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
    ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    // safeDrawing covers status bar, display cutouts, gesture
                    // navigation bar and IME in one consistent inset.
                    .safeDrawingPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(start = TingyuSpace.Space4, end = TingyuSpace.Space12),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (step == 1) {
                        TingyuIconButton(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回夸克登录",
                            onClick = { step = 0 },
                            tint = colors.textPrimary,
                        )
                    } else {
                        TingyuIconButton(
                            icon = Icons.Filled.Close,
                            contentDescription = "关闭夸克网盘登录",
                            onClick = onDismiss,
                            tint = colors.textPrimary,
                        )
                    }
                    Text(
                        text = if (step == 0) "添加夸克网盘" else "选择音乐文件夹",
                        style = TingyuType.H3,
                        color = colors.textPrimary,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = TingyuSpace.Space4),
                    )
                    Text(
                        text = if (step == 0) "1 / 2" else "2 / 2",
                        style = TingyuType.NumSm,
                        color = colors.textTertiary,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    if (step == 0) {
                        QuarkLoginStep(
                            container = container,
                            onLoggedIn = { newCookie, name ->
                                cookie = newCookie
                                accountName = name
                                step = 1
                            },
                        )
                    } else {
                        QuarkFolderStep(
                            container = container,
                            cookie = cookie,
                            accountName = accountName,
                            onSelected = { source ->
                                onAdded(source)
                                onDismiss()
                            },
                        )
                    }
                }
            }
    }
}

@Composable
internal fun QuarkLoginStep(
    container: AppContainer,
    onLoggedIn: (cookie: String, accountName: String?) -> Unit,
) {
    var method by remember { mutableIntStateOf(0) }
    Column(modifier = Modifier.fillMaxSize()) {
        TingyuSegmentedTabs(
            tabs = listOf("夸克 App 登录", "短信登录", "Cookie"),
            selectedIndex = method,
            onSelected = { method = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = TingyuSpace.Space4),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            when (method) {
                0 -> QuarkAppLogin(container = container, onLoggedIn = onLoggedIn)
                1 -> QuarkWebViewLogin(container = container, onLoggedIn = onLoggedIn)
                else -> QuarkCookieLogin(container = container, onLoggedIn = onLoggedIn)
            }
        }
    }
}

/**
 * Preferred Quark login tab: obtains a QR login session, offers a one-tap
 * handoff to the installed Quark app (which opens its in-app confirmation
 * page directly), and keeps the QR code + gallery save as a fallback for
 * two-device or app-less users.
 */
@Composable
private fun QuarkAppLogin(
    container: AppContainer,
    onLoggedIn: (cookie: String, accountName: String?) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var refreshKey by remember { mutableIntStateOf(0) }
    var pollTrigger by remember { mutableIntStateOf(0) }
    var quarkPackage by remember {
        mutableStateOf(runCatching { findInstalledQuarkPackage(context) }.getOrNull())
    }
    var starting by remember { mutableStateOf(true) }
    var session by remember { mutableStateOf<QuarkQrSession?>(null) }
    var startError by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<QrStatus>(QrStatus.Waiting) }
    var savingQr by remember { mutableStateOf(false) }
    var saveNotice by remember { mutableStateOf<String?>(null) }
    var saveNoticeIsError by remember { mutableStateOf(false) }
    var openError by remember { mutableStateOf<String?>(null) }
    val latestSession by rememberUpdatedState(session)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                quarkPackage = runCatching { findInstalledQuarkPackage(context) }.getOrNull()
                // Returning from the Quark app after confirming login: poll
                // immediately instead of waiting for the next 2s tick.
                if (latestSession != null) pollTrigger += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(refreshKey) {
        starting = true
        session = null
        startError = null
        status = QrStatus.Waiting
        saveNotice = null
        saveNoticeIsError = false
        openError = null
        container.sourceCoordinator.startQuarkQrLogin()
            .onSuccess { session = it }
            .onFailure {
                startError = it.message?.takeIf { message -> message.isNotBlank() } ?: "无法获取登录二维码"
            }
        starting = false
    }

    LaunchedEffect(session?.token, pollTrigger) {
        val token = session?.token ?: return@LaunchedEffect
        try {
            while (true) {
                when (val result = container.sourceCoordinator.pollQuarkQrLogin(token)) {
                    QuarkQrPollResult.Waiting -> {
                        status = QrStatus.Waiting
                        delay(2_000L)
                    }

                    QuarkQrPollResult.Scanned -> {
                        status = QrStatus.Scanned
                        delay(1_500L)
                    }

                    QuarkQrPollResult.Expired -> {
                        status = QrStatus.Expired
                        break
                    }

                    is QuarkQrPollResult.Confirmed -> {
                        status = QrStatus.Confirmed
                        onLoggedIn(result.cookie, result.accountName)
                        break
                    }

                    is QuarkQrPollResult.Error -> {
                        status = QrStatus.Error(result.message)
                        break
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = QrStatus.Error(e.message?.takeIf { it.isNotBlank() } ?: "轮询登录状态失败")
        }
    }

    val qrSize = 220.dp
    val qrPx = with(LocalDensity.current) { qrSize.roundToPx() }
    val qrImage = remember(session?.qrContent, qrPx) {
        session?.qrContent?.let { content -> generateQrBitmap(content, qrPx) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = TingyuSpace.Space20),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(TingyuSpace.Space16))
        val currentError = startError
        when {
            starting -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(TingyuSpace.Space12))
                    CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp)
                    Spacer(Modifier.height(TingyuSpace.Space12))
                    Text(
                        text = "正在获取登录二维码…",
                        style = TingyuType.Small,
                        color = colors.textSecondary,
                    )
                }
            }

            currentError != null -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = "获取二维码失败", style = TingyuType.H3, color = colors.textPrimary)
                    Spacer(Modifier.height(TingyuSpace.Space8))
                    Text(
                        text = currentError,
                        style = TingyuType.Small,
                        color = colors.danger,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(TingyuSpace.Space16))
                    TingyuChipButton(
                        label = "重试",
                        icon = Icons.Filled.Refresh,
                        filled = true,
                        onClick = { refreshKey += 1 },
                    )
                }
            }

            else -> {
                val installedPackage = quarkPackage
                val qrContent = session?.qrContent
                if (installedPackage != null) {
                    QuarkPrimaryButton(
                        label = "打开夸克 App 确认登录",
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        enabled = qrContent != null && status !is QrStatus.Confirmed,
                        onClick = {
                            val content = qrContent ?: return@QuarkPrimaryButton
                            openError = null
                            val opened = openQuarkAppLogin(context, content, installedPackage)
                            if (!opened) {
                                openError = "未能打开夸克 App，请使用下方二维码扫码登录"
                            }
                        },
                    )
                    Spacer(Modifier.height(TingyuSpace.Space8))
                    Text(
                        text = "点击后在夸克内点「确认登录」，再切回听屿即可自动完成",
                        style = TingyuType.Small,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Text(
                        text = "未检测到夸克 App，可使用下方二维码或切到「短信登录」",
                        style = TingyuType.Small,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
                val openFailure = openError
                if (!openFailure.isNullOrBlank()) {
                    Spacer(Modifier.height(TingyuSpace.Space8))
                    Text(
                        text = openFailure,
                        style = TingyuType.Small,
                        color = colors.danger,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(TingyuSpace.Space16))
                if (qrImage != null) {
                    Box(
                        modifier = Modifier
                            .size(qrSize + 24.dp)
                            .clip(RoundedCornerShape(TingyuRadii.LG))
                            .background(Color.White)
                            .padding(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            bitmap = qrImage,
                            contentDescription = "夸克网盘登录二维码",
                            modifier = Modifier.size(qrSize),
                            contentScale = ContentScale.Fit,
                        )
                    }
                    Spacer(Modifier.height(TingyuSpace.Space12))
                    val statusText = when (val s = status) {
                        QrStatus.Waiting -> "请使用夸克 App 扫码登录，或点击上方按钮直接确认"
                        QrStatus.Scanned -> "已扫码，请在手机上确认登录"
                        QrStatus.Confirmed -> "登录成功，正在进入下一步…"
                        QrStatus.Expired -> "二维码已过期，请刷新后重试"
                        is QrStatus.Error -> s.message
                    }
                    val needsRetry = status is QrStatus.Expired || status is QrStatus.Error
                    Text(
                        text = statusText,
                        style = TingyuType.Body,
                        color = if (needsRetry) colors.danger else colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                    if (status !is QrStatus.Confirmed) {
                        Spacer(Modifier.height(TingyuSpace.Space12))
                        TingyuChipButton(
                            label = "刷新二维码",
                            icon = Icons.Filled.Refresh,
                            filled = needsRetry,
                            onClick = { refreshKey += 1 },
                        )
                        Spacer(Modifier.height(TingyuSpace.Space8))
                        TingyuChipButton(
                            label = if (savingQr) "保存中…" else "保存二维码到相册",
                            icon = Icons.Filled.Download,
                            enabled = !savingQr,
                            onClick = {
                                val content = session?.qrContent ?: return@TingyuChipButton
                                savingQr = true
                                saveNotice = null
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        saveQuarkQrToGallery(context, content)
                                    }
                                    savingQr = false
                                    result
                                        .onSuccess { message ->
                                            saveNoticeIsError = false
                                            saveNotice = message
                                        }
                                        .onFailure { error ->
                                            saveNoticeIsError = true
                                            saveNotice = error.message
                                                ?.takeIf { message -> message.isNotBlank() }
                                                ?: "保存失败，请重试"
                                        }
                                }
                            },
                        )
                        val notice = saveNotice
                        if (!notice.isNullOrBlank()) {
                            Spacer(Modifier.height(TingyuSpace.Space8))
                            Text(
                                text = notice,
                                style = TingyuType.Small,
                                color = if (saveNoticeIsError) colors.danger else colors.success,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
                    Text(
                        text = "未获取到二维码，请重试。",
                        style = TingyuType.Body,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(TingyuSpace.Space12))
                    TingyuChipButton(
                        label = "刷新二维码",
                        icon = Icons.Filled.Refresh,
                        filled = true,
                        onClick = { refreshKey += 1 },
                    )
                }
            }
        }
        Spacer(Modifier.height(TingyuSpace.Space16))
        Text(
            text = "登录后可在下一步选择要同步的网盘音乐文件夹。",
            style = TingyuType.Small,
            color = colors.textTertiary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(TingyuSpace.Space24))
    }
}

/** Full-width 52dp accent primary action used by the Quark app handoff. */
@Composable
private fun QuarkPrimaryButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.Full)
    val background = if (enabled) colors.accent else colors.surfaceSunken
    val contentColor = if (enabled) colors.onAccent else colors.textDisabled
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(background)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = TingyuSpace.Space16),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(TingyuSpace.Space8))
            Text(
                text = label,
                style = TingyuType.Label,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun QuarkCookieLogin(
    container: AppContainer,
    onLoggedIn: (cookie: String, accountName: String?) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val scope = rememberCoroutineScope()
    var cookieInput by remember { mutableStateOf("") }
    var validating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = TingyuSpace.Space20, vertical = TingyuSpace.Space12),
    ) {
        Text(
            text = "从夸克网页版复制 Cookie 并粘贴到下方，客户端会校验通过后进入下一步。",
            style = TingyuType.Small,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(TingyuSpace.Space12))
        OutlinedTextField(
            value = cookieInput,
            onValueChange = {
                cookieInput = it
                error = null
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 140.dp),
            label = { Text("夸克 Cookie") },
            placeholder = {
                Text(
                    text = "粘贴完整 Cookie…",
                    style = TingyuType.Small,
                    color = colors.textTertiary,
                )
            },
            textStyle = TingyuType.Small.copy(color = colors.textPrimary),
            colors = tingyuFieldColors(),
            minLines = 5,
            maxLines = 8,
        )
        val currentError = error
        if (currentError != null) {
            Spacer(Modifier.height(TingyuSpace.Space8))
            Text(text = currentError, style = TingyuType.Small, color = colors.danger)
        }
        Spacer(Modifier.height(TingyuSpace.Space12))
        TingyuChipButton(
            label = if (validating) "验证中…" else "验证 Cookie 并继续",
            filled = true,
            enabled = !validating && cookieInput.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                validating = true
                error = null
                val cookie = cookieInput.trim()
                scope.launch {
                    container.sourceCoordinator.validateQuarkCookie(cookie)
                        .onSuccess { name ->
                            validating = false
                            onLoggedIn(cookie, name)
                        }
                        .onFailure {
                            validating = false
                            error = it.message?.takeIf { message -> message.isNotBlank() } ?: "Cookie 无效或已过期"
                        }
                }
            },
        )
    }
}

@Composable
private fun QuarkFolderStep(
    container: AppContainer,
    cookie: String,
    accountName: String?,
    onSelected: (MusicSourceEntity) -> Unit,
) {
    val colors = LocalTingyuColors.current
    val scope = rememberCoroutineScope()
    val notifier = rememberNotifier()

    var stack by remember { mutableStateOf(listOf("0" to "根目录")) }
    val currentFid = stack.last().first
    val folderPath = if (stack.size <= 1) "/" else "/" + stack.drop(1).joinToString("/") { it.second }

    var folders by remember { mutableStateOf<List<QuarkFolderEntry>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retryKey by remember { mutableIntStateOf(0) }
    var sourceName by remember { mutableStateOf("夸克网盘") }
    var nameTouched by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(currentFid, retryKey) {
        loading = true
        error = null
        container.sourceCoordinator.listQuarkFolders(cookie, currentFid)
            .onSuccess { list ->
                folders = list.filter { it.isDir }
                error = null
            }
            .onFailure {
                folders = null
                error = it.message?.takeIf { message -> message.isNotBlank() } ?: "无法读取夸克目录"
            }
        loading = false
    }

    LaunchedEffect(stack) {
        if (!nameTouched) {
            sourceName = if (stack.size <= 1) {
                "夸克网盘"
            } else {
                "夸克网盘 · " + stack.drop(1).joinToString(" / ") { it.second }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "已登录：${accountName?.takeIf { it.isNotBlank() } ?: "夸克账号"}",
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
                    title = "无法读取文件夹",
                    message = currentError,
                    onRetry = { retryKey += 1 },
                    modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
                )
            } else if (list == null) {
                TingyuLoadingSkeleton(
                    rows = 4,
                    modifier = Modifier.padding(top = TingyuSpace.Space8),
                )
            } else if (list.isEmpty()) {
                TingyuEmptyState(
                    title = "此文件夹下没有子文件夹",
                    message = "可以直接选择当前文件夹作为音乐目录。",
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
                label = { Text("来源名称") },
                colors = tingyuFieldColors(),
            )
            Spacer(Modifier.height(TingyuSpace.Space10))
            TingyuChipButton(
                label = if (saving) "正在保存…" else "选择此文件夹",
                icon = Icons.Filled.Check,
                filled = true,
                enabled = !saving && !loading && error == null,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    saving = true
                    scope.launch {
                        container.sourceCoordinator.addQuarkSource(
                            sourceName.trim().ifBlank { "夸克网盘" },
                            cookie,
                            accountName,
                            currentFid,
                            folderPath,
                        )
                            .onSuccess { source ->
                                saving = false
                                onSelected(source)
                            }
                            .onFailure {
                                saving = false
                                notifier("保存失败：${it.message ?: "未知错误"}")
                            }
                    }
                },
            )
        }
    }
}

/** Renders [content] as a QR code bitmap with a clean white margin. */
private fun generateQrBitmap(content: String, sizePx: Int): ImageBitmap? =
    generateQrBitmapAndroid(content, sizePx)?.asImageBitmap()

private fun generateQrBitmapAndroid(content: String, sizePx: Int): Bitmap? = runCatching {
    val hints = mapOf<EncodeHintType, Any>(
        EncodeHintType.MARGIN to 1,
        EncodeHintType.CHARACTER_SET to "UTF-8",
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        val rowOffset = y * sizePx
        for (x in 0 until sizePx) {
            pixels[rowOffset + x] = if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
}.getOrNull()

/**
 * Saves the login QR code into the shared gallery.
 *
 * Android 10+ (scoped storage) writes through MediaStore into Pictures/Tingyu
 * without any dangerous storage permission. Android 9 and below would need
 * WRITE_EXTERNAL_STORAGE, which the app deliberately does not request, so it
 * returns a clear message instead of attempting a failing insert.
 */
private fun saveQuarkQrToGallery(context: Context, content: String): Result<String> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return Result.failure(
            IllegalStateException("Android 9 及以下系统暂不支持直接保存到相册，请截图保存二维码后到夸克 App 相册识别"),
        )
    }
    val bitmap = generateQrBitmapAndroid(content, 720)
        ?: return Result.failure(IllegalStateException("无法生成二维码图片，请刷新后重试"))
    return runCatching {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "tingyu_quark_login_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Tingyu")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("无法在相册中创建图片")
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("无法打开相册输出流")
            output.use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    throw IllegalStateException("写入二维码图片失败")
                }
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        "二维码已保存到相册 Pictures/Tingyu，可打开夸克 App 扫一扫 → 相册识别"
    }
}
