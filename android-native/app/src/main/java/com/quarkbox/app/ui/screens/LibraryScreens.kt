package com.quarkbox.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.quarkbox.app.BuildConfig
import com.quarkbox.app.data.AppConfig
import com.quarkbox.app.data.AppStore
import com.quarkbox.app.data.AppUpdateInfo
import com.quarkbox.app.data.MediaItem
import com.quarkbox.app.data.MediaParser
import com.quarkbox.app.data.Netdisk115Client
import com.quarkbox.app.data.PlayerPrefs
import com.quarkbox.app.data.QuarkClient
import com.quarkbox.app.data.UpdateDownloadProgress
import com.quarkbox.app.data.QuarkFileEntry
import com.quarkbox.app.data.ScanProgressState
import com.quarkbox.app.data.ScanRoot
import com.quarkbox.app.data.WatchProgress
import com.quarkbox.app.data.formatFileSize
import com.quarkbox.app.ui.components.ContinueWatchingCard
import com.quarkbox.app.ui.components.EmptyLibraryPrompt
import com.quarkbox.app.ui.components.HeroCarousel
import com.quarkbox.app.ui.components.PosterCard
import com.quarkbox.app.ui.components.ScanStatusBanner
import com.quarkbox.app.ui.theme.AdaptiveLayout
import com.quarkbox.app.ui.theme.ObsidianColors
import com.quarkbox.app.ui.theme.ScreenSizeClass
import kotlinx.coroutines.launch

enum class LibraryFilter(val label: String) {
    ALL("全部"),
    MOVIE("电影"),
    TV("剧集"),
    ANIME("动漫"),
    DOC("纪录片"),
    UHD("4K / HDR")
}

enum class LibrarySort(val label: String) {
    ADDED("最近添加"),
    RATING("豆瓣评分"),
    YEAR("上映年份"),
    TITLE("影片名称")
}

