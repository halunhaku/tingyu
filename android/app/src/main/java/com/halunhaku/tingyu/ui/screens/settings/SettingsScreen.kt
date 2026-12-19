package com.halunhaku.tingyu.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import com.halunhaku.tingyu.BuildConfig
import com.halunhaku.tingyu.data.prefs.AiConfig
import com.halunhaku.tingyu.data.prefs.ThemeMode
import com.halunhaku.tingyu.di.AppContainer
import com.halunhaku.tingyu.ui.screens.common.TingyuChipButton
import com.halunhaku.tingyu.ui.screens.common.TingyuIconButton
import com.halunhaku.tingyu.ui.screens.common.TingyuPageHeader
import com.halunhaku.tingyu.ui.screens.common.TingyuSegmentedTabs
import com.halunhaku.tingyu.ui.screens.common.formatBytes
import com.halunhaku.tingyu.ui.screens.common.rememberNotifier
import com.halunhaku.tingyu.ui.screens.common.tingyuFieldColors
import com.halunhaku.tingyu.ui.screens.common.tingyuSwitchColors
import com.halunhaku.tingyu.ui.theme.LocalTingyuColors
import com.halunhaku.tingyu.ui.theme.TingyuRadii
import com.halunhaku.tingyu.ui.theme.TingyuSizes
import com.halunhaku.tingyu.ui.theme.TingyuSpace
import com.halunhaku.tingyu.ui.theme.TingyuType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings: appearance (theme mode, applied app-wide immediately), lyrics /
 * metadata automation, AI metadata recognition (Base URL, Model, API key held
 * encrypted in CredentialStore) and storage / about.
 */
