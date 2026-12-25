package com.musicplayer.android

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import coil.compose.AsyncImage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.TrackDownloadManager
import com.musicplayer.android.core.audio.areTrackIdsEqual
import com.musicplayer.android.core.audio.calculateSearchRelevanceScore
import com.musicplayer.android.core.audio.searchDeduplicationKey
import com.musicplayer.android.core.audio.toAudioTrack
import com.musicplayer.android.core.database.LocalPlaylistEntity
import com.musicplayer.android.core.network.RadioStationDto
import com.musicplayer.android.core.network.SoundCloudTrackDto
import com.musicplayer.android.core.network.YouTubeTrackDto
import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import com.musicplayer.android.ui.components.*
import com.musicplayer.android.ui.screens.*
import com.musicplayer.android.core.audio.PlaybackSettingsStore
import com.musicplayer.android.core.network.AppReleaseInfo
import com.musicplayer.android.core.network.AppUpdateManager
import com.musicplayer.android.ui.theme.AppAppearanceStore
import com.musicplayer.android.ui.theme.ArtworkColorExtractor
import com.musicplayer.android.ui.theme.DarkRefTheme
import com.musicplayer.android.ui.widget.MusicWidgetProvider

enum class SearchSourceFilter(val label: String) {
    ALL("Загально"),
    LOCAL("На пристрої"),
    YOUTUBE("YouTube Music"),
    SOUNDCLOUD("SoundCloud")
}

enum class LibrarySubTab {
    ON_DEVICE,
    FAVORITES,
    PLAYLISTS
}

enum class TrackSortOrder(val labelResId: Int) {
    DEFAULT(R.string.sort_default),
    TITLE_ASC(R.string.sort_title_asc),
    TITLE_DESC(R.string.sort_title_desc),
    ARTIST_ASC(R.string.sort_artist_asc),
    DURATION_DESC(R.string.sort_duration_desc),
    DURATION_ASC(R.string.sort_duration_asc)
}

fun List<AudioTrack>.sortedByOrder(order: TrackSortOrder): List<AudioTrack> = when (order) {
    TrackSortOrder.DEFAULT -> this
    TrackSortOrder.TITLE_ASC -> this.sortedBy { it.title.lowercase() }
    TrackSortOrder.TITLE_DESC -> this.sortedByDescending { it.title.lowercase() }
    TrackSortOrder.ARTIST_ASC -> this.sortedWith(compareBy({ it.artist.lowercase() }, { it.title.lowercase() }))
    TrackSortOrder.DURATION_DESC -> this.sortedByDescending { it.durationMs }
    TrackSortOrder.DURATION_ASC -> this.sortedBy { it.durationMs }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppAppearanceStore.init(this)
        PlaybackSettingsStore.init(this)
        setContent {
            val bgColor by animateColorAsState(
                targetValue = DarkRefTheme.BackgroundDark,
                animationSpec = tween(450),
                label = "AppBackgroundTransition"
            )
            val isLightBg = DarkRefTheme.isLightMode
            androidx.compose.runtime.SideEffect {
                val argb = android.graphics.Color.argb(
                    (bgColor.alpha * 255).toInt(),
                    (bgColor.red * 255).toInt(),
                    (bgColor.green * 255).toInt(),
                    (bgColor.blue * 255).toInt()
                )
                @Suppress("DEPRECATION")
                window.statusBarColor = argb
                @Suppress("DEPRECATION")
                window.navigationBarColor = argb
                val insetsController = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                insetsController.isAppearanceLightStatusBars = isLightBg
                insetsController.isAppearanceLightNavigationBars = isLightBg
            }
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = bgColor
                ) {
                    PlayerCoreScreen()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        try {
            com.musicplayer.android.core.overlay.OverlayPillService.setAppInForeground(true)
            // Запускаємо пігулку з видимої активності (дозволено для foreground-сервісу).
            com.musicplayer.android.core.overlay.OverlayPillService.startIfEnabled(this)
        } catch (t: Throwable) {
            android.util.Log.e("MainActivity", "OverlayPillService onStart failed", t)
        }
    }

    override fun onStop() {
        try {
            com.musicplayer.android.core.overlay.OverlayPillService.setAppInForeground(false)
        } catch (t: Throwable) {
            android.util.Log.e("MainActivity", "OverlayPillService onStop failed", t)
        }
        super.onStop()
    }
}

