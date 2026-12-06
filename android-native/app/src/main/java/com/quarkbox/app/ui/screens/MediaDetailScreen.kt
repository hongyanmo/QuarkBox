package com.quarkbox.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.quarkbox.app.data.AppStore
import com.quarkbox.app.data.MediaFile
import com.quarkbox.app.data.MediaItem
import com.quarkbox.app.data.MetaSearchResult
import com.quarkbox.app.data.MetadataService
import com.quarkbox.app.data.WatchProgress
import com.quarkbox.app.data.formatDurationMs
import com.quarkbox.app.data.formatFileSize
import com.quarkbox.app.ui.components.MetaPill
import com.quarkbox.app.ui.components.PosterArtwork
import com.quarkbox.app.ui.theme.AdaptiveLayout
import com.quarkbox.app.ui.theme.ObsidianColors
import kotlinx.coroutines.launch

@Composable
fun MediaDetailScreen(
    item: MediaItem,
    progress: WatchProgress?,
    store: AppStore,
    metadataService: MetadataService,
    adaptive: AdaptiveLayout,
    onBack: () -> Unit,
    onPlay: (MediaItem, MediaFile) -> Unit,
    onPlayExternal: (MediaItem, MediaFile) -> Unit = { _, _ -> },
    onItemUpdated: (MediaItem) -> Unit
) {
    var showRematchDialog by remember { mutableStateOf(false) }
    var entered by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) { entered = true }
    val enterAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "detailAlpha"
    )
    val enterOffsetY by animateFloatAsState(
        targetValue = if (entered) 0f else 28f,
        animationSpec = tween(340, easing = FastOutSlowInEasing),
        label = "detailOffsetY"
    )

    val primaryFile = remember(item, progress) {
        if (progress != null && progress.fid.isNotBlank()) {
            item.files.firstOrNull { it.fid == progress.fid } ?: item.files.firstOrNull()
        } else {
            item.files.firstOrNull { it.fid == item.defaultFid } ?: item.files.firstOrNull()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(ObsidianColors.Bg)) {
        // Soft blurred cinema backdrop across top
        Box(modifier = Modifier.fillMaxWidth().height(340.dp)) {
            PosterArtwork(
                item = item,
                store = store,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(30.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0x9908090C), Color(0xE808090C), ObsidianColors.Bg)
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = enterAlpha
                    translationY = enterOffsetY
                }
        ) {
            // Top Nav Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0x7008090C))
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = ObsidianColors.TextPrimary
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = item.title,
                    color = ObsidianColors.TextPrimary,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = { showRematchDialog = true },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ObsidianColors.Amber.copy(alpha = 0.55f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = ObsidianColors.Amber, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("编辑 / 识别", color = ObsidianColors.AmberBright, style = MaterialTheme.typography.labelLarge)
                }
            }

            if (adaptive.useSplitDetail) {
                // Tablet / Foldable / Landscape 2-Pane Split Layout
                Row(
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = adaptive.horizontalPadding, vertical = 10.dp)
                ) {
                    // Left fixed poster + action column
                    Column(
                        modifier = Modifier
                            .width(260.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 24.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(16.dp))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                        ) {
                            PosterArtwork(item = item, store = store, modifier = Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.height(16.dp))
                        if (primaryFile != null) {
                            PlayPrimaryButton(
                                item = item,
                                primaryFile = primaryFile,
                                progress = progress,
                                onClick = { onPlay(item, primaryFile) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { onPlayExternal(item, primaryFile) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, ObsidianColors.Border),
                                contentPadding = PaddingValues(vertical = 11.dp, horizontal = 14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = ObsidianColors.AmberBright, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (adaptive.isTv) "外部播放器 (Kodi / Nova)" else "调用外部播放器",
                                    color = ObsidianColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        DetailTechCard(item = item)
                    }

                    // Right scrollable metadata & episode grid
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 32.dp)
                    ) {
                        DetailMetadataBlock(item = item)
                        Spacer(Modifier.height(20.dp))
                        DetailEpisodesAndFiles(
                            item = item,
                            progress = progress,
                            adaptive = adaptive,
                            onPlayFile = { onPlay(item, it) }
                        )
                    }
                }
            } else {
                // Compact Phone Vertical Layout
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = adaptive.horizontalPadding)
                        .padding(top = 8.dp, bottom = 32.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .width(122.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(14.dp))
                        ) {
                            PosterArtwork(item = item, store = store, modifier = Modifier.fillMaxSize())
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                color = ObsidianColors.TextPrimary,
                                style = MaterialTheme.typography.headlineMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            val orig = item.meta?.originalTitle.orEmpty()
                            if (orig.isNotBlank() && orig != item.title) {
                                Text(
                                    text = orig,
                                    color = ObsidianColors.TextMuted,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            DetailBadgesRow(item = item)
                            val dirs = item.meta?.directors?.take(2)?.joinToString(" / ").orEmpty()
                            if (dirs.isNotBlank()) {
                                Spacer(Modifier.height(8.dp))
                                Text("导演：$dirs", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    Spacer(Modifier.height(18.dp))
                    if (primaryFile != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            PlayPrimaryButton(
                                item = item,
                                primaryFile = primaryFile,
                                progress = progress,
                                onClick = { onPlay(item, primaryFile) },
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = { onPlayExternal(item, primaryFile) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, ObsidianColors.Border),
                                contentPadding = PaddingValues(vertical = 13.dp, horizontal = 12.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, "外部播放器", tint = ObsidianColors.AmberBright, modifier = Modifier.size(20.dp))
                            }
                        }
                    }

                    Spacer(Modifier.height(18.dp))
                    DetailSynopsisAndCast(item = item)
                    Spacer(Modifier.height(20.dp))
                    DetailEpisodesAndFiles(
                        item = item,
                        progress = progress,
                        adaptive = adaptive,
                        onPlayFile = { onPlay(item, it) }
                    )
                }
            }
        }
    }

    if (showRematchDialog) {
        MetadataRematchDialog(
            item = item,
            metadataService = metadataService,
            onDismiss = { showRematchDialog = false },
            onApplied = { updated ->
                onItemUpdated(updated)
                showRematchDialog = false
            }
        )
    }
}

@Composable
private fun PlayPrimaryButton(
    item: MediaItem,
    primaryFile: MediaFile,
    progress: WatchProgress?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val label = if (progress != null && progress.positionMs > 10_000L && !progress.isCompleted) {
        val ep = if (item.isTv && progress.episodeLabel.isNotBlank()) "${progress.episodeLabel} · " else ""
        "继续播放 ${ep}${formatDurationMs(progress.positionMs)}"
    } else if (item.isTv) {
        "播放 ${primaryFile.displayEpisodeLabel(0)}"
    } else {
        "立即播放"
    }

    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = ObsidianColors.Amber,
            contentColor = ObsidianColors.OnAmber
        ),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(vertical = 13.dp, horizontal = 18.dp),
        modifier = modifier
    ) {
        Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailBadgesRow(item: MediaItem) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (item.rating > 0.1) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(ObsidianColors.AmberDim)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Icon(Icons.Rounded.Star, null, tint = ObsidianColors.Amber, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(3.dp))
                Text(
                    text = String.format("%.1f 豆瓣", item.rating),
                    color = ObsidianColors.AmberBright,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        if (item.hasMultipleProviders) {
            MetaPill("夸克 + 115 双源已合并", accent = true)
        } else if (item.has115) {
            MetaPill("115 网盘", accent = true)
        }
        if (item.manualLocked) MetaPill("已手动锁定")
        if (item.year != null) MetaPill(item.year.toString())
        if (item.bestQuality.label.isNotBlank()) MetaPill(item.bestQuality.label, accent = item.has4K)
        item.meta?.durations?.firstOrNull()?.let { MetaPill(it) }
        item.meta?.countries?.firstOrNull()?.let { MetaPill(it) }
    }
}

