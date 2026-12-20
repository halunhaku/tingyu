package com.halunhaku.tingyu.ui.screens.sources

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.halunhaku.tingyu.data.db.MusicSourceEntity
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.domain.model.SourceKind
import com.halunhaku.tingyu.domain.model.SyncProgress
import com.halunhaku.tingyu.sources.SourceDuplicateHints
import com.halunhaku.tingyu.ui.components.TingyuEmptyState
import com.halunhaku.tingyu.ui.components.TingyuErrorState
import com.halunhaku.tingyu.ui.components.TingyuLoadingSkeleton
import com.halunhaku.tingyu.ui.screens.common.ListUiState
import com.halunhaku.tingyu.ui.screens.common.LocalQuarkWizardOpener
import com.halunhaku.tingyu.ui.screens.common.LocalTingyuAppScope
import com.halunhaku.tingyu.ui.screens.common.LocalTingyuServerManagerOpener
import com.halunhaku.tingyu.ui.screens.common.TingyuChipButton
import com.halunhaku.tingyu.ui.screens.common.TingyuConfirmDialog
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.screens.common.TingyuPageHeader
import com.halunhaku.tingyu.ui.screens.common.TingyuProgressBar
import com.halunhaku.tingyu.ui.screens.common.collectUiList
import com.halunhaku.tingyu.ui.screens.common.formatIsoToLocal
import com.halunhaku.tingyu.ui.screens.common.rememberNotifier
import com.halunhaku.tingyu.ui.screens.common.sourceKindIcon
import com.halunhaku.tingyu.ui.screens.common.sourceKindLabel
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.launch

/**
 * Music sources: local folders (SAF), WebDAV, Quark Netdisk and remote Tingyu
 * Server. Shows per-source status, live sync progress, manual sync and a
 * confirmed delete, plus the "add source" entry points.
 */
