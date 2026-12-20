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
import androidx.compose.material.icons.filled.TravelExplore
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

@Composable
internal fun MainManagerPage(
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
    enrichJob: ServerJob?,
    startingEnrich: Boolean,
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
    onStartEnrichBatch: () -> Unit,
    onCancelEnrichJob: () -> Unit,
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

        // ---- No-AI multi-source batch enrich ------------------------------
        SectionCard(title = "免 AI 匹配曲库信息") {
            Text(
                text = "不调用 AI，逐个曲目用 QQ 音乐 / 网易云 / 酷狗 / LRCLIB 等来源匹配歌名、歌手、专辑、封面与歌词。",
                style = TingyuType.Small,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(TingyuSpace.Space10))
            Row(horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8)) {
                TingyuChipButton(
                    label = if (startingEnrich) "启动中…" else "免 AI 匹配曲库信息",
                    icon = Icons.Filled.TravelExplore,
                    filled = true,
                    enabled = !startingEnrich && !isJobActive(enrichJob),
                    onClick = onStartEnrichBatch,
                )
                if (isJobActive(enrichJob)) {
                    TingyuChipButton(
                        label = "取消补全任务",
                        icon = Icons.Filled.Close,
                        onClick = onCancelEnrichJob,
                    )
                }
            }
            val currentEnrichJob = enrichJob
            if (currentEnrichJob != null) {
                Spacer(Modifier.height(TingyuSpace.Space10))
                JobProgressBlock(job = currentEnrichJob)
                val summary = enrichBatchSummary(currentEnrichJob)
                if (!summary.isNullOrBlank()) {
                    Spacer(Modifier.height(TingyuSpace.Space6))
                    Text(
                        text = summary,
                        style = TingyuType.Small,
                        color = if (currentEnrichJob.status == "failed") colors.danger else colors.textSecondary,
                    )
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


private fun enrichBatchSummary(job: ServerJob): String? {
    if (job.type != "enrich_batch" && job.result == null) return null
    val result = job.result as? JsonObject ?: return null
    fun intValue(key: String): Int =
        (result[key] as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull() ?: 0
    val message = (result["message"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    val total = intValue("total")
    val changed = intValue("changed")
    val covers = intValue("covers")
    val lyrics = intValue("lyrics")
    val skipped = intValue("skipped")
    val failed = intValue("failed")
    val offline = intValue("offline")
    val finished = job.status in setOf("succeeded", "failed", "cancelled")
    if (total == 0 && message.isEmpty() && !finished) return null
    val structured = buildString {
        append("共 ").append(total).append(" 首")
        append(" · 补全 ").append(changed).append(" 首")
        append("（封面 ").append(covers).append(" / 歌词 ").append(lyrics).append("）")
        append(" · 跳过 ").append(skipped)
        append(" · 失败 ").append(failed)
        if (offline > 0) append(" · 网络不可达 ").append(offline)
    }
    return if (message.isNotBlank()) "$message\n$structured" else structured
}
