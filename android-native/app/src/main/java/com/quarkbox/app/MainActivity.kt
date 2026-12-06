package com.quarkbox.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Theaters
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.quarkbox.app.data.AppUpdateInfo
import com.quarkbox.app.data.ExternalPlayerLauncher
import com.quarkbox.app.data.MediaFile
import com.quarkbox.app.data.MediaItem
import com.quarkbox.app.data.Netdisk115Client
import com.quarkbox.app.data.QuarkClient
import com.quarkbox.app.data.UpdateDownloadProgress
import com.quarkbox.app.data.UpdateService
import com.quarkbox.app.player.PlayerActivity
import com.quarkbox.app.ui.screens.AppUpdateDialog
import com.quarkbox.app.ui.screens.CloudBrowserScreen
import com.quarkbox.app.ui.screens.ContinueWatchingScreen
import com.quarkbox.app.ui.screens.HomeLibraryScreen
import com.quarkbox.app.ui.screens.MediaDetailScreen
import com.quarkbox.app.ui.screens.QuarkLoginDialog
import com.quarkbox.app.ui.screens.SettingsScreen
import com.quarkbox.app.ui.theme.AdaptiveLayout
import com.quarkbox.app.ui.theme.ObsidianColors
import com.quarkbox.app.ui.theme.QuarkBoxTheme
import com.quarkbox.app.ui.theme.computeAdaptiveLayout
import com.quarkbox.app.ui.theme.isTelevisionDevice
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

private enum class AppTab(val label: String, val icon: ImageVector) {
    LIBRARY("片库", Icons.Rounded.Movie),
    HISTORY("续播", Icons.Rounded.History),
    CLOUD("网盘", Icons.Rounded.Cloud),
    SETTINGS("设置", Icons.Rounded.Settings)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            QuarkBoxTheme {
                QuarkBoxRootApp()
            }
        }
    }
}

