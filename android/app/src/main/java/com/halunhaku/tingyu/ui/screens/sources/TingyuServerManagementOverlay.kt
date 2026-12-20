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

private enum class ManagerPage {
    MAIN,
    ADD_LOCAL,
    ADD_WEBDAV,
    QUARK_LOGIN,
    QUARK_FOLDERS,
}

/**
 * Full-screen remote Tingyu Server management center hosted at the app root
 * (same root-overlay + `safeDrawingPadding` pattern as the Quark wizard so
 * MIUI gesture bars and IME never cover controls).
 */
@Composable
fun TingyuServerManagementOverlay(
    container: AppContainer,
    localSourceId: String,
    onDismiss: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    val manager = container.tingyuServerSync
    val notifier = rememberNotifier()
    val scope = rememberCoroutineScope()

    var page by remember { mutableStateOf(ManagerPage.MAIN) }
    var refreshKey by remember { mutableIntStateOf(0) }

    // ---- Main page data ----------------------------------------------------
    var info by remember { mutableStateOf<ServerInfo?>(null) }
    var sources by remember { mutableStateOf<List<ServerSource>>(emptyList()) }
    var jobs by remember { mutableStateOf<List<ServerJob>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var syncingLocal by remember { mutableStateOf(false) }

    // Scan job tracking
    var scanJobId by remember { mutableStateOf<String?>(null) }
    var scanJob by remember { mutableStateOf<ServerJob?>(null) }
    var startingScan by remember { mutableStateOf(false) }

    // AI settings + batch job
    var aiSettings by remember { mutableStateOf<ServerAiSettings?>(null) }
    var aiEnabled by remember { mutableStateOf(false) }
    var aiPreset by remember { mutableStateOf("deepseek") }
    var aiBaseUrl by remember { mutableStateOf("") }
    var aiModel by remember { mutableStateOf("") }
    var aiApiKey by remember { mutableStateOf("") }
    var clearRemoteAiKey by remember { mutableStateOf(false) }
    var savingAi by remember { mutableStateOf(false) }
    var aiTagsOnly by remember { mutableStateOf(false) }
    var aiLimitText by remember { mutableStateOf("0") }
    var aiJobId by remember { mutableStateOf<String?>(null) }
    var aiJob by remember { mutableStateOf<ServerJob?>(null) }
    var startingAi by remember { mutableStateOf(false) }

    // Delete confirmation
    var deleteTarget by remember { mutableStateOf<ServerSource?>(null) }

    // Quark flow
    var quarkReloginId by remember { mutableStateOf<String?>(null) }
    var quarkPushedSourceId by remember { mutableStateOf<String?>(null) }
    var quarkAccountName by remember { mutableStateOf<String?>(null) }
    var pushingQuark by remember { mutableStateOf(false) }
    var quarkPushError by remember { mutableStateOf<String?>(null) }
    var quarkLoginKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(localSourceId, refreshKey, page) {
        if (page != ManagerPage.MAIN) return@LaunchedEffect
        loading = true
        loadError = null
        val infoResult = manager.getInfo(localSourceId)
        infoResult.onSuccess { info = it }
        val error = infoResult.exceptionOrNull()
        val sourceResult = manager.listSources(localSourceId)
        sourceResult.onSuccess { sources = it }
        manager.listJobs(localSourceId).onSuccess { jobs = it }
        val aiResult = manager.getAiSettings(localSourceId)
        aiResult.onSuccess { settings ->
            aiSettings = settings
            aiEnabled = settings.enabled
            aiPreset = settings.preset
            aiBaseUrl = settings.baseUrl
            aiModel = settings.model
            aiApiKey = ""
            clearRemoteAiKey = false
        }
        loadError = error?.message?.takeIf { it.isNotBlank() } ?: sourceResult.exceptionOrNull()?.message
        loading = false
    }

    LaunchedEffect(scanJobId) {
        val jobId = scanJobId ?: return@LaunchedEffect
        while (isActive) {
            val job = manager.getJob(localSourceId, jobId).getOrNull() ?: break
            scanJob = job
            if (!isJobActive(job)) {
                refreshKey += 1
                break
            }
            delay(1_000L)
        }
    }

    LaunchedEffect(aiJobId) {
        val jobId = aiJobId ?: return@LaunchedEffect
        while (isActive) {
            val job = manager.getJob(localSourceId, jobId).getOrNull() ?: break
            aiJob = job
            if (!isJobActive(job)) {
                refreshKey += 1
                break
            }
            delay(1_000L)
        }
    }

    fun startScan(remoteSourceId: String?) {
        if (startingScan) return
        startingScan = true
        scope.launch {
            manager.triggerScan(localSourceId, remoteSourceId)
                .onSuccess { job ->
                    scanJob = job
                    scanJobId = job.id.takeIf { it.isNotBlank() }
                    notifier("已触发软路由扫描任务")
                }
                .onFailure { notifier("触发扫描失败：${it.message ?: "未知错误"}") }
            startingScan = false
        }
    }

    fun startAiBatch() {
        if (startingAi) return
        startingAi = true
        val limit = aiLimitText.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
        scope.launch {
            manager.startBatchAiEnrich(localSourceId, aiTagsOnly, limit)
                .onSuccess { job ->
                    aiJob = job
                    aiJobId = job.id.takeIf { it.isNotBlank() }
                    notifier("已启动软路由批量 AI 补全")
                }
                .onFailure { notifier("启动批量 AI 补全失败：${it.message ?: "未知错误"}") }
            startingAi = false
        }
    }

    BackHandler {
        if (page == ManagerPage.MAIN) onDismiss() else page = ManagerPage.MAIN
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
                .safeDrawingPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(start = TingyuSpace.Space4, end = TingyuSpace.Space8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (page == ManagerPage.MAIN) {
                    TingyuIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "关闭听屿服务端管理",
                        onClick = onDismiss,
                        tint = colors.textPrimary,
                    )
                } else {
                    TingyuIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        onClick = { page = ManagerPage.MAIN },
                        tint = colors.textPrimary,
                    )
                }
                Text(
                    text = when (page) {
                        ManagerPage.MAIN -> "软路由服务中心"
                        ManagerPage.ADD_LOCAL -> "新增本地目录"
                        ManagerPage.ADD_WEBDAV -> "新增 WebDAV"
                        ManagerPage.QUARK_LOGIN -> if (quarkReloginId != null) "重登远端夸克" else "新增夸克网盘"
                        ManagerPage.QUARK_FOLDERS -> "选择远端夸克目录"
                    },
                    style = TingyuType.H3,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = TingyuSpace.Space4),
                )
                if (page == ManagerPage.MAIN) {
                    TingyuIconButton(
                        icon = Icons.Filled.Refresh,
                        contentDescription = "刷新软路由状态",
                        onClick = { refreshKey += 1 },
                        tint = colors.textSecondary,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when (page) {
                    ManagerPage.MAIN -> MainManagerPage(
                        container = container,
                        localSourceId = localSourceId,
                        info = info,
                        sources = sources,
                        jobs = jobs,
                        loading = loading,
                        loadError = loadError,
                        syncingLocal = syncingLocal,
                        scanJob = scanJob,
                        startingScan = startingScan,
                        aiSettings = aiSettings,
                        aiEnabled = aiEnabled,
                        onAiEnabledChange = { aiEnabled = it },
                        aiPreset = aiPreset,
                        onAiPresetChange = { aiPreset = it },
                        aiBaseUrl = aiBaseUrl,
                        onAiBaseUrlChange = { aiBaseUrl = it },
                        aiModel = aiModel,
                        onAiModelChange = { aiModel = it },
                        aiApiKey = aiApiKey,
                        onAiApiKeyChange = { aiApiKey = it },
                        clearRemoteAiKey = clearRemoteAiKey,
                        onClearRemoteAiKeyChange = { clearRemoteAiKey = it },
                        savingAi = savingAi,
                        aiTagsOnly = aiTagsOnly,
                        onAiTagsOnlyChange = { aiTagsOnly = it },
                        aiLimitText = aiLimitText,
                        onAiLimitTextChange = { aiLimitText = it },
                        aiJob = aiJob,
                        startingAi = startingAi,
                        onRetryLoad = { refreshKey += 1 },
                        onStartScan = { remoteId -> startScan(remoteId) },
                        onCancelScan = {
                            val id = scanJobId ?: return@MainManagerPage
                            scope.launch {
                                manager.cancelJob(localSourceId, id)
                                    .onSuccess {
                                        scanJob = it
                                        notifier("已请求取消扫描任务")
                                    }
                                    .onFailure { notifier("取消失败：${it.message ?: "未知错误"}") }
                            }
                        },
                        onSyncToLocal = {
                            if (syncingLocal) return@MainManagerPage
                            syncingLocal = true
                            scope.launch {
                                container.sourceCoordinator.syncSource(localSourceId)
                                    .onSuccess { count -> notifier("已同步到本机，共 $count 首") }
                                    .onFailure { notifier("同步到本机失败：${it.message ?: "未知错误"}") }
                                syncingLocal = false
                                refreshKey += 1
                            }
                        },
                        onScanSource = { remoteId -> startScan(remoteId) },
                        onDeleteSource = { deleteTarget = it },
                        onAddLocal = { page = ManagerPage.ADD_LOCAL },
                        onAddWebDav = { page = ManagerPage.ADD_WEBDAV },
                        onAddQuark = {
                            quarkReloginId = null
                            quarkPushedSourceId = null
                            quarkAccountName = null
                            quarkPushError = null
                            page = ManagerPage.QUARK_LOGIN
                        },
                        onReloginQuark = { source ->
                            quarkReloginId = source.id
                            quarkPushedSourceId = source.id
                            quarkAccountName = source.quarkAccountName.takeIf { it.isNotBlank() }
                            quarkPushError = null
                            page = ManagerPage.QUARK_LOGIN
                        },
                        onSaveAi = {
                            if (savingAi) return@MainManagerPage
                            savingAi = true
                            val apiKeyParam = when {
                                clearRemoteAiKey -> ""
                                aiApiKey.isNotBlank() -> aiApiKey
                                else -> null
                            }
                            scope.launch {
                                manager.updateAiSettings(
                                    localSourceId = localSourceId,
                                    enabled = aiEnabled,
                                    preset = aiPreset,
                                    baseUrl = aiBaseUrl,
                                    model = aiModel,
                                    apiKey = apiKeyParam,
                                )
                                    .onSuccess { saved ->
                                        aiSettings = saved
                                        aiEnabled = saved.enabled
                                        aiPreset = saved.preset
                                        aiBaseUrl = saved.baseUrl
                                        aiModel = saved.model
                                        aiApiKey = ""
                                        clearRemoteAiKey = false
                                        notifier("软路由 AI 设置已保存")
                                    }
                                    .onFailure { notifier("保存 AI 设置失败：${it.message ?: "未知错误"}") }
                                savingAi = false
                            }
                        },
                        onStartAiBatch = { startAiBatch() },
                        onCancelAiJob = {
                            val id = aiJobId ?: return@MainManagerPage
                            scope.launch {
                                manager.cancelJob(localSourceId, id)
                                    .onSuccess {
                                        aiJob = it
                                        notifier("已请求取消 AI 补全任务")
                                    }
                                    .onFailure { notifier("取消失败：${it.message ?: "未知错误"}") }
                            }
                        },
                    )

                    ManagerPage.ADD_LOCAL -> AddRemoteLocalPage(
                        onBack = { page = ManagerPage.MAIN },
                        onSubmit = { path, name, onDone ->
                            scope.launch {
                                manager.addLocalSource(localSourceId, path, name)
                                    .onSuccess { added ->
                                        notifier("已添加软路由本地来源「${added.name}」")
                                        refreshKey += 1
                                        page = ManagerPage.MAIN
                                    }
                                    .onFailure { onDone(it.message?.takeIf { m -> m.isNotBlank() } ?: "添加失败") }
                            }
                        },
                    )

                    ManagerPage.ADD_WEBDAV -> AddRemoteWebDavPage(
                        onBack = { page = ManagerPage.MAIN },
                        onSubmit = { name, url, username, password, rootPath, onDone ->
                            scope.launch {
                                manager.addWebDavSource(
                                    localSourceId = localSourceId,
                                    url = url,
                                    username = username,
                                    password = password,
                                    rootPath = rootPath,
                                    name = name,
                                )
                                    .onSuccess { added ->
                                        notifier("已添加软路由 WebDAV「${added.name}」")
                                        refreshKey += 1
                                        page = ManagerPage.MAIN
                                    }
                                    .onFailure { onDone(it.message?.takeIf { m -> m.isNotBlank() } ?: "添加失败") }
                            }
                        },
                    )

                    ManagerPage.QUARK_LOGIN -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            key(quarkLoginKey) {
                            QuarkLoginStep(
                                container = container,
                                onLoggedIn = { cookie, accountName ->
                                    if (pushingQuark) return@QuarkLoginStep
                                    pushingQuark = true
                                    quarkPushError = null
                                    quarkAccountName = accountName
                                    scope.launch {
                                        manager.pushQuarkCookie(
                                            localSourceId = localSourceId,
                                            cookie = cookie,
                                            remoteSourceId = quarkReloginId,
                                        )
                                            .onSuccess { response ->
                                                val targetId = response.sourceId
                                                    .takeIf { it.isNotBlank() }
                                                    ?: quarkReloginId
                                                quarkPushedSourceId = targetId
                                                pushingQuark = false
                                                if (targetId.isNullOrBlank()) {
                                                    quarkPushError = "服务端未返回夸克来源 ID"
                                                } else {
                                                    page = ManagerPage.QUARK_FOLDERS
                                                }
                                            }
                                            .onFailure {
                                                pushingQuark = false
                                                quarkPushError = "推送夸克凭据失败：${it.message ?: "未知错误"}"
                                            }
                                    }
                                },
                            )
                            }
                            if (pushingQuark) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(colors.canvas.copy(alpha = 0.92f)),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp)
                                    Spacer(Modifier.height(TingyuSpace.Space12))
                                    Text(
                                        text = "正在将夸克登录凭据推送到软路由…",
                                        style = TingyuType.Small,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                            val pushError = quarkPushError
                            if (!pushError.isNullOrBlank() && !pushingQuark) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(colors.canvas),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        text = pushError,
                                        style = TingyuType.Body,
                                        color = colors.danger,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = TingyuSpace.Space24),
                                    )
                                    Spacer(Modifier.height(TingyuSpace.Space16))
                                    TingyuChipButton(
                                        label = "重新登录夸克",
                                        icon = Icons.Filled.Refresh,
                                        filled = true,
                                        onClick = {
                                            quarkPushError = null
                                            quarkLoginKey += 1
                                            page = ManagerPage.QUARK_LOGIN
                                        },
                                    )
                                    Spacer(Modifier.height(TingyuSpace.Space8))
                                    TingyuChipButton(
                                        label = "返回管理",
                                        onClick = { page = ManagerPage.MAIN },
                                    )
                                }
                            }
                        }
                    }

                    ManagerPage.QUARK_FOLDERS -> {
                        val remoteId = quarkPushedSourceId
                        if (remoteId.isNullOrBlank()) {
                            TingyuErrorState(
                                title = "缺少夸克来源",
                                message = "请先重新登录并推送夸克凭据。",
                                retryLabel = "返回管理",
                                onRetry = { page = ManagerPage.MAIN },
                            )
                        } else {
                            val existingName = sources.firstOrNull { it.id == remoteId }?.name
                            RemoteQuarkFolderStep(
                                container = container,
                                localSourceId = localSourceId,
                                remoteSourceId = remoteId,
                                accountName = quarkAccountName,
                                initialSourceName = existingName?.takeIf { it.isNotBlank() } ?: "夸克网盘",
                                onSaved = { saved ->
                                    notifier("软路由夸克来源「${saved.name}」已保存")
                                    refreshKey += 1
                                    page = ManagerPage.MAIN
                                },
                                onError = { message -> notifier(message) },
                            )
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        TingyuConfirmDialog(
            title = "删除软路由来源",
            message = "确定要从听屿服务端删除「${target.name}」吗？将同时删除该来源下的 ${target.trackCount} 首曲目与相关凭据，此操作不可撤销。",
            confirmLabel = "删除",
            destructive = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                scope.launch {
                    val result = manager.deleteSource(localSourceId, target.id)
                    if (result.isSuccess) {
                        notifier("已删除软路由来源「${target.name}」，正在同步刷新本机曲库…")
                        refreshKey += 1
                        container.sourceCoordinator.syncSource(localSourceId)
                            .onSuccess { count -> notifier("已同步刷新本机曲库，共 $count 首") }
                            .onFailure { notifier("远端已删除，但同步刷新失败：${it.message ?: "未知错误"}") }
                        refreshKey += 1
                    } else {
                        notifier("删除失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
                    }
                }
            },
        )
    }
}