@Composable
private fun DetailMetadataBlock(item: MediaItem) {
    Text(
        text = item.title,
        color = ObsidianColors.TextPrimary,
        style = MaterialTheme.typography.headlineLarge
    )
    val orig = item.meta?.originalTitle.orEmpty()
    if (orig.isNotBlank() && orig != item.title) {
        Spacer(Modifier.height(4.dp))
        Text(orig, color = ObsidianColors.TextMuted, style = MaterialTheme.typography.titleMedium)
    }
    Spacer(Modifier.height(12.dp))
    DetailBadgesRow(item = item)
    val genres = item.meta?.genres?.joinToString(" / ").orEmpty()
    if (genres.isNotBlank()) {
        Spacer(Modifier.height(10.dp))
        Text(genres, color = ObsidianColors.AmberBright.copy(alpha = 0.9f), style = MaterialTheme.typography.labelLarge)
    }
    Spacer(Modifier.height(14.dp))
    DetailSynopsisAndCast(item = item)
}

@Composable
private fun DetailSynopsisAndCast(item: MediaItem) {
    val intro = item.meta?.intro.orEmpty()
    if (intro.isNotBlank()) {
        Text("剧情简介", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(intro, color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(14.dp))
    }
    val dirs = item.meta?.directors.orEmpty()
    val acts = item.meta?.actors.orEmpty()
    if (dirs.isNotEmpty() || acts.isNotEmpty()) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = ObsidianColors.Surface,
            border = BorderStroke(1.dp, ObsidianColors.BorderSubtle),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (dirs.isNotEmpty()) {
                    Text(
                        text = "导演：${dirs.joinToString(" / ")}",
                        color = ObsidianColors.TextSecondary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (acts.isNotEmpty()) {
                    Text(
                        text = "主演：${acts.take(10).joinToString(" / ")}",
                        color = ObsidianColors.TextSecondary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailTechCard(item: MediaItem) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = ObsidianColors.Surface,
        border = BorderStroke(1.dp, ObsidianColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("资源信息", color = ObsidianColors.AmberBright, style = MaterialTheme.typography.labelLarge)
            if (item.hasMultipleProviders) {
                Text(
                    "片源：夸克 + 115 双网盘 (${item.files.size} 个文件)",
                    color = ObsidianColors.AmberBright.copy(alpha = 0.9f),
                    style = MaterialTheme.typography.labelMedium
                )
            } else if (item.has115) {
                Text("片源：115 网盘", color = Color(0xFF7DD3FC), style = MaterialTheme.typography.labelMedium)
            }
            val f = item.files.firstOrNull()
            if (f != null) {
                Text("格式：${f.ext.uppercase()} · ${formatFileSize(f.size)}", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                if (f.quality.codec.isNotBlank()) {
                    Text("编码：${f.quality.codec}", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
                }
            }
            Text("外挂字幕：${item.subtitles.size} 条已匹配", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelMedium)
            if (item.sourceRootName.isNotBlank()) {
                Text("来源目录：${item.sourceRootName}", color = ObsidianColors.TextMuted, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun DetailEpisodesAndFiles(
    item: MediaItem,
    progress: WatchProgress?,
    adaptive: AdaptiveLayout,
    onPlayFile: (MediaFile) -> Unit
) {
    var selectedProvider by remember(item.id) { mutableStateOf("all") }
    val displayFiles = remember(item.files, selectedProvider) {
        item.displayFiles(selectedProvider)
    }

    if (item.hasMultipleProviders && item.files.isNotEmpty()) {
        val quarkCount = remember(item.files) { item.files.count { !it.provider.equals("115", ignoreCase = true) } }
        val p115Count = remember(item.files) { item.files.count { it.provider.equals("115", ignoreCase = true) } }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 12.dp)
        ) {
            val sourceOptions = listOf(
                Triple("all", if (item.isTv) "自动最优" else "全部片源 (${item.files.size})", true),
                Triple("quark", "夸克网盘 ($quarkCount)", false),
                Triple("115", "115 网盘 ($p115Count)", false)
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sourceOptions) { (key, label, _) ->
                    val sel = selectedProvider == key
                    FilterChip(
                        selected = sel,
                        onClick = { selectedProvider = key },
                        label = { Text(label, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = if (key == "115") Color(0xFF102A43) else ObsidianColors.AmberDim,
                            selectedLabelColor = if (key == "115") Color(0xFF7DD3FC) else ObsidianColors.AmberBright,
                            containerColor = ObsidianColors.Surface,
                            labelColor = ObsidianColors.TextSecondary
                        )
                    )
                }
            }
        }
    }

    if (item.isTv && displayFiles.isNotEmpty()) {
        val seasons = remember(displayFiles) {
            displayFiles.map { it.season ?: 1 }.distinct().sorted()
        }
        var selectedSeason by remember(seasons) { mutableStateOf(seasons.firstOrNull() ?: 1) }
        val seasonFiles = remember(displayFiles, selectedSeason) {
            displayFiles.filter { (it.season ?: 1) == selectedSeason }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("选集播放", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.width(8.dp))
            val epSummary = if (item.hasMultipleProviders && selectedProvider == "all") {
                "共 ${item.distinctEpisodeCount} 集 · 双源已合并"
            } else {
                "共 ${displayFiles.size} 集"
            }
            Text(epSummary, color = ObsidianColors.TextMuted, style = MaterialTheme.typography.labelMedium)
        }

        if (seasons.size > 1) {
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(seasons) { s ->
                    val sel = s == selectedSeason
                    FilterChip(
                        selected = sel,
                        onClick = { selectedSeason = s },
                        label = { Text("第 $s 季") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ObsidianColors.AmberDim,
                            selectedLabelColor = ObsidianColors.AmberBright,
                            containerColor = ObsidianColors.Surface,
                            labelColor = ObsidianColors.TextSecondary
                        )
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        val cols = adaptive.episodeColumns
        val rows = seasonFiles.chunked(cols)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEachIndexed { rIdx, rowFiles ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    rowFiles.forEachIndexed { cIdx, file ->
                        val globalIdx = rIdx * cols + cIdx
                        val isPlayingThis = progress?.fid == file.fid
                        val epNum = file.episode?.toString() ?: (globalIdx + 1).toString()
                        val tileInteraction = remember { MutableInteractionSource() }
                        val tileHovered by tileInteraction.collectIsHoveredAsState()
                        val tileFocused by tileInteraction.collectIsFocusedAsState()
                        val tilePressed by tileInteraction.collectIsPressedAsState()
                        val tileActive = tileHovered || tileFocused
                        val tileScale by animateFloatAsState(
                            targetValue = when {
                                tilePressed -> 0.94f
                                tileActive -> 1.05f
                                else -> 1f
                            },
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                            label = "epScale"
                        )
                        val tileBorder by animateColorAsState(
                            targetValue = when {
                                isPlayingThis || tileActive -> ObsidianColors.Amber
                                else -> ObsidianColors.Border
                            },
                            animationSpec = tween(180),
                            label = "epBorder"
                        )
                        val is115File = file.provider.equals("115", ignoreCase = true)

                        Surface(
                            onClick = { onPlayFile(file) },
                            interactionSource = tileInteraction,
                            shape = RoundedCornerShape(10.dp),
                            color = if (isPlayingThis) ObsidianColors.AmberDim else ObsidianColors.SurfaceElevated,
                            border = BorderStroke(if (isPlayingThis || tileActive) 1.4.dp else 1.dp, tileBorder),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .graphicsLayer {
                                    scaleX = tileScale
                                    scaleY = tileScale
                                }
                                .hoverable(interactionSource = tileInteraction)
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                Text(
                                    text = epNum,
                                    color = if (isPlayingThis || tileActive) ObsidianColors.AmberBright else ObsidianColors.TextPrimary,
                                    fontWeight = if (isPlayingThis || tileActive) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 15.sp,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                                if (item.hasMultipleProviders) {
                                    Text(
                                        text = if (is115File) "115" else "夸",
                                        color = if (is115File) Color(0xFF7DD3FC) else ObsidianColors.Amber.copy(alpha = 0.85f),
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(end = 4.dp, bottom = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                    repeat(cols - rowFiles.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    } else if (displayFiles.isNotEmpty()) {
        // Movie file version list (supports merged Quark + 115 versions)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (item.hasMultipleProviders) "双网盘片源版本" else "视频文件",
                color = ObsidianColors.TextPrimary,
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(Modifier.width(8.dp))
            Text("共 ${displayFiles.size} 个版本", color = ObsidianColors.TextMuted, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            displayFiles.forEach { file ->
                val is115File = file.provider.equals("115", ignoreCase = true)
                val rowInteraction = remember { MutableInteractionSource() }
                val rowHovered by rowInteraction.collectIsHoveredAsState()
                val rowFocused by rowInteraction.collectIsFocusedAsState()
                val rowPressed by rowInteraction.collectIsPressedAsState()
                val rowActive = rowHovered || rowFocused
                val rowScale by animateFloatAsState(
                    targetValue = when {
                        rowPressed -> 0.985f
                        rowActive -> 1.015f
                        else -> 1f
                    },
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "verScale"
                )
                val rowBorder by animateColorAsState(
                    targetValue = if (rowActive) ObsidianColors.Amber.copy(alpha = 0.8f) else ObsidianColors.BorderSubtle,
                    animationSpec = tween(180),
                    label = "verBorder"
                )

                Surface(
                    onClick = { onPlayFile(file) },
                    interactionSource = rowInteraction,
                    shape = RoundedCornerShape(12.dp),
                    color = ObsidianColors.Surface,
                    border = BorderStroke(if (rowActive) 1.3.dp else 1.dp, rowBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            scaleX = rowScale
                            scaleY = rowScale
                        }
                        .hoverable(interactionSource = rowInteraction)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Icon(
                            Icons.Rounded.VideoFile,
                            null,
                            tint = if (is115File) Color(0xFF38BDF8) else ObsidianColors.Amber,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (item.hasMultipleProviders || is115File) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(if (is115File) Color(0xFF102A43) else ObsidianColors.AmberDim)
                                            .padding(horizontal = 6.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = if (is115File) "115" else "夸克",
                                            color = if (is115File) Color(0xFF7DD3FC) else ObsidianColors.AmberBright,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Text(
                                    text = file.name,
                                    color = if (rowActive) ObsidianColors.AmberBright else ObsidianColors.TextPrimary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = listOfNotNull(
                                    file.quality.label.ifBlank { null },
                                    formatFileSize(file.size).ifBlank { null }
                                ).joinToString(" · "),
                                color = ObsidianColors.TextMuted,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        Icon(Icons.Rounded.PlayArrow, null, tint = ObsidianColors.Amber)
                    }
                }
            }
        }
    }

    if (item.subtitles.isNotEmpty()) {
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Subtitles, null, tint = ObsidianColors.Success, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("已自动关联云端外挂字幕 (${item.subtitles.size})", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item.subtitles.take(5).forEach { sub ->
                Text(
                    text = "• ${sub.name}",
                    color = ObsidianColors.TextSecondary,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/* ==================== Manual Poster / Metadata Rematch Dialog ==================== */

@Composable
private fun MetadataRematchDialog(
    item: MediaItem,
    metadataService: MetadataService,
    onDismiss: () -> Unit,
    onApplied: (MediaItem) -> Unit
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(item.title) }
    var yearText by remember { mutableStateOf(item.year?.toString().orEmpty()) }
    var kind by remember { mutableStateOf(item.kind.ifBlank { "movie" }) }
    var searching by remember { mutableStateOf(false) }
    var applyingId by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<MetaSearchResult>>(emptyList()) }

    fun doSearch() {
        val q = query.trim()
        if (q.isEmpty()) return
        searching = true
        scope.launch {
            results = runCatching { metadataService.search(q) }.getOrDefault(emptyList())
            searching = false
        }
    }

    LaunchedEffect(Unit) { doSearch() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = ObsidianColors.Surface,
            border = BorderStroke(1.dp, ObsidianColors.Border),
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 580.dp)
                .fillMaxWidth()
                .heightIn(max = 690.dp)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("编辑片名 / 手动识别", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "仅修改本机片库并永久锁定，绝不改动网盘原文件名（防和谐）",
                            color = ObsidianColors.TextMuted,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, "关闭", tint = ObsidianColors.TextSecondary)
                    }
                }
                Spacer(Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        label = { Text("本地片名 / 搜索词") },
                        placeholder = { Text("输入正确片名或英文原名…") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ObsidianColors.Amber,
                            unfocusedBorderColor = ObsidianColors.Border,
                            focusedTextColor = ObsidianColors.TextPrimary,
                            unfocusedTextColor = ObsidianColors.TextPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = yearText,
                        onValueChange = { if (it.length <= 4) yearText = it.filter { ch -> ch.isDigit() } },
                        singleLine = true,
                        label = { Text("年份") },
                        placeholder = { Text("可选") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ObsidianColors.Amber,
                            unfocusedBorderColor = ObsidianColors.Border,
                            focusedTextColor = ObsidianColors.TextPrimary,
                            unfocusedTextColor = ObsidianColors.TextPrimary
                        ),
                        modifier = Modifier.width(88.dp)
                    )
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilterChip(
                        selected = kind == "movie",
                        onClick = { kind = "movie" },
                        label = { Text("电影") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ObsidianColors.AmberDim,
                            selectedLabelColor = ObsidianColors.AmberBright,
                            containerColor = ObsidianColors.Card,
                            labelColor = ObsidianColors.TextSecondary
                        )
                    )
                    FilterChip(
                        selected = kind == "tv",
                        onClick = { kind = "tv" },
                        label = { Text("剧集") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ObsidianColors.AmberDim,
                            selectedLabelColor = ObsidianColors.AmberBright,
                            containerColor = ObsidianColors.Card,
                            labelColor = ObsidianColors.TextSecondary
                        )
                    )
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(
                        enabled = query.isNotBlank() && applyingId == null,
                        onClick = {
                            val newTitle = query.trim()
                            val newYear = yearText.toIntOrNull()?.takeIf { it in 1900..2099 }
                            val updated = item.copy(
                                title = newTitle,
                                year = newYear ?: item.year,
                                kind = kind,
                                category = if (kind == "tv") "tv" else "movie",
                                manualLocked = true,
                                updatedAt = System.currentTimeMillis()
                            )
                            onApplied(updated)
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, ObsidianColors.Amber.copy(alpha = 0.65f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("仅保存片名", color = ObsidianColors.AmberBright, style = MaterialTheme.typography.labelLarge)
                    }
                    Button(
                        onClick = { doSearch() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ObsidianColors.Amber,
                            contentColor = ObsidianColors.OnAmber
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Rounded.Search, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("搜海报", fontWeight = FontWeight.Bold)
                    }
                }

                if (item.manualLocked) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 4.dp)
                    ) {
                        Text(
                            text = "当前已锁定手动识别结果，重新同步不会被覆盖",
                            color = ObsidianColors.AmberBright,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                onApplied(item.copy(manualLocked = false, updatedAt = System.currentTimeMillis()))
                            },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, ObsidianColors.Border),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("解除锁定", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                when {
                    searching -> {
                        Box(modifier = Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = ObsidianColors.Amber)
                        }
                    }
                    results.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                            Text("未找到海报结果，可精简片名重试，或点击「仅保存片名」直接锁定", color = ObsidianColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    else -> {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            items(results, key = { "${it.source}_${it.id}_${it.title}" }) { r ->
                                val isApplying = applyingId == r.id
                                Surface(
                                    onClick = {
                                        if (applyingId != null) return@Surface
                                        applyingId = r.id
                                        scope.launch {
                                            val base = item.copy(kind = kind, manualLocked = true)
                                            val updated = metadataService.applySearchResult(base, r)
                                                .copy(kind = kind, manualLocked = true)
                                            onApplied(updated)
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = ObsidianColors.Card,
                                    border = BorderStroke(1.dp, ObsidianColors.BorderSubtle),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(10.dp)
                                    ) {
                                        AsyncImage(
                                            model = r.img,
                                            contentDescription = r.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .width(56.dp)
                                                .height(82.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(ObsidianColors.SurfaceElevated)
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(r.title, color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            val metaLine = listOfNotNull(
                                                r.year?.toString(),
                                                if (r.rating > 0.1) "★ ${String.format("%.1f", r.rating)}" else null,
                                                if (r.isTv) "剧集" else "电影",
                                                r.source.uppercase()
                                            ).joinToString(" · ")
                                            Text(metaLine, color = ObsidianColors.AmberBright, style = MaterialTheme.typography.labelMedium)
                                            if (r.genres.isNotEmpty() || r.actors.isNotEmpty()) {
                                                Text(
                                                    text = (r.genres.take(3) + r.actors.take(3)).joinToString(" / "),
                                                    color = ObsidianColors.TextMuted,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        if (isApplying) {
                                            CircularProgressIndicator(
                                                color = ObsidianColors.Amber,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(20.dp)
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
    }
}