@Composable
private fun QuarkBoxRootApp() {
    val app = QuarkBoxApp.instance
    val store = app.store
    val quark = app.quarkClient
    val net115 = app.netdisk115Client
    val metadata = app.metadataService
    val scanner = app.scanner
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val config by store.configFlow.collectAsState()
    val library by store.libraryFlow.collectAsState()
    val progressMap by store.progressFlow.collectAsState()
    val prefs by store.prefsFlow.collectAsState()
    val scanState by scanner.stateFlow.collectAsState()

    val quarkLoggedIn = config.cookies.contains("__puus=") || config.cookies.contains("__pus=")
    val net115LoggedIn = config.cookies115.contains("UID=") &&
        (config.cookies115.contains("CID=") || config.cookies115.contains("SEID=") || config.cookies115.contains("KID="))
    val loggedIn = quarkLoggedIn || net115LoggedIn

    var currentTab by rememberSaveable { mutableStateOf(AppTab.LIBRARY) }
    var selectedDetailId by rememberSaveable { mutableStateOf<String?>(null) }
    var showLoginDialog by remember { mutableStateOf(false) }
    var loginInitialProvider by remember { mutableStateOf("quark") }

    // GitHub Release Auto-Update state
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var updateDownloading by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf<UpdateDownloadProgress?>(null) }
    var updateError by remember { mutableStateOf("") }
    var updateNeedPerm by remember { mutableStateOf(false) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    fun triggerCheckUpdate() {
        if (checkingUpdate) return
        checkingUpdate = true
        scope.launch {
            try {
                val info = UpdateService.checkForUpdate()
                if (info.hasUpdate) {
                    updateError = ""
                    updateProgress = null
                    updateNeedPerm = false
                    downloadedApk = null
                    updateInfo = info
                } else {
                    snackbarHostState.showSnackbar("当前已是最新版本 (v${BuildConfig.VERSION_NAME})")
                }
            } catch (e: Exception) {
                snackbarHostState.showSnackbar("检查更新失败：${e.message ?: "请检查网络或代理"}")
            } finally {
                checkingUpdate = false
            }
        }
    }

    fun installApkIfPermitted(apk: File) {
        if (!UpdateService.canInstallPackages(context)) {
            updateNeedPerm = true
            UpdateService.openInstallPermissionSettings(context)
        } else {
            updateNeedPerm = false
            runCatching { UpdateService.launchApkInstaller(context, apk) }
                .onFailure { updateError = "无法调起系统安装器：${it.message}" }
        }
    }

    // Silently refresh account info on app launch if already logged in
    LaunchedEffect(quarkLoggedIn, net115LoggedIn) {
        if (quarkLoggedIn && config.user == null) {
            runCatching { quark.validateAndSave() }
        }
        if (net115LoggedIn && config.user115 == null) {
            runCatching { net115.validateAndSave() }
        }
    }

    // Show concise toast when scan finishes
    LaunchedEffect(scanState.phase, scanState.message) {
        if (scanState.phase == "done" && scanState.message.isNotBlank()) {
            snackbarHostState.showSnackbar(scanState.message)
        }
    }

    BackHandler(enabled = selectedDetailId != null || currentTab != AppTab.LIBRARY) {
        when {
            selectedDetailId != null -> selectedDetailId = null
            currentTab != AppTab.LIBRARY -> currentTab = AppTab.LIBRARY
        }
    }

    fun launchPlayback(itemId: String, fid: String) {
        context.startActivity(PlayerActivity.createIntent(context, itemId, fid))
    }

    fun launchExternalPlayback(item: MediaItem, file: MediaFile) {
        scope.launch {
            snackbarHostState.showSnackbar("正在解析原画直链并调起外部播放器…")
            try {
                val is115 = file.provider.equals("115", ignoreCase = true)
                val info = if (is115) {
                    val pc = file.pickCode.ifBlank { file.fid }
                    net115.getPlayStream(pc, prefer = "original")
                } else {
                    quark.getPlayStream(file.fid, prefer = "original")
                }
                val target = info.all.firstOrNull {
                    it.resolution.equals("original", true) || it.resolution.equals("raw", true) || it.format.equals("direct", true)
                } ?: info.selected
                val isDirect = target.resolution.equals("original", true) || target.resolution.equals("raw", true) || target.format.equals("direct", true)
                val ck = if (is115) target.cookie.ifBlank { net115.cookie } else quark.cookie
                val ua = if (is115) target.userAgent.ifBlank { Netdisk115Client.UA_115_BROWSER } else target.userAgent.ifBlank { QuarkClient.PC_CLIENT_UA }
                val ref = if (is115) target.referer.ifBlank { Netdisk115Client.REFERER_115 } else target.referer.ifBlank { "https://pan.quark.cn/" }
                val orig = if (is115) Netdisk115Client.ORIGIN_115 else "https://pan.quark.cn"
                val title = if (item.isTv && file.episode != null) "${item.title} · 第${file.episode}集" else item.title
                ExternalPlayerLauncher.launch(
                    context = context,
                    title = title,
                    remoteUrl = target.url,
                    cookie = ck,
                    userAgent = ua,
                    referer = ref,
                    origin = orig,
                    knownSize = if (target.size > 0L) target.size else file.size,
                    ext = file.ext.ifBlank { "mkv" },
                    isDirectRaw = isDirect
                ).onFailure { err ->
                    snackbarHostState.showSnackbar("调起外部播放器失败：${err.message ?: "请先安装 Kodi / Nova / MX / VLC"}")
                }
            } catch (e: Exception) {
                snackbarHostState.showSnackbar("获取片源失败：${e.message ?: "请稍后重试"}")
            }
        }
    }

    fun launchDirectPlayback(fid: String, title: String, provider: String = "quark", pickCode: String = "") {
        context.startActivity(PlayerActivity.createDirectIntent(context, fid, title, provider, pickCode))
    }

    val isTvMode = remember(prefs.tvModeOverride) { isTelevisionDevice(context) || prefs.tvModeOverride }

    QuarkBoxTheme(isTv = isTvMode) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianColors.Bg)
    ) {
        val adaptive = computeAdaptiveLayout(maxWidth, maxHeight, isTv = isTvMode)
        val detailItem = remember(selectedDetailId, library) {
            selectedDetailId?.let { id -> library.firstOrNull { it.id == id } }
        }

        Scaffold(
            containerColor = ObsidianColors.Bg,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                // Phone Compact mode -> sleek bottom NavigationBar (hidden on Detail page)
                if (!adaptive.useNavigationRail && detailItem == null) {
                    Column {
                        HorizontalDivider(color = ObsidianColors.BorderSubtle)
                        NavigationBar(
                            containerColor = ObsidianColors.Surface,
                            tonalElevation = 0.dp
                        ) {
                            AppTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    label = { Text(tab.label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = ObsidianColors.OnAmber,
                                        selectedTextColor = ObsidianColors.AmberBright,
                                        indicatorColor = ObsidianColors.Amber,
                                        unselectedIconColor = ObsidianColors.TextSecondary,
                                        unselectedTextColor = ObsidianColors.TextMuted
                                    )
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
                    .statusBarsPadding()
            ) {
                // Tablet / Foldable / Landscape -> persistent Obsidian NavigationRail or Cinema Sidebar
                if (adaptive.useNavigationRail) {
                    TabletNavigationChrome(
                        adaptive = adaptive,
                        currentTab = currentTab,
                        onSelectTab = {
                            selectedDetailId = null
                            currentTab = it
                        }
                    )
                    VerticalDivider(color = ObsidianColors.BorderSubtle)
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    AnimatedContent(
                        targetState = detailItem?.id to currentTab,
                        transitionSpec = {
                            val enteringDetail = initialState.first == null && targetState.first != null
                            val leavingDetail = initialState.first != null && targetState.first == null
                            when {
                                enteringDetail -> {
                                    (fadeIn(tween(280, easing = FastOutSlowInEasing)) +
                                        scaleIn(initialScale = 0.94f, animationSpec = tween(300, easing = FastOutSlowInEasing)) +
                                        slideInVertically(tween(300, easing = FastOutSlowInEasing)) { it / 16 }) togetherWith
                                        (fadeOut(tween(180)) +
                                            scaleOut(targetScale = 0.98f, animationSpec = tween(200)))
                                }
                                leavingDetail -> {
                                    (fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                                        scaleIn(initialScale = 0.97f, animationSpec = tween(260, easing = FastOutSlowInEasing))) togetherWith
                                        (fadeOut(tween(190)) +
                                            scaleOut(targetScale = 0.95f, animationSpec = tween(210)) +
                                            slideOutVertically(tween(210)) { it / 18 })
                                }
                                else -> {
                                    val dir = if (targetState.second.ordinal >= initialState.second.ordinal) 1 else -1
                                    (fadeIn(tween(230, easing = FastOutSlowInEasing)) +
                                        slideInHorizontally(tween(250, easing = FastOutSlowInEasing)) { dir * it / 18 }) togetherWith
                                        (fadeOut(tween(150)) +
                                            slideOutHorizontally(tween(180)) { -dir * it / 24 })
                                }
                            }
                        },
                        label = "rootNav"
                    ) { (detailId, tab) ->
                        val activeDetail = detailId?.let { id -> library.firstOrNull { it.id == id } }
                        if (activeDetail != null) {
                            MediaDetailScreen(
                                item = activeDetail,
                                progress = progressMap[activeDetail.id],
                                store = store,
                                metadataService = metadata,
                                adaptive = adaptive,
                                onBack = { selectedDetailId = null },
                                onPlay = { it, file -> launchPlayback(it.id, file.fid) },
                                onPlayExternal = { it, file -> launchExternalPlayback(it, file) },
                                onItemUpdated = { updated -> store.updateMediaItem(updated) }
                            )
                        } else {
                            when (tab) {
                                AppTab.LIBRARY -> HomeLibraryScreen(
                                    library = library,
                                    progressMap = progressMap,
                                    config = config,
                                    scanState = scanState,
                                    store = store,
                                    adaptive = adaptive,
                                    loggedIn = loggedIn,
                                    onLoginClick = { showLoginDialog = true },
                                    onChooseFolders = { currentTab = AppTab.CLOUD },
                                    onSyncNow = { scanner.startScan() },
                                    onCancelScan = { scanner.cancel() },
                                    onOpenDetail = { selectedDetailId = it.id },
                                    onPlayItem = { it, fid ->
                                        launchPlayback(it.id, fid ?: it.defaultFid)
                                    }
                                )

                                AppTab.HISTORY -> ContinueWatchingScreen(
                                    library = library,
                                    progressMap = progressMap,
                                    store = store,
                                    adaptive = adaptive,
                                    onPlayItem = { it, fid -> launchPlayback(it.id, fid) },
                                    onOpenDetail = { selectedDetailId = it.id },
                                    onRemoveProgress = { store.removeProgress(it) }
                                )

                                AppTab.CLOUD -> CloudBrowserScreen(
                                    quarkClient = quark,
                                    netdisk115Client = net115,
                                    config = config,
                                    quarkLoggedIn = quarkLoggedIn,
                                    net115LoggedIn = net115LoggedIn,
                                    adaptive = adaptive,
                                    onLoginClick = { prov ->
                                        loginInitialProvider = prov
                                        showLoginDialog = true
                                    },
                                    onSaveRootsAndScan = { roots ->
                                        store.updateConfig { it.copy(scanRoots = roots) }
                                        currentTab = AppTab.LIBRARY
                                        scanner.startScan(roots)
                                    },
                                    onDirectPlayFile = { entry ->
                                        launchDirectPlayback(entry.fid, entry.name, entry.provider, entry.pickCode)
                                    }
                                )

                                AppTab.SETTINGS -> SettingsScreen(
                                    config = config,
                                    prefs = prefs,
                                    libraryCount = library.size,
                                    quarkLoggedIn = quarkLoggedIn,
                                    net115LoggedIn = net115LoggedIn,
                                    adaptive = adaptive,
                                    onLoginClick = { prov ->
                                        loginInitialProvider = prov
                                        showLoginDialog = true
                                    },
                                    onLogoutQuarkClick = {
                                        quark.clearAuth()
                                        scope.launch { snackbarHostState.showSnackbar("已退出夸克账号") }
                                    },
                                    onLogout115Click = {
                                        net115.clearAuth()
                                        scope.launch { snackbarHostState.showSnackbar("已断开 115 网盘") }
                                    },
                                    onUpdateAutoMatch = { enabled ->
                                        store.updateConfig { it.copy(autoMatch = enabled) }
                                    },
                                    onUpdateSmartIntentFilter = { enabled ->
                                        store.updateConfig { it.copy(smartIntentFilter = enabled) }
                                    },
                                    onUpdatePreferOriginalStream = { enabled ->
                                        store.updateConfig { it.copy(preferOriginalStream = enabled) }
                                    },
                                    onUpdatePrefs = { transform -> store.updatePrefs(transform) },
                                    onSyncNow = {
                                        currentTab = AppTab.LIBRARY
                                        scanner.startScan()
                                    },
                                    onDeepReorganize = {
                                        currentTab = AppTab.LIBRARY
                                        scanner.startScan(forceRevalidateMeta = true)
                                    },
                                    onEnrichPosters = {
                                        currentTab = AppTab.LIBRARY
                                        scanner.enrichMissingPosters()
                                    },
                                    onClearCovers = {
                                        val n = store.clearCoverCache()
                                        scope.launch { snackbarHostState.showSnackbar("已清理 $n 张本地海报缓存") }
                                    },
                                    onClearLibrary = {
                                        store.clearLibrary()
                                        scope.launch { snackbarHostState.showSnackbar("已清空本地片库") }
                                    },
                                    checkingUpdate = checkingUpdate,
                                    onCheckUpdate = { triggerCheckUpdate() }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showLoginDialog) {
            QuarkLoginDialog(
                quarkClient = quark,
                netdisk115Client = net115,
                initialProvider = loginInitialProvider,
                adaptive = adaptive,
                onDismiss = { showLoginDialog = false },
                onLoginSuccess = { prov ->
                    showLoginDialog = false
                    val name = if (prov == "115") "115 网盘" else "夸克网盘"
                    scope.launch {
                        snackbarHostState.showSnackbar("${name}已连接！可前往「网盘」勾选影视文件夹或直接同步")
                    }
                }
            )
        }

        val activeUpdate = updateInfo
        if (activeUpdate != null) {
            AppUpdateDialog(
                info = activeUpdate,
                downloading = updateDownloading,
                progress = updateProgress,
                errorMsg = updateError,
                needInstallPermission = updateNeedPerm,
                downloadedReady = downloadedApk != null,
                onStartDownload = {
                    if (updateDownloading) return@AppUpdateDialog
                    updateDownloading = true
                    updateError = ""
                    updateNeedPerm = false
                    downloadJob = scope.launch {
                        try {
                            val apk = UpdateService.downloadAndVerifyApk(context, activeUpdate) { prog ->
                                updateProgress = prog
                            }
                            downloadedApk = apk
                            updateDownloading = false
                            installApkIfPermitted(apk)
                        } catch (e: Exception) {
                            updateDownloading = false
                            updateError = e.message ?: "下载失败"
                        }
                    }
                },
                onInstallDownloaded = {
                    downloadedApk?.let { installApkIfPermitted(it) }
                },
                onOpenPermissionSettings = {
                    UpdateService.openInstallPermissionSettings(context)
                },
                onOpenReleasePage = {
                    UpdateService.openReleasePage(context, activeUpdate.htmlUrl)
                },
                onDismiss = {
                    downloadJob?.cancel()
                    downloadJob = null
                    updateDownloading = false
                    updateInfo = null
                }
            )
        }
    }
    }
}

@Composable
private fun TabletNavigationChrome(
    adaptive: AdaptiveLayout,
    currentTab: AppTab,
    onSelectTab: (AppTab) -> Unit
) {
    if (adaptive.useWideSidebar) {
        // Large Tablet (>=1060dp) sleek cinema sidebar
        Column(
            modifier = Modifier
                .width(204.dp)
                .fillMaxHeight()
                .background(ObsidianColors.Surface)
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 18.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianColors.Amber),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Theaters, null, tint = ObsidianColors.OnAmber, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("QuarkBox", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    Text(
                        if (adaptive.isTv) "TV 大屏影院" else "私人影院",
                        color = if (adaptive.isTv) ObsidianColors.AmberBright else ObsidianColors.TextMuted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            AppTab.entries.forEach { tab ->
                val selected = currentTab == tab
                val tabInteraction = remember { MutableInteractionSource() }
                val tabFocused by tabInteraction.collectIsFocusedAsState()
                val tabHovered by tabInteraction.collectIsHoveredAsState()
                val tabHighlight = tabFocused || tabHovered
                val bgColor by animateColorAsState(
                    targetValue = when {
                        tabFocused -> ObsidianColors.Amber.copy(alpha = 0.28f)
                        selected -> ObsidianColors.AmberDim
                        tabHovered -> ObsidianColors.CardHover
                        else -> Color.Transparent
                    },
                    animationSpec = tween(180),
                    label = "tabBg"
                )
                val borderColor by animateColorAsState(
                    targetValue = when {
                        tabFocused -> ObsidianColors.AmberBright
                        selected -> ObsidianColors.Amber.copy(alpha = 0.45f)
                        else -> Color.Transparent
                    },
                    animationSpec = tween(180),
                    label = "tabBorder"
                )
                val iconTint by animateColorAsState(
                    targetValue = if (selected || tabHighlight) ObsidianColors.AmberBright else ObsidianColors.TextSecondary,
                    animationSpec = tween(180),
                    label = "tabIcon"
                )
                val textTint by animateColorAsState(
                    targetValue = if (selected || tabHighlight) ObsidianColors.AmberBright else ObsidianColors.TextPrimary,
                    animationSpec = tween(180),
                    label = "tabText"
                )
                Surface(
                    onClick = { onSelectTab(tab) },
                    interactionSource = tabInteraction,
                    shape = RoundedCornerShape(12.dp),
                    color = bgColor,
                    border = if (selected || tabFocused) BorderStroke(if (tabFocused) 2.dp else 1.dp, borderColor) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .graphicsLayer {
                            val sc = if (tabFocused) 1.04f else 1f
                            scaleX = sc
                            scaleY = sc
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = iconTint,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = tab.label,
                            color = textTint,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }
            }
        }
    } else {
        // Medium Tablet / Foldable / Landscape Phone compact NavigationRail
        NavigationRail(
            containerColor = ObsidianColors.Surface,
            modifier = Modifier.navigationBarsPadding(),
            header = {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 10.dp)
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianColors.Amber),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Theaters, null, tint = ObsidianColors.OnAmber, modifier = Modifier.size(20.dp))
                }
            }
        ) {
            Spacer(Modifier.height(6.dp))
            AppTab.entries.forEach { tab ->
                val selected = currentTab == tab
                NavigationRailItem(
                    selected = selected,
                    onClick = { onSelectTab(tab) },
                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                    label = { Text(tab.label) },
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = ObsidianColors.OnAmber,
                        selectedTextColor = ObsidianColors.AmberBright,
                        indicatorColor = ObsidianColors.Amber,
                        unselectedIconColor = ObsidianColors.TextSecondary,
                        unselectedTextColor = ObsidianColors.TextMuted
                    )
                )
            }
        }
    }
}