@Composable
private fun MainManagerPage(
    container: AppContainer,
    localSourceId: String,
    info: ServerInfo?,
    sources: List<ServerSource>,
    jobs: List<ServerJob>,
    loading: Boolean,
    loadError: String?,
    syncingLocal: Boolean,
    scanJob: ServerJob?,
    startingScan: Boolean,
    aiSettings: ServerAiSettings?,
    aiEnabled: Boolean,
    onAiEnabledChange: (Boolean) -> Unit,
    aiPreset: String,
    onAiPresetChange: (String) -> Unit,
    aiBaseUrl: String,
    onAiBaseUrlChange: (String) -> Unit,
    aiModel: String,
    onAiModelChange: (String) -> Unit,
    aiApiKey: String,
    onAiApiKeyChange: (String) -> Unit,
    clearRemoteAiKey: Boolean,
    onClearRemoteAiKeyChange: (Boolean) -> Unit,
    savingAi: Boolean,
    aiTagsOnly: Boolean,
    onAiTagsOnlyChange: (Boolean) -> Unit,
    aiLimitText: String,
    onAiLimitTextChange: (String) -> Unit,
    aiJob: ServerJob?,
    startingAi: Boolean,
    onRetryLoad: () -> Unit,
    onStartScan: (String?) -> Unit,
    onCancelScan: () -> Unit,
    onSyncToLocal: () -> Unit,
    onScanSource: (String) -> Unit,
    onDeleteSource: (ServerSource) -> Unit,
    onAddLocal: () -> Unit,
    onAddWebDav: () -> Unit,
    onAddQuark: () -> Unit,
    onReloginQuark: (ServerSource) -> Unit,
    onSaveAi: () -> Unit,
    onStartAiBatch: () -> Unit,
    onCancelAiJob: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    // The local source ID identifies our Room row; remote `sources` use
    // server-side IDs and must never be matched against it.
    val sourceName by produceState<String?>(initialValue = null, localSourceId) {
        value = container.libraryRepository.getSource(localSourceId)?.name
    }

    if (loading && info == null && loadError == null) {
        TingyuLoadingSkeleton(rows = 6, modifier = Modifier.padding(top = TingyuSpace.Space8))
        return
    }
    if (loadError != null && info == null) {
        TingyuErrorState(
            title = "无法连接软路由服务",
            message = loadError,
            onRetry = onRetryLoad,
            modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = TingyuSpace.Space16)
            .padding(bottom = TingyuSpace.Space32),
    ) {
        if (!sourceName.isNullOrBlank()) {
            Text(
                text = "当前来源：$sourceName",
                style = TingyuType.Small,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(TingyuSpace.Space8))
        }
        if (!loadError.isNullOrBlank()) {
            Text(
                text = "部分信息刷新失败：$loadError",
                style = TingyuType.Small,
                color = colors.danger,
            )
            Spacer(Modifier.height(TingyuSpace.Space8))
        }

        // ---- Overview + scan ----------------------------------------------
        SectionCard(title = "服务端概览") {
            val counts = info?.counts
            val version = formatTingyuServerVersion(info?.version)
            Text(
                text = "听屿服务端 $version",
                style = TingyuType.Body,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(TingyuSpace.Space4))
            Text(
                text = "曲目 ${counts?.tracks ?: 0} · 专辑 ${counts?.albums ?: 0} · 艺术家 ${counts?.artists ?: 0} · 来源 ${counts?.sources ?: 0} · 进行中任务 ${info?.activeJobs ?: 0}",
                style = TingyuType.Small,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(TingyuSpace.Space12))
            Row(horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8)) {
                TingyuChipButton(
                    label = if (startingScan) "触发中…" else "触发软路由扫描",
                    icon = Icons.Filled.Sync,
                    filled = true,
                    enabled = !startingScan && !isJobActive(scanJob),
                    onClick = { onStartScan(null) },
                )
                if (isJobActive(scanJob)) {
                    TingyuChipButton(
                        label = "取消任务",
                        icon = Icons.Filled.Close,
                        onClick = onCancelScan,
                    )
                }
                TingyuChipButton(
                    label = if (syncingLocal) "正在同步到本机…" else "同步到本机",
                    icon = Icons.Filled.Check,
                    enabled = !syncingLocal,
                    onClick = onSyncToLocal,
                )
            }
            val job = scanJob
            if (job != null) {
                Spacer(Modifier.height(TingyuSpace.Space10))
                JobProgressBlock(job = job)
            }
        }

        // ---- Remote sources ----------------------------------------------
        SectionCard(title = "远端来源管理") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
            ) {
                TingyuChipButton(
                    label = "新增本地目录",
                    icon = Icons.Filled.Folder,
                    onClick = onAddLocal,
                )
                TingyuChipButton(
                    label = "新增 WebDAV",
                    icon = Icons.Filled.Cloud,
                    onClick = onAddWebDav,
                )
                TingyuChipButton(
                    label = "新增夸克网盘",
                    icon = Icons.Filled.CloudQueue,
                    filled = true,
                    onClick = onAddQuark,
                )
            }
            Spacer(Modifier.height(TingyuSpace.Space10))
            if (sources.isEmpty()) {
                Text(
                    text = "软路由上还没有音乐来源，先新增一个吧。",
                    style = TingyuType.Small,
                    color = colors.textTertiary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(TingyuSpace.Space8)) {
                    sources.forEach { source ->
                        RemoteSourceCard(
                            source = source,
                            onScan = { onScanSource(source.id) },
                            onDelete = { onDeleteSource(source) },
                            onReloginQuark = { onReloginQuark(source) },
                        )
                    }
                }
            }
        }

        // ---- AI settings + batch enrich -----------------------------------
        SectionCard(title = "远端 AI 补全管理") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "启用软路由 AI 补全", style = TingyuType.Body, color = colors.textPrimary)
                    Text(
                        text = if (aiSettings?.hasApiKey == true) {
                            "服务端已保存 API Key（脱敏，仅显示状态）"
                        } else {
                            "服务端尚未保存 API Key"
                        },
                        style = TingyuType.Small,
                        color = colors.textSecondary,
                    )
                }
                Switch(
                    checked = aiEnabled,
                    onCheckedChange = onAiEnabledChange,
                    colors = tingyuSwitchColors(),
                )
            }
            Spacer(Modifier.height(TingyuSpace.Space8))
            OutlinedTextField(
                value = aiPreset,
                onValueChange = onAiPresetChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("预设（deepseek/qwen/kimi/openai/ollama/custom）") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                colors = tingyuFieldColors(),
            )
            Spacer(Modifier.height(TingyuSpace.Space8))
            OutlinedTextField(
                value = aiBaseUrl,
                onValueChange = onAiBaseUrlChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Base URL") },
                placeholder = {
                    Text(
                        "https://api.deepseek.com/v1",
                        style = TingyuType.Small,
                        color = colors.textTertiary,
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                colors = tingyuFieldColors(),
            )
            Spacer(Modifier.height(TingyuSpace.Space8))
            OutlinedTextField(
                value = aiModel,
                onValueChange = onAiModelChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("模型") },
                placeholder = {
                    Text("deepseek-chat", style = TingyuType.Small, color = colors.textTertiary)
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                colors = tingyuFieldColors(),
            )
            Spacer(Modifier.height(TingyuSpace.Space8))
            OutlinedTextField(
                value = aiApiKey,
                onValueChange = onAiApiKeyChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("API Key") },
                placeholder = {
                    Text(
                        text = when {
                            clearRemoteAiKey -> "保存后将清除服务端 API Key"
                            aiSettings?.hasApiKey == true -> "已配置，留空则保持不变"
                            else -> "未配置"
                        },
                        style = TingyuType.Small,
                        color = colors.textTertiary,
                    )
                },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                colors = tingyuFieldColors(),
            )
            Spacer(Modifier.height(TingyuSpace.Space8))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
            ) {
                TingyuChipButton(
                    label = if (clearRemoteAiKey) "取消清除 Key" else "清除服务端 Key",
                    enabled = aiSettings?.hasApiKey == true && !savingAi,
                    onClick = { onClearRemoteAiKeyChange(!clearRemoteAiKey) },
                )
                TingyuChipButton(
                    label = if (savingAi) "保存中…" else "保存远端 AI 设置",
                    icon = Icons.Filled.Check,
                    filled = true,
                    enabled = !savingAi,
                    onClick = onSaveAi,
                )
            }
            Spacer(Modifier.height(TingyuSpace.Space16))
            Text(
                text = "批量 AI 补全",
                style = TingyuType.Body,
                color = colors.textPrimary,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "仅补全缺失标签", style = TingyuType.Small, color = colors.textPrimary)
                    Text(
                        text = "关闭时会处理缺标签、缺封面或缺歌词的曲目",
                        style = TingyuType.Small,
                        color = colors.textSecondary,
                    )
                }
                Switch(
                    checked = aiTagsOnly,
                    onCheckedChange = onAiTagsOnlyChange,
                    colors = tingyuSwitchColors(),
                )
            }
            Spacer(Modifier.height(TingyuSpace.Space8))
            OutlinedTextField(
                value = aiLimitText,
                onValueChange = onAiLimitTextChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("最多处理曲目数（0 表示不限制）") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                colors = tingyuFieldColors(),
            )
            Spacer(Modifier.height(TingyuSpace.Space8))
            Row(horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8)) {
                TingyuChipButton(
                    label = if (startingAi) "启动中…" else "启动批量 AI 补全",
                    icon = Icons.Filled.AutoAwesome,
                    filled = true,
                    enabled = !startingAi && !isJobActive(aiJob),
                    onClick = onStartAiBatch,
                )
                if (isJobActive(aiJob)) {
                    TingyuChipButton(
                        label = "取消 AI 任务",
                        icon = Icons.Filled.Close,
                        onClick = onCancelAiJob,
                    )
                }
            }
            val currentAiJob = aiJob
            if (currentAiJob != null) {
                Spacer(Modifier.height(TingyuSpace.Space10))
                JobProgressBlock(job = currentAiJob)
            }
        }

        // ---- Recent jobs ---------------------------------------------------
        if (jobs.isNotEmpty()) {
            SectionCard(title = "最近任务") {
                Column(verticalArrangement = Arrangement.spacedBy(TingyuSpace.Space8)) {
                    jobs.take(6).forEach { job ->
                        val label = when (job.type) {
                            "scan" -> "扫描"
                            "ai_enrich_batch" -> "批量 AI 补全"
                            "enrich_batch" -> "多源匹配曲库"
                            else -> job.type.ifBlank { "任务" }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(TingyuRadii.MD))
                                .background(colors.surfaceSunken)
                                .padding(TingyuSpace.Space10),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = label,
                                    style = TingyuType.Label,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = jobStatusLabel(job.status),
                                    style = TingyuType.Label,
                                    color = when (job.status) {
                                        "succeeded" -> colors.success
                                        "failed" -> colors.danger
                                        else -> colors.accent
                                    },
                                )
                            }
                            val message = jobMessage(job)
                            if (!message.isNullOrBlank()) {
                                Text(
                                    text = message,
                                    style = TingyuType.Small,
                                    color = colors.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val created = formatIsoToLocal(job.createdAt)
                            if (created != null) {
                                Text(
                                    text = created,
                                    style = TingyuType.NumSm,
                                    color = colors.textTertiary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.LG)
    Column(modifier = Modifier.fillMaxWidth().padding(top = TingyuSpace.Space16)) {
        Text(
            text = title,
            style = TingyuType.Overline,
            color = colors.textTertiary,
            modifier = Modifier.padding(start = 4.dp, bottom = TingyuSpace.Space8),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceRaised, shape)
                .border(1.dp, colors.border, shape)
                .padding(TingyuSpace.Space12),
            content = content,
        )
    }
}

@Composable
private fun RemoteSourceCard(
    source: ServerSource,
    onScan: () -> Unit,
    onDelete: () -> Unit,
    onReloginQuark: () -> Unit,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.MD)
    val kind = source.kind
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface, shape)
            .border(1.dp, colors.border, shape)
            .padding(TingyuSpace.Space10),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(TingyuRadii.SM))
                    .background(colors.surfaceSunken),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = sourceKindIcon(kind),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(TingyuSpace.Space10))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = source.name,
                    style = TingyuType.Body,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${sourceKindLabel(kind)} · ${source.trackCount} 首",
                    style = TingyuType.Small,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            }
            TingyuIconButton(
                icon = Icons.Filled.Sync,
                contentDescription = "扫描软路由来源「${source.name}」",
                onClick = onScan,
                tint = colors.accent,
            )
            TingyuIconButton(
                icon = Icons.Filled.Delete,
                contentDescription = "删除软路由来源「${source.name}」",
                onClick = onDelete,
                tint = colors.textSecondary,
            )
        }
        val detail = when (kind) {
            "local" -> source.localFolderPath
            "webdav" -> source.webdavUrl + source.webdavRootPath
            "quark" -> listOfNotNull(
                source.quarkAccountName.takeIf { it.isNotBlank() },
                source.quarkFolderPath.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            else -> ""
        }
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(TingyuSpace.Space4))
            Text(
                text = detail,
                style = TingyuType.Small,
                color = colors.textTertiary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(TingyuSpace.Space4))
        Text(
            text = "状态：${source.syncStatus.ifBlank { "未同步" }} · 上次同步：${formatIsoToLocal(source.lastSyncedAt) ?: "尚未同步"}",
            style = TingyuType.Small,
            color = colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (kind == "quark") {
            Spacer(Modifier.height(TingyuSpace.Space8))
            TingyuChipButton(
                label = "重登夸克 / 更换目录",
                icon = Icons.Filled.CloudQueue,
                onClick = onReloginQuark,
            )
        }
    }
}