@OptIn(ExperimentalCoilApi::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTingyuColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notifier = rememberNotifier()
    val settings = container.settingsStore
    val credentialStore = container.credentialStore

    val themeMode by settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
    val autoLyrics by settings.autoLyricsEnrichment.collectAsStateWithLifecycle(initialValue = true)
    val aiConfig by settings.aiConfig.collectAsStateWithLifecycle(initialValue = AiConfig())

    var baseUrl by remember(aiConfig.baseUrl) { mutableStateOf(aiConfig.baseUrl) }
    var model by remember(aiConfig.model) { mutableStateOf(aiConfig.model) }
    var apiKey by remember { mutableStateOf("") }
    var hasApiKey by remember { mutableStateOf(false) }
    var savingAi by remember { mutableStateOf(false) }

    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    var clearingCache by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        hasApiKey = runCatching { credentialStore.getAiApiKey() }
            .getOrNull()
            ?.isNotBlank() == true
        cacheBytes = withContext(Dispatchers.IO) {
            runCatching { Coil.imageLoader(context).diskCache?.size ?: 0L }.getOrDefault(0L)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        TingyuPageHeader(title = "设置")

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = TingyuSizes.SettingsContent)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = TingyuSpace.Space16)
                    .padding(bottom = TingyuSpace.Space24),
            ) {
                // ---- 外观 --------------------------------------------------
                SettingsSection(title = "外观") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = TingyuSpace.Space12, vertical = TingyuSpace.Space8),
                    ) {
                        Text(text = "主题模式", style = TingyuType.Body, color = colors.textPrimary)
                        Text(
                            text = when (themeMode) {
                                ThemeMode.SYSTEM -> "跟随系统外观"
                                ThemeMode.LIGHT -> "始终使用浅色"
                                ThemeMode.DARK -> "始终使用深色"
                            },
                            style = TingyuType.Small,
                            color = colors.textSecondary,
                        )
                    }
                    TingyuSegmentedTabs(
                        tabs = listOf("跟随系统", "浅色", "深色"),
                        selectedIndex = themeMode.ordinal,
                        onSelected = { index ->
                            val mode = ThemeMode.entries.getOrNull(index) ?: ThemeMode.SYSTEM
                            scope.launch { settings.setThemeMode(mode) }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = TingyuSpace.Space8),
                    )
                }

                // ---- 歌词与元数据 ------------------------------------------
                SettingsSection(title = "歌词与元数据") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = TingyuSpace.Space12, vertical = TingyuSpace.Space8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "自动多源歌词补全", style = TingyuType.Body, color = colors.textPrimary)
                            Text(
                                text = "同步后自动从在线来源匹配歌词",
                                style = TingyuType.Small,
                                color = colors.textSecondary,
                            )
                        }
                        Switch(
                            checked = autoLyrics,
                            onCheckedChange = { checked ->
                                scope.launch { settings.setAutoLyricsEnrichment(checked) }
                            },
                            colors = tingyuSwitchColors(),
                        )
                    }
                }

                // ---- AI 元数据识别 -----------------------------------------
                SettingsSection(title = "AI 元数据识别") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = TingyuSpace.Space12, vertical = TingyuSpace.Space8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "启用 AI 元数据识别", style = TingyuType.Body, color = colors.textPrimary)
                            Text(
                                text = "使用 OpenAI 兼容接口识别缺失的歌曲信息",
                                style = TingyuType.Small,
                                color = colors.textSecondary,
                            )
                        }
                        Switch(
                            checked = aiConfig.enabled,
                            onCheckedChange = { checked ->
                                scope.launch { settings.setAiEnabled(checked) }
                            },
                            colors = tingyuSwitchColors(),
                        )
                    }
                    Column(modifier = Modifier.padding(horizontal = TingyuSpace.Space12)) {
                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Base URL") },
                            placeholder = {
                                Text(
                                    text = AiConfig.DEFAULT_AI_BASE_URL,
                                    style = TingyuType.Small,
                                    color = colors.textTertiary,
                                )
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            colors = tingyuFieldColors(),
                        )
                        Spacer(Modifier.height(TingyuSpace.Space8))
                        OutlinedTextField(
                            value = model,
                            onValueChange = { model = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Model") },
                            placeholder = {
                                Text(
                                    text = AiConfig.DEFAULT_AI_MODEL,
                                    style = TingyuType.Small,
                                    color = colors.textTertiary,
                                )
                            },
                            colors = tingyuFieldColors(),
                        )
                        Spacer(Modifier.height(TingyuSpace.Space8))
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("API Key") },
                            placeholder = {
                                Text(
                                    text = if (hasApiKey) "已配置，留空则保持不变" else "未配置",
                                    style = TingyuType.Small,
                                    color = colors.textTertiary,
                                )
                            },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            colors = tingyuFieldColors(),
                            trailingIcon = if (hasApiKey) {
                                {
                                    TingyuIconButton(
                                        icon = Icons.Filled.Delete,
                                        contentDescription = "清除 API Key",
                                        onClick = {
                                            scope.launch {
                                                runCatching { credentialStore.clearAiApiKey() }
                                                    .onSuccess {
                                                        hasApiKey = false
                                                        apiKey = ""
                                                        notifier("已清除 API Key")
                                                    }
                                                    .onFailure { notifier("清除失败：${it.message ?: "未知错误"}") }
                                            }
                                        },
                                        tint = colors.textSecondary,
                                    )
                                }
                            } else {
                                null
                            },
                        )
                        Spacer(Modifier.height(TingyuSpace.Space8))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "API Key 状态：${if (hasApiKey) "已配置" else "未配置"}",
                                style = TingyuType.Small,
                                color = if (hasApiKey) colors.success else colors.textTertiary,
                                modifier = Modifier.weight(1f),
                            )
                            TingyuChipButton(
                                label = if (savingAi) "保存中…" else "保存 AI 设置",
                                icon = Icons.Filled.Check,
                                filled = true,
                                enabled = !savingAi,
                                onClick = {
                                    savingAi = true
                                    scope.launch {
                                        val config = AiConfig(
                                            enabled = aiConfig.enabled,
                                            baseUrl = baseUrl.trim().ifBlank { AiConfig.DEFAULT_AI_BASE_URL },
                                            model = model.trim().ifBlank { AiConfig.DEFAULT_AI_MODEL },
                                        )
                                        settings.setAiConfig(config)
                                        val newKey = apiKey.trim()
                                        if (newKey.isNotEmpty()) {
                                            runCatching { credentialStore.saveAiApiKey(newKey) }
                                                .onSuccess {
                                                    hasApiKey = true
                                                    apiKey = ""
                                                    notifier("AI 设置已保存")
                                                }
                                                .onFailure {
                                                    notifier("保存 API Key 失败：${it.message ?: "未知错误"}")
                                                }
                                        } else {
                                            notifier("AI 设置已保存")
                                        }
                                        savingAi = false
                                    }
                                },
                            )
                        }
                        Spacer(Modifier.height(TingyuSpace.Space8))
                    }
                }

                // ---- 存储与关于 --------------------------------------------
                SettingsSection(title = "存储与关于") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = TingyuSpace.Space12, vertical = TingyuSpace.Space8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "封面缓存", style = TingyuType.Body, color = colors.textPrimary)
                            Text(
                                text = "已占用 ${cacheBytes?.let { formatBytes(it) } ?: "计算中…"}",
                                style = TingyuType.Small,
                                color = colors.textSecondary,
                            )
                        }
                        TingyuChipButton(
                            label = if (clearingCache) "清理中…" else "清理封面缓存",
                            icon = Icons.Filled.Delete,
                            enabled = !clearingCache,
                            onClick = {
                                clearingCache = true
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            val loader = Coil.imageLoader(context)
                                            loader.memoryCache?.clear()
                                            loader.diskCache?.clear()
                                        }
                                    }
                                    clearingCache = false
                                    cacheBytes = 0L
                                    notifier("封面缓存已清理")
                                }
                            },
                        )
                    }
                    SettingsInfoRow(title = "应用版本", value = BuildConfig.VERSION_NAME)
                    SettingsInfoRow(
                        title = "关于听屿",
                        value = "听屿 · 安卓客户端：本地文件夹、WebDAV 与夸克网盘音乐库的一体化播放与管理。",
                    )
                }
                // Extra breathing room so the last card never sits flush
                // against the bottom bar / gesture area.
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalTingyuColors.current
    val shape = RoundedCornerShape(TingyuRadii.MD)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = TingyuSpace.Space16),
    ) {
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
                .padding(vertical = TingyuSpace.Space6),
            content = content,
        )
    }
}

@Composable
private fun SettingsInfoRow(
    title: String,
    value: String,
) {
    val colors = LocalTingyuColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = TingyuSpace.Space12, vertical = TingyuSpace.Space8),
    ) {
        Text(text = title, style = TingyuType.Body, color = colors.textPrimary)
        Spacer(Modifier.height(2.dp))
        Text(text = value, style = TingyuType.Small, color = colors.textSecondary)
    }
}