@Composable
fun SourcesScreen(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val context = LocalContext.current
    val repository = container.libraryRepository
    val appScope = LocalTingyuAppScope.current
    val notifier = rememberNotifier()

    val sourcesFlow = remember(repository) { repository.observeSources() }
    val holder = collectUiList(sourcesFlow)
    val syncProgress by container.sourceCoordinator.syncProgress
        .collectAsStateWithLifecycle(initialValue = emptyMap<String, SyncProgress>())

    val openQuarkWizard = LocalQuarkWizardOpener.current
    val openServerManager = LocalTingyuServerManagerOpener.current
    var showAddSheet by remember { mutableStateOf(false) }
    var showWebDavDialog by remember { mutableStateOf(false) }
    var showTingyuServerDialog by remember { mutableStateOf(false) }
    var editTingyuTarget by remember { mutableStateOf<MusicSourceEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<MusicSourceEntity?>(null) }

    fun startSync(source: MusicSourceEntity) {
        appScope.launch {
            container.sourceCoordinator.syncSource(source.id)
                .onSuccess { count -> notifier("「${source.name}」同步完成，共 $count 首") }
                .onFailure { notifier("同步失败：${it.message ?: "未知错误"}") }
        }
    }

    val launchLocalFolder = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: SecurityException) {
                // Already persisted or provider does not offer persistable grants;
                // addLocalSource below reports any real problem.
            } catch (_: Exception) {
            }
            val displayName = runCatching { DocumentFile.fromTreeUri(context, uri)?.name }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "本地文件夹"
            appScope.launch {
                container.sourceCoordinator.addLocalSource(displayName, uri.toString())
                    .onSuccess { source ->
                        notifier("已添加本地文件夹「${source.name}」，开始同步")
                        container.sourceCoordinator.syncSource(source.id)
                            .onSuccess { count -> notifier("「${source.name}」同步完成，共 $count 首") }
                            .onFailure { notifier("同步失败：${it.message ?: "未知错误"}") }
                    }
                    .onFailure { notifier("添加失败：${it.message ?: "未知错误"}") }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        TingyuPageHeader(
            title = "来源",
            subtitle = "管理本地、WebDAV、夸克网盘与听屿服务端音乐来源",
            actions = {
                TingyuIconButton(
                    icon = Icons.Filled.Add,
                    contentDescription = "添加来源",
                    onClick = { showAddSheet = true },
                    tint = colors.accent,
                )
            },
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            when (val state = holder.state) {
                is ListUiState.Loading -> TingyuLoadingSkeleton(
                    rows = 3,
                    modifier = Modifier.padding(top = TingyuSpace.Space8),
                )

                is ListUiState.Error -> TingyuErrorState(
                    title = "来源加载失败",
                    message = state.message,
                    onRetry = holder.retry,
                    modifier = Modifier.padding(horizontal = TingyuSpace.Space8, vertical = TingyuSpace.Space16),
                )

                is ListUiState.Data -> {
                    if (state.items.isEmpty()) {
                        TingyuEmptyState(
                            title = "还没有音乐来源",
                            message = "添加本地文件夹、WebDAV、夸克网盘或听屿服务端，开始建立你的曲库。",
                            icon = Icons.Filled.LibraryMusic,
                            actionLabel = "添加来源",
                            onAction = { showAddSheet = true },
                            modifier = Modifier.padding(top = TingyuSpace.Space24),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                horizontal = TingyuSpace.Space16,
                                vertical = TingyuSpace.Space8,
                            ),
                            verticalArrangement = Arrangement.spacedBy(TingyuSpace.Space12),
                        ) {
                            items(state.items, key = { it.id }) { source ->
                                SourceCard(
                                    source = source,
                                    progress = syncProgress[source.id],
                                    onSync = { startSync(source) },
                                    onDelete = { deleteTarget = source },
                                    onEdit = if (
                                        SourceKind.fromWire(source.kind) == SourceKind.TINGYU_SERVER
                                    ) {
                                        { editTingyuTarget = source }
                                    } else {
                                        null
                                    },
                                    onManage = if (
                                        SourceKind.fromWire(source.kind) == SourceKind.TINGYU_SERVER
                                    ) {
                                        { openServerManager(source.id) }
                                    } else {
                                        null
                                    },
                                )
                            }
                            item(key = "sources-bottom-spacer") {
                                Spacer(Modifier.height(TingyuSpace.Space4))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        AddSourceChooserSheet(
            onDismiss = { showAddSheet = false },
            onLocalFolder = {
                showAddSheet = false
                launchLocalFolder.launch(null)
            },
            onWebDav = {
                showAddSheet = false
                showWebDavDialog = true
            },
            onQuark = {
                showAddSheet = false
                openQuarkWizard()
            },
            onTingyuServer = {
                showAddSheet = false
                showTingyuServerDialog = true
            },
        )
    }

    if (showWebDavDialog) {
        WebDavSourceDialog(
            container = container,
            onDismiss = { showWebDavDialog = false },
            onAdded = { source ->
                notifier("已添加 WebDAV「${source.name}」，开始同步")
                startSync(source)
            },
        )
    }

    if (showTingyuServerDialog) {
        TingyuServerSourceDialog(
            container = container,
            onDismiss = { showTingyuServerDialog = false },
            onAdded = { source ->
                appScope.launch {
                    val hint = runCatching { repository.getSources() }
                        .getOrNull()
                        ?.let { SourceDuplicateHints.hintForAddedSource(source, it) }
                    val base = "已添加听屿服务端「${source.name}」，开始同步"
                    notifier(if (hint != null) "$base。$hint" else base)
                    startSync(source)
                }
            },
        )
    }

    editTingyuTarget?.let { target ->
        TingyuServerEditDialog(
            container = container,
            source = target,
            onDismiss = { editTingyuTarget = null },
            onUpdated = {
                notifier("已更新服务端地址/Token，曲库保持不变")
            },
        )
    }

    deleteTarget?.let { target ->
        TingyuConfirmDialog(
            title = "删除来源",
            message = "确定要删除「${target.name}」吗？将同时移除该来源下的 ${target.trackCount} 首曲目及相关凭据，此操作不可撤销。",
            confirmLabel = "删除",
            destructive = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                appScope.launch {
                    runCatching { container.sourceCoordinator.deleteSource(target.id) }
                        .onSuccess { notifier("已删除来源「${target.name}」") }
                        .onFailure { notifier("删除失败：${it.message ?: "未知错误"}") }
                }
            },
        )
    }
}

@Composable
private fun SourceCard(
    source: MusicSourceEntity,
    progress: SyncProgress?,
    onSync: () -> Unit,
    onDelete: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onManage: (() -> Unit)? = null,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.LG)
    val running = progress?.running == true

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceRaised, shape)
            .border(1.dp, colors.border, shape)
            .padding(TingyuSpace.Space12),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(TingyuRadii.MD))
                    .background(colors.surfaceSunken),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = sourceKindIcon(source.kind),
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(TingyuSpace.Space12))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = source.name,
                    style = TingyuType.H3,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = sourceKindLabel(source.kind),
                        style = TingyuType.Label,
                        color = colors.textTertiary,
                    )
                    Spacer(Modifier.width(TingyuSpace.Space8))
                    Text(
                        text = "${source.trackCount} 首",
                        style = TingyuType.NumSm,
                        color = colors.textTertiary,
                    )
                }
            }
            TingyuIconButton(
                icon = Icons.Filled.Sync,
                contentDescription = "同步来源「${source.name}」",
                onClick = onSync,
                enabled = !running,
                tint = if (running) colors.textTertiary else colors.accent,
            )
            TingyuIconButton(
                icon = Icons.Filled.Delete,
                contentDescription = "删除来源「${source.name}」",
                onClick = onDelete,
                tint = colors.textSecondary,
            )
        }
        Spacer(Modifier.height(TingyuSpace.Space10))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "上次同步：${formatIsoToLocal(source.lastSyncedAt) ?: "尚未同步"}",
                style = TingyuType.Small,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = source.syncStatus.ifBlank { "未同步" },
                style = TingyuType.Label,
                color = if (running) colors.accent else colors.textSecondary,
                maxLines = 1,
            )
        }
        if (running) {
            Spacer(Modifier.height(TingyuSpace.Space8))
            val total = progress?.total ?: 0
            val scanned = progress?.scanned ?: 0
            val ratio = if (total > 0) (scanned.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
            TingyuProgressBar(progress = ratio)
            val message = progress?.message.orEmpty()
            if (message.isNotBlank() || total > 0) {
                Spacer(Modifier.height(TingyuSpace.Space6))
                Text(
                    text = if (message.isNotBlank()) message else "已扫描 $scanned / $total",
                    style = TingyuType.NumSm,
                    color = colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onManage != null || onEdit != null) {
            Spacer(Modifier.height(TingyuSpace.Space10))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(TingyuSpace.Space8),
            ) {
                if (onEdit != null) {
                    TingyuChipButton(
                        label = "编辑地址 / Token",
                        icon = Icons.Filled.Edit,
                        onClick = onEdit,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (onManage != null) {
                    TingyuChipButton(
                        label = "管理",
                        icon = Icons.Filled.Settings,
                        onClick = onManage,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
