package com.quarkbox.app.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Hd
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem as Media3Item
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.quarkbox.app.QuarkBoxApp
import com.quarkbox.app.data.ExternalPlayerLauncher
import com.quarkbox.app.data.LocalStreamProxy
import com.quarkbox.app.data.MediaFile
import com.quarkbox.app.data.MediaItem
import com.quarkbox.app.data.Netdisk115Client
import com.quarkbox.app.data.PlayStreamInfo
import com.quarkbox.app.data.QuarkClient
import com.quarkbox.app.data.SubtitleCue
import com.quarkbox.app.data.SubtitleDecoder
import com.quarkbox.app.data.SubtitleTrack
import com.quarkbox.app.data.VideoVariant
import com.quarkbox.app.data.WatchProgress
import com.quarkbox.app.data.formatDurationMs
import com.quarkbox.app.data.formatFileSize
import com.quarkbox.app.ui.theme.ObsidianColors
import com.quarkbox.app.ui.theme.QuarkBoxTheme
import com.quarkbox.app.ui.theme.isTelevisionDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class DrawerType { NONE, QUALITY, SUBTITLE, AUDIO, SPEED, SETTINGS, EPISODES }

private enum class AspectScaleMode(val label: String, val resizeMode: Int) {
    FIT("自适应", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    ZOOM("铺满", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    FILL("拉伸", AspectRatioFrameLayout.RESIZE_MODE_FILL)
}

private data class EmbeddedTrackOption(
    val id: String,
    val label: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val group: Tracks.Group
)

private enum class GestureOverlayKind { NONE, SEEK, BRIGHTNESS, VOLUME, SPEED_2X, DOUBLE_TAP_LEFT, DOUBLE_TAP_RIGHT }

class PlayerActivity : ComponentActivity() {

    private val isInPipState = mutableStateOf(false)
    private var activePlayerRef: ExoPlayer? = null
    private var saveProgressCallback: (() -> Unit)? = null
    private var tvKeyHandler: ((KeyEvent) -> Boolean)? = null

    companion object {
        private const val EXTRA_ITEM_ID = "item_id"
        private const val EXTRA_FID = "fid"
        private const val EXTRA_DIRECT_TITLE = "direct_title"
        private const val EXTRA_PROVIDER = "provider"
        private const val EXTRA_PICK_CODE = "pick_code"

        fun createIntent(context: Context, itemId: String, fid: String): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_ITEM_ID, itemId)
                putExtra(EXTRA_FID, fid)
            }

        fun createDirectIntent(
            context: Context,
            fid: String,
            title: String,
            provider: String = "quark",
            pickCode: String = ""
        ): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_FID, fid)
                putExtra(EXTRA_DIRECT_TITLE, title)
                putExtra(EXTRA_PROVIDER, provider)
                putExtra(EXTRA_PICK_CODE, pickCode)
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersiveSystemBars()