@Composable
private fun JobProgressBlock(job: ServerJob) {
    val colors = LocalTingyuColors.current
    val total = job.progress.total
    val done = job.progress.done
    val ratio = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(TingyuRadii.MD))
            .background(colors.surfaceSunken)
            .padding(TingyuSpace.Space10),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "任务状态：${jobStatusLabel(job.status)}",
                style = TingyuType.Label,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            if (total > 0) {
                Text(
                    text = "$done / $total",
                    style = TingyuType.NumSm,
                    color = colors.textTertiary,
                )
            }
        }
        if (isJobActive(job) || ratio != null) {
            Spacer(Modifier.height(TingyuSpace.Space6))
            TingyuProgressBar(progress = ratio)
        }
        val current = job.progress.current
        if (current.isNotBlank()) {
            Spacer(Modifier.height(TingyuSpace.Space4))
            Text(
                text = current,
                style = TingyuType.Small,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val message = jobMessage(job)
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(TingyuSpace.Space4))
            Text(
                text = message,
                style = TingyuType.Small,
                color = if (job.status == "failed") colors.danger else colors.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---- Add local -------------------------------------------------------------

@Composable
private fun AddRemoteLocalPage(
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
private fun AddRemoteWebDavPage(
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
private fun RemoteQuarkFolderStep(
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

private fun isJobActive(job: ServerJob?): Boolean =
    job != null && job.status in setOf("queued", "running")

private fun jobStatusLabel(status: String): String = when (status) {
    "queued" -> "排队中"
    "running" -> "进行中"
    "succeeded" -> "已完成"
    "failed" -> "失败"
    "cancelled" -> "已取消"
    else -> status.ifBlank { "未知" }
}

private fun jobMessage(job: ServerJob): String? {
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