@Composable
fun HomeLibraryScreen(
    library: List<MediaItem>,
    progressMap: Map<String, WatchProgress>,
    config: AppConfig,
    scanState: ScanProgressState,
    store: AppStore,
    adaptive: AdaptiveLayout,
    loggedIn: Boolean,
    onLoginClick: () -> Unit,
    onChooseFolders: () -> Unit,
    onSyncNow: () -> Unit,
    onCancelScan: () -> Unit,
    onOpenDetail: (MediaItem) -> Unit,
    onPlayItem: (MediaItem, String?) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var searchExpanded by remember { mutableStateOf(false) }
    var activeFilter by remember { mutableStateOf(LibraryFilter.ALL) }
    var activeSort by remember { mutableStateOf(LibrarySort.ADDED) }
    var showSortMenu by remember { mutableStateOf(false) }

    val continueItems = remember(library, progressMap) {
        val byId = library.associateBy { it.id }
        progressMap.values
            .filter { it.positionMs > 10_000L && !it.isCompleted && byId.containsKey(it.itemId) }
            .sortedByDescending { it.updatedAt }
            .take(12)
            .mapNotNull { p -> byId[p.itemId]?.let { it to p } }
    }

    val heroItems = remember(library) {
        library
            .sortedWith(
                compareByDescending<MediaItem> { it.coverLocal.isNotBlank() || it.coverRemote.isNotBlank() }
                    .thenByDescending { it.rating }
                    .thenByDescending { it.has4K }
                    .thenByDescending { it.addedAt }
            )
            .take(5)
    }

    val filtered = remember(library, searchQuery, activeFilter, activeSort) {
        val q = searchQuery.trim().lowercase()
        library
            .asSequence()
            .filter { item ->
                when (activeFilter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.MOVIE -> item.effectiveCategory == "movie"
                    LibraryFilter.TV -> item.effectiveCategory == "tv" || item.effectiveCategory == "variety"
                    LibraryFilter.ANIME -> item.effectiveCategory == "anime"
                    LibraryFilter.DOC -> item.effectiveCategory == "documentary"
                    LibraryFilter.UHD -> item.has4K || item.hasHdr
                }
            }
            .filter { item ->
                if (q.isEmpty()) true
                else item.title.lowercase().contains(q) ||
                    item.meta?.originalTitle?.lowercase()?.contains(q) == true ||
                    item.meta?.actors?.any { it.lowercase().contains(q) } == true ||
                    item.meta?.directors?.any { it.lowercase().contains(q) } == true ||
                    item.meta?.genres?.any { it.lowercase().contains(q) } == true
            }
            .let { seq ->
                when (activeSort) {
                    LibrarySort.ADDED -> seq.sortedByDescending { it.addedAt }
                    LibrarySort.RATING -> seq.sortedWith(compareByDescending<MediaItem> { it.rating }.thenByDescending { it.year ?: 0 })
                    LibrarySort.YEAR -> seq.sortedByDescending { it.year ?: 0 }
                    LibrarySort.TITLE -> seq.sortedBy { it.title.lowercase() }
                }
            }
            .toList()
    }

    val hPad = adaptive.horizontalPadding

    Column(modifier = Modifier.fillMaxSize()) {
        // Adaptive Top Header Bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = hPad, vertical = 12.dp)
        ) {
            if (!searchExpanded || adaptive.sizeClass != ScreenSizeClass.COMPACT) {
                Column(modifier = Modifier.weight(if (adaptive.sizeClass == ScreenSizeClass.COMPACT) 1f else 0.7f)) {
                    Text(
                        text = "QuarkBox",
                        color = ObsidianColors.Amber,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold
                    )
                    val subtitle = when {
                        !loggedIn -> "未连接夸克网盘"
                        library.isEmpty() -> "已登录：${config.user?.nickname ?: "夸克用户"}"
                        else -> "${library.size} 部影视 · ${config.user?.nickname ?: "私人影院"}"
                    }
                    Text(
                        text = subtitle,
                        color = ObsidianColors.TextMuted,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (searchExpanded || adaptive.sizeClass != ScreenSizeClass.COMPACT) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    placeholder = { Text("搜索片名、演员、导演、类型…", color = ObsidianColors.TextMuted) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null, tint = ObsidianColors.TextMuted) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty() || (searchExpanded && adaptive.sizeClass == ScreenSizeClass.COMPACT)) {
                            IconButton(onClick = {
                                searchQuery = ""
                                searchExpanded = false
                            }) {
                                Icon(Icons.Rounded.Close, "清空", tint = ObsidianColors.TextSecondary)
                            }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ObsidianColors.Amber,
                        unfocusedBorderColor = ObsidianColors.Border,
                        focusedContainerColor = ObsidianColors.Surface,
                        unfocusedContainerColor = ObsidianColors.Surface,
                        focusedTextColor = ObsidianColors.TextPrimary,
                        unfocusedTextColor = ObsidianColors.TextPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                )
            } else {
                IconButton(onClick = { searchExpanded = true }) {
                    Icon(Icons.Rounded.Search, "搜索", tint = ObsidianColors.TextPrimary)
                }
            }

            if (loggedIn) {
                IconButton(
                    onClick = { if (scanState.running) onCancelScan() else onSyncNow() }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = "同步片库",
                        tint = if (scanState.running) ObsidianColors.Amber else ObsidianColors.TextPrimary
                    )
                }
            } else {
                Button(
                    onClick = onLoginClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ObsidianColors.Amber,
                        contentColor = ObsidianColors.OnAmber
                    ),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("登录", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Unified Smooth Scrolling Cinema Feed & Adaptive Poster Grid
        LazyVerticalGrid(
            columns = GridCells.Fixed(adaptive.posterColumns),
            contentPadding = PaddingValues(
                start = hPad,
                end = hPad,
                top = 4.dp,
                bottom = 28.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(if (adaptive.sizeClass == ScreenSizeClass.COMPACT) 11.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (scanState.running || scanState.phase == "error") {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ScanStatusBanner(state = scanState, onCancel = onCancelScan)
                }
            }

            if (library.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyLibraryPrompt(
                        loggedIn = loggedIn,
                        onLoginClick = onLoginClick,
                        onChooseFolders = onChooseFolders,
                        onScanAll = onSyncNow,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
            } else {
                // Featured Hero Carousel (hidden while typing search query)
                if (searchQuery.isBlank() && heroItems.isNotEmpty() && activeFilter == LibraryFilter.ALL) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        HeroCarousel(
                            items = heroItems,
                            store = store,
                            adaptive = adaptive,
                            onPlay = { item ->
                                val saved = progressMap[item.id]
                                onPlayItem(item, saved?.fid ?: item.defaultFid)
                            },
                            onDetail = onOpenDetail
                        )
                    }
                }

                // Continue Watching Horizontal Shelf
                if (searchQuery.isBlank() && continueItems.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column {
                            Text(
                                text = "继续观看",
                                color = ObsidianColors.TextPrimary,
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(continueItems, key = { it.first.id }) { (item, prog) ->
                                    ContinueWatchingCard(
                                        item = item,
                                        progress = prog,
                                        store = store,
                                        onPlay = { onPlayItem(item, prog.fid.ifBlank { item.defaultFid }) },
                                        onOpenDetail = { onOpenDetail(item) },
                                        modifier = Modifier.width(if (adaptive.sizeClass == ScreenSizeClass.COMPACT) 275.dp else 310.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Filter Chips & Sort Controls Row
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(LibraryFilter.entries) { f ->
                                val selected = activeFilter == f
                                FilterChip(
                                    selected = selected,
                                    onClick = { activeFilter = f },
                                    label = {
                                        Text(
                                            text = f.label,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ObsidianColors.AmberDim,
                                        selectedLabelColor = ObsidianColors.AmberBright,
                                        containerColor = ObsidianColors.Surface,
                                        labelColor = ObsidianColors.TextSecondary
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = selected,
                                        borderColor = ObsidianColors.Border,
                                        selectedBorderColor = ObsidianColors.Amber.copy(alpha = 0.6f)
                                    )
                                )
                            }
                        }

                        Box {
                            TextButton(onClick = { showSortMenu = true }) {
                                Icon(Icons.AutoMirrored.Rounded.Sort, null, tint = ObsidianColors.Amber, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(activeSort.label, color = ObsidianColors.TextSecondary)
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                                containerColor = ObsidianColors.SurfaceElevated
                            ) {
                                LibrarySort.entries.forEach { s ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                s.label,
                                                color = if (s == activeSort) ObsidianColors.Amber else ObsidianColors.TextPrimary
                                            )
                                        },
                                        onClick = {
                                            activeSort = s
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp)
                        ) {
                            Text("没有匹配的影视作品", color = ObsidianColors.TextMuted)
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { item ->
                        PosterCard(
                            item = item,
                            store = store,
                            progress = progressMap[item.id],
                            onClick = { onOpenDetail(item) }
                        )
                    }
                }
            }
        }
    }
}

/* ==================== Continue Watching Tab ==================== */

@Composable
fun ContinueWatchingScreen(
    library: List<MediaItem>,
    progressMap: Map<String, WatchProgress>,
    store: AppStore,
    adaptive: AdaptiveLayout,
    onPlayItem: (MediaItem, String) -> Unit,
    onOpenDetail: (MediaItem) -> Unit,
    onRemoveProgress: (String) -> Unit
) {
    val entries = remember(library, progressMap) {
        val byId = library.associateBy { it.id }
        progressMap.values
            .filter { byId.containsKey(it.itemId) && it.positionMs > 0L }
            .sortedByDescending { it.updatedAt }
            .mapNotNull { p -> byId[p.itemId]?.let { it to p } }
    }

    val hPad = adaptive.horizontalPadding

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = hPad, vertical = 16.dp)
        ) {
            Icon(Icons.Rounded.History, null, tint = ObsidianColors.Amber, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Text("观看记录", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.weight(1f))
            if (entries.isNotEmpty()) {
                Text("${entries.size} 条记录", color = ObsidianColors.TextMuted, style = MaterialTheme.typography.labelLarge)
            }
        }

        if (entries.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Rounded.PlayCircle,
                        null,
                        tint = ObsidianColors.TextMuted.copy(alpha = 0.5f),
                        modifier = Modifier.size(54.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("还没有观看记录", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text("开始观看任意影片后，这里会自动记录续播进度", color = ObsidianColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(adaptive.continueGridColumns),
                contentPadding = PaddingValues(horizontal = hPad, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(entries, key = { it.first.id }) { (item, prog) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ContinueWatchingCard(
                            item = item,
                            progress = prog,
                            store = store,
                            onPlay = { onPlayItem(item, prog.fid.ifBlank { item.defaultFid }) },
                            onOpenDetail = { onOpenDetail(item) },
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { onRemoveProgress(item.id) }) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "删除记录",
                                tint = ObsidianColors.TextMuted
                            )
                        }
                    }
                }
            }
        }
    }
}

/* ==================== Cloud Drive Folder Browser ==================== */

@Composable
fun CloudBrowserScreen(
    quarkClient: QuarkClient,
    netdisk115Client: Netdisk115Client,
    config: AppConfig,
    quarkLoggedIn: Boolean,
    net115LoggedIn: Boolean,
    adaptive: AdaptiveLayout,
    onLoginClick: (String) -> Unit,
    onSaveRootsAndScan: (List<ScanRoot>) -> Unit,
    onDirectPlayFile: (QuarkFileEntry) -> Unit
) {
    val scope = rememberCoroutineScope()
    var activeProvider by remember(quarkLoggedIn, net115LoggedIn) {
        mutableStateOf(if (!quarkLoggedIn && net115LoggedIn) "115" else "quark")
    }
    val providerLoggedIn = if (activeProvider == "115") net115LoggedIn else quarkLoggedIn
    val breadcrumbs = remember(activeProvider) {
        mutableStateListOf(ScanRoot("0", if (activeProvider == "115") "115 全部文件" else "夸克全部文件", "/", activeProvider))
    }
    var entries by remember { mutableStateOf<List<QuarkFileEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }
    var selectedRoots by remember(config.scanRoots) {
        mutableStateOf(config.scanRoots.associateBy { "${it.provider}:${it.fid}" })
    }

    val currentDir = breadcrumbs.last()

    fun loadFolder(dir: ScanRoot) {
        if (!providerLoggedIn) return
        loading = true
        errorMsg = ""
        scope.launch {
            try {
                val rawList = if (activeProvider == "115") {
                    netdisk115Client.listDir(dir.fid)
                } else {
                    quarkClient.listDir(dir.fid)
                }
                entries = rawList.map {
                    val prefix = if (dir.path == "/") "" else dir.path.trimEnd('/')
                    it.copy(path = "$prefix/${it.name}", provider = activeProvider)
                }
            } catch (e: Exception) {
                errorMsg = e.message ?: "读取目录失败"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(activeProvider, providerLoggedIn, currentDir.fid) {
        entries = emptyList()
        errorMsg = ""
        if (providerLoggedIn) loadFolder(currentDir)
    }

    val hPad = adaptive.horizontalPadding

    Column(modifier = Modifier.fillMaxSize()) {
        // Header + Action button
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = hPad, vertical = 14.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (activeProvider == "115") "115 网盘目录" else "夸克网盘目录",
                    color = ObsidianColors.TextPrimary,
                    style = MaterialTheme.typography.headlineMedium
                )
                Text(
                    text = if (selectedRoots.isEmpty()) "勾选影视文件夹加入片库，或直接点击视频播放"
                    else "已选 ${selectedRoots.size} 个同步目录：${selectedRoots.values.joinToString("、") { (if (it.provider == "115") "[115]" else "[夸克]") + it.name }}",
                    color = ObsidianColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (providerLoggedIn) {
                Button(
                    onClick = {
                        val list = if (selectedRoots.isEmpty()) listOf(currentDir) else selectedRoots.values.toList()
                        onSaveRootsAndScan(list)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ObsidianColors.Amber,
                        contentColor = ObsidianColors.OnAmber
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(Icons.Rounded.Sync, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (selectedRoots.isEmpty()) "同步当前目录" else "保存并同步 (${selectedRoots.size})",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Cloud Provider Switcher Bar
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = hPad)
                .padding(bottom = 8.dp)
        ) {
            FilterChip(
                selected = activeProvider == "quark",
                onClick = { activeProvider = "quark" },
                label = { Text(if (quarkLoggedIn) "夸克网盘 · 已连" else "夸克网盘") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = ObsidianColors.AmberDim,
                    selectedLabelColor = ObsidianColors.AmberBright,
                    containerColor = ObsidianColors.Card,
                    labelColor = ObsidianColors.TextSecondary
                )
            )
            FilterChip(
                selected = activeProvider == "115",
                onClick = { activeProvider = "115" },
                label = { Text(if (net115LoggedIn) "115 网盘 · 已连" else "115 网盘") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = ObsidianColors.AmberDim,
                    selectedLabelColor = ObsidianColors.AmberBright,
                    containerColor = ObsidianColors.Card,
                    labelColor = ObsidianColors.TextSecondary
                )
            )
        }

        if (!providerLoggedIn) {
            Box(modifier = Modifier.fillMaxSize().padding(hPad), contentAlignment = Alignment.Center) {
                EmptyLibraryPrompt(
                    loggedIn = false,
                    onLoginClick = { onLoginClick(activeProvider) },
                    onChooseFolders = {},
                    onScanAll = {}
                )
            }
            return
        }

        // Breadcrumb Navigation Bar
        LazyRow(
            contentPadding = PaddingValues(horizontal = hPad),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianColors.Surface)
                .padding(vertical = 8.dp)
        ) {
            items(breadcrumbs.size) { index ->
                val crumb = breadcrumbs[index]
                val isLast = index == breadcrumbs.lastIndex
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = crumb.name,
                        color = if (isLast) ObsidianColors.AmberBright else ObsidianColors.TextSecondary,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = !isLast) {
                                while (breadcrumbs.size > index + 1) {
                                    breadcrumbs.removeAt(breadcrumbs.lastIndex)
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                    if (!isLast) {
                        Icon(
                            Icons.Rounded.ChevronRight,
                            null,
                            tint = ObsidianColors.TextMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = ObsidianColors.BorderSubtle)

        when {
            loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = ObsidianColors.Amber)
                }
            }
            errorMsg.isNotBlank() -> {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(errorMsg, color = ObsidianColors.Error)
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = { loadFolder(currentDir) }) {
                            Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("重新加载", color = ObsidianColors.TextPrimary)
                        }
                    }
                }
            }
            entries.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("此文件夹为空", color = ObsidianColors.TextMuted)
                }
            }
            else -> {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = hPad, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(entries, key = { "${it.provider}:${it.fid}" }) { entry ->
                        val isVideo = !entry.isDir && MediaParser.isVideo(entry.name)
                        val isSub = !entry.isDir && MediaParser.isSubtitle(entry.name)
                        val rootKey = "${entry.provider}:${entry.fid}"
                        val checked = selectedRoots.containsKey(rootKey)

                        Surface(
                            onClick = {
                                when {
                                    entry.isDir -> breadcrumbs.add(ScanRoot(entry.fid, entry.name, entry.path, entry.provider))
                                    isVideo -> onDirectPlayFile(entry)
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = ObsidianColors.Surface,
                            border = BorderStroke(
                                1.dp,
                                if (checked) ObsidianColors.Amber.copy(alpha = 0.65f) else ObsidianColors.BorderSubtle
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Icon(
                                    imageVector = when {
                                        entry.isDir -> Icons.Rounded.Folder
                                        isVideo -> Icons.Rounded.Movie
                                        isSub -> Icons.Rounded.Subtitles
                                        else -> Icons.Rounded.Folder
                                    },
                                    contentDescription = null,
                                    tint = when {
                                        entry.isDir -> ObsidianColors.Amber
                                        isVideo -> ObsidianColors.Info
                                        isSub -> ObsidianColors.Success
                                        else -> ObsidianColors.TextMuted
                                    },
                                    modifier = Modifier.size(26.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.name,
                                        color = ObsidianColors.TextPrimary,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val sub = when {
                                        entry.isDir -> "文件夹 · 点击进入"
                                        isVideo -> "${formatFileSize(entry.size)} · 点击直接播放"
                                        isSub -> "外挂字幕 · ${formatFileSize(entry.size)}"
                                        else -> formatFileSize(entry.size)
                                    }
                                    Text(sub, color = ObsidianColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                }

                                if (entry.isDir) {
                                    IconButton(
                                        onClick = {
                                            selectedRoots = selectedRoots.toMutableMap().apply {
                                                if (checked) remove(rootKey)
                                                else put(rootKey, ScanRoot(entry.fid, entry.name, entry.path, entry.provider))
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (checked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                            contentDescription = "选为影视目录",
                                            tint = if (checked) ObsidianColors.Amber else ObsidianColors.TextMuted
                                        )
                                    }
                                } else if (isVideo) {
                                    Icon(
                                        Icons.Rounded.PlayCircle,
                                        contentDescription = "播放",
                                        tint = ObsidianColors.Amber,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ==================== Adaptive Settings Screen ==================== */

@Composable
fun SettingsScreen(
    config: AppConfig,
    prefs: PlayerPrefs,
    libraryCount: Int,
    quarkLoggedIn: Boolean,
    net115LoggedIn: Boolean,
    adaptive: AdaptiveLayout,
    onLoginClick: (String) -> Unit,
    onLogoutQuarkClick: () -> Unit,
    onLogout115Click: () -> Unit,
    onUpdateAutoMatch: (Boolean) -> Unit,
    onUpdateSmartIntentFilter: (Boolean) -> Unit,
    onUpdatePreferOriginalStream: (Boolean) -> Unit,
    onUpdatePrefs: ((PlayerPrefs) -> PlayerPrefs) -> Unit,
    onSyncNow: () -> Unit,
    onDeepReorganize: () -> Unit,
    onEnrichPosters: () -> Unit,
    onClearCovers: () -> Unit,
    onClearLibrary: () -> Unit,
    checkingUpdate: Boolean,
    onCheckUpdate: () -> Unit
) {
    val loggedIn = quarkLoggedIn || net115LoggedIn
    val hPad = adaptive.horizontalPadding
    val scroll = rememberScrollState()

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = hPad, vertical = 16.dp)
    ) {
        Column(modifier = Modifier.widthIn(max = 980.dp).fillMaxWidth()) {
            Text(
                text = "设置与偏好",
                color = ObsidianColors.TextPrimary,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            // Quark Account Card
            SettingsCard(title = "夸克网盘账号") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(ObsidianColors.Card),
                        contentAlignment = Alignment.Center
                    ) {
                        val avatar = config.user?.avatar.orEmpty()
                        if (quarkLoggedIn && avatar.isNotBlank()) {
                            AsyncImage(
                                model = avatar,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(Icons.Rounded.Person, null, tint = ObsidianColors.Amber, modifier = Modifier.size(28.dp))
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (quarkLoggedIn) (config.user?.nickname ?: "夸克用户") else "未登录",
                            color = ObsidianColors.TextPrimary,
                            style = MaterialTheme.typography.titleLarge
                        )
                        val member = config.member
                        val capText = if (quarkLoggedIn && member != null && member.totalCapacity > 0L) {
                            "已用 ${formatFileSize(member.useCapacity)} / 共 ${formatFileSize(member.totalCapacity)}"
                        } else if (quarkLoggedIn) {
                            "已连接夸克网盘"
                        } else {
                            "支持网页一键登录、平板扫码登录与 Cookie 导入"
                        }
                        Text(capText, color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                    }
                    if (quarkLoggedIn) {
                        OutlinedButton(
                            onClick = onLogoutQuarkClick,
                            border = BorderStroke(1.dp, ObsidianColors.Error.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Logout, null, tint = ObsidianColors.Error, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("退出", color = ObsidianColors.Error)
                        }
                    } else {
                        Button(
                            onClick = { onLoginClick("quark") },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ObsidianColors.Amber,
                                contentColor = ObsidianColors.OnAmber
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("登录夸克", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 115 Cloud Drive Account Card
            SettingsCard(title = "115 网盘账号（双云盘共存）") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(ObsidianColors.Card),
                        contentAlignment = Alignment.Center
                    ) {
                        val avatar115 = config.user115?.avatar.orEmpty()
                        if (net115LoggedIn && avatar115.isNotBlank()) {
                            AsyncImage(
                                model = avatar115,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(Icons.Rounded.Person, null, tint = ObsidianColors.Amber, modifier = Modifier.size(28.dp))
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (net115LoggedIn) (config.user115?.nickname ?: "115 用户") else "未连接 115 网盘",
                            color = ObsidianColors.TextPrimary,
                            style = MaterialTheme.typography.titleLarge
                        )
                        val m115 = config.member115
                        val cap115 = if (net115LoggedIn && m115 != null && m115.totalCapacity > 0L) {
                            "已用 ${formatFileSize(m115.useCapacity)} / 共 ${formatFileSize(m115.totalCapacity)}"
                        } else if (net115LoggedIn) {
                            "已连接 115 网盘 · 支持原画直链与在线转码流"
                        } else {
                            "支持 115 App 扫码、网页登录与 Cookie 导入，可与夸克同库共存"
                        }
                        Text(cap115, color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                    }
                    if (net115LoggedIn) {
                        OutlinedButton(
                            onClick = onLogout115Click,
                            border = BorderStroke(1.dp, ObsidianColors.Error.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Logout, null, tint = ObsidianColors.Error, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("断开", color = ObsidianColors.Error)
                        }
                    } else {
                        Button(
                            onClick = { onLoginClick("115") },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ObsidianColors.Amber,
                                contentColor = ObsidianColors.OnAmber
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("连接 115", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Library & Poster Matching Card
            SettingsCard(title = "影视库与高清海报匹配") {
                val rootsDesc = if (config.scanRoots.isEmpty()) "全部已登录网盘文件（可在「网盘」页勾选专属文件夹）"
                else config.scanRoots.joinToString("、") { (if (it.provider == "115") "[115]" else "[夸克]") + it.name }
                Text("同步目录：$rootsDesc", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))

                SettingsToggleRow(
                    title = "智能影视意图识别与杂项过滤",
                    subtitle = "自动过滤花絮/预告/录屏/课程/蓝光碎片，严控置信度杜绝乱匹配陌生电影",
                    checked = config.smartIntentFilter,
                    onCheckedChange = onUpdateSmartIntentFilter
                )

                SettingsToggleRow(
                    title = "同步时自动匹配豆瓣 / 猫眼高清海报",
                    subtitle = "包含豆瓣评分、剧情简介、演职员与高清竖版封面",
                    checked = config.autoMatch,
                    onCheckedChange = onUpdateAutoMatch
                )

                Spacer(Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        enabled = loggedIn,
                        onClick = onSyncNow,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ObsidianColors.Amber,
                            contentColor = ObsidianColors.OnAmber
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Sync, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("同步片库", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        enabled = libraryCount > 0,
                        onClick = onEnrichPosters,
                        border = BorderStroke(1.dp, ObsidianColors.Amber.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, null, tint = ObsidianColors.Amber, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("补全缺失海报", color = ObsidianColors.AmberBright)
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(enabled = loggedIn, onClick = onDeepReorganize) {
                        Text("深度智能重整片库", color = ObsidianColors.AmberBright)
                    }
                    TextButton(onClick = onClearCovers) {
                        Text("清理海报缓存", color = ObsidianColors.TextSecondary)
                    }
                    TextButton(onClick = onClearLibrary) {
                        Text("清空本地片库 ($libraryCount)", color = ObsidianColors.Error)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Playback Preferences Card
            SettingsCard(title = "原生播放器与多设备适配") {
                Text("默认首选画质", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                val resOptions = listOf(
                    "auto" to "自动最高",
                    "4k" to "4K",
                    "2k" to "2K",
                    "super" to "超清",
                    "high" to "高清",
                    "original" to "原画直链"
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(resOptions) { (key, label) ->
                        val sel = prefs.preferredResolution.equals(key, ignoreCase = true)
                        FilterChip(
                            selected = sel,
                            onClick = { onUpdatePrefs { it.copy(preferredResolution = key) } },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ObsidianColors.AmberDim,
                                selectedLabelColor = ObsidianColors.AmberBright,
                                containerColor = ObsidianColors.Card,
                                labelColor = ObsidianColors.TextSecondary
                            )
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("外挂字幕默认字号", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                val sizeOptions = listOf(14f to "小", 18f to "标准", 22f to "大", 26f to "特大")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sizeOptions.forEach { (sp, label) ->
                        val sel = prefs.subtitleSizeSp == sp
                        FilterChip(
                            selected = sel,
                            onClick = { onUpdatePrefs { it.copy(subtitleSizeSp = sp) } },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ObsidianColors.AmberDim,
                                selectedLabelColor = ObsidianColors.AmberBright,
                                containerColor = ObsidianColors.Card,
                                labelColor = ObsidianColors.TextSecondary
                            )
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                SettingsToggleRow(
                    title = "默认优先「原画直链」播放",
                    subtitle = "保留 MKV/MP4 内嵌多国字幕、次音轨与杜比视界原画，避免网盘转码剥离内嵌字幕",
                    checked = config.preferOriginalStream,
                    onCheckedChange = onUpdatePreferOriginalStream
                )
                SettingsToggleRow(
                    title = "剧集自动连播下一集",
                    subtitle = "单集播完后自动倒计时切换至下一集",
                    checked = prefs.autoPlayNext,
                    onCheckedChange = { v -> onUpdatePrefs { it.copy(autoPlayNext = v) } }
                )
                SettingsToggleRow(
                    title = "手机进入播放页自动横屏",
                    subtitle = "平板端默认随设备当前方向自由旋转，手机端自动切换影院横屏",
                    checked = prefs.autoLandscapeOnPhone,
                    onCheckedChange = { v -> onUpdatePrefs { it.copy(autoLandscapeOnPhone = v) } }
                )
                SettingsToggleRow(
                    title = "TV / 投影仪大屏遥控模式",
                    subtitle = "电视与投影仪自动开启 10 英尺安全边距与遥控器焦点；普通盒子或平板也可手动启用",
                    checked = prefs.tvModeOverride,
                    onCheckedChange = { v -> onUpdatePrefs { it.copy(tvModeOverride = v) } }
                )
            }

            Spacer(Modifier.height(14.dp))

            // Version & Auto Update Card
            SettingsCard(title = "软件版本与更新") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "QuarkBox Android Native v${BuildConfig.VERSION_NAME}",
                            color = ObsidianColors.TextPrimary,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "从 GitHub Releases 自动检查最新版本，确认后一键下载校验并无损覆盖升级",
                            color = ObsidianColors.TextSecondary,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Button(
                        enabled = !checkingUpdate,
                        onClick = onCheckUpdate,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ObsidianColors.Amber,
                            contentColor = ObsidianColors.OnAmber
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        if (checkingUpdate) {
                            CircularProgressIndicator(
                                color = ObsidianColors.OnAmber,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("检查中…", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Rounded.SystemUpdate, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("检查更新", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Gesture & Device Info Card
            SettingsCard(title = "手势操作指南") {
                val tips = listOf(
                    "单击画面：显示 / 隐藏播放控制栏",
                    "双击左 / 右侧：快退 / 快进 10 秒，双击中间：暂停 / 播放",
                    "长按屏幕：临时 2.0× 倍速快进，松手即恢复原速",
                    "左右滑动：精准拖拽进度预览；左侧上下滑调亮度，右侧上下滑调音量",
                    "画中画 (PiP)：播放时点右上角画中画或返回桌面即可悬浮小窗观看"
                )
                tips.forEach { line ->
                    Text(
                        text = "• $line",
                        color = ObsidianColors.TextSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 3.dp)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "QuarkBox Android Native v${BuildConfig.VERSION_NAME} · 智能意图归类 v3 + Jetpack Compose + Media3 硬解 · 免 Root",
                    color = ObsidianColors.TextMuted,
                    style = MaterialTheme.typography.labelMedium
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = ObsidianColors.Surface,
        border = BorderStroke(1.dp, ObsidianColors.Border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                text = title,
                color = ObsidianColors.AmberBright,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, color = ObsidianColors.TextMuted, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ObsidianColors.OnAmber,
                checkedTrackColor = ObsidianColors.Amber,
                uncheckedThumbColor = ObsidianColors.TextSecondary,
                uncheckedTrackColor = ObsidianColors.Card
            )
        )
    }
}

/* ==================== GitHub Release Auto-Update Dialog ==================== */

@Composable
fun AppUpdateDialog(
    info: AppUpdateInfo,
    downloading: Boolean,
    progress: UpdateDownloadProgress?,
    errorMsg: String,
    needInstallPermission: Boolean,
    downloadedReady: Boolean,
    onStartDownload: () -> Unit,
    onInstallDownloaded: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onOpenReleasePage: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        containerColor = ObsidianColors.Surface,
        titleContentColor = ObsidianColors.TextPrimary,
        textContentColor = ObsidianColors.TextSecondary,
        title = {
            Column {
                Text(
                    text = "发现新版本，是否更新？",
                    color = ObsidianColors.TextPrimary,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = ObsidianColors.AmberDim,
                        border = BorderStroke(1.dp, ObsidianColors.Amber.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "v${info.currentVersion} → v${info.latestVersion}",
                            color = ObsidianColors.AmberBright,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                    if (info.assetSize > 0L) {
                        Text(
                            text = formatFileSize(info.assetSize),
                            color = ObsidianColors.TextMuted,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ObsidianColors.Bg,
                    border = BorderStroke(1.dp, ObsidianColors.BorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                ) {
                    val notesScroll = rememberScrollState()
                    Text(
                        text = info.releaseNotes.ifBlank { "本次更新包含功能升级与体验优化，建议更新到最新版本。" },
                        color = ObsidianColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .verticalScroll(notesScroll)
                            .padding(12.dp)
                    )
                }

                if (downloading && progress != null) {
                    Spacer(Modifier.height(12.dp))
                    val sizeText = if (progress.totalBytes > 0L) {
                        " (${formatFileSize(progress.bytesReceived)} / ${formatFileSize(progress.totalBytes)})"
                    } else ""
                    Text(
                        text = "${progress.stage}$sizeText",
                        color = ObsidianColors.AmberBright,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { progress.percent.coerceIn(0f, 1f) },
                        color = ObsidianColors.Amber,
                        trackColor = ObsidianColors.Card,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                }

                if (needInstallPermission && downloadedReady) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "安装包已下载并校验通过！请先允许本应用「安装未知应用」，授权后点击「立即安装」即可覆盖升级。",
                        color = ObsidianColors.AmberBright,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (errorMsg.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = errorMsg,
                        color = ObsidianColors.Error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            when {
                needInstallPermission && downloadedReady -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onOpenPermissionSettings,
                            border = BorderStroke(1.dp, ObsidianColors.Amber.copy(alpha = 0.6f))
                        ) {
                            Text("去授权", color = ObsidianColors.AmberBright)
                        }
                        Button(
                            onClick = onInstallDownloaded,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ObsidianColors.Amber,
                                contentColor = ObsidianColors.OnAmber
                            )
                        ) {
                            Text("立即安装", fontWeight = FontWeight.Bold)
                        }
                    }
                }
                downloadedReady && !downloading -> {
                    Button(
                        onClick = onInstallDownloaded,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ObsidianColors.Amber,
                            contentColor = ObsidianColors.OnAmber
                        )
                    ) {
                        Text("立即安装", fontWeight = FontWeight.Bold)
                    }
                }
                else -> {
                    Button(
                        enabled = !downloading,
                        onClick = onStartDownload,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ObsidianColors.Amber,
                            contentColor = ObsidianColors.OnAmber
                        )
                    ) {
                        Text(if (downloading) "正在下载…" else "立即更新", fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(enabled = !downloading, onClick = onOpenReleasePage) {
                    Text("发布页", color = ObsidianColors.TextSecondary)
                }
                TextButton(onClick = onDismiss) {
                    Text(if (downloading) "取消下载" else "暂不更新", color = ObsidianColors.TextSecondary)
                }
            }
        }
    )
}