        val app = QuarkBoxApp.instance
        val isTv = isTelevisionDevice(this) || app.store.prefs.tvModeOverride
        val isTablet = resources.configuration.smallestScreenWidthDp >= 600
        if (!isTv && !isTablet && app.store.prefs.autoLandscapeOnPhone) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else if (isTv) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        }

        val itemId = intent.getStringExtra(EXTRA_ITEM_ID).orEmpty()
        val initialFid = intent.getStringExtra(EXTRA_FID).orEmpty()
        val directTitle = intent.getStringExtra(EXTRA_DIRECT_TITLE).orEmpty()
        val directProvider = intent.getStringExtra(EXTRA_PROVIDER).orEmpty().ifBlank { "quark" }
        val directPickCode = intent.getStringExtra(EXTRA_PICK_CODE).orEmpty()

        val mediaItem = if (itemId.isNotBlank()) app.store.findMediaItem(itemId) else null

        setContent {
            QuarkBoxTheme(isTv = isTv) {
                CinemaPlayerRoot(
                    activity = this,
                    mediaItem = mediaItem,
                    initialFid = initialFid,
                    directTitle = directTitle,
                    directProvider = directProvider,
                    directPickCode = directPickCode,
                    isInPip = isInPipState.value,
                    onBindPlayer = { player, saver ->
                        activePlayerRef = player
                        saveProgressCallback = saver
                    },
                    onBindKeyHandler = { handler -> tvKeyHandler = handler },
                    onEnterPip = { enterPipIfSupported() },
                    onToggleOrientation = { toggleScreenOrientation() },
                    onExit = { finish() }
                )
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (tvKeyHandler?.invoke(event) == true) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveSystemBars()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (activePlayerRef?.isPlaying == true) {
            enterPipIfSupported()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipState.value = isInPictureInPictureMode
        if (!isInPictureInPictureMode) {
            applyImmersiveSystemBars()
        }
    }

    override fun onPause() {
        super.onPause()
        saveProgressCallback?.invoke()
        if (!isInPipState.value) {
            activePlayerRef?.pause()
        }
    }

    override fun onStop() {
        super.onStop()
        saveProgressCallback?.invoke()
    }

    private fun applyImmersiveSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun enterPipIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            }
        }
    }

    private fun toggleScreenOrientation() {
        val currentlyLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (currentlyLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun CinemaPlayerRoot(
    activity: PlayerActivity,
    mediaItem: MediaItem?,
    initialFid: String,
    directTitle: String,
    directProvider: String,
    directPickCode: String,
    isInPip: Boolean,
    onBindPlayer: (ExoPlayer, () -> Unit) -> Unit,
    onBindKeyHandler: ((KeyEvent) -> Boolean) -> Unit,
    onEnterPip: () -> Unit,
    onToggleOrientation: () -> Unit,
    onExit: () -> Unit
) {
    val app = QuarkBoxApp.instance
    val store = app.store
    val quark = app.quarkClient
    val net115 = app.netdisk115Client
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val isTablet = config.smallestScreenWidthDp >= 600

    val files = remember(mediaItem, initialFid) {
        if (mediaItem == null) emptyList()
        else if (!mediaItem.isTv || !mediaItem.hasMultipleProviders) mediaItem.files
        else {
            val initFile = mediaItem.files.firstOrNull { it.fid == initialFid }
            val prefProv = initFile?.provider?.ifBlank { "quark" }?.lowercase() ?: ""
            val bestOrdered = mediaItem.displayFiles("all")
            if (prefProv.isBlank()) bestOrdered
            else bestOrdered.map { ep ->
                if (ep.episode != null) {
                    mediaItem.files.firstOrNull {
                        it.provider.ifBlank { "quark" }.equals(prefProv, ignoreCase = true) &&
                            (it.season ?: 1) == (ep.season ?: 1) &&
                            it.episode == ep.episode
                    } ?: ep
                } else ep
            }
        }
    }
    var currentFileIndex by remember {
        mutableIntStateOf(
            files.indexOfFirst { it.fid == initialFid }.takeIf { it >= 0 } ?: 0
        )
    }
    val currentFile: MediaFile? = files.getOrNull(currentFileIndex)
    val currentFid = currentFile?.fid ?: initialFid
    val currentProvider = (currentFile?.provider?.ifBlank { mediaItem?.provider.orEmpty() } ?: mediaItem?.provider.orEmpty())
        .ifBlank { directProvider }.ifBlank { "quark" }
    val currentPickCode = (currentFile?.pickCode ?: "").ifBlank { directPickCode }
    val is115 = currentProvider.equals("115", ignoreCase = true)
    val displayTitle = remember(mediaItem, currentFile, currentFileIndex, directTitle, is115) {
        when {
            mediaItem == null -> directTitle.ifBlank { if (is115) "115 视频" else "夸克视频" }
            mediaItem.isTv && currentFile != null -> "${mediaItem.title} · ${currentFile.displayEpisodeLabel(currentFileIndex)}"
            else -> mediaItem.title
        }
    }

    // Stream & Playback state
    var streamInfo by remember { mutableStateOf<PlayStreamInfo?>(null) }
    var activeVariant by remember { mutableStateOf<VideoVariant?>(null) }
    var loadingStream by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf("") }

    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubTargetMs by remember { mutableLongStateOf(0L) }

    // Controls & UX state
    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var activeDrawer by remember { mutableStateOf(DrawerType.NONE) }
    var aspectMode by remember { mutableStateOf(AspectScaleMode.FIT) }
    var playbackSpeed by remember { mutableFloatStateOf(store.prefs.defaultSpeed) }
    var hudAutoHideTrigger by remember { mutableIntStateOf(0) }
    var showStatsOverlay by remember { mutableStateOf(false) }
    var statsSummary by remember { mutableStateOf("正在读取媒体流参数…") }
    var screenBrightness by remember { mutableFloatStateOf(activity.window.attributes.screenBrightness) }
    var dimOverlayAlpha by remember { mutableFloatStateOf(0f) }
    var autoPlayNext by remember { mutableStateOf(store.prefs.autoPlayNext) }

    // Resume prompt & Next episode countdown
    var resumeBannerText by remember { mutableStateOf("") }
    var nextEpCountdown by remember { mutableIntStateOf(-1) }
    var retryToken by remember { mutableIntStateOf(0) }
    var loadGeneration by remember { mutableIntStateOf(0) }
    val triedFallbackUrls = remember { HashSet<String>() }
    var refreshedOnError by remember { mutableStateOf(false) }

    // Subtitles state (External Cloud + Local SAF + Embedded MKV/MP4 Text & PGS/VobSub Bitmap)
    var externalCues by remember { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var embeddedCaptionText by remember { mutableStateOf("") }
    var embeddedCaptionBitmaps by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var activeSubId by remember { mutableStateOf("auto") } // "auto" | "off" | "cloud:<fid>" | "local:<name>" | "emb_<g>_<t>"
    var preferredEmbeddedSubLabel by remember { mutableStateOf("") }
    var preferredAudioLabel by remember { mutableStateOf("") }
    var localSubTracks by remember { mutableStateOf<List<Pair<String, List<SubtitleCue>>>>(emptyList()) }
    var subOffsetMs by remember { mutableLongStateOf(0L) }
    var subSizeSp by remember { mutableFloatStateOf(store.prefs.subtitleSizeSp) }
    var subStatusToast by remember { mutableStateOf("") }

    // Embedded tracks discovered by ExoPlayer
    var embeddedAudioTracks by remember { mutableStateOf<List<EmbeddedTrackOption>>(emptyList()) }
    var embeddedSubTracks by remember { mutableStateOf<List<EmbeddedTrackOption>>(emptyList()) }
    var activeAudioId by remember { mutableStateOf("") }

    // Gesture feedback HUD
    var gestureKind by remember { mutableStateOf(GestureOverlayKind.NONE) }
    var gestureText by remember { mutableStateOf("") }
    var gesturePercent by remember { mutableFloatStateOf(0f) }

    // Dynamic HTTP header holder so ExoPlayer seamlessly injects exact Quark or 115Browser headers per stream
    val activeStreamHeaders = remember { AtomicReference<Map<String, String>>(quark.playerHeaders()) }

    fun applyHeadersForVariant(variant: VideoVariant?, provider: String) {
        if (provider.equals("115", ignoreCase = true)) {
            activeStreamHeaders.set(net115.playerHeaders(variant))
        } else {
            activeStreamHeaders.set(quark.playerHeaders(variant))
        }
    }

    fun resolvePlayableUrl(variant: VideoVariant, provider: String, file: MediaFile?): String {
        val isDirect = variant.resolution.equals("original", true) ||
            variant.resolution.equals("raw", true) ||
            variant.format.equals("direct", true)
        if (!isDirect) return variant.url
        val is115Prov = provider.equals("115", ignoreCase = true)
        val ck = if (is115Prov) variant.cookie.ifBlank { net115.cookie } else quark.cookie
        val ua = if (is115Prov) variant.userAgent.ifBlank { Netdisk115Client.UA_115_BROWSER } else variant.userAgent.ifBlank { QuarkClient.PC_CLIENT_UA }
        val ref = if (is115Prov) variant.referer.ifBlank { Netdisk115Client.REFERER_115 } else variant.referer.ifBlank { "https://pan.quark.cn/" }
        val orig = if (is115Prov) Netdisk115Client.ORIGIN_115 else "https://pan.quark.cn"
        val sz = if (variant.size > 0L) variant.size else (file?.size ?: 0L)
        val ext = file?.ext?.ifBlank { "mkv" } ?: "mkv"
        return runCatching {
            LocalStreamProxy.registerStream(
                remoteUrl = variant.url,
                cookie = ck,
                userAgent = ua,
                referer = ref,
                origin = orig,
                knownSize = sz,
                ext = ext
            )
        }.getOrDefault(variant.url)
    }

    suspend fun fetchStreamForCurrent(prefer: String, forceRefresh: Boolean): PlayStreamInfo {
        return if (is115) {
            net115.getPlayStream(currentPickCode.ifBlank { currentFid }, prefer, forceRefresh)
        } else {
            quark.getPlayStream(currentFid, prefer, forceRefresh)
        }
    }

    suspend fun downloadCloudSubtitle(sub: SubtitleTrack) =
        if (sub.provider.equals("115", ignoreCase = true)) net115.downloadSubtitleToLocal(sub)
        else quark.downloadSubtitleToLocal(sub)

    // Build ExoPlayer with dynamic multi-cloud OkHttpDataSource + Chinese/undetermined embedded subtitle priority
    val exoPlayer = remember {
        val playerOkHttp = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .addInterceptor { chain ->
                val b = chain.request().newBuilder()
                for ((k, v) in activeStreamHeaders.get()) {
                    if (v.isNotBlank()) b.header(k, v)
                }
                chain.proceed(b.build())
            }
            .build()
        val dataSourceFactory = OkHttpDataSource.Factory(playerOkHttp)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(activity)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setPreferredTextLanguages("zh", "chi", "zho", "zh-CN", "zh-Hans", "zh-Hant", "cmn", "en")
                    .setSelectUndeterminedTextLanguage(true)
                    .build()
            }
    }

    fun persistProgressNow() {
        val item = mediaItem ?: return
        val dur = exoPlayer.duration.takeIf { it > 0L } ?: durationMs
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        if (pos < 3000L && dur <= 0L) return
        val epLabel = if (item.isTv && currentFile != null) currentFile.displayEpisodeLabel(currentFileIndex) else ""
        store.saveProgress(
            WatchProgress(
                itemId = item.id,
                fid = currentFid,
                positionMs = pos,
                durationMs = dur,
                updatedAt = System.currentTimeMillis(),
                episodeLabel = epLabel
            )
        )
    }

    DisposableEffect(exoPlayer) {
        onBindPlayer(exoPlayer) { persistProgressNow() }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    durationMs = exoPlayer.duration.coerceAtLeast(0L)
                }
                if (state == Player.STATE_ENDED) {
                    persistProgressNow()
                    if (mediaItem?.isTv == true && store.prefs.autoPlayNext && currentFileIndex + 1 < files.size) {
                        nextEpCountdown = 5
                    } else {
                        controlsVisible = true
                    }
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                val audios = ArrayList<EmbeddedTrackOption>()
                val subs = ArrayList<EmbeddedTrackOption>()
                var selectedSubOpt: EmbeddedTrackOption? = null
                tracks.groups.forEachIndexed { gIdx, group ->
                    when (group.type) {
                        C.TRACK_TYPE_AUDIO -> {
                            for (tIdx in 0 until group.length) {
                                val fmt = group.getTrackFormat(tIdx)
                                val lang = fmt.language?.uppercase().orEmpty()
                                val lbl = listOfNotNull(
                                    fmt.label?.takeIf { it.isNotBlank() },
                                    lang.takeIf { it.isNotBlank() },
                                    if (fmt.channelCount >= 6) "5.1" else if (fmt.channelCount == 2) "立体声" else null
                                ).joinToString(" · ").ifBlank { "音轨 ${audios.size + 1}" }
                                val id = "a_${gIdx}_$tIdx"
                                audios.add(EmbeddedTrackOption(id, lbl, gIdx, tIdx, group))
                                if (group.isTrackSelected(tIdx)) activeAudioId = id
                            }
                        }
                        C.TRACK_TYPE_TEXT -> {
                            for (tIdx in 0 until group.length) {
                                val fmt = group.getTrackFormat(tIdx)
                                val lbl = listOfNotNull(
                                    fmt.label?.takeIf { it.isNotBlank() },
                                    fmt.language?.uppercase()?.takeIf { it.isNotBlank() }
                                ).joinToString(" · ").ifBlank { "内封字幕 ${subs.size + 1}" }
                                val opt = EmbeddedTrackOption("emb_${gIdx}_$tIdx", lbl, gIdx, tIdx, group)
                                subs.add(opt)
                                if (group.isTrackSelected(tIdx)) selectedSubOpt = opt
                            }
                        }
                    }
                }
                embeddedAudioTracks = audios
                embeddedSubTracks = subs

                // Restore manually preferred audio track after resolution switch if present
                if (preferredAudioLabel.isNotBlank()) {
                    val matchedAudio = audios.firstOrNull { it.label == preferredAudioLabel }
                    if (matchedAudio != null && matchedAudio.id != activeAudioId) {
                        activeAudioId = matchedAudio.id
                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                            .buildUpon()
                            .setOverrideForType(TrackSelectionOverride(matchedAudio.group.mediaTrackGroup, matchedAudio.trackIndex))
                            .build()
                    }
                }

                // Keep subtitle state consistent across initial load & resolution switches
                when {
                    activeSubId == "off" || externalCues.isNotEmpty() -> {
                        if (!exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                .buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                .build()
                        }
                        embeddedCaptionText = ""
                        embeddedCaptionBitmaps = emptyList()
                    }
                    activeSubId == "auto" && subs.isNotEmpty() -> {
                        val pick = if (preferredEmbeddedSubLabel.isNotBlank()) {
                            subs.firstOrNull { it.label == preferredEmbeddedSubLabel }
                        } else null
                        val zhMatch = subs.firstOrNull {
                            Regex("""(zh|chi|chs|cht|zho|cmn|中文|简|繁|国语|双语)""", RegexOption.IGNORE_CASE).containsMatchIn(it.label)
                        }
                        val chosen = pick ?: zhMatch ?: selectedSubOpt ?: subs.first()
                        activeSubId = chosen.id
                        preferredEmbeddedSubLabel = chosen.label
                        if (selectedSubOpt?.id != chosen.id) {
                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                .buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .setSelectUndeterminedTextLanguage(true)
                                .setOverrideForType(TrackSelectionOverride(chosen.group.mediaTrackGroup, chosen.trackIndex))
                                .build()
                        }
                    }
                }
            }

            override fun onCues(cueGroup: CueGroup) {
                if (activeSubId != "off" && externalCues.isEmpty() && (activeSubId.startsWith("emb_") || activeSubId == "auto")) {
                    embeddedCaptionText = cueGroup.cues
                        .mapNotNull { it.text?.toString()?.trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString("\n") { SubtitleDecoder.repairLatin1Mojibake(it) }
                    embeddedCaptionBitmaps = cueGroup.cues.mapNotNull { it.bitmap }
                } else {
                    embeddedCaptionText = ""
                    embeddedCaptionBitmaps = emptyList()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val curr = activeVariant
                if (curr != null) triedFallbackUrls.add(curr.url)
                val all = streamInfo?.all.orEmpty()
                val nextAlt = all.firstOrNull { it.url !in triedFallbackUrls }
                if (nextAlt != null) {
                    val resumeAt = exoPlayer.currentPosition.coerceAtLeast(0L)
                    activeVariant = nextAlt
                    embeddedCaptionText = ""
                    embeddedCaptionBitmaps = emptyList()
                    applyHeadersForVariant(nextAlt, currentProvider)
                    exoPlayer.setMediaItem(Media3Item.fromUri(nextAlt.url))
                    exoPlayer.prepare()
                    if (resumeAt > 1000L) exoPlayer.seekTo(resumeAt)
                    exoPlayer.playWhenReady = true
                    subStatusToast = "当前流异常，已自动切换至 ${nextAlt.label}"
                } else if (!refreshedOnError && currentFid.isNotBlank()) {
                    // Stream URLs may have expired — silently refresh once before failing
                    refreshedOnError = true
                    val resumeAt = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val targetPref = activeVariant?.resolution ?: store.prefs.preferredResolution
                    val gen = ++loadGeneration
                    scope.launch {
                        runCatching {
                            val fresh = fetchStreamForCurrent(targetPref, forceRefresh = true)
                            if (gen != loadGeneration) return@launch
                            streamInfo = fresh
                            activeVariant = fresh.selected
                            triedFallbackUrls.clear()
                            embeddedCaptionText = ""
                            embeddedCaptionBitmaps = emptyList()
                            applyHeadersForVariant(fresh.selected, currentProvider)
                            exoPlayer.setMediaItem(Media3Item.fromUri(fresh.selected.url))
                            exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
                            exoPlayer.prepare()
                            if (resumeAt > 1000L) exoPlayer.seekTo(resumeAt)
                            exoPlayer.playWhenReady = true
                            subStatusToast = "播放链接已自动刷新"
                        }.onFailure {
                            if (gen != loadGeneration) return@launch
                            errorMsg = "播放出错：${error.errorCodeName}（${it.message ?: "请切换清晰度或重试"}）"
                            controlsVisible = true
                        }
                    }
                } else {
                    errorMsg = "播放出错：${error.errorCodeName}（${error.localizedMessage ?: "请切换清晰度或重试"}）"
                    controlsVisible = true
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            persistProgressNow()
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Local subtitle SAF picker (Zero permissions, Zero root!)
    val localSubLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val bytes = activity.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching
                val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "本地字幕.srt" } ?: "本地字幕.srt"
                val decoded = SubtitleDecoder.decodeBytes(bytes)
                val cues = SubtitleDecoder.parseCues(decoded, name.substringAfterLast('.', "srt"))
                if (cues.isNotEmpty()) {
                    localSubTracks = localSubTracks + (name to cues)
                    externalCues = cues
                    embeddedCaptionText = ""
                    embeddedCaptionBitmaps = emptyList()
                    activeSubId = "local:$name"
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build()
                    subStatusToast = "已加载本地字幕：$name（${cues.size} 条）"
                } else {
                    subStatusToast = "字幕文件未解析到有效时间轴"
                }
            }.onFailure {
                subStatusToast = "读取本地字幕失败：${it.message}"
            }
        }
    }

    fun openCurrentInExternalPlayer() {
        val v = activeVariant ?: return
        val is115Prov = currentProvider.equals("115", ignoreCase = true)
        val isDirect = v.resolution.equals("original", true) || v.resolution.equals("raw", true) || v.format.equals("direct", true)
        val ck = if (is115Prov) v.cookie.ifBlank { net115.cookie } else quark.cookie
        val ua = if (is115Prov) v.userAgent.ifBlank { Netdisk115Client.UA_115_BROWSER } else v.userAgent.ifBlank { QuarkClient.PC_CLIENT_UA }
        val ref = if (is115Prov) v.referer.ifBlank { Netdisk115Client.REFERER_115 } else v.referer.ifBlank { "https://pan.quark.cn/" }
        val orig = if (is115Prov) Netdisk115Client.ORIGIN_115 else "https://pan.quark.cn"
        exoPlayer.pause()
        ExternalPlayerLauncher.launch(
            context = activity,
            title = displayTitle,
            remoteUrl = v.url,
            cookie = ck,
            userAgent = ua,
            referer = ref,
            origin = orig,
            knownSize = if (v.size > 0L) v.size else (currentFile?.size ?: 0L),
            ext = currentFile?.ext?.ifBlank { "mkv" } ?: "mkv",
            isDirectRaw = isDirect
        ).onFailure {
            subStatusToast = "未找到外部播放器（推荐安装 Kodi / Nova / MX / VLC）"
        }
    }

    // Bind Android TV / Projector Remote Control D-Pad & Media Keys
    LaunchedEffect(exoPlayer) {
        onBindKeyHandler { event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@onBindKeyHandler false
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                    controlsVisible = true
                    hudAutoHideTrigger++
                    true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    exoPlayer.play()
                    controlsVisible = true
                    hudAutoHideTrigger++
                    true
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    exoPlayer.pause()
                    controlsVisible = true
                    hudAutoHideTrigger++
                    true
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    val target = (exoPlayer.currentPosition + 15_000L).coerceAtMost(exoPlayer.duration.coerceAtLeast(0L))
                    exoPlayer.seekTo(target)
                    subStatusToast = "快进 15 秒 (${formatDurationMs(target)})"
                    controlsVisible = true
                    hudAutoHideTrigger++
                    true
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    val target = (exoPlayer.currentPosition - 15_000L).coerceAtLeast(0L)
                    exoPlayer.seekTo(target)
                    subStatusToast = "快退 15 秒 (${formatDurationMs(target)})"
                    controlsVisible = true
                    hudAutoHideTrigger++
                    true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (!controlsVisible && activeDrawer == DrawerType.NONE) {
                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                        controlsVisible = true
                        hudAutoHideTrigger++
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (!controlsVisible && activeDrawer == DrawerType.NONE) {
                        val target = (exoPlayer.currentPosition + 15_000L).coerceAtMost(exoPlayer.duration.coerceAtLeast(0L))
                        exoPlayer.seekTo(target)
                        subStatusToast = "快进 15 秒 (${formatDurationMs(target)})"
                        hudAutoHideTrigger++
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (!controlsVisible && activeDrawer == DrawerType.NONE) {
                        val target = (exoPlayer.currentPosition - 15_000L).coerceAtLeast(0L)
                        exoPlayer.seekTo(target)
                        subStatusToast = "快退 15 秒 (${formatDurationMs(target)})"
                        hudAutoHideTrigger++
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (!controlsVisible && activeDrawer == DrawerType.NONE) {
                        controlsVisible = true
                        hudAutoHideTrigger++
                        true
                    } else false
                }
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                    showStatsOverlay = !showStatsOverlay
                    if (showStatsOverlay) {
                        statsSummary = buildExoStatsSummary(
                            exoPlayer = exoPlayer,
                            variant = activeVariant,
                            file = currentFile,
                            is115 = is115,
                            durationMs = durationMs,
                            positionMs = positionMs,
                            bufferedMs = bufferedMs
                        )
                    }
                    hudAutoHideTrigger++
                    true
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    if (currentFileIndex + 1 < files.size) {
                        currentFileIndex += 1
                        true
                    } else false
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    if (currentFileIndex > 0) {
                        currentFileIndex -= 1
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    // Load stream + auto-match cloud subtitle whenever currentFid or retryToken changes
    LaunchedEffect(currentFid, retryToken) {
        if (currentFid.isBlank()) {
            errorMsg = "缺少视频文件 ID"
            loadingStream = false
            return@LaunchedEffect
        }
        loadingStream = true
        errorMsg = ""
        nextEpCountdown = -1
        externalCues = emptyList()
        embeddedCaptionText = ""
        embeddedCaptionBitmaps = emptyList()
        activeSubId = "auto"
        triedFallbackUrls.clear()
        refreshedOnError = false
        val gen = ++loadGeneration

        try {
            val info = fetchStreamForCurrent(
                prefer = store.prefs.preferredResolution,
                forceRefresh = retryToken > 0
            )
            if (gen != loadGeneration) return@LaunchedEffect
            streamInfo = info
            activeVariant = info.selected
            applyHeadersForVariant(info.selected, currentProvider)

            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setPreferredTextLanguages("zh", "chi", "zho", "zh-CN", "zh-Hans", "zh-Hant", "cmn", "en")
                .setSelectUndeterminedTextLanguage(true)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .build()
            exoPlayer.setMediaItem(Media3Item.fromUri(resolvePlayableUrl(info.selected, currentProvider, currentFile)))
            exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
            exoPlayer.prepare()

            // Restore watch progress if matching current file
            val saved = mediaItem?.let { store.getProgress(it.id) }
            if (saved != null && saved.fid == currentFid && saved.positionMs > 10_000L && !saved.isCompleted) {
                exoPlayer.seekTo(saved.positionMs)
                resumeBannerText = "已从 ${formatDurationMs(saved.positionMs)} 继续播放"
            }
            exoPlayer.playWhenReady = true
            loadingStream = false
            hudAutoHideTrigger++
        } catch (e: Exception) {
            loadingStream = false
            errorMsg = e.message ?: "获取视频播放流失败"
            controlsVisible = true
        }

        // Auto-load best matched cloud subtitle asynchronously without blocking video start
        val subs = mediaItem?.subtitles.orEmpty()
        if (subs.isNotEmpty()) {
            val bestSub = pickBestSubtitleForFile(subs, currentFile)
            if (bestSub != null) {
                runCatching {
                    val file = downloadCloudSubtitle(bestSub)
                    val cues = SubtitleDecoder.parseCues(file.readText(Charsets.UTF_8), bestSub.ext)
                    if (cues.isNotEmpty()) {
                        externalCues = cues
                        embeddedCaptionText = ""
                        embeddedCaptionBitmaps = emptyList()
                        activeSubId = "cloud:${bestSub.fid}"
                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                            .build()
                    }
                }
            }
        }
    }

    // Poll playback position smoothly every 250ms (keeps subtitle overlay & progress bar silky smooth)
    LaunchedEffect(exoPlayer) {
        var tick = 0
        while (true) {
            delay(250L)
            if (!isScrubbing) {
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            }
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            bufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
            tick++
            if (showStatsOverlay && tick % 3 == 0) {
                statsSummary = buildExoStatsSummary(
                    exoPlayer = exoPlayer,
                    variant = activeVariant,
                    file = currentFile,
                    is115 = is115,
                    durationMs = durationMs,
                    positionMs = positionMs,
                    bufferedMs = bufferedMs
                )
            }
            if (tick % 20 == 0 && exoPlayer.isPlaying) {
                persistProgressNow()
            }
        }
    }

    // Auto-hide HUD after 4.5s while playing and no drawer open
    LaunchedEffect(controlsVisible, isPlaying, activeDrawer, hudAutoHideTrigger) {
        if (controlsVisible && isPlaying && activeDrawer == DrawerType.NONE && !isScrubbing) {
            delay(4500L)
            controlsVisible = false
        }
    }

    // Clear resume toast & subtitle toast automatically
    LaunchedEffect(resumeBannerText) {
        if (resumeBannerText.isNotBlank()) {
            delay(5000L)
            resumeBannerText = ""
        }
    }
    LaunchedEffect(subStatusToast) {
        if (subStatusToast.isNotBlank()) {
            delay(3200L)
            subStatusToast = ""
        }
    }

    // Next-episode countdown ticker
    LaunchedEffect(nextEpCountdown) {
        if (nextEpCountdown > 0) {
            delay(1000L)
            nextEpCountdown--
        } else if (nextEpCountdown == 0) {
            if (currentFileIndex + 1 < files.size) {
                persistProgressNow()
                currentFileIndex++
            }
            nextEpCountdown = -1
        }
    }

    // Natural Android Back gesture handling
    BackHandler {
        when {
            activeDrawer != DrawerType.NONE -> activeDrawer = DrawerType.NONE
            isLocked -> {
                controlsVisible = true
                hudAutoHideTrigger++
            }
            else -> {
                persistProgressNow()
                onExit()
            }
        }
    }

    fun switchResolution(variant: VideoVariant) {
        if (variant.resolution == activeVariant?.resolution && variant.url == activeVariant?.url) {
            activeDrawer = DrawerType.NONE
            return
        }
        val savedPos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val shouldPlay = exoPlayer.playWhenReady
        activeDrawer = DrawerType.NONE
        store.updatePrefs { it.copy(preferredResolution = variant.resolution) }

        val gen = ++loadGeneration
        val needRefresh = (streamInfo?.expiresAt ?: 0L) - System.currentTimeMillis() < 60_000L
        scope.launch {
            var targetVariant = variant
            if (needRefresh && currentFid.isNotBlank()) {
                subStatusToast = "正在刷新 ${variant.label} 播放流…"
                val fresh = runCatching {
                    fetchStreamForCurrent(variant.resolution, forceRefresh = true)
                }.getOrNull()
                if (gen != loadGeneration) return@launch
                if (fresh != null) {
                    streamInfo = fresh
                    targetVariant = fresh.selected
                }
            }
            if (gen != loadGeneration) return@launch

            activeVariant = targetVariant
            triedFallbackUrls.clear()
            refreshedOnError = false
            embeddedCaptionText = ""
            embeddedCaptionBitmaps = emptyList()
            applyHeadersForVariant(targetVariant, currentProvider)
            // Preserve embedded subtitle preference across resolution switch (re-matched in onTracksChanged)
            if (activeSubId.startsWith("emb_") || activeSubId == "auto") {
                activeSubId = "auto"
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setPreferredTextLanguages("zh", "chi", "zho", "zh-CN", "zh-Hans", "zh-Hant", "cmn", "en")
                    .setSelectUndeterminedTextLanguage(true)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .build()
            } else if (activeSubId == "off" || externalCues.isNotEmpty()) {
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
            exoPlayer.setMediaItem(Media3Item.fromUri(resolvePlayableUrl(targetVariant, currentProvider, currentFile)))
            exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
            exoPlayer.prepare()
            if (savedPos > 1000L) exoPlayer.seekTo(savedPos)
            exoPlayer.playWhenReady = shouldPlay
            subStatusToast = "已切换至 ${targetVariant.label}"
        }
    }

    fun selectCloudSubtitle(sub: SubtitleTrack) {
        scope.launch {
            subStatusToast = "正在加载字幕：${sub.name}…"
            runCatching {
                val file = downloadCloudSubtitle(sub)
                val cues = SubtitleDecoder.parseCues(file.readText(Charsets.UTF_8), sub.ext)
                externalCues = cues
                embeddedCaptionText = ""
                embeddedCaptionBitmaps = emptyList()
                preferredEmbeddedSubLabel = ""
                activeSubId = "cloud:${sub.fid}"
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                subStatusToast = "已启用字幕：${sub.name}"
            }.onFailure {
                subStatusToast = "字幕加载失败：${it.message}"
            }
        }
    }

    fun selectEmbeddedSubtitle(opt: EmbeddedTrackOption) {
        externalCues = emptyList()
        embeddedCaptionText = ""
        embeddedCaptionBitmaps = emptyList()
        activeSubId = opt.id
        preferredEmbeddedSubLabel = opt.label
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setSelectUndeterminedTextLanguage(true)
            .setOverrideForType(TrackSelectionOverride(opt.group.mediaTrackGroup, opt.trackIndex))
            .build()
        subStatusToast = "已切换内封字幕：${opt.label}"
    }

    fun disableSubtitles() {
        externalCues = emptyList()
        embeddedCaptionText = ""
        embeddedCaptionBitmaps = emptyList()
        preferredEmbeddedSubLabel = ""
        activeSubId = "off"
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    fun selectAudioTrack(opt: EmbeddedTrackOption) {
        activeAudioId = opt.id
        preferredAudioLabel = opt.label
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(TrackSelectionOverride(opt.group.mediaTrackGroup, opt.trackIndex))
            .build()
        activeDrawer = DrawerType.NONE
        subStatusToast = "已切换音轨：${opt.label}"
    }

    val activeCaption = remember(externalCues, embeddedCaptionText, positionMs, subOffsetMs, activeSubId) {
        when {
            activeSubId == "off" -> ""
            externalCues.isNotEmpty() -> SubtitleDecoder.activeTextAt(externalCues, positionMs, subOffsetMs)
            else -> embeddedCaptionText
        }
    }

    val audioManager = remember { activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // 1. Native Media3 Hardware Video Surface
        // IMPORTANT: Hide PlayerView's built-in SubtitleView so ONLY our unified Obsidian Compose
        // subtitle overlay renders embedded & external subtitles (prevents duplicate dual captions!).
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    keepScreenOn = true
                    resizeMode = aspectMode.resizeMode
                    subtitleView?.visibility = View.GONE
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { view ->
                view.resizeMode = aspectMode.resizeMode
                if (view.subtitleView?.visibility != View.GONE) {
                    view.subtitleView?.visibility = View.GONE
                }
            }
        )

        // Optional night-mode soft dimming overlay over video surface
        if (dimOverlayAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimOverlayAlpha.coerceIn(0f, 0.72f)))
            )
        }

        // 2. Cinema Gesture Layer (Tap / Double-Tap / Long-Press 2x / Horizontal Seek / Brightness / Volume)
        if (!isInPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isLocked, activeDrawer, playbackSpeed) {
                        detectTapGestures(
                            onTap = {
                                if (activeDrawer != DrawerType.NONE) {
                                    activeDrawer = DrawerType.NONE
                                } else {
                                    controlsVisible = !controlsVisible
                                    if (controlsVisible) hudAutoHideTrigger++
                                }
                            },
                            onDoubleTap = { offset ->
                                if (isLocked || activeDrawer != DrawerType.NONE) return@detectTapGestures
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val ratio = offset.x / w
                                when {
                                    ratio < 0.30f -> {
                                        val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
                                        exoPlayer.seekTo(target)
                                        positionMs = target
                                        gestureKind = GestureOverlayKind.DOUBLE_TAP_LEFT
                                        gestureText = "« 快退 10 秒"
                                        scope.launch {
                                            delay(650L)
                                            if (gestureKind == GestureOverlayKind.DOUBLE_TAP_LEFT) gestureKind = GestureOverlayKind.NONE
                                        }
                                    }
                                    ratio > 0.70f -> {
                                        val dur = exoPlayer.duration.coerceAtLeast(0L)
                                        val target = (exoPlayer.currentPosition + 10_000L).let { if (dur > 0) minOf(it, dur) else it }
                                        exoPlayer.seekTo(target)
                                        positionMs = target
                                        gestureKind = GestureOverlayKind.DOUBLE_TAP_RIGHT
                                        gestureText = "快进 10 秒 »"
                                        scope.launch {
                                            delay(650L)
                                            if (gestureKind == GestureOverlayKind.DOUBLE_TAP_RIGHT) gestureKind = GestureOverlayKind.NONE
                                        }
                                    }
                                    else -> {
                                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                        controlsVisible = true
                                        hudAutoHideTrigger++
                                    }
                                }
                            },
                            onLongPress = {
                                if (isLocked || activeDrawer != DrawerType.NONE) return@detectTapGestures
                                if (exoPlayer.isPlaying) {
                                    exoPlayer.playbackParameters = PlaybackParameters(2.0f)
                                    gestureKind = GestureOverlayKind.SPEED_2X
                                    gestureText = "2.0× 倍速快进中"
                                }
                            },
                            onPress = {
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    if (gestureKind == GestureOverlayKind.SPEED_2X) {
                                        exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
                                        gestureKind = GestureOverlayKind.NONE
                                    }
                                }
                            }
                        )
                    }
                    .pointerInput(isLocked, activeDrawer) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (isLocked || activeDrawer != DrawerType.NONE) return@awaitEachGesture
                            val startX = down.position.x
                            val width = size.width.toFloat().coerceAtLeast(1f)
                            val height = size.height.toFloat().coerceAtLeast(1f)

                            var mode = 0 // 0=undecided, 1=seek, 2=brightness, 3=volume
                            val startPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                            val totalDurMs = exoPlayer.duration.coerceAtLeast(0L)
                            var curBrightness = activity.window.attributes.screenBrightness.let { if (it < 0f) 0.5f else it }
                            var curVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume.toFloat()
                            var totalDx = 0f
                            var totalDy = 0f

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (gestureKind == GestureOverlayKind.SPEED_2X) {
                                    if (!change.pressed) break
                                    continue
                                }
                                if (!change.pressed) {
                                    if (mode == 1) {
                                        exoPlayer.seekTo(scrubTargetMs)
                                        positionMs = scrubTargetMs
                                        isScrubbing = false
                                    }
                                    if (mode != 0) gestureKind = GestureOverlayKind.NONE
                                    break
                                }
                                val delta = change.positionChange()
                                totalDx += delta.x
                                totalDy += delta.y

                                if (mode == 0 && (abs(totalDx) > 32f || abs(totalDy) > 32f)) {
                                    mode = when {
                                        abs(totalDx) > abs(totalDy) -> 1
                                        startX < width * 0.5f -> 2
                                        else -> 3
                                    }
                                    if (mode == 1) isScrubbing = true
                                }

                                when (mode) {
                                    1 -> {
                                        change.consume()
                                        val spanMs = if (totalDurMs > 0L) minOf(totalDurMs, 180_000L) else 120_000L
                                        val deltaMs = ((totalDx / width) * spanMs).toLong()
                                        val target = (startPosMs + deltaMs).coerceIn(0L, totalDurMs.coerceAtLeast(1L))
                                        scrubTargetMs = target
                                        positionMs = target
                                        val sign = if (deltaMs >= 0) "+" else "-"
                                        gestureKind = GestureOverlayKind.SEEK
                                        gestureText = "${formatDurationMs(target)} / ${formatDurationMs(totalDurMs)}  ($sign${formatDurationMs(abs(deltaMs))})"
                                    }
                                    2 -> {
                                        change.consume()
                                        curBrightness = (curBrightness - delta.y / (height * 0.72f)).coerceIn(0.02f, 1f)
                                        screenBrightness = curBrightness
                                        val lp = activity.window.attributes
                                        lp.screenBrightness = curBrightness
                                        activity.window.attributes = lp
                                        gestureKind = GestureOverlayKind.BRIGHTNESS
                                        gesturePercent = curBrightness
                                        gestureText = "亮度 ${(curBrightness * 100).roundToInt()}%"
                                    }
                                    3 -> {
                                        change.consume()
                                        curVolume = (curVolume - delta.y / (height * 0.72f)).coerceIn(0f, 1f)
                                        audioManager.setStreamVolume(
                                            AudioManager.STREAM_MUSIC,
                                            (curVolume * maxVolume).roundToInt().coerceIn(0, maxVolume),
                                            0
                                        )
                                        gestureKind = GestureOverlayKind.VOLUME
                                        gesturePercent = curVolume
                                        gestureText = "音量 ${(curVolume * 100).roundToInt()}%"
                                    }
                                }
                            }
                        }
                    }
            )
        }

        // 3. Obsidian Cinema Subtitle Overlay (text + PGS/VobSub bitmap embedded subs, fullscreen & PiP!)
        val subtitleBottomPad = when {
            isInPip -> 8.dp
            controlsVisible && !isLocked -> 112.dp
            else -> 28.dp
        }
        if (activeSubId != "off" && externalCues.isEmpty() && embeddedCaptionBitmaps.isNotEmpty()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(0.86f)
                    .padding(bottom = subtitleBottomPad)
            ) {
                embeddedCaptionBitmaps.forEach { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else if (activeCaption.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = if (isInPip) 10.dp else 36.dp)
                    .padding(bottom = subtitleBottomPad)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = store.prefs.subtitleBgOpacity))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = activeCaption,
                    color = Color.White,
                    fontSize = if (isInPip) 11.sp else subSizeSp.sp,
                    lineHeight = if (isInPip) 14.sp else (subSizeSp * 1.32f).sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
            }
        }

        // 4. Loading / Buffering / Error Overlays
        if (loadingStream || buffering) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.align(Alignment.Center)
            ) {
                CircularProgressIndicator(color = ObsidianColors.Amber, strokeWidth = 3.dp)
                if (loadingStream) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (is115) "正在连接 115 高清流…" else "正在连接夸克高清流…",
                        color = ObsidianColors.TextPrimary,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        if (errorMsg.isNotBlank() && !isInPip) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xE6111319),
                border = BorderStroke(1.dp, ObsidianColors.Error.copy(alpha = 0.5f)),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(20.dp)
                ) {
                    Text(errorMsg, color = ObsidianColors.Error, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = { retryToken++ },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ObsidianColors.Amber,
                                contentColor = ObsidianColors.OnAmber
                            )
                        ) {
                            Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("重新加载", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(onClick = onExit) {
                            Text("返回", color = ObsidianColors.TextPrimary)
                        }
                    }
                }
            }
        }

        // 5. Gesture Feedback Floating Pill HUD
        if (gestureKind != GestureOverlayKind.NONE && !isInPip) {
            val align = when (gestureKind) {
                GestureOverlayKind.SPEED_2X -> Alignment.TopCenter
                GestureOverlayKind.DOUBLE_TAP_LEFT -> Alignment.CenterStart
                GestureOverlayKind.DOUBLE_TAP_RIGHT -> Alignment.CenterEnd
                else -> Alignment.Center
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xD8111319),
                border = BorderStroke(1.dp, ObsidianColors.Amber.copy(alpha = 0.45f)),
                modifier = Modifier
                    .align(align)
                    .padding(horizontal = 42.dp, vertical = 28.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    val icon = when (gestureKind) {
                        GestureOverlayKind.BRIGHTNESS -> Icons.Rounded.Brightness6
                        GestureOverlayKind.VOLUME -> Icons.AutoMirrored.Rounded.VolumeUp
                        GestureOverlayKind.SPEED_2X, GestureOverlayKind.DOUBLE_TAP_RIGHT -> Icons.Rounded.FastForward
                        GestureOverlayKind.DOUBLE_TAP_LEFT -> Icons.Rounded.FastRewind
                        else -> Icons.Rounded.PlayArrow
                    }
                    Icon(icon, null, tint = ObsidianColors.Amber, modifier = Modifier.size(20.dp))
                    Text(gestureText, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }

        // 6. Resume / Toast Pill
        if (!isInPip && (resumeBannerText.isNotBlank() || subStatusToast.isNotBlank())) {
            val isResume = resumeBannerText.isNotBlank()
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xDC111319),
                border = BorderStroke(1.dp, ObsidianColors.Border),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .displayCutoutPadding()
                    .padding(start = 20.dp, bottom = if (controlsVisible && !isLocked) 112.dp else 24.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = if (isResume) resumeBannerText else subStatusToast,
                        color = ObsidianColors.TextPrimary,
                        style = MaterialTheme.typography.labelLarge
                    )
                    if (isResume) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "从头播放",
                            color = ObsidianColors.Amber,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clickable {
                                exoPlayer.seekTo(0L)
                                positionMs = 0L
                                resumeBannerText = ""
                            }
                        )
                    }
                }
            }
        }

        // 7. Auto Next-Episode Countdown Banner
        if (!isInPip && nextEpCountdown >= 0 && currentFileIndex + 1 < files.size) {
            val nextFile = files[currentFileIndex + 1]
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xE8111319),
                border = BorderStroke(1.dp, ObsidianColors.Amber.copy(alpha = 0.6f)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .displayCutoutPadding()
                    .padding(24.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Column {
                        Text("${nextEpCountdown} 秒后自动播放下一集", color = ObsidianColors.AmberBright, style = MaterialTheme.typography.labelLarge)
                        Text(nextFile.displayEpisodeLabel(currentFileIndex + 1), color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                    }
                    Button(
                        onClick = {
                            nextEpCountdown = -1
                            persistProgressNow()
                            currentFileIndex++
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ObsidianColors.Amber, contentColor = ObsidianColors.OnAmber)
                    ) {
                        Text("立即播放", fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = { nextEpCountdown = -1 }) {
                        Text("取消", color = ObsidianColors.TextSecondary)
                    }
                }
            }
        }

        // 8. Screen Lock Floating Button (Left Edge)
        if (!isInPip && showStatsOverlay) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xDC0E1018),
                border = BorderStroke(1.dp, ObsidianColors.Amber.copy(alpha = 0.45f)),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .displayCutoutPadding()
                    .padding(
                        start = 16.dp,
                        top = if (controlsVisible && !isLocked && activeDrawer == DrawerType.NONE) 66.dp else 14.dp
                    )
                    .width(if (isTablet) 360.dp else 300.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "视频参数与实时码率",
                            color = ObsidianColors.AmberBright,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭信息面板",
                            tint = ObsidianColors.TextSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { showStatsOverlay = false }
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = statsSummary,
                        color = ObsidianColors.TextPrimary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        if (!isInPip) {
            AnimatedVisibility(
                visible = controlsVisible && activeDrawer == DrawerType.NONE,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .displayCutoutPadding()
                    .padding(start = 16.dp)
            ) {
                IconButton(
                    onClick = {
                        isLocked = !isLocked
                        hudAutoHideTrigger++
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0x88111319))
                ) {
                    Icon(
                        imageVector = if (isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = if (isLocked) "解锁屏幕" else "锁定屏幕",
                        tint = if (isLocked) ObsidianColors.Amber else Color.White
                    )
                }
            }
        }

        // 9. Top & Bottom Obsidian Cinema Control Bars
        if (!isInPip && !isLocked) {
            // Top Bar
            AnimatedVisibility(
                visible = controlsVisible && activeDrawer == DrawerType.NONE,
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xCC06070A), Color.Transparent)))
                        .displayCutoutPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    IconButton(onClick = {
                        persistProgressNow()
                        onExit()
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = Color.White)
                    }
                    Spacer(Modifier.width(4.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayTitle,
                            color = Color.White,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        activeVariant?.techSpec?.takeIf { it.isNotBlank() }?.let { spec ->
                            Text(spec, color = ObsidianColors.AmberBright.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    // External TV/Android Player Handoff (Kodi / Nova / MX / VLC via LocalStreamProxy)
                    IconButton(onClick = {
                        openCurrentInExternalPlayer()
                        hudAutoHideTrigger++
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, "外部播放器", tint = ObsidianColors.AmberBright)
                    }

                    // Live Video Info / Bitrate HUD toggle
                    IconButton(onClick = {
                        showStatsOverlay = !showStatsOverlay
                        if (showStatsOverlay) {
                            statsSummary = buildExoStatsSummary(
                                exoPlayer = exoPlayer,
                                variant = activeVariant,
                                file = currentFile,
                                is115 = is115,
                                durationMs = durationMs,
                                positionMs = positionMs,
                                bufferedMs = bufferedMs
                            )
                        }
                        hudAutoHideTrigger++
                    }) {
                        Icon(
                            Icons.Rounded.Info,
                            "视频信息与码率",
                            tint = if (showStatsOverlay) ObsidianColors.AmberBright else Color.White
                        )
                    }

                    // Aspect ratio cycle
                    IconButton(onClick = {
                        val all = AspectScaleMode.entries
                        aspectMode = all[(all.indexOf(aspectMode) + 1) % all.size]
                        subStatusToast = "画面比例：${aspectMode.label}"
                        hudAutoHideTrigger++
                    }) {
                        Icon(Icons.Rounded.AspectRatio, "画面比例", tint = Color.White)
                    }

                    // Rotation toggle (especially convenient on phones & tablets)
                    IconButton(onClick = {
                        onToggleOrientation()
                        hudAutoHideTrigger++
                    }) {
                        Icon(Icons.Rounded.ScreenRotation, "旋转画面", tint = Color.White)
                    }

                    // Picture-in-Picture (Android 8+)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        IconButton(onClick = onEnterPip) {
                            Icon(Icons.Rounded.PictureInPictureAlt, "画中画", tint = Color.White)
                        }
                    }
                }
            }

            // Bottom Controls Bar
            AnimatedVisibility(
                visible = controlsVisible && activeDrawer == DrawerType.NONE,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDC06070A))))
                        .displayCutoutPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    // Sleek Obsidian Cinema Scrubber Bar (with buffer segment & glowing thumb)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = formatDurationMs(positionMs),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        CinemaScrubberBar(
                            progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                            buffered = if (durationMs > 0L) (bufferedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                            isScrubbing = isScrubbing,
                            onScrubChange = { frac ->
                                isScrubbing = true
                                scrubTargetMs = (frac * durationMs).toLong()
                                positionMs = scrubTargetMs
                                hudAutoHideTrigger++
                            },
                            onScrubFinish = { frac ->
                                val target = (frac * durationMs).toLong()
                                scrubTargetMs = target
                                positionMs = target
                                exoPlayer.seekTo(target)
                                isScrubbing = false
                                hudAutoHideTrigger++
                            },
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = formatDurationMs(durationMs),
                            color = ObsidianColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }

                    // Bottom Action Buttons Row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(onClick = {
                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            hudAutoHideTrigger++
                        }) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "暂停" else "播放",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp)
                            )
                        }

                        if (mediaItem?.isTv == true && currentFileIndex + 1 < files.size) {
                            IconButton(onClick = {
                                persistProgressNow()
                                currentFileIndex++
                            }) {
                                Icon(Icons.Rounded.SkipNext, "下一集", tint = Color.White, modifier = Modifier.size(26.dp))
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (mediaItem?.isTv == true && files.size > 1) {
                                PlayerControlPill(
                                    label = "选集",
                                    icon = Icons.AutoMirrored.Rounded.List,
                                    onClick = { activeDrawer = DrawerType.EPISODES }
                                )
                            }
                            PlayerControlPill(
                                label = "${playbackSpeed}×",
                                icon = Icons.Rounded.Speed,
                                highlight = playbackSpeed != 1.0f,
                                onClick = { activeDrawer = DrawerType.SPEED }
                            )
                            if (embeddedAudioTracks.size > 1) {
                                PlayerControlPill(
                                    label = "音轨",
                                    icon = Icons.Rounded.Audiotrack,
                                    onClick = { activeDrawer = DrawerType.AUDIO }
                                )
                            }
                            PlayerControlPill(
                                label = "字幕",
                                icon = Icons.Rounded.Subtitles,
                                highlight = activeSubId != "off" && (externalCues.isNotEmpty() || activeSubId.startsWith("emb_")),
                                onClick = { activeDrawer = DrawerType.SUBTITLE }
                            )
                            PlayerControlPill(
                                label = activeVariant?.shortBadge ?: "画质",
                                icon = Icons.Rounded.Hd,
                                highlight = activeVariant?.resolution.equals("4k", true),
                                onClick = { activeDrawer = DrawerType.QUALITY }
                            )
                            PlayerControlPill(
                                label = "设置",
                                icon = Icons.Rounded.Tune,
                                highlight = showStatsOverlay || dimOverlayAlpha > 0.01f,
                                onClick = { activeDrawer = DrawerType.SETTINGS }
                            )
                        }
                    }
                }
            }
        }

        // 10. Right Slide-In Obsidian Drawers (Adaptive width for Phone vs Tablet!)
        AnimatedVisibility(
            visible = !isInPip && activeDrawer != DrawerType.NONE,
            enter = fadeIn() + slideInHorizontally { it },
            exit = fadeOut() + slideOutHorizontally { it },
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            val drawerWidth = if (isTablet) 380.dp else 310.dp
            Surface(
                color = Color(0xF0111319),
                border = BorderStroke(1.dp, ObsidianColors.Border),
                modifier = Modifier
                    .fillMaxHeight()
                    .width(drawerWidth)
                    .displayCutoutPadding()
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val title = when (activeDrawer) {
                            DrawerType.QUALITY -> "清晰度切换"
                            DrawerType.SUBTITLE -> "字幕设置"
                            DrawerType.AUDIO -> "音轨选择"
                            DrawerType.SPEED -> "播放倍速"
                            DrawerType.SETTINGS -> "播放与画面设置"
                            DrawerType.EPISODES -> "选集 (${files.size})"
                            DrawerType.NONE -> ""
                        }
                        Text(title, color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        IconButton(onClick = { activeDrawer = DrawerType.NONE }) {
                            Icon(Icons.Rounded.Close, "关闭", tint = ObsidianColors.TextSecondary)
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    when (activeDrawer) {
                        DrawerType.QUALITY -> {
                            val variants = streamInfo?.all.orEmpty()
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(variants, key = { "${it.resolution}_${it.url.hashCode()}" }) { v ->
                                    val selected = v.resolution == activeVariant?.resolution
                                    DrawerOptionTile(
                                        title = v.label,
                                        subtitle = v.techSpec.ifBlank { if (v.resolution == "original") "原始源文件直连流" else "" },
                                        selected = selected,
                                        onClick = { switchResolution(v) }
                                    )
                                }
                            }
                        }

                        DrawerType.SPEED -> {
                            val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 3.0f)
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(speeds) { sp ->
                                    DrawerOptionTile(
                                        title = "${sp}×",
                                        subtitle = if (sp == 1.0f) "正常速度" else "",
                                        selected = playbackSpeed == sp,
                                        onClick = {
                                            playbackSpeed = sp
                                            exoPlayer.playbackParameters = PlaybackParameters(sp)
                                            store.updatePrefs { it.copy(defaultSpeed = sp) }
                                            activeDrawer = DrawerType.NONE
                                        }
                                    )
                                }
                            }
                        }

                        DrawerType.AUDIO -> {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(embeddedAudioTracks, key = { it.id }) { tr ->
                                    DrawerOptionTile(
                                        title = tr.label,
                                        subtitle = "",
                                        selected = tr.id == activeAudioId,
                                        onClick = { selectAudioTrack(tr) }
                                    )
                                }
                            }
                        }

                        DrawerType.SUBTITLE -> {
                            val origVariant = streamInfo?.all?.firstOrNull {
                                it.resolution.equals("original", true) || it.resolution.equals("raw", true)
                            }
                            val isTranscodeWithoutSubs = activeVariant != null &&
                                !activeVariant!!.resolution.equals("original", true) &&
                                !activeVariant!!.resolution.equals("raw", true) &&
                                embeddedSubTracks.isEmpty()

                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (isTranscodeWithoutSubs && origVariant != null) {
                                    item {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = ObsidianColors.AmberDim,
                                            border = BorderStroke(1.dp, ObsidianColors.Amber.copy(alpha = 0.7f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(12.dp)) {
                                                Text(
                                                    text = "提示：网盘云端转码流会剥离 MKV 内嵌字幕",
                                                    color = ObsidianColors.AmberBright,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Spacer(Modifier.height(6.dp))
                                                Button(
                                                    onClick = {
                                                        activeSubId = "auto"
                                                        switchResolution(origVariant)
                                                    },
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = ObsidianColors.Amber,
                                                        contentColor = ObsidianColors.OnAmber
                                                    ),
                                                    shape = RoundedCornerShape(8.dp),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text("一键切换「原画直链」加载内嵌字幕", fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }

                                item {
                                    OutlinedButton(
                                        onClick = { localSubLauncher.launch(arrayOf("*/*")) },
                                        border = BorderStroke(1.dp, ObsidianColors.Amber.copy(alpha = 0.65f)),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Rounded.FolderOpen, null, tint = ObsidianColors.Amber, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("导入本地字幕 (.srt / .ass / .vtt)", color = ObsidianColors.AmberBright)
                                    }
                                }

                                // Live Font Size & Offset Controls
                                item {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = ObsidianColors.Card,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text("字号", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelLarge)
                                                Spacer(Modifier.weight(1f))
                                                listOf(14f to "小", 18f to "标准", 22f to "大", 26f to "特大").forEach { (sp, lbl) ->
                                                    val sel = subSizeSp == sp
                                                    Text(
                                                        text = lbl,
                                                        color = if (sel) ObsidianColors.OnAmber else ObsidianColors.TextPrimary,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 12.sp,
                                                        modifier = Modifier
                                                            .padding(start = 6.dp)
                                                            .clip(RoundedCornerShape(6.dp))
                                                            .background(if (sel) ObsidianColors.Amber else ObsidianColors.SurfaceElevated)
                                                            .clickable {
                                                                subSizeSp = sp
                                                                store.updatePrefs { it.copy(subtitleSizeSp = sp) }
                                                            }
                                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }

                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text("时间偏移", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelLarge)
                                                Spacer(Modifier.weight(1f))
                                                Text(
                                                    text = String.format("%+.2fs", subOffsetMs / 1000.0),
                                                    color = ObsidianColors.AmberBright,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                SmallOffsetChip("-0.5s") { subOffsetMs -= 500L }
                                                Spacer(Modifier.width(4.dp))
                                                SmallOffsetChip("0") { subOffsetMs = 0L }
                                                Spacer(Modifier.width(4.dp))
                                                SmallOffsetChip("+0.5s") { subOffsetMs += 500L }
                                            }
                                        }
                                    }
                                }

                                item {
                                    DrawerOptionTile(
                                        title = "关闭字幕",
                                        subtitle = "",
                                        selected = activeSubId == "off",
                                        onClick = {
                                            disableSubtitles()
                                            activeDrawer = DrawerType.NONE
                                        }
                                    )
                                }

                                // Cloud matched subtitles
                                val cloudSubs = mediaItem?.subtitles.orEmpty()
                                items(cloudSubs, key = { "c_${it.fid}" }) { sub ->
                                    DrawerOptionTile(
                                        title = sub.name,
                                        subtitle = "云端匹配 · ${sub.ext.uppercase()} · 自动防乱码",
                                        selected = activeSubId == "cloud:${sub.fid}",
                                        onClick = {
                                            selectCloudSubtitle(sub)
                                            activeDrawer = DrawerType.NONE
                                        }
                                    )
                                }

                                // Imported local subtitles
                                items(localSubTracks, key = { "l_${it.first}" }) { (name, cues) ->
                                    DrawerOptionTile(
                                        title = name,
                                        subtitle = "本地导入 · ${cues.size} 条字幕",
                                        selected = activeSubId == "local:$name",
                                        onClick = {
                                            externalCues = cues
                                            embeddedCaptionText = ""
                                            activeSubId = "local:$name"
                                            activeDrawer = DrawerType.NONE
                                        }
                                    )
                                }

                                // Embedded tracks
                                items(embeddedSubTracks, key = { it.id }) { emb ->
                                    DrawerOptionTile(
                                        title = emb.label,
                                        subtitle = "视频内封字幕轨",
                                        selected = activeSubId == emb.id,
                                        onClick = {
                                            selectEmbeddedSubtitle(emb)
                                            activeDrawer = DrawerType.NONE
                                        }
                                    )
                                }
                            }
                        }

                        DrawerType.SETTINGS -> {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                item {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = ObsidianColors.Card,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Rounded.Brightness6, null, tint = ObsidianColors.Amber, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("屏幕亮度", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                                Text(
                                                    text = if (screenBrightness < 0f) "跟随系统" else "${(screenBrightness * 100).roundToInt()}%",
                                                    color = ObsidianColors.AmberBright,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                SmallOffsetChip("系统") {
                                                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                                                    val lp = activity.window.attributes
                                                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                                                    activity.window.attributes = lp
                                                }
                                            }
                                            Slider(
                                                value = if (screenBrightness < 0f) 0.5f else screenBrightness.coerceIn(0.02f, 1f),
                                                onValueChange = { v ->
                                                    val clamped = v.coerceIn(0.02f, 1f)
                                                    screenBrightness = clamped
                                                    val lp = activity.window.attributes
                                                    lp.screenBrightness = clamped
                                                    activity.window.attributes = lp
                                                },
                                                valueRange = 0.02f..1f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = ObsidianColors.Amber,
                                                    activeTrackColor = ObsidianColors.Amber
                                                )
                                            )

                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text("暗光降亮遮罩", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                                Text(
                                                    text = "${(dimOverlayAlpha * 100).roundToInt()}%",
                                                    color = ObsidianColors.AmberBright,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                SmallOffsetChip("归零") { dimOverlayAlpha = 0f }
                                            }
                                            Slider(
                                                value = dimOverlayAlpha,
                                                onValueChange = { dimOverlayAlpha = it.coerceIn(0f, 0.65f) },
                                                valueRange = 0f..0.65f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = ObsidianColors.Amber,
                                                    activeTrackColor = ObsidianColors.Amber
                                                )
                                            )
                                        }
                                    }
                                }

                                item {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = ObsidianColors.Card,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text("画面比例", color = ObsidianColors.TextSecondary, style = MaterialTheme.typography.labelLarge)
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                                AspectScaleMode.entries.forEach { m ->
                                                    val sel = m == aspectMode
                                                    Surface(
                                                        onClick = {
                                                            aspectMode = m
                                                            subStatusToast = "画面比例：${m.label}"
                                                        },
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = if (sel) ObsidianColors.Amber else ObsidianColors.SurfaceElevated,
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                                            Text(
                                                                text = m.label,
                                                                color = if (sel) ObsidianColors.OnAmber else ObsidianColors.TextPrimary,
                                                                fontSize = 12.sp,
                                                                fontWeight = FontWeight.Bold
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                item {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = ObsidianColors.Card,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text("显示视频信息与码率", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                                                    Text("分辨率 / 编码 / HDR / 实时码率 / 缓冲", color = ObsidianColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                                }
                                                Switch(
                                                    checked = showStatsOverlay,
                                                    onCheckedChange = { checked ->
                                                        showStatsOverlay = checked
                                                        if (checked) {
                                                            statsSummary = buildExoStatsSummary(
                                                                exoPlayer = exoPlayer,
                                                                variant = activeVariant,
                                                                file = currentFile,
                                                                is115 = is115,
                                                                durationMs = durationMs,
                                                                positionMs = positionMs,
                                                                bufferedMs = bufferedMs
                                                            )
                                                        }
                                                    },
                                                    colors = SwitchDefaults.colors(checkedThumbColor = ObsidianColors.OnAmber, checkedTrackColor = ObsidianColors.Amber)
                                                )
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text("剧集播完自动连播下一集", color = ObsidianColors.TextPrimary, style = MaterialTheme.typography.titleMedium)
                                                    Text("结束时 5 秒倒计时自动续播", color = ObsidianColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                                }
                                                Switch(
                                                    checked = autoPlayNext,
                                                    onCheckedChange = { checked ->
                                                        autoPlayNext = checked
                                                        store.updatePrefs { it.copy(autoPlayNext = checked) }
                                                    },
                                                    colors = SwitchDefaults.colors(checkedThumbColor = ObsidianColors.OnAmber, checkedTrackColor = ObsidianColors.Amber)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        DrawerType.EPISODES -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(if (isTablet) 4 else 3),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                itemsIndexed(files, key = { _, f -> f.fid }) { idx, f ->
                                    val isCur = idx == currentFileIndex
                                    Surface(
                                        onClick = {
                                            if (idx != currentFileIndex) {
                                                persistProgressNow()
                                                currentFileIndex = idx
                                            }
                                            activeDrawer = DrawerType.NONE
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isCur) ObsidianColors.AmberDim else ObsidianColors.Card,
                                        border = BorderStroke(1.dp, if (isCur) ObsidianColors.Amber else ObsidianColors.Border),
                                        modifier = Modifier.height(48.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                                            Text(
                                                text = f.episode?.toString() ?: (idx + 1).toString(),
                                                color = if (isCur) ObsidianColors.AmberBright else ObsidianColors.TextPrimary,
                                                fontWeight = if (isCur) FontWeight.Bold else FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        DrawerType.NONE -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun CinemaScrubberBar(
    progress: Float,
    buffered: Float,
    isScrubbing: Boolean,
    onScrubChange: (Float) -> Unit,
    onScrubFinish: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var dragFraction by remember { mutableFloatStateOf(progress) }
    val shownProgress = if (isScrubbing) dragFraction else progress

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(34.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val f = (offset.x / w).coerceIn(0f, 1f)
                    dragFraction = f
                    onScrubFinish(f)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        dragFraction = (offset.x / w).coerceIn(0f, 1f)
                        onScrubChange(dragFraction)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        dragFraction = (change.position.x / w).coerceIn(0f, 1f)
                        onScrubChange(dragFraction)
                    },
                    onDragEnd = { onScrubFinish(dragFraction) },
                    onDragCancel = { onScrubFinish(dragFraction) }
                )
            }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp)
        ) {
            val trackH = if (isScrubbing) 5.dp.toPx() else 3.5.dp.toPx()
            val cy = size.height / 2f
            val corner = CornerRadius(trackH / 2f, trackH / 2f)

            // Base translucent track
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = Offset(0f, cy - trackH / 2f),
                size = Size(size.width, trackH),
                cornerRadius = corner
            )
            // Buffered progress track
            val bufW = size.width * buffered.coerceIn(0f, 1f)
            if (bufW > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.42f),
                    topLeft = Offset(0f, cy - trackH / 2f),
                    size = Size(bufW, trackH),
                    cornerRadius = corner
                )
            }
            // Active amber played track
            val playW = size.width * shownProgress.coerceIn(0f, 1f)
            if (playW > 0f) {
                drawRoundRect(
                    color = ObsidianColors.Amber,
                    topLeft = Offset(0f, cy - trackH / 2f),
                    size = Size(playW, trackH),
                    cornerRadius = corner
                )
            }
            // Glowing circular thumb
            val thumbX = playW.coerceIn(0f, size.width)
            val glowRadius = if (isScrubbing) 12.dp.toPx() else 8.dp.toPx()
            val thumbRadius = if (isScrubbing) 7.dp.toPx() else 5.5.dp.toPx()
            drawCircle(
                color = ObsidianColors.Amber.copy(alpha = if (isScrubbing) 0.35f else 0.22f),
                radius = glowRadius,
                center = Offset(thumbX, cy)
            )
            drawCircle(
                color = Color.White,
                radius = thumbRadius,
                center = Offset(thumbX, cy)
            )
            drawCircle(
                color = ObsidianColors.Amber,
                radius = thumbRadius * 0.65f,
                center = Offset(thumbX, cy)
            )
        }
    }
}

@Composable
private fun PlayerControlPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (highlight) ObsidianColors.AmberDim else Color(0x78141720),
        border = BorderStroke(
            1.dp,
            if (highlight) ObsidianColors.Amber.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.16f)
        )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (highlight) ObsidianColors.AmberBright else Color.White,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                color = if (highlight) ObsidianColors.AmberBright else Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DrawerOptionTile(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) ObsidianColors.AmberDim else ObsidianColors.Card,
        border = BorderStroke(1.dp, if (selected) ObsidianColors.Amber else ObsidianColors.BorderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = title,
                color = if (selected) ObsidianColors.AmberBright else ObsidianColors.TextPrimary,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = ObsidianColors.TextMuted, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun SmallOffsetChip(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        color = ObsidianColors.TextPrimary,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(ObsidianColors.SurfaceElevated)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp)
    )
}

private fun pickBestSubtitleForFile(subs: List<SubtitleTrack>, file: MediaFile?): SubtitleTrack? {
    if (subs.isEmpty()) return null
    if (file == null) return subs.firstOrNull { it.isDefault } ?: subs.first()
    val ep = file.episode
    if (ep != null) {
        val epToken = Regex("""(?:[Ee][Pp]?0?$ep\b|第\s*0?$ep\s*[集话話])""")
        subs.firstOrNull { epToken.containsMatchIn(it.name) }?.let { return it }
    }
    val base = file.name.substringBeforeLast('.').lowercase()
    subs.firstOrNull { it.name.lowercase().startsWith(base.take(18)) }?.let { return it }
    return subs.firstOrNull { it.isDefault } ?: subs.first()
}

@OptIn(UnstableApi::class)
private fun buildExoStatsSummary(
    exoPlayer: ExoPlayer,
    variant: VideoVariant?,
    file: MediaFile?,
    is115: Boolean,
    durationMs: Long,
    positionMs: Long,
    bufferedMs: Long
): String {
    val vf = exoPlayer.videoFormat
    val af = exoPlayer.audioFormat
    val vs = exoPlayer.videoSize
    val w = if (vs.width > 0) vs.width else (vf?.width?.takeIf { it > 0 } ?: variant?.width ?: 0)
    val h = if (vs.height > 0) vs.height else (vf?.height?.takeIf { it > 0 } ?: variant?.height ?: 0)
    val fps = vf?.frameRate?.takeIf { it > 0f }
    val fpsStr = if (fps != null) String.format("%.2f fps", fps) else "—"

    val mime = vf?.sampleMimeType.orEmpty()
    val vCodecName = when {
        mime.contains("dolby-vision", true) -> "Dolby Vision"
        mime.contains("hevc", true) -> "H.265 / HEVC"
        mime.contains("avc", true) -> "H.264 / AVC"
        mime.contains("av01", true) -> "AV1"
        mime.contains("vp9", true) -> "VP9"
        mime.isNotBlank() -> mime.substringAfter('/').uppercase()
        else -> variant?.codec?.uppercase().orEmpty().ifBlank { "读取中…" }
    }
    val vProfile = vf?.codecs?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()

    val transfer = vf?.colorInfo?.colorTransfer ?: Format.NO_VALUE
    val hdrTag = when {
        mime.contains("dolby-vision", true) -> "Dolby Vision"
        transfer == C.COLOR_TRANSFER_ST2084 -> "HDR10 / PQ"
        transfer == C.COLOR_TRANSFER_HLG -> "HDR HLG"
        else -> "SDR"
    }

    val isRaw = variant == null || variant.resolution.equals("raw", ignoreCase = true) || variant.resolution.equals("original", ignoreCase = true) || variant.format.equals("direct", ignoreCase = true)
    val varBytes = variant?.size?.takeIf { it > 0L } ?: 0L
    val origBytes = file?.size?.takeIf { it > 0L } ?: 0L
    val durSec = durationMs / 1000.0
    val rawApiBps = variant?.bitrate?.takeIf { it > 0L }?.let { if (it < 100_000L) it * 1000L else it } ?: 0L
    val fmtVBps = vf?.bitrate?.takeIf { it > 0 }?.toLong() ?: 0L
    val vBitrateStr = when {
        fmtVBps > 1000L -> "${formatBitrateBps(fmtVBps.toDouble())}（码流）"
        rawApiBps > 1000L -> "${formatBitrateBps(rawApiBps.toDouble())}${if (isRaw) "（原片码率）" else "（转码档位码率）"}"
        isRaw && (varBytes > 0L || origBytes > 0L) && durSec > 1.0 ->
            "~${formatBitrateBps(((if (varBytes > 0L) varBytes else origBytes) * 8.0) / durSec)}（原片平均总码率）"
        !isRaw && varBytes > 0L && durSec > 1.0 ->
            "~${formatBitrateBps((varBytes * 8.0) / durSec)}（转码流平均码率）"
        !isRaw && origBytes > 0L && durSec > 1.0 ->
            "原片均码 ~${formatBitrateBps((origBytes * 8.0) / durSec)}（当前转码流受限）"
        else -> "读取中…"
    }

    val aMime = af?.sampleMimeType.orEmpty().substringAfter('/').uppercase()
    val aCh = when (val ch = af?.channelCount ?: 0) {
        8 -> "7.1"
        6 -> "5.1"
        2 -> "立体声"
        1 -> "单声道"
        else -> if (ch > 0) "${ch}ch" else ""
    }
    val aRate = af?.sampleRate?.takeIf { it > 0 }?.let { String.format("%.1f kHz", it / 1000.0) }.orEmpty()
    val aBps = af?.bitrate?.takeIf { it > 0 }?.let { formatBitrateBps(it.toDouble()) }.orEmpty()
    val audioLine = listOf(aMime, aCh, aRate, aBps).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "—" }

    val drops = exoPlayer.videoDecoderCounters?.droppedBufferCount ?: 0
    val bufAheadSec = ((bufferedMs - positionMs).coerceAtLeast(0L)) / 1000.0
    val provLabel = if (is115) "115网盘" else "夸克网盘"
    val varLabel = variant?.label ?: "默认流"
    val streamTag = if (isRaw) "$varLabel（多线程加速）" else "$varLabel（云端转码）"
    val sizeStr = if (isRaw) {
        val sz = if (varBytes > 0L) varBytes else origBytes
        if (sz > 0L) " · ${formatFileSize(sz)}" else ""
    } else {
        buildString {
            if (varBytes > 0L) append(" · 转码 ${formatFileSize(varBytes)}")
            if (origBytes > 0L) append(" · 原片 ${formatFileSize(origBytes)}")
        }
    }

    return buildString {
        appendLine("片源通道：$provLabel · $streamTag$sizeStr")
        appendLine("画面规格：${if (w > 0 && h > 0) "${w}×${h}" else "—"} · $fpsStr")
        appendLine("视频编码：$vCodecName$vProfile")
        appendLine("色彩动态：$hdrTag")
        appendLine("视频码率：$vBitrateStr")
        appendLine("音频参数：$audioLine")
        val proxySpeed = if (isRaw) LocalStreamProxy.currentSpeedBytesPerSec else 0.0
        val speedPart = if (proxySpeed > 1024.0) " · 加速拉流 ${formatFileSize(proxySpeed.toLong())}/s" else ""
        append("硬解丢帧：$drops  ·  前方缓冲：${String.format("%.1fs", bufAheadSec)}$speedPart")
        if (!isRaw) {
            appendLine()
            append("提示：云端转码会压低码率并转为 SDR/立体声，切「清晰度 → 原画直链」可享原片高码率")
        }
    }
}

private fun formatBitrateBps(bps: Double): String =
    if (bps >= 1_000_000.0) String.format("%.2f Mbps", bps / 1_000_000.0)
    else "${(bps / 1000.0).roundToInt()} Kbps"
