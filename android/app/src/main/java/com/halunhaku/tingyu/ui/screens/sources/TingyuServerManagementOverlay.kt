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
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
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

    // No-AI multi-source batch enrichment job
    var enrichJobId by remember { mutableStateOf<String?>(null) }
    var enrichJob by remember { mutableStateOf<ServerJob?>(null) }
    var startingEnrich by remember { mutableStateOf(false) }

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

    PollServerJobEffect(
        jobId = scanJobId,
        fetch = { id -> manager.getJob(localSourceId, id) },
        onJob = { scanJob = it },
        onFinished = { refreshKey += 1 },
    )
    PollServerJobEffect(
        jobId = aiJobId,
        fetch = { id -> manager.getJob(localSourceId, id) },
        onJob = { aiJob = it },
        onFinished = { refreshKey += 1 },
    )
    PollServerJobEffect(
        jobId = enrichJobId,
        fetch = { id -> manager.getJob(localSourceId, id) },
        onJob = { enrichJob = it },
        onFinished = { refreshKey += 1 },
    )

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

    fun startEnrichBatch() {
        if (startingEnrich) return
        startingEnrich = true
        scope.launch {
            manager.startEnrichBatch(localSourceId, limit = 0)
                .onSuccess { job ->
                    enrichJob = job
                    enrichJobId = job.id.takeIf { it.isNotBlank() }
                    notifier("已启动免 AI 多源批量匹配")
                }
                .onFailure { notifier("启动免 AI 批量补全失败：${it.message ?: "未知错误"}") }
            startingEnrich = false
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
                        enrichJob = enrichJob,
                        startingEnrich = startingEnrich,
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
                        onStartEnrichBatch = { startEnrichBatch() },
                        onCancelEnrichJob = {
                            val id = enrichJobId ?: return@MainManagerPage
                            scope.launch {
                                manager.cancelJob(localSourceId, id)
                                    .onSuccess {
                                        enrichJob = it
                                        notifier("已请求取消免 AI 补全任务")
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


/**
 * Polls one server job only while the screen is RESUMED, retrying transient
 * network failures with capped exponential backoff instead of permanently
 * stopping on the first hiccup.
 */
@Composable
private fun PollServerJobEffect(
    jobId: String?,
    fetch: suspend (String) -> Result<ServerJob>,
    onJob: (ServerJob) -> Unit,
    onFinished: () -> Unit,
) {
    if (jobId.isNullOrBlank()) return
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentFetch by rememberUpdatedState(fetch)
    val currentOnJob by rememberUpdatedState(onJob)
    val currentOnFinished by rememberUpdatedState(onFinished)
    LaunchedEffect(jobId, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var consecutiveFailures = 0
            while (isActive) {
                val job = try {
                    currentFetch(jobId).getOrNull()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                if (job == null) {
                    consecutiveFailures++
                    val shift = (consecutiveFailures - 1).coerceIn(0, 4)
                    val backoff = (500L shl shift).coerceAtMost(8_000L)
                    delay(backoff)
                    continue
                }
                consecutiveFailures = 0
                currentOnJob(job)
                if (!isJobActive(job)) {
                    currentOnFinished()
                    break
                }
                delay(1_000L)
            }
        }
    }
}