@Composable
fun PlayerCoreScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as android.app.Application
    val viewModel: MainPlayerViewModel = viewModel(
        factory = remember {
            object : androidx.lifecycle.ViewModelProvider.Factory {
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return MainPlayerViewModel(app) as T
                }
            }
        }
    )

    // Isolated low-frequency playback states (prevents whole-screen recomposition on position ticks!)
    val currentPlayingTrack by remember(viewModel) {
        viewModel.playbackState.map { it.currentTrack }.distinctUntilChanged()
    }.collectAsState(initial = viewModel.playbackState.value.currentTrack)

    val isPlaybackPlaying by remember(viewModel) {
        viewModel.playbackState.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsState(initial = viewModel.playbackState.value.isPlaying)

    val playbackErrorMessage by remember(viewModel) {
        viewModel.playbackState.map { it.errorMessage }.distinctUntilChanged()
    }.collectAsState(initial = null)

    val isPlaybackShuffleEnabled by remember(viewModel) {
        viewModel.playbackState.map { it.shuffleModeEnabled }.distinctUntilChanged()
    }.collectAsState(initial = viewModel.playbackState.value.shuffleModeEnabled)

    val playbackRepeatMode by remember(viewModel) {
        viewModel.playbackState.map { it.repeatMode }.distinctUntilChanged()
    }.collectAsState(initial = viewModel.playbackState.value.repeatMode)

    val localTracks by viewModel.localTracks.collectAsState()
    val trendingOnlineTracks by viewModel.trendingOnlineTracks.collectAsState()
    val searchUiResults by viewModel.searchUiResults.collectAsState()
    val searchSuggestions by viewModel.searchSuggestions.collectAsState()
    val searchHistory by viewModel.searchHistory.collectAsState()
    val currentUser by viewModel.currentUser.collectAsState()
    val authStatus by viewModel.authStatusMessage.collectAsState()
    val onlineSearchError by viewModel.onlineSearchError.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()

    val audioEffectsState by viewModel.audioEffectsState.collectAsState()
    val isSleepTimerActive by viewModel.isSleepTimerActive.collectAsState()
    val sleepTimerRemainingSeconds by viewModel.sleepTimerRemainingSeconds.collectAsState()
    val localFavorites by viewModel.localFavorites.collectAsState()
    val playHistory by viewModel.playHistory.collectAsState()
    val localPlaylists by viewModel.localPlaylists.collectAsState()
    val homeSimilarTracks by viewModel.homeSimilarTracks.collectAsState()
    val homeSimilarSeedTitle by viewModel.homeSimilarSeedTitle.collectAsState()
    val isHomeSimilarLoading by viewModel.isHomeSimilarLoading.collectAsState()
    val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsState()
    val cachedTracks by viewModel.cachedTracks.collectAsState()
    val curatedPlaylists by viewModel.curatedPlaylists.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    // Navigation and Dialog States
    var currentTab by remember { mutableStateOf(NavigationTab.HOME) }
    var showAccountDialog by remember { mutableStateOf(false) }
    var showEqualizerDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showWhatsNewDialog by remember { mutableStateOf(AppUpdateManager.shouldShowWhatsNew(context)) }
    var availableRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var updateDownloadProgress by remember { mutableFloatStateOf(0f) }
    var pendingApkToInstall by remember { mutableStateOf<java.io.File?>(null) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (AppUpdateManager.canInstallPackages(context)) {
            val apk = pendingApkToInstall ?: AppUpdateManager.consumePendingInstallApk(context)
            pendingApkToInstall = null
            if (apk != null && apk.exists()) {
                if (!AppUpdateManager.launchApkInstaller(context, apk)) {
                    Toast.makeText(context, "Не вдалося відкрити інсталятор оновлення", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Resume pending update APK install if returning after granting permission, then check GitHub Releases (once per 24h)
    LaunchedEffect(Unit) {
        if (AppUpdateManager.canInstallPackages(context)) {
            val pendingApk = AppUpdateManager.consumePendingInstallApk(context)
            if (pendingApk != null) {
                if (!AppUpdateManager.launchApkInstaller(context, pendingApk)) {
                    Toast.makeText(context, "Не вдалося відкрити інсталятор оновлення", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val release = AppUpdateManager.checkForUpdate(context, force = false)
        if (release != null) {
            availableRelease = release
        }
    }
    var showExternalPlaylistsDialog by remember { mutableStateOf(false) }
    var showNowPlayingSheet by remember { mutableStateOf(false) }
    var similarTracksSeedTrack by remember { mutableStateOf<AudioTrack?>(null) }
    var tracksToAddToPlaylist by remember { mutableStateOf<List<AudioTrack>?>(null) }
    var pendingDeleteTracks by remember { mutableStateOf<List<AudioTrack>?>(null) }
    var pendingSystemDeleteTracks by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var pendingDeletePlaylist by remember { mutableStateOf<LocalPlaylistEntity?>(null) }

    // Search and Selection States
    var unifiedSearchQuery by remember { mutableStateOf("") }
    var isSearchExpanded by remember { mutableStateOf(false) }
    var searchSourceFilter by remember { mutableStateOf(SearchSourceFilter.ALL) }
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var selectedTrackIds by remember { mutableStateOf(setOf<String>()) }
    var currentRadioIndex by remember { mutableStateOf(0) }
    var expandedPlaylistId by remember { mutableStateOf<Long?>(null) }
    var newPlaylistNameInput by remember { mutableStateOf("") }
    var librarySubTab by remember { mutableStateOf(LibrarySubTab.ON_DEVICE) }
    var librarySearchQuery by remember { mutableStateOf("") }
    var isLibrarySearchVisible by remember { mutableStateOf(false) }
    var trackSortOrder by remember { mutableStateOf(TrackSortOrder.DEFAULT) }

    val validDownloadedEntities = remember(cachedTracks) {
        cachedTracks.filter { it.hasValidDownloadedFile() }
    }
    val onDeviceTrackEntries = remember(localTracks, validDownloadedEntities) {
        val fromMediaStore = localTracks.map { local ->
            TrackDownloadManager.enrichLocalTrackWithCachedArtwork(local, validDownloadedEntities)
        }
        val extraAppDownloads = validDownloadedEntities.filter { entity ->
            localTracks.none { local -> TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, local) }
        }.map { it.toAudioTrack() to true }
        (extraAppDownloads + fromMediaStore)
    }
    val downloadedOnDeviceIdSet = remember(onDeviceTrackEntries) {
        onDeviceTrackEntries.filter { it.second }.map { it.first.id }.toHashSet()
    }
    val selectedOnDeviceTracks = remember(onDeviceTrackEntries, selectedTrackIds) {
        onDeviceTrackEntries.map { it.first }.filter { it.id in selectedTrackIds }
    }
    val filteredOnDeviceTracks = remember(
        onDeviceTrackEntries,
        librarySearchQuery,
        trackSortOrder
    ) {
        val query = librarySearchQuery.trim()
        onDeviceTrackEntries
            .asSequence()
            .map { it.first }
            .filter {
                query.isBlank() ||
                    it.title.contains(query, ignoreCase = true) ||
                    it.artist.contains(query, ignoreCase = true)
            }
            .toList()
            .sortedByOrder(trackSortOrder)
    }

    val sortedFavorites = remember(localFavorites, trackSortOrder, librarySearchQuery) {
        val query = librarySearchQuery.trim()
        localFavorites
            .map { it.toAudioTrack() }
            .filter {
                query.isBlank() ||
                    it.title.contains(query, ignoreCase = true) ||
                    it.artist.contains(query, ignoreCase = true)
            }
            .sortedByOrder(trackSortOrder)
    }
    val favoriteTrackIds = remember(localFavorites) {
        localFavorites.map { it.id }.toHashSet()
    }

    val deviceDeleteConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val pending = pendingSystemDeleteTracks
        pendingSystemDeleteTracks = emptyList()
        if (result.resultCode == Activity.RESULT_OK && pending.isNotEmpty()) {
            coroutineScope.launch {
                viewModel.completePendingDeviceTrackDeletion(pending)
                val remainingSelection = selectedTrackIds.filterNot { selId ->
                    pending.any { p -> areTrackIdsEqual(p.id, selId) }
                }.toSet()
                selectedTrackIds = remainingSelection
                if (remainingSelection.isEmpty()) isMultiSelectMode = false
                Toast.makeText(context, "Видалено з пристрою: ${pending.size}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val executeDeviceTrackDeletion: (List<AudioTrack>) -> Unit = { tracks ->
        coroutineScope.launch {
            val res = viewModel.deleteDeviceTracks(tracks)
            val pendingIds = res.pendingTracks.map { it.id }
            if (res.deletedCount > 0) {
                val immediatelyDeleted = tracks.filterNot { t -> pendingIds.any { pId -> areTrackIdsEqual(pId, t.id) } }
                val remainingSelection = selectedTrackIds.filterNot { selId ->
                    immediatelyDeleted.any { target -> areTrackIdsEqual(target.id, selId) }
                }.toSet()
                selectedTrackIds = remainingSelection
                if (remainingSelection.isEmpty() && res.pendingIntentSender == null) {
                    isMultiSelectMode = false
                }
            }
            if (res.deletedCount > 0 && res.pendingIntentSender == null) {
                Toast.makeText(context, "Видалено з пристрою: ${res.deletedCount}", Toast.LENGTH_SHORT).show()
            }
            if (res.pendingIntentSender != null) {
                pendingSystemDeleteTracks = res.pendingTracks
                try {
                    deviceDeleteConsentLauncher.launch(
                        IntentSenderRequest.Builder(res.pendingIntentSender).build()
                    )
                } catch (e: Exception) {
                    pendingSystemDeleteTracks = emptyList()
                    Toast.makeText(context, "Не вдалося відкрити системне підтвердження видалення", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Sync radio index
    LaunchedEffect(currentPlayingTrack) {
        val track = currentPlayingTrack
        if (track != null && track.isLiveStream) {
            val stations = MainPlayerViewModel.DEFAULT_UA_RADIO_STATIONS
            val idx = stations.indexOfFirst { it.name == track.title }
            if (idx >= 0) {
                currentRadioIndex = idx
            }
        }
    }

    // High-performance background search pipeline (computed on Dispatchers.Default, zero UI freeze)
    LaunchedEffect(unifiedSearchQuery, isOnline) {
        viewModel.updateSearchQuery(unifiedSearchQuery)
    }

    // Permission launcher
    val multiplePermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissionsMap ->
        val audioGranted = permissionsMap[Manifest.permission.READ_MEDIA_AUDIO] == true ||
            permissionsMap[Manifest.permission.READ_EXTERNAL_STORAGE] == true
        if (audioGranted) {
            viewModel.loadLocalTracks()
        }
    }

    LaunchedEffect(Unit) {
        val permissionsToRequest = mutableListOf<String>()
        val audioPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, audioPerm) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(audioPerm)
        } else {
            viewModel.loadLocalTracks()
        }

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }

        if (permissionsToRequest.isNotEmpty()) {
            multiplePermissionsLauncher.launch(permissionsToRequest.toTypedArray())
        }
    }

    LaunchedEffect(playbackErrorMessage) {
        val error = playbackErrorMessage
        if (!error.isNullOrBlank()) {
            Toast.makeText(context, error, Toast.LENGTH_LONG).show()
        }
    }

    val playOnlineSafely: (() -> Unit) -> Unit = { action ->
        if (isOnline) {
            action()
        } else {
            Toast.makeText(
                context,
                context.getString(R.string.offline_error_toast),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val lastSession = remember { viewModel.getLastPlayedTrack() }
    val rememberedTrack = lastSession?.first
    val rememberedPosition = lastSession?.second ?: 0L
    val currentOrRememberedTrack = currentPlayingTrack ?: rememberedTrack

    // Full adaptive palette extraction from current track artwork when enabled
    val dynamicArtworkEnabled = AppAppearanceStore.settings.dynamicArtworkAccent
    LaunchedEffect(currentOrRememberedTrack?.artworkUrl, dynamicArtworkEnabled) {
        if (dynamicArtworkEnabled) {
            val extracted = ArtworkColorExtractor.extractPalette(context, currentOrRememberedTrack?.artworkUrl)
            // If track/radio has no artwork, keep current dark dynamic palette (or safe studio dark)
            // so switching to Radio never flashes back to a previous light/white manual theme
            val safeFallback = AppAppearanceStore.dynamicPalette
                ?: com.musicplayer.android.ui.theme.ArtworkPalette(
                    backgroundArgb = 0xFF14171E.toInt(),
                    accentArgb = 0xFFE5955D.toInt()
                )
            AppAppearanceStore.applyDynamicPalette(extracted ?: safeFallback)
        } else {
            AppAppearanceStore.applyDynamicPalette(null)
        }
    }

    // Keep Home Screen Widget synchronized with current playback, controls, theme & favorite state
    LaunchedEffect(
        currentOrRememberedTrack?.id,
        currentOrRememberedTrack?.title,
        currentOrRememberedTrack?.artist,
        currentOrRememberedTrack?.artworkUrl,
        isPlaybackPlaying,
        favoriteTrackIds,
        isPlaybackShuffleEnabled,
        playbackRepeatMode,
        AppAppearanceStore.settings,
        AppAppearanceStore.dynamicPalette
    ) {
        val tr = currentOrRememberedTrack
        if (tr != null) {
            val liveState = viewModel.playbackState.value
            val dur = liveState.durationMs.takeIf { it > 0L } ?: tr.durationMs
            val pos = liveState.currentPositionMs
            val pct = if (dur > 0L) ((pos * 100L) / dur).toInt().coerceIn(0, 100) else 0
            MusicWidgetProvider.updateWidgetState(
                context = context,
                trackId = tr.id,
                title = tr.title,
                artist = tr.artist,
                artworkUrl = tr.artworkUrl,
                isPlaying = isPlaybackPlaying,
                isFavorite = tr.id in favoriteTrackIds,
                progressPercent = pct,
                audioUrl = tr.audioUrl,
                isShuffle = isPlaybackShuffleEnabled,
                repeatMode = playbackRepeatMode,
                isLiveStream = tr.isLiveStream
            )
        }
    }

    val handleTrackPlayPause: (AudioTrack, () -> Unit) -> Unit = { track, defaultStartQueue ->
        if (unifiedSearchQuery.isNotBlank()) {
            viewModel.saveSearchToHistory(unifiedSearchQuery)
        }
        val isCurrent = areTrackIdsEqual(currentPlayingTrack?.id, track.id) ||
                (currentPlayingTrack == null && areTrackIdsEqual(rememberedTrack?.id, track.id))
        if (isCurrent) {
            if (isPlaybackPlaying) viewModel.pause() else viewModel.play()
        } else {
            defaultStartQueue()
        }
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    val homeListState = rememberLazyListState()
    val featuredRowState = rememberLazyListState()
    val similarRowState = rememberLazyListState()
    val radioListState = rememberLazyListState()
    val onDeviceListState = rememberLazyListState()
    val favoritesListState = rememberLazyListState()
    val playlistsListState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    var didResetFeaturedToTop by remember { mutableStateOf(false) }

    val homeGreeting = remember(currentTab) {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        when (hour) {
            in 5..11 -> "Добрий ранок"
            in 12..17 -> "Добрий день"
            in 18..22 -> "Добрий вечір"
            else -> "Доброї ночі"
        }
    }

    val currentTabTitle = when {
        unifiedSearchQuery.isNotBlank() -> "Пошук"
        currentTab == NavigationTab.HOME -> homeGreeting
        currentTab == NavigationTab.RADIO -> "Радіоефір"
        currentTab == NavigationTab.LIBRARY -> "Бібліотека"
        else -> "Профіль"
    }

    val currentTabSubtitle = when {
        unifiedSearchQuery.isNotBlank() -> "Пошук треків і виконавців"
        currentTab == NavigationTab.HOME -> "Персональний потік"
        currentTab == NavigationTab.RADIO -> "Живі хвилі · FM"
        currentTab == NavigationTab.LIBRARY -> "Треки та плейлісти"
        else -> "Профіль і налаштування"
    }

    // Keep "Популярне зараз" anchored at index 0 when online trending tracks arrive after local scan
    LaunchedEffect(trendingOnlineTracks.isNotEmpty()) {
        if (trendingOnlineTracks.isNotEmpty() && !didResetFeaturedToTop) {
            didResetFeaturedToTop = true
            featuredRowState.scrollToItem(0)
        }
    }

    LaunchedEffect(isSearchExpanded) {
        if (isSearchExpanded) {
            kotlinx.coroutines.delay(80)
            try {
                searchFocusRequester.requestFocus()
            } catch (_: Exception) {
            }
        } else {
            keyboardController?.hide()
        }
    }

    BackHandler(enabled = currentTab == NavigationTab.LIBRARY && isMultiSelectMode) {
        isMultiSelectMode = false
        selectedTrackIds = emptySet()
    }

    BackHandler(enabled = currentTab == NavigationTab.LIBRARY && (isLibrarySearchVisible || librarySearchQuery.isNotEmpty())) {
        isLibrarySearchVisible = false
        librarySearchQuery = ""
    }

    BackHandler(enabled = unifiedSearchQuery.isNotEmpty() || isSearchExpanded) {
        unifiedSearchQuery = ""
        searchSourceFilter = SearchSourceFilter.ALL
        isSearchExpanded = false
        keyboardController?.hide()
        focusManager.clearFocus()
    }

    val density = LocalDensity.current
    var headerHeightPx by remember { mutableIntStateOf(0) }
    val headerHeightDp = if (headerHeightPx > 0) with(density) { headerHeightPx.toDp() } else 76.dp

    val listContentPadding = PaddingValues(
        top = headerHeightDp + 8.dp,
        bottom = 14.dp,
        start = 16.dp,
        end = 16.dp
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkRefTheme.BackgroundDark)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // VIEWPORT: Scrollable content underneath + Frosted-glass TopBar overlay
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // MAIN CONTENT BY SELECTED TAB OR SEARCH
            if (unifiedSearchQuery.isNotBlank()) {
                val filteredLocal = searchUiResults.localTracks
                val filteredCached = searchUiResults.cachedTracks
                val onlineResults = searchUiResults.onlineResults

                val allLocalResults = remember(filteredLocal, filteredCached) {
                    (filteredLocal + filteredCached).distinctBy { it.id }
                }
                val youtubeResults = remember(onlineResults) {
                    onlineResults.filter { it.id.startsWith("youtube_") }
                }
                val soundCloudResults = remember(onlineResults) {
                    onlineResults.filter { it.id.startsWith("soundcloud_") }
                }

                val currentDisplayCount = when (searchSourceFilter) {
                    SearchSourceFilter.ALL -> filteredLocal.size + filteredCached.size + onlineResults.size
                    SearchSourceFilter.LOCAL -> allLocalResults.size
                    SearchSourceFilter.YOUTUBE -> youtubeResults.size
                    SearchSourceFilter.SOUNDCLOUD -> soundCloudResults.size
                }

                LazyColumn(
                    state = searchListState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = listContentPadding
                ) {
                    if (searchSuggestions.isNotEmpty()) {
                        item(key = "search_suggestions_card") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = DarkRefTheme.SurfaceCard.copy(alpha = 0.85f),
                                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp)
                            ) {
                                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                    searchSuggestions.take(5).forEach { suggestion ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    unifiedSearchQuery = suggestion
                                                    viewModel.saveSearchToHistory(suggestion)
                                                    viewModel.updateSearchQuery(suggestion)
                                                    keyboardController?.hide()
                                                    focusManager.clearFocus()
                                                }
                                                .padding(horizontal = 14.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Search,
                                                contentDescription = null,
                                                tint = DarkRefTheme.TextSecondary,
                                                modifier = Modifier.size(17.dp)
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Text(
                                                text = suggestion,
                                                color = DarkRefTheme.TextPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = {
                                                    unifiedSearchQuery = suggestion
                                                    viewModel.updateSearchQuery(suggestion)
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.NorthWest,
                                                    contentDescription = "Apply suggestion",
                                                    tint = DarkRefTheme.TextSecondary.copy(alpha = 0.7f),
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item(key = "search_summary_and_filters") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Знайдено: $currentDisplayCount",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = DarkRefTheme.TextPrimary
                            )

                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SearchFilterChip(
                                    label = "Загально",
                                    isSelected = searchSourceFilter == SearchSourceFilter.ALL,
                                    selectedBgColor = DarkRefTheme.PrimaryCtaBg,
                                    selectedTextColor = DarkRefTheme.PrimaryCtaFg,
                                    unselectedBorderColor = DarkRefTheme.HairlineBorder,
                                    unselectedTextColor = DarkRefTheme.TextSecondary,
                                    onClick = { searchSourceFilter = SearchSourceFilter.ALL }
                                )

                                SearchFilterChip(
                                    label = "На пристрої",
                                    isSelected = searchSourceFilter == SearchSourceFilter.LOCAL,
                                    selectedBgColor = DarkRefTheme.AccentAmber,
                                    selectedTextColor = DarkRefTheme.PrimaryCtaFg,
                                    unselectedBorderColor = DarkRefTheme.HairlineBorder,
                                    unselectedTextColor = DarkRefTheme.TextSecondary,
                                    onClick = { searchSourceFilter = SearchSourceFilter.LOCAL }
                                )

                                SearchFilterChip(
                                    label = "YouTube Music",
                                    isSelected = searchSourceFilter == SearchSourceFilter.YOUTUBE,
                                    selectedBgColor = Color(0xFFC94A4A),
                                    selectedTextColor = Color(0xFFFAF7F2),
                                    unselectedBorderColor = Color(0x4DC94A4A),
                                    unselectedTextColor = if (DarkRefTheme.isLightMode) Color(0xFFB33232) else Color(0xFFFF6B6B),
                                    onClick = { searchSourceFilter = SearchSourceFilter.YOUTUBE }
                                )

                                SearchFilterChip(
                                    label = "SoundCloud",
                                    isSelected = searchSourceFilter == SearchSourceFilter.SOUNDCLOUD,
                                    selectedBgColor = Color(0xFFC46E3A),
                                    selectedTextColor = Color(0xFFFAF7F2),
                                    unselectedBorderColor = Color(0x4DC46E3A),
                                    unselectedTextColor = if (DarkRefTheme.isLightMode) Color(0xFFA64B14) else Color(0xFFFF9436),
                                    onClick = { searchSourceFilter = SearchSourceFilter.SOUNDCLOUD }
                                )
                            }
                        }
                    }

                    val detectedPlaylistRef = com.musicplayer.android.core.audio.ExternalPlaylistService.parsePlaylistUrlOrId(unifiedSearchQuery)
                    if (detectedPlaylistRef != null) {
                        item(key = "search_detected_playlist_banner") {
                            val srcLabel = if (detectedPlaylistRef.source == "soundcloud") "SoundCloud" else "YouTube"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(DarkRefTheme.SurfaceCard)
                                    .border(1.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                                    .clickable {
                                        viewModel.openExternalPlaylist(
                                            urlOrId = detectedPlaylistRef.canonicalUrl,
                                            sourceHint = detectedPlaylistRef.source
                                        )
                                        showExternalPlaylistsDialog = true
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                                        contentDescription = null,
                                        tint = DarkRefTheme.AccentAmber,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.playlist_detected_banner, srcLabel),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = DarkRefTheme.TextPrimary
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = DarkRefTheme.AccentAmber,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    when (searchSourceFilter) {
                        SearchSourceFilter.ALL -> {
                            if (filteredLocal.isNotEmpty()) {
                                item(key = "search_header_local") {
                                    Text(
                                        text = "${stringResource(R.string.header_on_device)} (${filteredLocal.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                }
                                items(
                                    items = filteredLocal,
                                    key = { "s_loc_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            handleTrackPlayPause(track) {
                                                viewModel.playLocalTrack(track)
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { tracksToAddToPlaylist = listOf(track) },
                                        onPlaySimilar = {
                                            similarTracksSeedTrack = track
                                            viewModel.loadSimilarTracks(track)
                                        },
                                        onTrackCardClick = {
                                            handleTrackPlayPause(track) {
                                                viewModel.playLocalTrack(track)
                                            }
                                            showNowPlayingSheet = true
                                        }
                                    )
                                }
                            }

                            if (filteredCached.isNotEmpty()) {
                                item(key = "search_header_cached") {
                                    Text(
                                        text = "💾 Кешовані треки (${filteredCached.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                }
                                items(
                                    items = filteredCached,
                                    key = { "s_cac_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            handleTrackPlayPause(track) {
                                                val idx = filteredCached.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
                                                viewModel.playQueue(filteredCached, idx)
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { tracksToAddToPlaylist = listOf(track) },
                                        onTrackCardClick = {
                                            handleTrackPlayPause(track) {
                                                val idx = filteredCached.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
                                                viewModel.playQueue(filteredCached, idx)
                                            }
                                            showNowPlayingSheet = true
                                        }
                                    )
                                }
                            }

                            if (onlineResults.isNotEmpty()) {
                                item(key = "search_header_online") {
                                    Text(
                                        text = "🌐 ${stringResource(R.string.tab_online)} (${onlineResults.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                }
                                items(
                                    items = onlineResults,
                                    key = { "s_onl_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            handleTrackPlayPause(track) {
                                                playOnlineSafely {
                                                    val idx = onlineResults.indexOf(track).coerceAtLeast(0)
                                                    viewModel.playQueue(onlineResults, idx)
                                                }
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { tracksToAddToPlaylist = listOf(track) },
                                        onTrackCardClick = {
                                            if (isCurrent) {
                                                handleTrackPlayPause(track) {}
                                                showNowPlayingSheet = true
                                            } else {
                                                playOnlineSafely {
                                                    handleTrackPlayPause(track) {
                                                        val idx = onlineResults.indexOf(track).coerceAtLeast(0)
                                                        viewModel.playQueue(onlineResults, idx)
                                                    }
                                                    showNowPlayingSheet = true
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        SearchSourceFilter.LOCAL -> {
                            if (allLocalResults.isNotEmpty()) {
                                item(key = "search_header_local_filtered") {
                                    Text(
                                        text = "${stringResource(R.string.header_on_device)} (${allLocalResults.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DarkRefTheme.AccentAmber
                                    )
                                }
                                items(
                                    items = allLocalResults,
                                    key = { "s_loc_f_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            handleTrackPlayPause(track) {
                                                viewModel.playQueue(allLocalResults, allLocalResults.indexOf(track).coerceAtLeast(0))
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { tracksToAddToPlaylist = listOf(track) },
                                        onTrackCardClick = {
                                            handleTrackPlayPause(track) {
                                                viewModel.playQueue(allLocalResults, allLocalResults.indexOf(track).coerceAtLeast(0))
                                            }
                                            showNowPlayingSheet = true
                                        }
                                    )
                                }
                            } else {
                                item(key = "search_empty_local") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "На пристрої не знайдено треків за запитом «$unifiedSearchQuery»",
                                            color = DarkRefTheme.TextSecondary,
                                            fontSize = 13.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        SearchSourceFilter.YOUTUBE -> {
                            if (youtubeResults.isNotEmpty()) {
                                item(key = "search_header_yt_filtered") {
                                    Text(
                                        text = "YouTube Music (${youtubeResults.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (DarkRefTheme.isLightMode) Color(0xFFB33232) else Color(0xFFFF6B6B)
                                    )
                                }
                                items(
                                    items = youtubeResults,
                                    key = { "s_yt_f_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            handleTrackPlayPause(track) {
                                                playOnlineSafely {
                                                    val idx = youtubeResults.indexOf(track).coerceAtLeast(0)
                                                    viewModel.playQueue(youtubeResults, idx)
                                                }
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { tracksToAddToPlaylist = listOf(track) },
                                        onTrackCardClick = {
                                            if (isCurrent) {
                                                handleTrackPlayPause(track) {}
                                                showNowPlayingSheet = true
                                            } else {
                                                playOnlineSafely {
                                                    handleTrackPlayPause(track) {
                                                        val idx = youtubeResults.indexOf(track).coerceAtLeast(0)
                                                        viewModel.playQueue(youtubeResults, idx)
                                                    }
                                                    showNowPlayingSheet = true
                                                }
                                            }
                                        }
                                    )
                                }
                            } else {
                                item(key = "search_empty_yt") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "В YouTube Music не знайдено треків за запитом «$unifiedSearchQuery»",
                                            color = DarkRefTheme.TextSecondary,
                                            fontSize = 13.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        SearchSourceFilter.SOUNDCLOUD -> {
                            if (soundCloudResults.isNotEmpty()) {
                                item(key = "search_header_sc_filtered") {
                                    Text(
                                        text = "SoundCloud (${soundCloudResults.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (DarkRefTheme.isLightMode) Color(0xFFA64B14) else Color(0xFFFF9436)
                                    )
                                }
                                items(
                                    items = soundCloudResults,
                                    key = { "s_sc_f_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            handleTrackPlayPause(track) {
                                                playOnlineSafely {
                                                    val idx = soundCloudResults.indexOf(track).coerceAtLeast(0)
                                                    viewModel.playQueue(soundCloudResults, idx)
                                                }
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { tracksToAddToPlaylist = listOf(track) },
                                        onTrackCardClick = {
                                            if (isCurrent) {
                                                handleTrackPlayPause(track) {}
                                                showNowPlayingSheet = true
                                            } else {
                                                playOnlineSafely {
                                                    handleTrackPlayPause(track) {
                                                        val idx = soundCloudResults.indexOf(track).coerceAtLeast(0)
                                                        viewModel.playQueue(soundCloudResults, idx)
                                                    }
                                                    showNowPlayingSheet = true
                                                }
                                            }
                                        }
                                    )
                                }
                            } else {
                                item(key = "search_empty_sc") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "В SoundCloud не знайдено треків за запитом «$unifiedSearchQuery»",
                                            color = DarkRefTheme.TextSecondary,
                                            fontSize = 13.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (onlineSearchError != null && onlineResults.isEmpty()) {
                        item(key = "search_online_error_banner") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = DarkRefTheme.SurfaceCard,
                                border = BorderStroke(1.dp, DarkRefTheme.AccentPink.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = null,
                                            tint = DarkRefTheme.AccentPink,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Онлайн-пошук недоступний",
                                            fontWeight = FontWeight.Bold,
                                            color = DarkRefTheme.AccentPink,
                                            fontSize = 13.sp
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = onlineSearchError ?: "Не вдалося з'єднатися з сервером.",
                                        color = DarkRefTheme.TextSecondary,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Button(
                                        onClick = { viewModel.updateSearchQuery(unifiedSearchQuery) },
                                        colors = ButtonDefaults.buttonColors(containerColor = DarkRefTheme.SurfaceCardElevated),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier.height(32.dp)
                                    ) {
                                        Text("Спробувати ще раз", color = DarkRefTheme.AccentAmber, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Crossfade(
                    targetState = currentTab,
                    animationSpec = tween(170),
                    label = "MainTabCrossfade"
                ) { activeTab ->
                    when (activeTab) {
                    NavigationTab.HOME -> {
                        // TAB 1: HOME (Featured + Similar + History + Curated Playlists + Genres)
                        val featuredTracks = remember(trendingOnlineTracks, localTracks) {
                            val raw = if (trendingOnlineTracks.isNotEmpty()) {
                                trendingOnlineTracks.take(12) + localTracks.take(4)
                            } else {
                                localTracks.take(6)
                            }
                            raw.distinctBy { it.id }
                        }
                        val recentHistory = remember(playHistory) {
                            playHistory.distinctBy { it.trackId }.take(4)
                        }
                        LaunchedEffect(featuredTracks.isNotEmpty()) {
                            if (featuredTracks.isNotEmpty() && homeListState.firstVisibleItemIndex <= 1) {
                                homeListState.scrollToItem(0)
                            }
                        }

                        LazyColumn(
                            state = homeListState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = listContentPadding
                        ) {
                            // 1. Section: New Releases / Featured Cards ("Популярне зараз" + "▶ Усі")
                            if (featuredTracks.isNotEmpty()) {
                                item(key = "home_featured_header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Популярне зараз",
                                            letterSpacing = (-0.4).sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 19.sp,
                                            color = DarkRefTheme.TextPrimary
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable {
                                                    if (isOnline) {
                                                        viewModel.playQueue(featuredTracks, 0)
                                                    } else {
                                                        val offlinePlayable = featuredTracks.filter { tr ->
                                                            tr.isLocal || downloadedTrackIds.any { id -> areTrackIdsEqual(id, tr.id) }
                                                        }
                                                        if (offlinePlayable.isNotEmpty()) {
                                                            viewModel.playQueue(offlinePlayable, 0)
                                                        } else {
                                                            playOnlineSafely {}
                                                        }
                                                    }
                                                }
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = null,
                                                tint = DarkRefTheme.AccentAmber,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "Усі",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = DarkRefTheme.AccentAmber
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    LazyRow(
                                        state = featuredRowState,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        items(
                                            items = featuredTracks,
                                            key = { "feat_${it.id}" },
                                            contentType = { "featured" }
                                        ) { track ->
                                            val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                            val isPlaying = isCurrent && isPlaybackPlaying
                                            FeaturedTrackCard(
                                                track = track,
                                                onPlay = {
                                                    val isOfflinePlayable = track.isLocal ||
                                                        downloadedTrackIds.any { areTrackIdsEqual(it, track.id) }
                                                    handleTrackPlayPause(track) {
                                                        if (isOfflinePlayable || isOnline) {
                                                            val idx = featuredTracks.indexOf(track).coerceAtLeast(0)
                                                            viewModel.playQueue(featuredTracks, idx)
                                                            showNowPlayingSheet = true
                                                        } else {
                                                            playOnlineSafely {}
                                                        }
                                                    }
                                                },
                                                isCurrentTrack = isCurrent,
                                                isPlayingThisTrack = isPlaying
                                            )
                                        }
                                    }
                                }
                            }

                            // Section: Unboxed Quick-Picks 3-row horizontal shelves ("Схоже за контекстом")
                            if (isHomeSimilarLoading || homeSimilarTracks.isNotEmpty()) {
                                item(key = "home_similar_context_section") {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Схоже за контекстом",
                                                letterSpacing = (-0.4).sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 20.sp,
                                                color = DarkRefTheme.TextPrimary
                                            )
                                            val seedTitle = homeSimilarSeedTitle
                                            if (!seedTitle.isNullOrBlank()) {
                                                Spacer(modifier = Modifier.height(2.dp))
                                                Text(
                                                    text = "На основі «$seedTitle»",
                                                    fontSize = 12.sp,
                                                    color = DarkRefTheme.AccentAmber.copy(alpha = 0.90f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }

                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (homeSimilarTracks.isNotEmpty()) {
                                                Surface(
                                                    shape = CircleShape,
                                                    color = Color.Transparent,
                                                    border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                                                    modifier = Modifier.clickable {
                                                        playOnlineSafely {
                                                            viewModel.playQueue(homeSimilarTracks, 0)
                                                            showNowPlayingSheet = true
                                                        }
                                                    }
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.PlayArrow,
                                                            contentDescription = null,
                                                            tint = DarkRefTheme.AccentAmber,
                                                            modifier = Modifier.size(15.dp)
                                                        )
                                                        Text(
                                                            text = "Мікс",
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = DarkRefTheme.TextPrimary
                                                        )
                                                    }
                                                }
                                            }

                                            IconButton(
                                                onClick = { viewModel.refreshHomeSimilarTracks(forceRefresh = true) },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                if (isHomeSimilarLoading) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(17.dp),
                                                        color = DarkRefTheme.AccentAmber,
                                                        strokeWidth = 2.dp
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Refresh,
                                                        contentDescription = "Оновити рекомендації",
                                                        tint = DarkRefTheme.TextSecondary,
                                                        modifier = Modifier.size(19.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    if (homeSimilarTracks.isNotEmpty()) {
                                        val similarColumns = remember(homeSimilarTracks) {
                                            homeSimilarTracks.distinctBy { it.id }.take(15).chunked(3)
                                        }
                                        val columnWidth = (LocalConfiguration.current.screenWidthDp.dp - 52.dp).coerceIn(272.dp, 360.dp)
                                        LazyRow(
                                            state = similarRowState,
                                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                                        ) {
                                            items(
                                                items = similarColumns,
                                                key = { col -> "sim_col_${col.first().id}" },
                                                contentType = { "similar_column" }
                                            ) { columnTracks ->
                                                Column(
                                                    modifier = Modifier.width(columnWidth)
                                                ) {
                                                    columnTracks.forEachIndexed { idx, track ->
                                                        val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                                        val isPlaying = isCurrent && isPlaybackPlaying
                                                        ContextSimilarTrackRow(
                                                            track = track,
                                                            isCurrentTrack = isCurrent,
                                                            isPlaying = isPlaying,
                                                            isFavorite = track.id in favoriteTrackIds,
                                                            showDivider = idx < columnTracks.lastIndex,
                                                            onPlay = {
                                                                handleTrackPlayPause(track) {
                                                                    playOnlineSafely {
                                                                        val playIdx = homeSimilarTracks.indexOf(track).coerceAtLeast(0)
                                                                        viewModel.playQueue(homeSimilarTracks, playIdx)
                                                                        showNowPlayingSheet = true
                                                                    }
                                                                }
                                                            },
                                                            onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                                            onDownload = { viewModel.downloadTrackToDevice(track) },
                                                            isDownloaded = downloadedTrackIds.any { areTrackIdsEqual(it, track.id) }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Recently Played
                            if (playHistory.isNotEmpty()) {
                                item(key = "home_history_header") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(R.string.header_history),
                                            letterSpacing = (-0.4).sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 20.sp,
                                            color = DarkRefTheme.TextPrimary
                                        )
                                        TextButton(onClick = { viewModel.clearPlayHistory() }) {
                                            Text(stringResource(R.string.btn_clear_history), color = DarkRefTheme.TextSecondary, fontSize = 12.sp)
                                        }
                                    }
                                }
                                items(
                                    items = recentHistory,
                                    key = { "hist_${it.trackId}" },
                                    contentType = { "track" }
                                ) { histItem ->
                                    val track = histItem.toAudioTrack()
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            handleTrackPlayPause(track) {
                                                val visibleHistory = playHistory.map { it.toAudioTrack() }.distinctBy { it.id }
                                                val orderedQueue = listOf(track) + visibleHistory.filterNot { areTrackIdsEqual(it.id, track.id) }
                                                viewModel.playQueue(orderedQueue, 0)
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onTrackCardClick = {
                                            handleTrackPlayPause(track) {
                                                val visibleHistory = playHistory.map { it.toAudioTrack() }.distinctBy { it.id }
                                                val orderedQueue = listOf(track) + visibleHistory.filterNot { areTrackIdsEqual(it.id, track.id) }
                                                viewModel.playQueue(orderedQueue, 0)
                                            }
                                            showNowPlayingSheet = true
                                        }
                                    )
                                }
                            }

                            item(key = "home_curated_playlists_section") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(R.string.header_curated_playlists),
                                            letterSpacing = (-0.4).sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 20.sp,
                                            color = DarkRefTheme.TextPrimary
                                        )
                                        TextButton(
                                            onClick = { showExternalPlaylistsDialog = true },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = "Усі YouTube",
                                                color = DarkRefTheme.AccentAmber,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }

                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        contentPadding = PaddingValues(vertical = 2.dp)
                                    ) {
                                        items(items = curatedPlaylists, key = { "cur_${it.id}" }) { curated ->
                                            val fallbackColors = curated.gradientColors.map { Color(it) }
                                                .ifEmpty { listOf(DarkRefTheme.SurfaceCardElevated, DarkRefTheme.SurfaceCard) }
                                            Box(
                                                modifier = Modifier
                                                    .width(216.dp)
                                                    .height(148.dp)
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(Brush.linearGradient(fallbackColors))
                                                    .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(16.dp))
                                                    .clickable {
                                                        viewModel.openCuratedPlaylistDetails(curated)
                                                        showExternalPlaylistsDialog = true
                                                    }
                                            ) {
                                                if (!curated.coverUrl.isNullOrBlank()) {
                                                    AsyncImage(
                                                        model = curated.coverUrl,
                                                        contentDescription = curated.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(DarkRefTheme.CardOverlayGradient)
                                                )
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .padding(14.dp),
                                                    verticalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(8.dp))
                                                                .background(Color(0xB8181411))
                                                                .border(0.75.dp, Color(0x22F3EFE6), RoundedCornerShape(8.dp))
                                                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                                        ) {
                                                            Text(
                                                                text = "Добірка",
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = DarkRefTheme.artworkOverlayTint()
                                                            )
                                                        }
                                                        Box(
                                                            modifier = Modifier
                                                                .size(32.dp)
                                                                .clip(CircleShape)
                                                                .background(Color(0xFFF3EFE6))
                                                                .clickable { viewModel.playCuratedPlaylist(curated) },
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Rounded.PlayArrow,
                                                                contentDescription = null,
                                                                tint = Color(0xFF111216),
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                    }
                                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                        Text(
                                                            text = curated.title,
                                                            fontSize = 15.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color(0xFFF3EFE6),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = curated.description,
                                                            fontSize = 12.sp,
                                                            color = Color(0xFFD6D0C6),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            item(key = "home_genres_section") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = stringResource(R.string.header_genres),
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(items = viewModel.musicGenres, key = { "genre_${it.id}" }) { genre ->
                                            val genreColors = genre.gradientColors.map { Color(it) }
                                                .ifEmpty { listOf(DarkRefTheme.AccentAmber, DarkRefTheme.AccentPrimary) }
                                            val genreIcon = when (genre.id) {
                                                "ua_hits" -> Icons.Rounded.MusicNote
                                                "pop" -> Icons.Rounded.AutoAwesome
                                                "rock" -> Icons.Rounded.ElectricBolt
                                                "hiphop" -> Icons.Rounded.Mic
                                                "lofi" -> Icons.Rounded.Headphones
                                                "edm" -> Icons.Rounded.GraphicEq
                                                "workout" -> Icons.Rounded.FitnessCenter
                                                "relax" -> Icons.Rounded.Bedtime
                                                "jazz" -> Icons.Rounded.Piano
                                                else -> Icons.Rounded.MusicNote
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(DarkRefTheme.SurfaceCard)
                                                    .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(14.dp))
                                                    .clickable {
                                                        viewModel.openGenrePlaylistDetails(genre)
                                                        showExternalPlaylistsDialog = true
                                                    }
                                                    .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(28.dp)
                                                        .clip(RoundedCornerShape(9.dp))
                                                        .background(Brush.linearGradient(genreColors)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = genreIcon,
                                                        contentDescription = null,
                                                        tint = Color(0xFFFAF7F2),
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                                Text(
                                                    text = genre.name,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = DarkRefTheme.TextPrimary
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                        }
                    }

                    NavigationTab.RADIO -> {
                        // TAB 2: STUDIO FM RADIO TUNER (PINNED INTERACTIVE DIAL) & STATIONS LIST
                        val allStations = MainPlayerViewModel.DEFAULT_UA_RADIO_STATIONS
                        LaunchedEffect(currentRadioIndex) {
                            if (allStations.isEmpty()) return@LaunchedEffect
                            val targetListIdx = (currentRadioIndex + 1).coerceIn(0, allStations.size)
                            val isVisible = radioListState.layoutInfo.visibleItemsInfo.any { it.index == targetListIdx }
                            if (!isVisible) {
                                radioListState.animateScrollToItem(targetListIdx)
                            }
                        }

                        Column(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                RadioBar(
                                    stations = allStations,
                                    currentRadioIndex = currentRadioIndex,
                                    currentTrack = currentPlayingTrack,
                                    isPlaying = isPlaybackPlaying,
                                    viewModel = viewModel,
                                    onRadioIndexChange = { currentRadioIndex = it },
                                    playOnlineSafely = playOnlineSafely
                                )
                            }

                            LazyColumn(
                                state = radioListState,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 4.dp,
                                    bottom = listContentPadding.calculateBottomPadding()
                                )
                            ) {
                                item(key = "radio_stations_header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${stringResource(R.string.radio_all_stations)} (${allStations.size})",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = DarkRefTheme.TextPrimary,
                                            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
                                        )
                                        Text(
                                            text = "FM 88.4–107.6",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = FontFamily.Monospace,
                                            color = DarkRefTheme.AccentAmber,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f))
                                                .padding(horizontal = 9.dp, vertical = 3.dp)
                                        )
                                    }
                                }

                                itemsIndexed(
                                    items = allStations,
                                    key = { _, it -> "radio_${it.stationId}" },
                                    contentType = { _, _ -> "station" }
                                ) { stationIdx, station ->
                                    val isStationCurrent = currentPlayingTrack?.title == station.name || stationIdx == currentRadioIndex
                                    val isStationPlaying = currentPlayingTrack?.title == station.name && isPlaybackPlaying
                                    RadioStationCardRow(
                                        station = station,
                                        stationIndex = stationIdx,
                                        totalStations = allStations.size,
                                        isCurrent = isStationCurrent,
                                        isPlaying = isStationPlaying,
                                        onPlayToggle = {
                                            playOnlineSafely {
                                                if (currentPlayingTrack?.title == station.name) {
                                                    if (isPlaybackPlaying) viewModel.pause() else viewModel.play()
                                                } else {
                                                    currentRadioIndex = stationIdx
                                                    viewModel.playRadioStation(station)
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    NavigationTab.LIBRARY -> {
                        // TAB 3: STUDIO LIBRARY (SLIDING CAPSULE SWITCH + COMPACT HEADER + LIGHTWEIGHT ANIMATIONS)
                        val subTabs = remember {
                            listOf(
                                Triple(LibrarySubTab.ON_DEVICE, "На пристрої", Icons.Rounded.PhoneAndroid),
                                Triple(LibrarySubTab.FAVORITES, "Улюблені", Icons.Rounded.Favorite),
                                Triple(LibrarySubTab.PLAYLISTS, "Плейлісти", Icons.AutoMirrored.Rounded.PlaylistPlay)
                            )
                        }
                        Column(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = DarkRefTheme.SurfaceCard,
                                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                BoxWithConstraints(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(4.dp)
                                ) {
                                    val tabWidth = maxWidth / subTabs.size
                                    val activeIndex = subTabs.indexOfFirst { it.first == librarySubTab }.coerceAtLeast(0)
                                    val pillOffset by animateDpAsState(
                                        targetValue = tabWidth * activeIndex,
                                        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
                                        label = "LibrarySlidingPill"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .offset(x = pillOffset)
                                            .width(tabWidth)
                                            .height(38.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(DarkRefTheme.PrimaryCtaBg)
                                    )
                                    Row(modifier = Modifier.fillMaxWidth()) {
                                        subTabs.forEach { (subTab, title, icon) ->
                                            val isSelected = librarySubTab == subTab
                                            val contentTint by animateColorAsState(
                                                targetValue = if (isSelected) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextSecondary,
                                                animationSpec = tween(160),
                                                label = "LibraryTabTint"
                                            )
                                            val iconTint by animateColorAsState(
                                                targetValue = if (isSelected) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                animationSpec = tween(160),
                                                label = "LibraryIconTint"
                                            )
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(38.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable {
                                                        if (librarySubTab != subTab) {
                                                            isLibrarySearchVisible = false
                                                            librarySearchQuery = ""
                                                        }
                                                        librarySubTab = subTab
                                                        if (subTab != LibrarySubTab.ON_DEVICE && isMultiSelectMode) {
                                                            isMultiSelectMode = false
                                                            selectedTrackIds = emptySet()
                                                        }
                                                    }
                                                    .padding(horizontal = 6.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = icon,
                                                    contentDescription = null,
                                                    tint = iconTint,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = title,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    color = contentTint,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            AnimatedContent(
                                targetState = librarySubTab,
                                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                                label = "LibrarySubTabContent",
                                modifier = Modifier.weight(1f)
                            ) { activeSubTab ->
                                val activeListState = when (activeSubTab) {
                                    LibrarySubTab.ON_DEVICE -> onDeviceListState
                                    LibrarySubTab.FAVORITES -> favoritesListState
                                    LibrarySubTab.PLAYLISTS -> playlistsListState
                                }
                                LazyColumn(
                                    state = activeListState,
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 4.dp,
                                        bottom = listContentPadding.calculateBottomPadding()
                                    )
                                ) {
                                    when (activeSubTab) {
                                        LibrarySubTab.ON_DEVICE -> {
                                            val canSearchOnDevice = onDeviceTrackEntries.size > 4 || librarySearchQuery.isNotEmpty()
                                            item(key = "library_on_device_header") {
                                                LibraryCollectionHeaderCard(
                                                    title = stringResource(R.string.header_on_device),
                                                    count = filteredOnDeviceTracks.size,
                                                    canSearch = canSearchOnDevice,
                                                    isSearchVisible = (isLibrarySearchVisible && canSearchOnDevice) || librarySearchQuery.isNotEmpty(),
                                                    onToggleSearch = {
                                                        if (isLibrarySearchVisible || librarySearchQuery.isNotEmpty()) {
                                                            isLibrarySearchVisible = false
                                                            librarySearchQuery = ""
                                                        } else {
                                                            isLibrarySearchVisible = true
                                                        }
                                                    },
                                                    hasTracks = filteredOnDeviceTracks.isNotEmpty(),
                                                    onPlayAll = { viewModel.playQueue(filteredOnDeviceTracks, 0) },
                                                    onShufflePlay = { viewModel.playQueue(filteredOnDeviceTracks.shuffled(), 0) },
                                                    trackSortOrder = trackSortOrder,
                                                    onSelectSortOrder = { trackSortOrder = it },
                                                    showMultiSelectToggle = true,
                                                    isMultiSelectMode = isMultiSelectMode,
                                                    onToggleMultiSelect = {
                                                        isMultiSelectMode = !isMultiSelectMode
                                                        if (!isMultiSelectMode) selectedTrackIds = emptySet()
                                                    }
                                                )

                                                AnimatedVisibility(
                                                    visible = (isLibrarySearchVisible && canSearchOnDevice) || librarySearchQuery.isNotEmpty(),
                                                    enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                                    exit = shrinkVertically(tween(160)) + fadeOut(tween(130))
                                                ) {
                                                    Column {
                                                        Spacer(modifier = Modifier.height(8.dp))
                                                        LibraryFilterField(
                                                            query = librarySearchQuery,
                                                            onQueryChange = { librarySearchQuery = it }
                                                        )
                                                    }
                                                }
                                            }

                                            item(key = "library_multiselect_bar") {
                                                AnimatedVisibility(
                                                    visible = isMultiSelectMode,
                                                    enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                                    exit = shrinkVertically(tween(160)) + fadeOut(tween(130))
                                                ) {
                                                    Surface(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(top = 2.dp),
                                                        shape = RoundedCornerShape(14.dp),
                                                        color = DarkRefTheme.SurfaceCardElevated,
                                                        border = BorderStroke(1.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.25f))
                                                    ) {
                                                        Column(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(12.dp),
                                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                Surface(
                                                                    shape = RoundedCornerShape(10.dp),
                                                                    color = DarkRefTheme.AccentAmber.copy(alpha = 0.15f)
                                                                ) {
                                                                    Text(
                                                                        text = "Обрано: ${selectedTrackIds.size}",
                                                                        fontSize = 12.sp,
                                                                        fontWeight = FontWeight.SemiBold,
                                                                        color = DarkRefTheme.AccentAmber,
                                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                                    )
                                                                }
                                                                val allVisibleSelected = filteredOnDeviceTracks.isNotEmpty() &&
                                                                    filteredOnDeviceTracks.all { it.id in selectedTrackIds }
                                                                TextButton(
                                                                    onClick = {
                                                                        selectedTrackIds = if (allVisibleSelected) {
                                                                            emptySet()
                                                                        } else {
                                                                            filteredOnDeviceTracks.map { it.id }.toSet()
                                                                        }
                                                                    },
                                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                                ) {
                                                                    Text(
                                                                        text = if (allVisibleSelected) stringResource(R.string.btn_deselect_all) else stringResource(R.string.btn_select_all),
                                                                        fontSize = 12.sp,
                                                                        color = DarkRefTheme.TextPrimary
                                                                    )
                                                                }
                                                            }

                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                            ) {
                                                                Button(
                                                                    enabled = selectedOnDeviceTracks.isNotEmpty(),
                                                                    onClick = { tracksToAddToPlaylist = selectedOnDeviceTracks },
                                                                    shape = RoundedCornerShape(12.dp),
                                                                    colors = ButtonDefaults.buttonColors(
                                                                        containerColor = DarkRefTheme.PrimaryCtaBg,
                                                                        disabledContainerColor = DarkRefTheme.SurfaceCard
                                                                    ),
                                                                    modifier = Modifier.weight(1f),
                                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                                                        contentDescription = null,
                                                                        tint = if (selectedOnDeviceTracks.isNotEmpty()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                        modifier = Modifier.size(16.dp)
                                                                    )
                                                                    Spacer(modifier = Modifier.width(5.dp))
                                                                    Text(
                                                                        text = "${stringResource(R.string.btn_add_to_playlist)} (${selectedOnDeviceTracks.size})",
                                                                        fontSize = 12.sp,
                                                                        color = if (selectedOnDeviceTracks.isNotEmpty()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                        fontWeight = FontWeight.Bold,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                }

                                                                Button(
                                                                    enabled = selectedOnDeviceTracks.isNotEmpty(),
                                                                    onClick = { pendingDeleteTracks = selectedOnDeviceTracks },
                                                                    shape = RoundedCornerShape(12.dp),
                                                                    colors = ButtonDefaults.buttonColors(
                                                                        containerColor = DarkRefTheme.AccentPink,
                                                                        disabledContainerColor = DarkRefTheme.SurfaceCard
                                                                    ),
                                                                    modifier = Modifier.weight(1f),
                                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.Rounded.DeleteOutline,
                                                                        contentDescription = null,
                                                                        tint = if (selectedOnDeviceTracks.isNotEmpty()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                        modifier = Modifier.size(16.dp)
                                                                    )
                                                                    Spacer(modifier = Modifier.width(5.dp))
                                                                    Text(
                                                                        text = "${stringResource(R.string.btn_delete)} (${selectedOnDeviceTracks.size})",
                                                                        fontSize = 12.sp,
                                                                        color = if (selectedOnDeviceTracks.isNotEmpty()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                        fontWeight = FontWeight.Bold,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            if (filteredOnDeviceTracks.isEmpty()) {
                                                item(key = "empty_local_tracks") {
                                                    LibraryEmptyState(
                                                        icon = Icons.Rounded.PhoneAndroid,
                                                        title = "На пристрої не знайдено аудіофайлів",
                                                        subtitle = "Перевірте дозволи на доступ до сховища, завантажте треки з пошуку або очистіть фільтр"
                                                    )
                                                }
                                            } else {
                                                items(
                                                    items = filteredOnDeviceTracks,
                                                    key = { "loc_${it.id}" },
                                                    contentType = { "track" }
                                                ) { track ->
                                                    val isSelected = track.id in selectedTrackIds
                                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                                    val isPlaying = isCurrent && isPlaybackPlaying
                                                    val isDownloaded = downloadedOnDeviceIdSet.contains(track.id)
                                                    TrackItemRow(
                                                        track = track,
                                                        onPlay = {
                                                            if (isMultiSelectMode) {
                                                                selectedTrackIds = if (isSelected) selectedTrackIds - track.id else selectedTrackIds + track.id
                                                            } else {
                                                                handleTrackPlayPause(track) {
                                                                    viewModel.playQueue(
                                                                        filteredOnDeviceTracks,
                                                                        filteredOnDeviceTracks.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
                                                                    )
                                                                }
                                                            }
                                                        },
                                                        isSelectionMode = isMultiSelectMode,
                                                        isSelected = isSelected,
                                                        isFavorite = track.id in favoriteTrackIds,
                                                        isDownloaded = isDownloaded,
                                                        isCurrentTrack = isCurrent,
                                                        isPlayingThisTrack = isPlaying,
                                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                                        onToggleSelect = {
                                                            selectedTrackIds = if (isSelected) selectedTrackIds - track.id else selectedTrackIds + track.id
                                                        },
                                                        onAddToPlaylist = { tracksToAddToPlaylist = listOf(track) },
                                                        onPlaySimilar = {
                                                            similarTracksSeedTrack = track
                                                            viewModel.loadSimilarTracks(track)
                                                        },
                                                        onDelete = { pendingDeleteTracks = listOf(track) },
                                                        onTrackCardClick = {
                                                            if (isMultiSelectMode) {
                                                                selectedTrackIds = if (isSelected) selectedTrackIds - track.id else selectedTrackIds + track.id
                                                            } else {
                                                                handleTrackPlayPause(track) {
                                                                    viewModel.playQueue(
                                                                        filteredOnDeviceTracks,
                                                                        filteredOnDeviceTracks.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
                                                                    )
                                                                }
                                                                showNowPlayingSheet = true
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        LibrarySubTab.FAVORITES -> {
                                            val canSearchFavorites = localFavorites.size > 4 || librarySearchQuery.isNotEmpty()
                                            item(key = "library_favorites_header") {
                                                LibraryCollectionHeaderCard(
                                                    title = stringResource(R.string.header_favorites),
                                                    count = sortedFavorites.size,
                                                    canSearch = canSearchFavorites,
                                                    isSearchVisible = (isLibrarySearchVisible && canSearchFavorites) || librarySearchQuery.isNotEmpty(),
                                                    onToggleSearch = {
                                                        if (isLibrarySearchVisible || librarySearchQuery.isNotEmpty()) {
                                                            isLibrarySearchVisible = false
                                                            librarySearchQuery = ""
                                                        } else {
                                                            isLibrarySearchVisible = true
                                                        }
                                                    },
                                                    hasTracks = sortedFavorites.isNotEmpty(),
                                                    onPlayAll = { viewModel.playQueue(sortedFavorites, 0) },
                                                    onShufflePlay = { viewModel.playQueue(sortedFavorites.shuffled(), 0) },
                                                    trackSortOrder = trackSortOrder,
                                                    onSelectSortOrder = { trackSortOrder = it }
                                                )

                                                AnimatedVisibility(
                                                    visible = (isLibrarySearchVisible && canSearchFavorites) || librarySearchQuery.isNotEmpty(),
                                                    enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                                    exit = shrinkVertically(tween(160)) + fadeOut(tween(130))
                                                ) {
                                                    Column {
                                                        Spacer(modifier = Modifier.height(8.dp))
                                                        LibraryFilterField(
                                                            query = librarySearchQuery,
                                                            onQueryChange = { librarySearchQuery = it }
                                                        )
                                                    }
                                                }
                                            }

                                            if (sortedFavorites.isEmpty()) {
                                                item(key = "empty_favorites") {
                                                    LibraryEmptyState(
                                                        icon = Icons.Rounded.FavoriteBorder,
                                                        iconTint = DarkRefTheme.AccentPink,
                                                        title = "Немає улюблених треків",
                                                        subtitle = "Натисніть іконку серця біля будь-якої пісні, щоб додати її сюди"
                                                    )
                                                }
                                            } else {
                                                items(
                                                    items = sortedFavorites,
                                                    key = { "fav_${it.id}" },
                                                    contentType = { "track" }
                                                ) { track ->
                                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                                    val isPlaying = isCurrent && isPlaybackPlaying
                                                    TrackItemRow(
                                                        track = track,
                                                        onPlay = {
                                                            handleTrackPlayPause(track) {
                                                                viewModel.playQueue(
                                                                    sortedFavorites,
                                                                    sortedFavorites.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
                                                                )
                                                            }
                                                        },
                                                        isFavorite = true,
                                                        isDownloaded = track.id in downloadedTrackIds || track.id in downloadedOnDeviceIdSet,
                                                        isCurrentTrack = isCurrent,
                                                        isPlayingThisTrack = isPlaying,
                                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                                        onAddToPlaylist = { tracksToAddToPlaylist = listOf(track) },
                                                        onPlaySimilar = {
                                                            similarTracksSeedTrack = track
                                                            viewModel.loadSimilarTracks(track)
                                                        },
                                                        onTrackCardClick = {
                                                            handleTrackPlayPause(track) {
                                                                viewModel.playQueue(
                                                                    sortedFavorites,
                                                                    sortedFavorites.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
                                                                )
                                                            }
                                                            showNowPlayingSheet = true
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        LibrarySubTab.PLAYLISTS -> {
                                            item(key = "library_external_playlists_cta") {
                                                val (extInteraction, extScale) = rememberTactilePressScale(0.975f)
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .graphicsLayer {
                                                            scaleX = extScale
                                                            scaleY = extScale
                                                        }
                                                        .clip(RoundedCornerShape(16.dp))
                                                        .background(DarkRefTheme.SurfaceCard)
                                                        .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(16.dp))
                                                        .clickable(
                                                            interactionSource = extInteraction,
                                                            indication = LocalIndication.current
                                                        ) { showExternalPlaylistsDialog = true }
                                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(38.dp)
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f)),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                                                contentDescription = null,
                                                                tint = DarkRefTheme.AccentAmber,
                                                                modifier = Modifier.size(20.dp)
                                                            )
                                                        }
                                                        Column {
                                                            Text(
                                                                text = stringResource(R.string.playlist_import_btn),
                                                                fontSize = 14.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = DarkRefTheme.TextPrimary
                                                            )
                                                            Text(
                                                                text = "Пошук або посилання з YouTube",
                                                                fontSize = 11.5.sp,
                                                                color = DarkRefTheme.TextSecondary
                                                            )
                                                        }
                                                    }
                                                    Icon(
                                                        imageVector = Icons.Rounded.PlayArrow,
                                                        contentDescription = null,
                                                        tint = DarkRefTheme.AccentAmber,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }

                                            item(key = "library_playlists_header") {
                                                var isCreatePlaylistExpanded by remember { mutableStateOf(false) }
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 6.dp, bottom = 2.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            Text(
                                                                text = stringResource(R.string.header_playlists),
                                                                fontWeight = FontWeight.Bold,
                                                                fontSize = 16.sp,
                                                                color = DarkRefTheme.TextPrimary
                                                            )
                                                            Text(
                                                                text = "${localPlaylists.size}",
                                                                fontSize = 12.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = DarkRefTheme.AccentAmber,
                                                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                                                                modifier = Modifier
                                                                    .clip(CircleShape)
                                                                    .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f))
                                                                    .padding(horizontal = 9.dp, vertical = 2.dp)
                                                            )
                                                        }

                                                        Surface(
                                                            onClick = { isCreatePlaylistExpanded = !isCreatePlaylistExpanded },
                                                            shape = CircleShape,
                                                            color = if (isCreatePlaylistExpanded) DarkRefTheme.SurfaceCardElevated else DarkRefTheme.PrimaryCtaBg
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = if (isCreatePlaylistExpanded) Icons.Rounded.Close else Icons.Rounded.Add,
                                                                    contentDescription = null,
                                                                    tint = if (isCreatePlaylistExpanded) DarkRefTheme.TextSecondary else DarkRefTheme.PrimaryCtaFg,
                                                                    modifier = Modifier.size(15.dp)
                                                                )
                                                                Text(
                                                                    text = if (isCreatePlaylistExpanded) "Сховати" else "Новий",
                                                                    fontSize = 12.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = if (isCreatePlaylistExpanded) DarkRefTheme.TextPrimary else DarkRefTheme.PrimaryCtaFg
                                                                )
                                                            }
                                                        }
                                                    }

                                                    AnimatedVisibility(
                                                        visible = isCreatePlaylistExpanded,
                                                        enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                                        exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            OutlinedTextField(
                                                                value = newPlaylistNameInput,
                                                                onValueChange = { newPlaylistNameInput = it },
                                                                placeholder = {
                                                                    Text(
                                                                        text = stringResource(R.string.new_playlist_hint),
                                                                        fontSize = 12.5.sp,
                                                                        color = DarkRefTheme.TextMuted
                                                                    )
                                                                },
                                                                modifier = Modifier.weight(1f),
                                                                singleLine = true,
                                                                shape = RoundedCornerShape(12.dp),
                                                                colors = OutlinedTextFieldDefaults.colors(
                                                                    focusedTextColor = DarkRefTheme.TextPrimary,
                                                                    unfocusedTextColor = DarkRefTheme.TextPrimary,
                                                                    focusedBorderColor = DarkRefTheme.AccentAmber,
                                                                    unfocusedBorderColor = DarkRefTheme.HairlineBorder,
                                                                    focusedContainerColor = DarkRefTheme.SurfaceCard,
                                                                    unfocusedContainerColor = DarkRefTheme.SurfaceCard
                                                                )
                                                            )
                                                            Button(
                                                                enabled = newPlaylistNameInput.isNotBlank(),
                                                                onClick = {
                                                                    if (newPlaylistNameInput.isNotBlank()) {
                                                                        val name = newPlaylistNameInput.trim()
                                                                        viewModel.createPlaylist(name)
                                                                        newPlaylistNameInput = ""
                                                                        isCreatePlaylistExpanded = false
                                                                        Toast.makeText(context, "Плейліст «$name» створено", Toast.LENGTH_SHORT).show()
                                                                    }
                                                                },
                                                                shape = RoundedCornerShape(12.dp),
                                                                colors = ButtonDefaults.buttonColors(
                                                                    containerColor = DarkRefTheme.PrimaryCtaBg,
                                                                    disabledContainerColor = DarkRefTheme.SurfaceCardElevated
                                                                ),
                                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                                                modifier = Modifier.height(50.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.Add,
                                                                    contentDescription = null,
                                                                    tint = if (newPlaylistNameInput.isNotBlank()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                    modifier = Modifier.size(16.dp)
                                                                )
                                                                Spacer(modifier = Modifier.width(4.dp))
                                                                Text(
                                                                    text = stringResource(R.string.btn_create),
                                                                    fontSize = 12.5.sp,
                                                                    color = if (newPlaylistNameInput.isNotBlank()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                    fontWeight = FontWeight.Bold
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            if (localPlaylists.isEmpty()) {
                                                item(key = "empty_playlists") {
                                                    LibraryEmptyState(
                                                        icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                                                        title = "Немає власних плейлістів",
                                                        subtitle = "Введіть назву вище та створіть власну добірку або збережіть плейлист з YouTube"
                                                    )
                                                }
                                            } else {
                                                items(
                                                    items = localPlaylists,
                                                    key = { "pl_${it.id}" },
                                                    contentType = { "playlist" }
                                                ) { pl ->
                                                    LocalPlaylistCard(
                                                        playlist = pl,
                                                        viewModel = viewModel,
                                                        isExpanded = expandedPlaylistId == pl.id,
                                                        onToggleExpand = {
                                                            expandedPlaylistId = if (expandedPlaylistId == pl.id) null else pl.id
                                                        },
                                                        onDelete = { pendingDeletePlaylist = pl },
                                                        onPlayAll = { viewModel.playLocalPlaylist(pl.id) }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    NavigationTab.PROFILE -> {
                        // TAB 4: MINIMAL PROFILE & QUICK TOOLS
                        val serverHostLabel = remember {
                            viewModel.getBaseUrl()
                                .removePrefix("http://")
                                .removePrefix("https://")
                                .trimEnd('/')
                        }
                        ProfileScreen(
                            currentUser = currentUser,
                            isOnline = isOnline,
                            serverHostLabel = serverHostLabel,
                            favoritesCount = localFavorites.size,
                            playlistsCount = localPlaylists.size,
                            downloadedCount = downloadedTrackIds.size,
                            localTracksCount = localTracks.size,
                            audioEffectsState = audioEffectsState,
                            isSleepTimerActive = isSleepTimerActive,
                            sleepTimerRemainingSeconds = sleepTimerRemainingSeconds,
                            contentPadding = listContentPadding,
                            onOpenAccount = { showAccountDialog = true },
                            onLogout = { viewModel.logout() },
                            onOpenEqualizer = { showEqualizerDialog = true },
                            onStartSleepTimer = { mins -> viewModel.startSleepTimer(mins) },
                            onCancelSleepTimer = { viewModel.cancelSleepTimer() },
                            onGetAudioCacheSizeBytes = { viewModel.getAudioCacheSizeBytes() },
                            onClearAudioCache = {
                                viewModel.clearAudioCache()
                                viewModel.getAudioCacheSizeBytes()
                            },
                            onOpenFavorites = {
                                librarySubTab = LibrarySubTab.FAVORITES
                                currentTab = NavigationTab.LIBRARY
                            },
                            onOpenPlaylists = {
                                librarySubTab = LibrarySubTab.PLAYLISTS
                                currentTab = NavigationTab.LIBRARY
                            },
                            onOpenOnDeviceLibrary = {
                                librarySubTab = LibrarySubTab.ON_DEVICE
                                currentTab = NavigationTab.LIBRARY
                            }
                        )
                    }
                    }
                }
            }
            }

            // TRANSLUCENT GRADIENT TOP HEADER (seamless frosted-glass fade over scrolled content, 120fps across all Android versions)
            val isSearchHeaderOpen = isSearchExpanded || unifiedSearchQuery.isNotBlank()
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .onSizeChanged { headerHeightPx = it.height }
                    .background(
                        Brush.verticalGradient(
                            0.00f to DarkRefTheme.BackgroundDark.copy(alpha = if (isSearchHeaderOpen) 0.97f else 0.93f),
                            0.74f to DarkRefTheme.BackgroundDark.copy(alpha = if (isSearchHeaderOpen) 0.92f else 0.76f),
                            1.00f to Color.Transparent
                        )
                    )
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
            ) {
                AppTopBar(
                    currentUser = currentUser,
                    isOnline = isOnline,
                    onAccountClick = { showAccountDialog = true },
                    tabTitle = currentTabTitle,
                    subtitle = currentTabSubtitle,
                    isSearchExpanded = isSearchExpanded || unifiedSearchQuery.isNotBlank(),
                    onSearchToggleClick = if (currentTab == NavigationTab.PROFILE) null else {
                        {
                            if (isSearchExpanded || unifiedSearchQuery.isNotBlank()) {
                                unifiedSearchQuery = ""
                                searchSourceFilter = SearchSourceFilter.ALL
                                viewModel.searchYouTube("")
                                viewModel.searchSoundCloud("")
                                isSearchExpanded = false
                                keyboardController?.hide()
                                focusManager.clearFocus()
                            } else {
                                isSearchExpanded = true
                            }
                        }
                    }
                )

                AnimatedVisibility(
                    visible = isSearchExpanded || unifiedSearchQuery.isNotBlank(),
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = unifiedSearchQuery,
                            onValueChange = { unifiedSearchQuery = it },
                            placeholder = {
                                Text(
                                    stringResource(R.string.search_placeholder),
                                    fontSize = 13.5.sp,
                                    color = DarkRefTheme.TextMuted
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp, bottom = 2.dp)
                                .focusRequester(searchFocusRequester),
                            shape = RoundedCornerShape(14.dp),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    val trimmed = unifiedSearchQuery.trim()
                                    if (trimmed.isNotBlank()) {
                                        viewModel.saveSearchToHistory(trimmed)
                                    }
                                    keyboardController?.hide()
                                    focusManager.clearFocus()
                                }
                            ),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "Search",
                                    tint = if (unifiedSearchQuery.isNotEmpty()) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            trailingIcon = {
                                IconButton(onClick = {
                                    unifiedSearchQuery = ""
                                    searchSourceFilter = SearchSourceFilter.ALL
                                    viewModel.searchYouTube("")
                                    viewModel.searchSoundCloud("")
                                    isSearchExpanded = false
                                    keyboardController?.hide()
                                    focusManager.clearFocus()
                                }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Close Search",
                                        tint = DarkRefTheme.TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = DarkRefTheme.TextPrimary,
                                unfocusedTextColor = DarkRefTheme.TextPrimary,
                                focusedContainerColor = DarkRefTheme.SurfaceCard,
                                unfocusedContainerColor = DarkRefTheme.SurfaceCard,
                                focusedBorderColor = DarkRefTheme.AccentAmber,
                                unfocusedBorderColor = DarkRefTheme.HairlineBorder,
                                cursorColor = DarkRefTheme.AccentAmber
                            )
                        )

                        if (unifiedSearchQuery.isBlank() && searchHistory.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = DarkRefTheme.SurfaceCardElevated,
                                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp, bottom = 2.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(R.string.search_history_title),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = DarkRefTheme.TextSecondary
                                        )
                                        Text(
                                            text = stringResource(R.string.search_history_clear),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = DarkRefTheme.AccentAmber,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable { viewModel.clearSearchHistory() }
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        items(
                                            items = searchHistory.take(6),
                                            key = { "hist_$it" }
                                        ) { historyItem ->
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = DarkRefTheme.SurfaceCard,
                                                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(6.dp))
                                                            .clickable {
                                                                unifiedSearchQuery = historyItem
                                                                viewModel.saveSearchToHistory(historyItem)
                                                                viewModel.updateSearchQuery(historyItem)
                                                            }
                                                            .padding(top = 2.dp, bottom = 2.dp, end = 4.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.History,
                                                            contentDescription = null,
                                                            tint = DarkRefTheme.AccentAmber,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text(
                                                            text = historyItem,
                                                            fontSize = 12.5.sp,
                                                            color = DarkRefTheme.TextPrimary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.widthIn(max = 160.dp)
                                                        )
                                                    }
                                                    IconButton(
                                                        onClick = { viewModel.removeSearchHistoryItem(historyItem) },
                                                        modifier = Modifier.size(24.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Close,
                                                            contentDescription = stringResource(R.string.search_history_remove),
                                                            tint = DarkRefTheme.TextMuted,
                                                            modifier = Modifier.size(13.dp)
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
        }

        // BOTTOM DOCK (MiniPlayer + BottomNavBar — solid surface, zero alpha overlay overdraw)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkRefTheme.BackgroundDark)
        ) {
            if (currentOrRememberedTrack != null) {
                Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    IsolatedMiniPlayer(
                        viewModel = viewModel,
                        currentOrRememberedTrack = currentOrRememberedTrack,
                        rememberedPosition = rememberedPosition,
                        isSleepTimerActive = isSleepTimerActive,
                        sleepTimerRemainingSeconds = sleepTimerRemainingSeconds,
                        isFavorite = currentOrRememberedTrack.id in favoriteTrackIds,
                        onExpandNowPlaying = { showNowPlayingSheet = true }
                    )
                }
            }

            BottomNavBar(
                selectedTab = currentTab,
                onTabSelected = {
                    currentTab = it
                    unifiedSearchQuery = ""
                    searchSourceFilter = SearchSourceFilter.ALL
                    isSearchExpanded = false
                    keyboardController?.hide()
                    focusManager.clearFocus()
                }
            )
        }
    }

    // MODAL DIALOGS
    if (showAccountDialog) {
        AuthDialog(
            viewModel = viewModel,
            currentUser = currentUser,
            authStatus = authStatus,
            onDismiss = { showAccountDialog = false }
        )
    }

    if (showEqualizerDialog) {
        EqualizerDialog(
            viewModel = viewModel,
            audioEffectsState = audioEffectsState,
            onDismiss = { showEqualizerDialog = false }
        )
    }

    if (showWhatsNewDialog && availableRelease == null) {
        val currentVersion = remember { AppUpdateManager.getCurrentVersionName(context) }
        AlertDialog(
            onDismissRequest = {
                AppUpdateManager.markWhatsNewSeen(context)
                showWhatsNewDialog = false
            },
            containerColor = DarkRefTheme.SurfaceCard,
            shape = RoundedCornerShape(22.dp),
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Що нового у v$currentVersion",
                        color = DarkRefTheme.TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            AppUpdateManager.markWhatsNewSeen(context)
                            showWhatsNewDialog = false
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Закрити",
                            tint = DarkRefTheme.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppUpdateManager.CURRENT_CHANGELOG_ITEMS.forEach { item ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = "•",
                                color = DarkRefTheme.AccentAmber,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = item,
                                color = DarkRefTheme.TextSecondary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    availableRelease?.let { release ->
        AlertDialog(
            onDismissRequest = { if (!isDownloadingUpdate) availableRelease = null },
            containerColor = DarkRefTheme.SurfaceCard,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "Доступне оновлення ${release.tagName}",
                    color = DarkRefTheme.TextPrimary,
                    fontWeight = FontWeight.ExtraBold
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = release.changelog.take(1500),
                        color = DarkRefTheme.TextSecondary,
                        fontSize = 13.sp
                    )
                    if (isDownloadingUpdate) {
                        LinearProgressIndicator(
                            progress = { updateDownloadProgress },
                            color = DarkRefTheme.AccentAmber,
                            trackColor = DarkRefTheme.SurfaceCardElevated,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Завантаження: ${(updateDownloadProgress * 100).toInt()}%",
                            color = DarkRefTheme.AccentAmber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isDownloadingUpdate,
                    onClick = {
                        isDownloadingUpdate = true
                        updateDownloadProgress = 0f
                        coroutineScope.launch {
                            val apk = AppUpdateManager.downloadUpdateApk(
                                context = context,
                                downloadUrl = release.apkDownloadUrl,
                                expectedSizeBytes = release.apkSizeBytes
                            ) { p ->
                                mainHandler.post { updateDownloadProgress = p }
                            }
                            isDownloadingUpdate = false
                            if (apk != null) {
                                if (!AppUpdateManager.canInstallPackages(context)) {
                                    AppUpdateManager.savePendingInstallApk(context, apk)
                                    pendingApkToInstall = apk
                                    availableRelease = null
                                    Toast.makeText(
                                        context,
                                        "Дозвольте встановлення з цього джерела для завершення оновлення",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    runCatching {
                                        unknownSourcesLauncher.launch(AppUpdateManager.buildUnknownSourcesSettingsIntent(context))
                                    }.onFailure {
                                        Toast.makeText(context, "Не вдалося відкрити налаштування встановлення", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    availableRelease = null
                                    if (!AppUpdateManager.launchApkInstaller(context, apk)) {
                                        Toast.makeText(context, "Не вдалося відкрити інсталятор оновлення", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            } else {
                                Toast.makeText(context, "Не вдалося завантажити оновлення", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DarkRefTheme.PrimaryCtaBg,
                        contentColor = DarkRefTheme.PrimaryCtaFg
                    )
                ) {
                    Text(text = if (isDownloadingUpdate) "Завантаження..." else "Оновити", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                if (!isDownloadingUpdate) {
                    TextButton(onClick = { availableRelease = null }) {
                        Text("Пізніше", color = DarkRefTheme.TextSecondary)
                    }
                }
            }
        )
    }

    if (showSettingsDialog) {
        SettingsDialog(
            viewModel = viewModel,
            isSleepTimerActive = isSleepTimerActive,
            sleepTimerRemainingSeconds = sleepTimerRemainingSeconds,
            onDismiss = { showSettingsDialog = false }
        )
    }

    if (showNowPlayingSheet) {
        IsolatedNowPlayingSheet(
            viewModel = viewModel,
            localFavorites = localFavorites.map { it.toAudioTrack() },
            onDismiss = { showNowPlayingSheet = false },
            onAddToPlaylist = { track -> tracksToAddToPlaylist = listOf(track) }
        )
    }

    if (tracksToAddToPlaylist != null) {
        AddToPlaylistDialog(
            tracks = tracksToAddToPlaylist!!,
            localPlaylists = localPlaylists,
            viewModel = viewModel,
            onDismiss = { tracksToAddToPlaylist = null }
        )
    }

    if (similarTracksSeedTrack != null) {
        SimilarTracksDialog(
            seedTrack = similarTracksSeedTrack!!,
            viewModel = viewModel,
            onDismiss = { similarTracksSeedTrack = null }
        )
    }

    if (showExternalPlaylistsDialog) {
        com.musicplayer.android.ui.screens.ExternalPlaylistsDialog(
            viewModel = viewModel,
            favoriteTrackIds = favoriteTrackIds,
            onAddTrackToPlaylist = { track -> tracksToAddToPlaylist = listOf(track) },
            onPlaySimilar = { track ->
                similarTracksSeedTrack = track
                viewModel.loadSimilarTracks(track)
            },
            onDismiss = { showExternalPlaylistsDialog = false }
        )
    }

    if (pendingDeleteTracks != null) {
        val toDelete = pendingDeleteTracks!!
        val confirmBody = if (toDelete.size == 1) {
            stringResource(R.string.delete_track_confirm_single, toDelete.first().title)
        } else {
            stringResource(R.string.delete_track_confirm_multi, toDelete.size)
        }
        AlertDialog(
            onDismissRequest = { pendingDeleteTracks = null },
            containerColor = DarkRefTheme.SurfaceCardElevated,
            titleContentColor = DarkRefTheme.TextPrimary,
            textContentColor = DarkRefTheme.TextSecondary,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = DarkRefTheme.AccentPink
                )
            },
            title = { Text(stringResource(R.string.delete_track_title), fontWeight = FontWeight.Bold) },
            text = { Text(confirmBody, fontSize = 13.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteTracks = null
                        executeDeviceTrackDeletion(toDelete)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DarkRefTheme.AccentPink),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(stringResource(R.string.btn_delete), color = DarkRefTheme.PrimaryCtaFg, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteTracks = null }) {
                    Text(stringResource(R.string.btn_cancel), color = DarkRefTheme.TextSecondary)
                }
            }
        )
    }

    if (pendingDeletePlaylist != null) {
        val targetPlaylist = pendingDeletePlaylist!!
        AlertDialog(
            onDismissRequest = { pendingDeletePlaylist = null },
            containerColor = DarkRefTheme.SurfaceCardElevated,
            titleContentColor = DarkRefTheme.TextPrimary,
            textContentColor = DarkRefTheme.TextSecondary,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = DarkRefTheme.AccentPink
                )
            },
            title = { Text(stringResource(R.string.delete_playlist_title), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    stringResource(R.string.delete_playlist_confirm, targetPlaylist.name),
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeletePlaylist = null
                        viewModel.deleteLocalPlaylist(targetPlaylist.id)
                        Toast.makeText(context, "Плейліст видалено", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DarkRefTheme.AccentPink),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(stringResource(R.string.btn_delete), color = DarkRefTheme.PrimaryCtaFg, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePlaylist = null }) {
                    Text(stringResource(R.string.btn_cancel), color = DarkRefTheme.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun LibraryCollectionHeaderCard(
    title: String,
    count: Int,
    canSearch: Boolean,
    isSearchVisible: Boolean,
    onToggleSearch: () -> Unit,
    hasTracks: Boolean,
    onPlayAll: () -> Unit,
    onShufflePlay: () -> Unit,
    trackSortOrder: TrackSortOrder,
    onSelectSortOrder: (TrackSortOrder) -> Unit,
    showMultiSelectToggle: Boolean = false,
    isMultiSelectMode: Boolean = false,
    onToggleMultiSelect: (() -> Unit)? = null
) {
    val (playInteraction, playScale) = rememberTactilePressScale(0.94f)
    // Frameless Library Action Strip (no outer double box border)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (hasTracks) {
                    Surface(
                        onClick = onPlayAll,
                        interactionSource = playInteraction,
                        shape = CircleShape,
                        color = DarkRefTheme.PrimaryCtaBg,
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = playScale
                                scaleY = playScale
                            }
                            .height(36.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = DarkRefTheme.PrimaryCtaFg,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Грати ($count)",
                                fontSize = 12.sp,
                                color = DarkRefTheme.PrimaryCtaFg,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(DarkRefTheme.SurfaceCard)
                            .border(1.dp, DarkRefTheme.HairlineBorder, CircleShape)
                            .clickable { onShufflePlay() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shuffle,
                            contentDescription = stringResource(R.string.btn_shuffle),
                            tint = DarkRefTheme.AccentAmber,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = DarkRefTheme.TextPrimary
                        )
                        Text(
                            text = "$count",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = DarkRefTheme.AccentAmber,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasTracks) {
                    Box(modifier = Modifier.weight(1f, fill = false)) {
                        TrackSortButton(
                            trackSortOrder = trackSortOrder,
                            onSelectOrder = onSelectSortOrder
                        )
                    }
                }

                if (canSearch) {
                    val searchBg by animateColorAsState(
                        targetValue = if (isSearchVisible) DarkRefTheme.AccentAmber.copy(alpha = 0.18f) else DarkRefTheme.SurfaceCard,
                        animationSpec = tween(160),
                        label = "LibSearchToggleBg"
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(searchBg)
                            .border(
                                1.dp,
                                if (isSearchVisible) DarkRefTheme.AccentAmber.copy(alpha = 0.5f) else DarkRefTheme.HairlineBorder,
                                CircleShape
                            )
                            .clickable { onToggleSearch() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isSearchVisible) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.lib_search_hint),
                            tint = if (isSearchVisible) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                if (showMultiSelectToggle && onToggleMultiSelect != null) {
                    val multiSelectBg by animateColorAsState(
                        targetValue = if (isMultiSelectMode) DarkRefTheme.AccentAmber.copy(alpha = 0.18f) else DarkRefTheme.SurfaceCard,
                        animationSpec = tween(160),
                        label = "MultiSelectBg"
                    )
                    val multiSelectBorder by animateColorAsState(
                        targetValue = if (isMultiSelectMode) DarkRefTheme.AccentAmber.copy(alpha = 0.6f) else DarkRefTheme.HairlineBorder,
                        animationSpec = tween(160),
                        label = "MultiSelectBorder"
                    )
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(multiSelectBg)
                            .border(1.dp, multiSelectBorder, CircleShape)
                            .clickable { onToggleMultiSelect() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isMultiSelectMode) Icons.Rounded.Close else Icons.Rounded.Checklist,
                            contentDescription = if (isMultiSelectMode) stringResource(R.string.btn_close_selection) else stringResource(R.string.btn_select_multiple),
                            tint = if (isMultiSelectMode) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RadioStationCardRow(
    station: RadioStationDto,
    stationIndex: Int = 0,
    totalStations: Int = 1,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlayToggle: () -> Unit
) {
    val cardShape = RoundedCornerShape(16.dp)
    val (rowInteraction, rowScale) = rememberTactilePressScale(0.985f)
    val (ctaInteraction, ctaScale) = rememberTactilePressScale(0.9f)
    val cardBg by animateColorAsState(
        targetValue = if (isCurrent) DarkRefTheme.SurfaceCardElevated else DarkRefTheme.SurfaceCard,
        animationSpec = tween(180),
        label = "StationCardBg"
    )
    val cardBorder by animateColorAsState(
        targetValue = if (isCurrent) DarkRefTheme.AccentAmber.copy(alpha = 0.55f) else DarkRefTheme.HairlineBorder,
        animationSpec = tween(180),
        label = "StationCardBorder"
    )
    val titleColor by animateColorAsState(
        targetValue = if (isCurrent) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
        animationSpec = tween(180),
        label = "StationTitleColor"
    )
    val fmBadge = formatFmFrequencyForStation(stationIndex, totalStations)

    Surface(
        onClick = onPlayToggle,
        interactionSource = rowInteraction,
        shape = cardShape,
        color = cardBg,
        border = BorderStroke(
            width = 1.dp,
            color = cardBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = rowScale
                scaleY = rowScale
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isCurrent) DarkRefTheme.AccentAmber.copy(alpha = 0.16f)
                        else DarkRefTheme.SurfaceCardElevated
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isPlaying) {
                    LiveEqualizerBars(
                        isPlaying = true,
                        color = DarkRefTheme.AccentAmber,
                        width = 16.dp,
                        height = 14.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Radio,
                        contentDescription = null,
                        tint = if (isCurrent) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = station.name,
                    fontSize = 14.5.sp,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = fmBadge,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isCurrent) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (isCurrent) DarkRefTheme.AccentAmber.copy(alpha = 0.14f)
                                else DarkRefTheme.BackgroundDark
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                    Text(
                        text = station.genre ?: "Онлайн радіо",
                        fontSize = 12.sp,
                        color = DarkRefTheme.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Text(
                        text = station.codec ?: "MP3",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = DarkRefTheme.TextMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(DarkRefTheme.BackgroundDark)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = ctaScale
                        scaleY = ctaScale
                    }
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (isCurrent) DarkRefTheme.PrimaryCtaBg else DarkRefTheme.SurfaceCardElevated)
                    .clickable(
                        interactionSource = ctaInteraction,
                        indication = LocalIndication.current
                    ) { onPlayToggle() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = if (isCurrent) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun TrackSortButton(
    trackSortOrder: TrackSortOrder,
    onSelectOrder: (TrackSortOrder) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val isCustomSort = trackSortOrder != TrackSortOrder.DEFAULT
    Box {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(20.dp),
            color = if (isCustomSort) DarkRefTheme.AccentAmber.copy(alpha = 0.18f) else DarkRefTheme.SurfaceCardElevated,
            border = BorderStroke(1.dp, if (isCustomSort) DarkRefTheme.AccentAmber.copy(alpha = 0.6f) else DarkRefTheme.HairlineBorder)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                    contentDescription = stringResource(R.string.sort_button),
                    tint = if (isCustomSort) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = stringResource(trackSortOrder.labelResId),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isCustomSort) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(DarkRefTheme.SurfaceCardElevated)
        ) {
            TrackSortOrder.values().forEach { order ->
                val isCurrent = trackSortOrder == order
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (isCurrent) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = DarkRefTheme.AccentAmber,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Spacer(modifier = Modifier.size(16.dp))
                            }
                            Text(
                                text = stringResource(order.labelResId),
                                color = if (isCurrent) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    },
                    onClick = {
                        onSelectOrder(order)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun LibraryFilterField(
    query: String,
    onQueryChange: (String) -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(stringResource(R.string.lib_search_hint), fontSize = 13.sp, color = DarkRefTheme.TextMuted) },
        leadingIcon = {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = DarkRefTheme.TextMuted,
                modifier = Modifier.size(18.dp)
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.btn_close),
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = DarkRefTheme.TextPrimary,
            unfocusedTextColor = DarkRefTheme.TextPrimary,
            focusedBorderColor = DarkRefTheme.AccentAmber,
            unfocusedBorderColor = DarkRefTheme.HairlineBorder,
            focusedContainerColor = DarkRefTheme.SurfaceCard,
            unfocusedContainerColor = DarkRefTheme.SurfaceCard
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun LibraryEmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    iconTint: Color = DarkRefTheme.AccentAmber
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(28.dp)
            )
        }
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = DarkRefTheme.TextPrimary,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            fontSize = 12.5.sp,
            color = DarkRefTheme.TextSecondary,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun IsolatedMiniPlayer(
    viewModel: MainPlayerViewModel,
    currentOrRememberedTrack: AudioTrack,
    rememberedPosition: Long,
    isSleepTimerActive: Boolean,
    sleepTimerRemainingSeconds: Long,
    isFavorite: Boolean,
    onExpandNowPlaying: () -> Unit
) {
    val playbackState by viewModel.playbackState.collectAsState()
    MiniPlayer(
        playbackState = playbackState,
        currentOrRememberedTrack = currentOrRememberedTrack,
        rememberedPosition = rememberedPosition,
        isSleepTimerActive = isSleepTimerActive,
        sleepTimerRemainingSeconds = sleepTimerRemainingSeconds,
        onExpandNowPlaying = onExpandNowPlaying,
        onTogglePlayPause = {
            if (playbackState.isPlaying) viewModel.pause() else viewModel.play()
        },
        onPrevious = { viewModel.playPrevious() },
        onNext = { viewModel.playNext() },
        onToggleFavorite = { viewModel.toggleLocalFavorite(currentOrRememberedTrack) },
        isFavorite = isFavorite
    )
}

@Composable
private fun IsolatedNowPlayingSheet(
    viewModel: MainPlayerViewModel,
    localFavorites: List<AudioTrack>,
    onDismiss: () -> Unit,
    onAddToPlaylist: (AudioTrack) -> Unit
) {
    val playbackState by viewModel.playbackState.collectAsState()
    NowPlayingSheet(
        playbackState = playbackState,
        viewModel = viewModel,
        localFavorites = localFavorites,
        onDismiss = onDismiss,
        onAddToPlaylist = onAddToPlaylist
    )
}

@Composable
private fun SearchFilterChip(
    label: String,
    isSelected: Boolean,
    selectedBgColor: Color,
    selectedTextColor: Color,
    unselectedBorderColor: Color,
    unselectedTextColor: Color,
    count: Int? = null,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (isSelected) selectedBgColor else DarkRefTheme.SurfaceCard,
        border = BorderStroke(1.dp, if (isSelected) selectedBgColor else unselectedBorderColor),
        modifier = Modifier.height(30.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            val text = if (count != null && count > 0) "$label ($count)" else label
            Text(
                text = text,
                color = if (isSelected) selectedTextColor else unselectedTextColor,
                fontSize = 11.5.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}

