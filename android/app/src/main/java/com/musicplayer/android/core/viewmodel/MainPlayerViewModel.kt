package com.musicplayer.android.core.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.musicplayer.android.core.audio.AudioCacheManager
import com.musicplayer.android.core.audio.AudioEffectsManager
import com.musicplayer.android.core.audio.AudioEffectsState
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.LocalAudioScanner
import com.musicplayer.android.core.audio.LrcParser
import com.musicplayer.android.core.audio.AndroidAudioEnvelopeReader
import com.musicplayer.android.core.audio.LyricsAlignmentEngine
import com.musicplayer.android.core.audio.LyricsCandidate
import com.musicplayer.android.core.audio.LyricsFetchResult
import com.musicplayer.android.core.audio.LyricsLine
import com.musicplayer.android.core.audio.LyricsService
import com.musicplayer.android.core.audio.LyricsSource
import com.musicplayer.android.core.audio.LyricsUiState
import com.musicplayer.android.core.audio.PlaybackState
import com.musicplayer.android.core.audio.PlayerController
import com.musicplayer.android.core.audio.PlayerControllerImpl
import com.musicplayer.android.core.audio.areTrackIdsEqual
import com.musicplayer.android.core.audio.mergeYouTubeSearchResults
import com.musicplayer.android.core.audio.shouldSupplementYouTubeSearch
import com.musicplayer.android.core.audio.toAudioTrack
import com.musicplayer.android.core.database.AppDatabase
import com.musicplayer.android.core.database.CachedTrackEntity
import com.musicplayer.android.core.database.FavoriteTrackEntity
import com.musicplayer.android.core.database.LocalPlaylistEntity
import com.musicplayer.android.core.database.LocalPlaylistTrackEntity
import com.musicplayer.android.core.database.PlayHistoryEntity
import com.musicplayer.android.core.network.AddFavoriteRadioRequestDto
import com.musicplayer.android.core.network.AddFavoriteTrackRequestDto
import com.musicplayer.android.core.network.AddTrackToPlaylistRequestDto
import com.musicplayer.android.core.network.CreatePlaylistRequestDto
import com.musicplayer.android.core.network.FavoriteTrackDto
import com.musicplayer.android.core.network.LoginRequestDto
import com.musicplayer.android.core.network.MusicApiService
import com.musicplayer.android.core.network.NetworkClient
import com.musicplayer.android.core.network.NetworkConnectivityObserver
import com.musicplayer.android.core.network.PlaylistDetailDto
import com.musicplayer.android.core.network.PlaylistSummaryDto
import com.musicplayer.android.core.network.PublicOverviewDto
import com.musicplayer.android.core.network.RadioStationDto
import com.musicplayer.android.core.network.RefreshTokenRequestDto
import com.musicplayer.android.core.network.RegisterRequestDto
import com.musicplayer.android.core.network.SoundCloudTrackDto
import com.musicplayer.android.core.network.SystemReportDto
import com.musicplayer.android.core.network.TrackSourceResolver
import com.musicplayer.android.core.network.UserStatsSummaryDto
import com.musicplayer.android.core.network.YouTubeTrackDto
import com.musicplayer.android.core.session.SessionManager
import com.musicplayer.android.core.audio.calculateSearchRelevanceScore
import com.musicplayer.android.core.audio.searchDeduplicationKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Encapsulates fully ranked and deduplicated search results computed on background Dispatchers.Default.
 * Zero scoring or filtering work occurs on the Main UI thread.
 */
data class SearchUiResults(
    val query: String = "",
    val localTracks: List<AudioTrack> = emptyList(),
    val cachedTracks: List<AudioTrack> = emptyList(),
    val onlineResults: List<AudioTrack> = emptyList()
)

/**
 * Main ViewModel exposing player state, local tracks, playlists, radio stations,
 * Jamendo/Audius streaming, Room DB caching, and persistent session to the UI layer.
 */
@OptIn(FlowPreview::class)
class MainPlayerViewModel(
    application: Application,
    private val playerController: PlayerController = PlayerControllerImpl(application),
    private var apiService: MusicApiService = NetworkClient.createService(
        baseUrl = SessionManager.getInstance(application).getBaseUrl(),
        context = application
    ),
    private val sessionManager: SessionManager = SessionManager.getInstance(application)
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application,
        PlayerControllerImpl(application),
        NetworkClient.createService(
            baseUrl = SessionManager.getInstance(application).getBaseUrl(),
            context = application
        ),
        SessionManager.getInstance(application)
    )

    private val db = AppDatabase.getDatabase(application)
    private val localScanner = LocalAudioScanner(application)
    private val connectivityObserver = NetworkConnectivityObserver(application)

    // Real-time network connectivity
    val isOnline: StateFlow<Boolean> = connectivityObserver.observe()
        .stateIn(viewModelScope, SharingStarted.Lazily, connectivityObserver.isCurrentlyConnected())

    // Playback state directly from Audio Engine
    val playbackState: StateFlow<PlaybackState> = playerController.playbackState

    // Local device tracks
    private val _localTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val localTracks: StateFlow<List<AudioTrack>> = _localTracks.asStateFlow()

    // Radio stations from backend
    private val _radioStations = MutableStateFlow<List<RadioStationDto>>(emptyList())
    val radioStations: StateFlow<List<RadioStationDto>> = _radioStations.asStateFlow()

    private val _favoriteRadioStations = MutableStateFlow<List<RadioStationDto>>(emptyList())
    val favoriteRadioStations: StateFlow<List<RadioStationDto>> = _favoriteRadioStations.asStateFlow()

    private val _radioStationsByCountry = MutableStateFlow<List<RadioStationDto>>(DEFAULT_UA_RADIO_STATIONS)
    val radioStationsByCountry: StateFlow<List<RadioStationDto>> = _radioStationsByCountry.asStateFlow()

    // YouTube Music online tracks
    private val _searchedYouTubeTracks = MutableStateFlow<List<YouTubeTrackDto>>(emptyList())
    val searchedYouTubeTracks: StateFlow<List<YouTubeTrackDto>> = _searchedYouTubeTracks.asStateFlow()

    // SoundCloud online tracks
    private val _searchedSoundCloudTracks = MutableStateFlow<List<SoundCloudTrackDto>>(emptyList())
    val searchedSoundCloudTracks: StateFlow<List<SoundCloudTrackDto>> = _searchedSoundCloudTracks.asStateFlow()

    // Unified Trending / Popular online tracks (YouTube, Audius, SoundCloud)
    private val _trendingOnlineTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val trendingOnlineTracks: StateFlow<List<AudioTrack>> = _trendingOnlineTracks.asStateFlow()

    private val _onlineSearchError = MutableStateFlow<String?>(null)
    val onlineSearchError: StateFlow<String?> = _onlineSearchError.asStateFlow()

    // Playlists from backend
    private val _playlists = MutableStateFlow<List<PlaylistSummaryDto>>(emptyList())
    val playlists: StateFlow<List<PlaylistSummaryDto>> = _playlists.asStateFlow()

    // Local Room DB Playlists (100% offline & persistent)
    val localPlaylists: StateFlow<List<LocalPlaylistEntity>> = db.localPlaylistDao()
        .getAllPlaylists()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // Favorite tracks from backend
    private val _favoriteTracks = MutableStateFlow<List<FavoriteTrackDto>>(emptyList())
    val favoriteTracks: StateFlow<List<FavoriteTrackDto>> = _favoriteTracks.asStateFlow()

    // Offline / Cached tracks from Room DB
    val cachedTracks: StateFlow<List<CachedTrackEntity>> = db.cachedTrackDao()
        .getAllCachedTracks()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // Tracks physically downloaded onto device storage (excludes search/suggestion metadata rows)
    val downloadedTrackIds: StateFlow<Set<String>> = db.cachedTrackDao()
        .getAllCachedTracks()
        .map { entries ->
            entries.asSequence()
                .filter { it.hasValidDownloadedFile() }
                .map { it.id }
                .toSet()
        }
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptySet())

    // ─── Lab 5: Backend Stats & Analytics ─────────────────────────────────────
    private val _statsPeriod = MutableStateFlow("week")
    val statsPeriod: StateFlow<String> = _statsPeriod.asStateFlow()

    private val _userStatsSummary = MutableStateFlow<UserStatsSummaryDto?>(null)
    val userStatsSummary: StateFlow<UserStatsSummaryDto?> = _userStatsSummary.asStateFlow()

    private val _systemReport = MutableStateFlow<SystemReportDto?>(null)
    val systemReport: StateFlow<SystemReportDto?> = _systemReport.asStateFlow()

    private val _publicOverview = MutableStateFlow<PublicOverviewDto?>(null)
    val publicOverview: StateFlow<PublicOverviewDto?> = _publicOverview.asStateFlow()

    private val _statsLoading = MutableStateFlow(false)
    val statsLoading: StateFlow<Boolean> = _statsLoading.asStateFlow()

    private val _statsError = MutableStateFlow<String?>(null)
    val statsError: StateFlow<String?> = _statsError.asStateFlow()

    private val localToRemotePlaylistIds = java.util.concurrent.ConcurrentHashMap<Long, Int>()
    private val playlistSyncMutex = Mutex()
    private val favoriteSyncMutex = Mutex()

    private val _cachedSearchQuery = MutableStateFlow("")
    val cachedSearchQuery: StateFlow<String> = _cachedSearchQuery.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val searchedCachedTracks: StateFlow<List<CachedTrackEntity>> = _cachedSearchQuery
        .flatMapLatest { query ->
            if (query.isBlank()) {
                db.cachedTrackDao().getAllCachedTracks()
            } else {
                db.cachedTrackDao().searchCachedTracks(query.trim())
            }
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    fun searchCachedTracks(query: String) {
        _cachedSearchQuery.value = query
    }

    // Audio Effects & Hardware Equalizer
    val audioEffectsState: StateFlow<AudioEffectsState> = AudioEffectsManager.effectsState

    // Local Favorites & Play History from Room DB
    val localFavorites: StateFlow<List<FavoriteTrackEntity>> = db.favoriteTrackDao()
        .getAllFavorites()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val playHistory: StateFlow<List<PlayHistoryEntity>> = db.playHistoryDao()
        .getRecentHistory(50)
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // Auth & User Management
    private val _currentUser = MutableStateFlow<String?>(null)
    val currentUser: StateFlow<String?> = _currentUser.asStateFlow()

    private val _authStatusMessage = MutableStateFlow<String?>(null)
    val authStatusMessage: StateFlow<String?> = _authStatusMessage.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val sessionGeneration = java.util.concurrent.atomic.AtomicInteger(0)
    private val playHistoryMutex = Mutex()
    private var validateSessionJob: Job? = null
    private var loadBackendDataJob: Job? = null
    private var statsJob: Job? = null
    private var coverBackfillJob: Job? = null
    private var youtubeSearchJob: Job? = null
    private var soundCloudSearchJob: Job? = null
    private var lastPositionSaveTimeMs = 0L
    private var lastSavedQueueSignature: String? = null

    // ─── Unified multi-source search state (ТЗ Section 3) ─────────────────────
    private val _unifiedSearchResults = MutableStateFlow<List<com.musicplayer.android.core.audio.UnifiedTrack>>(emptyList())
    val unifiedSearchResults: StateFlow<List<com.musicplayer.android.core.audio.UnifiedTrack>> = _unifiedSearchResults.asStateFlow()

    private val _unifiedSearchErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val unifiedSearchErrors: StateFlow<Map<String, String>> = _unifiedSearchErrors.asStateFlow()

    private val _isUnifiedSearchOffline = MutableStateFlow(false)
    val isUnifiedSearchOffline: StateFlow<Boolean> = _isUnifiedSearchOffline.asStateFlow()

    private var unifiedSearchJob: Job? = null
    private var onlineMergeJob: Job? = null

    @Volatile
    private var musicSearchUseCaseCache: com.musicplayer.android.core.audio.MusicSearchUseCase? = null

    private fun getMusicSearchUseCase(): com.musicplayer.android.core.audio.MusicSearchUseCase {
        return musicSearchUseCaseCache ?: com.musicplayer.android.core.audio.MusicSearchUseCase(
            apiService = apiService,
            cachedTrackDao = db.cachedTrackDao(),
            isOnline = { isOnline.value }
        ).also { musicSearchUseCaseCache = it }
    }

    // ─── High-performance Background Search Pipeline ──────────────────────────
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchUiResults = MutableStateFlow(SearchUiResults())
    val searchUiResults: StateFlow<SearchUiResults> = _searchUiResults.asStateFlow()

    private val _searchSuggestions = MutableStateFlow<List<String>>(emptyList())
    val searchSuggestions: StateFlow<List<String>> = _searchSuggestions.asStateFlow()

    private val _searchHistory = MutableStateFlow(sessionManager.getSearchHistory())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    private var searchPipelineJob: Job? = null
    private var suggestionJob: Job? = null
    // ──────────────────────────────────────────────────────────────────────────

    // ─── Autoplay (Smart Queue Extension) ─────────────────────────────────────
    private val _autoplayEnabled = MutableStateFlow(sessionManager.getAutoplayEnabled())
    val autoplayEnabled: StateFlow<Boolean> = _autoplayEnabled.asStateFlow()

    private val _isLoadingAutoplay = MutableStateFlow(false)
    val isLoadingAutoplay: StateFlow<Boolean> = _isLoadingAutoplay.asStateFlow()

    private var autoplayJob: Job? = null
    // ──────────────────────────────────────────────────────────────────────────

    // ─── Synchronized Lyrics (Local .lrc + lrclib.net + Offline Cache) ───────
    private val lyricsService: LyricsService by lazy {
        LyricsService(
            httpClient = NetworkClient.getExternalOkHttpClient(application),
            cacheRootDir = application.filesDir,
            context = application
        )
    }

    private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
    val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

    val activeLyricLineIndex: StateFlow<Int> = combine(
        _lyricsState,
        playbackState.map { it.currentPositionMs }.distinctUntilChanged()
    ) { state, positionMs ->
        if (state is LyricsUiState.Ready && state.syncedLines.isNotEmpty()) {
            LrcParser.findActiveLineIndex(state.syncedLines, positionMs)
        } else {
            -1
        }
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, -1)

    private var lyricsJob: Job? = null
    private var lyricsCalibrationJob: Job? = null
    private var isLyricsPanelVisible: Boolean = false

    private data class PendingLyricsCalibration(
        val track: AudioTrack,
        val result: LyricsFetchResult.Found,
        val durationMs: Long
    )

    private var pendingCalibrationData: PendingLyricsCalibration? = null

    private data class ActiveLyricsContext(
        val trackId: String,
        val baseSyncedLines: List<LyricsLine>,
        val plainLyrics: String?,
        val source: LyricsSource,
        val isInstrumental: Boolean,
        val autoOffsetMs: Long = 0L,
        val tempoScale: Double = 1.0,
        val isAudioCalibrated: Boolean = false
    )

    private var activeLyricsContext: ActiveLyricsContext? = null
    private val lyricsSyncPrefs by lazy {
        getApplication<Application>().getSharedPreferences("lyrics_sync_offsets", Application.MODE_PRIVATE)
    }
    // ──────────────────────────────────────────────────────────────────────────

    // ─── Categories, Curated Playlists & Artists (Core Architecture) ──────────
    val musicGenres: List<com.musicplayer.android.core.audio.MusicGenre> =
        com.musicplayer.android.core.audio.CuratedMusicRepository.predefinedGenres

    private val _curatedPlaylists = MutableStateFlow<List<com.musicplayer.android.core.audio.CuratedPlaylist>>(
        com.musicplayer.android.core.audio.CuratedMusicRepository.predefinedPlaylists
    )
    val curatedPlaylists: StateFlow<List<com.musicplayer.android.core.audio.CuratedPlaylist>> = _curatedPlaylists.asStateFlow()

    val artists: StateFlow<List<com.musicplayer.android.core.audio.ArtistInfo>> = _localTracks
        .map { tracks ->
            com.musicplayer.android.core.audio.CuratedMusicRepository.extractArtists(tracks)
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val _curatedTracksLoading = MutableStateFlow(false)
    val curatedTracksLoading: StateFlow<Boolean> = _curatedTracksLoading.asStateFlow()

    // ─── External & Curated Playlist Browser / Importer ──────────────────────
    private val _playlistSearchSourceFilter = MutableStateFlow(
        com.musicplayer.android.core.audio.ExternalPlaylistSource.YOUTUBE
    )
    val playlistSearchSourceFilter: StateFlow<com.musicplayer.android.core.audio.ExternalPlaylistSource> =
        _playlistSearchSourceFilter.asStateFlow()

    private val _featuredYouTubePlaylists = MutableStateFlow<List<com.musicplayer.android.core.audio.ExternalPlaylistSummary>>(emptyList())
    val featuredYouTubePlaylists: StateFlow<List<com.musicplayer.android.core.audio.ExternalPlaylistSummary>> =
        _featuredYouTubePlaylists.asStateFlow()

    private val _isLoadingFeaturedPlaylists = MutableStateFlow(false)
    val isLoadingFeaturedPlaylists: StateFlow<Boolean> =
        _isLoadingFeaturedPlaylists.asStateFlow()

    private val _searchedExternalPlaylists = MutableStateFlow<List<com.musicplayer.android.core.audio.ExternalPlaylistSummary>>(emptyList())
    val searchedExternalPlaylists: StateFlow<List<com.musicplayer.android.core.audio.ExternalPlaylistSummary>> =
        _searchedExternalPlaylists.asStateFlow()

    private val _isSearchingExternalPlaylists = MutableStateFlow(false)
    val isSearchingExternalPlaylists: StateFlow<Boolean> = _isSearchingExternalPlaylists.asStateFlow()

    private val _externalPlaylistSearchError = MutableStateFlow<String?>(null)
    val externalPlaylistSearchError: StateFlow<String?> = _externalPlaylistSearchError.asStateFlow()

    private val _openedPlaylistDetails = MutableStateFlow<com.musicplayer.android.core.audio.ExternalPlaylistDetails?>(null)
    val openedPlaylistDetails: StateFlow<com.musicplayer.android.core.audio.ExternalPlaylistDetails?> =
        _openedPlaylistDetails.asStateFlow()

    private val _isLoadingOpenedPlaylist = MutableStateFlow(false)
    val isLoadingOpenedPlaylist: StateFlow<Boolean> = _isLoadingOpenedPlaylist.asStateFlow()

    private val _openedPlaylistError = MutableStateFlow<String?>(null)
    val openedPlaylistError: StateFlow<String?> = _openedPlaylistError.asStateFlow()

    private var externalPlaylistSearchJob: Job? = null
    private var featuredPlaylistsJob: Job? = null
    private var openPlaylistJob: Job? = null
    private var lastPlaylistSearchQuery: String = ""
    // ──────────────────────────────────────────────────────────────────────────

    // ─── Home Contextual Recommendations (Variant 2) ──────────────────
    private val _homeSimilarTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val homeSimilarTracks: StateFlow<List<AudioTrack>> = _homeSimilarTracks.asStateFlow()

    private val _homeSimilarSeedTitle = MutableStateFlow<String?>(null)
    val homeSimilarSeedTitle: StateFlow<String?> = _homeSimilarSeedTitle.asStateFlow()

    private val _isHomeSimilarLoading = MutableStateFlow(false)
    val isHomeSimilarLoading: StateFlow<Boolean> = _isHomeSimilarLoading.asStateFlow()

    private var homeSimilarJob: Job? = null
    private val homeSimilarCache = java.util.concurrent.ConcurrentHashMap<String, List<AudioTrack>>()
    // ──────────────────────────────────────────────────────────────────────────

    // ─── Similar Tracks for Any Song (Song Radio / Схожі треки) ────────────────
    private val _similarTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val similarTracks: StateFlow<List<AudioTrack>> = _similarTracks.asStateFlow()

    private val _isLoadingSimilarTracks = MutableStateFlow(false)
    val isLoadingSimilarTracks: StateFlow<Boolean> = _isLoadingSimilarTracks.asStateFlow()

    private val _selectedSimilarSeedTrack = MutableStateFlow<AudioTrack?>(null)
    val selectedSimilarSeedTrack: StateFlow<AudioTrack?> = _selectedSimilarSeedTrack.asStateFlow()

    private var similarTracksJob: Job? = null

    init {
        com.musicplayer.android.core.audio.MusicPlayerService.isUiAutoplayObserverActive = true
        // Bind SessionManager for automatic JWT refresh and wire 401 expiry fallback
        NetworkClient.bindSessionManager(sessionManager)
        NetworkClient.authInterceptor.onUnauthorizedListener = {
            handleSessionExpired()
        }

        // Restore saved player preferences
        val savedShuffle = sessionManager.getShuffleMode()
        val savedRepeat = sessionManager.getRepeatMode()
        if (savedShuffle) {
            playerController.setShuffleMode(savedShuffle)
        }
        if (savedRepeat != PlaybackState.REPEAT_MODE_OFF) {
            playerController.setRepeatMode(savedRepeat)
        }

        // Restore saved session on launch
        if (sessionManager.isLoggedIn()) {
            val savedToken = sessionManager.getToken()
            NetworkClient.authInterceptor.authToken = savedToken
            _currentUser.value = sessionManager.getUsername() ?: sessionManager.getEmail()
            _authStatusMessage.value = "Авторизовано: ${_currentUser.value}"
            validateSession()
            loadBackendData()
        }

        // Restore persisted Equalizer & Bass Boost preferences
        AudioEffectsManager.restorePersistedState(application)

        // Clean up any incomplete .tmp download files from interrupted sessions
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.musicplayer.android.core.audio.TrackDownloadManager.cleanupOrphanTempFiles(application)
        }

        // Fix #10: Debounce media changes by 1500ms to avoid 30 redundant scans per download
        loadLocalTracks()
        loadTrendingOnlineTracks()

        // Reactively hide tracks that are marked unplayable (removed, private, geo-blocked, or failed playback)
        viewModelScope.launch {
            com.musicplayer.android.core.audio.UnplayableTrackRegistry.unplayableIds.collect { blocked ->
                if (blocked.isEmpty()) return@collect
                _localTracks.update { list ->
                    list.filterNot { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id) }
                }
                _trendingOnlineTracks.update { list ->
                    list.filterNot { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id) }
                }
                _homeSimilarTracks.update { list ->
                    list.filterNot { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id) }
                }
                _similarTracks.update { list ->
                    list.filterNot { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id) }
                }
                _searchUiResults.update { res ->
                    val filteredOnline = res.onlineResults.filterNot {
                        com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id)
                    }
                    val filteredLocal = res.localTracks.filterNot {
                        com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id)
                    }
                    if (filteredOnline.size == res.onlineResults.size && filteredLocal.size == res.localTracks.size) {
                        res
                    } else {
                        res.copy(onlineResults = filteredOnline, localTracks = filteredLocal)
                    }
                }
                _openedPlaylistDetails.update { details ->
                    if (details == null) null else {
                        val filteredTracks = details.tracks.filterNot {
                            com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id)
                        }
                        if (filteredTracks.size == details.tracks.size) details else details.copy(tracks = filteredTracks)
                    }
                }
            }
        }

        // Automatic Similar Songs (Contextual Recommendations) Observer:
        // Automatically updates "Схоже за контекстом" whenever a new track plays,
        // with an 800ms debounce to prevent lag during rapid skipping.
        var currentSimilarSeedId: String? = null
        var autoSimilarJob: Job? = null
        viewModelScope.launch {
            playerController.playbackState
                .map { it.currentTrack }
                .distinctUntilChanged { old, new -> old?.id == new?.id }
                .collect { track ->
                    if (track != null) {
                        if (track.id != currentSimilarSeedId) {
                            autoSimilarJob?.cancel()
                            autoSimilarJob = launch {
                                kotlinx.coroutines.delay(800L)
                                currentSimilarSeedId = track.id
                                refreshHomeSimilarTracks(track)
                            }
                        }
                    } else if (_homeSimilarTracks.value.isEmpty()) {
                        refreshHomeSimilarTracks(null)
                    }
                }
        }
        viewModelScope.launch {
            try {
                localScanner.observeMediaChanges()
                    .debounce(1500L)
                    .collect {
                        com.musicplayer.android.core.audio.AudioArtworkFetcher.clearCache()
                        loadLocalTracks()
                    }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // Automatic Queue Persistence (only when current track or queue changes, not on every progress tick)
        viewModelScope.launch {
            playerController.playbackState
                .map { it.currentTrack to it.queue }
                .distinctUntilChanged()
                .collect { (track, queue) ->
                    if (track != null && queue.isNotEmpty()) {
                        persistQueueIfChanged(playerController.playbackState.value, track)
                    }
                }
        }

        // Automatic Play History Recording & Position Bookmarking
        var lastRecordedTrackId: String? = null
        viewModelScope.launch {
            playerController.playbackState.collect { state ->
                val track = state.currentTrack
                if (track != null) {
                    // Fix #7: Throttle disk writes to at most once per 5 seconds (not every 500ms)
                    val now = System.currentTimeMillis()
                    if ((state.currentPositionMs > 500L || state.isPlaying) &&
                        now - lastPositionSaveTimeMs >= 5_000L) {
                        lastPositionSaveTimeMs = now
                        sessionManager.saveLastPlayedTrack(track, state.currentPositionMs)
                    }
                    // Fix #15: Deduplicate history entries sequentially via mutex inside viewModelScope
                    if (state.isPlaying && track.id != lastRecordedTrackId) {
                        lastRecordedTrackId = track.id
                        val recordedPos = state.currentPositionMs
                        viewModelScope.launch(Dispatchers.IO) {
                            playHistoryMutex.withLock {
                                try {
                                    db.playHistoryDao().deleteTrackHistory(track.id)
                                    db.playHistoryDao().insertHistory(
                                        PlayHistoryEntity(
                                            trackId = track.id,
                                            title = track.title,
                                            artist = track.artist,
                                            audioUrl = track.audioUrl,
                                            artworkUrl = track.artworkUrl,
                                            durationMs = track.durationMs,
                                            lastPositionMs = recordedPos,
                                            playedAtTimestamp = System.currentTimeMillis()
                                        )
                                    )
                                    db.playHistoryDao().trimOldHistory()
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                }
                            }
                        }
                    }
                }
            }
        }

        // ─── Autoplay Observer: extend queue when last track finishes ─────────
        // Fires when:
        //   • Autoplay is ON
        //   • Repeat mode is OFF (repeat-all/one loops by itself, no need to extend)
        //   • hasNext == false (we are at the end of the queue)
        //   • The track is playing (not just paused at end)
        //   • The track is NOT a radio live stream
        var lastAutoplayTriggeredForTrackId: String? = null
        var lastAutoplayTrackId: String? = null
        var lastAutoplayRetryOnEndedDone = false
        viewModelScope.launch {
            playerController.playbackState.collect { state ->
                val track = state.currentTrack ?: return@collect
                if (track.id != lastAutoplayTrackId) {
                    lastAutoplayTrackId = track.id
                    lastAutoplayTriggeredForTrackId = null
                    lastAutoplayRetryOnEndedDone = false
                }
                val repeatOff = state.repeatMode == PlaybackState.REPEAT_MODE_OFF
                val autoplayOn = _autoplayEnabled.value
                val effectiveDuration = state.durationMs.takeIf { it > 0L } ?: track.durationMs
                val isNearEnd = effectiveDuration > 0L && state.currentPositionMs >= (effectiveDuration - 20_000L)
                val shouldRetryEnded = state.isEnded && !lastAutoplayRetryOnEndedDone
                val shouldTrigger = (track.id != lastAutoplayTriggeredForTrackId) || shouldRetryEnded

                if (autoplayOn && repeatOff && !state.hasNext &&
                    !track.isLiveStream &&
                    (state.isPlaying || state.isEnded) &&
                    (isNearEnd || state.isEnded) &&
                    shouldTrigger &&
                    autoplayJob?.isActive != true
                ) {
                    if (state.isEnded) lastAutoplayRetryOnEndedDone = true
                    lastAutoplayTriggeredForTrackId = track.id
                    triggerAutoplay(track, state.queue)
                }
            }
        }
        // ─────────────────────────────────────────────────────────────────────

        // ─── Auto-load Lyrics when current track changes ──────────────────────
        viewModelScope.launch {
            playerController.playbackState
                .map { it.currentTrack }
                .distinctUntilChanged { old, new -> old?.id == new?.id }
                .collect { track ->
                    if (track == null) {
                        lyricsJob?.cancel()
                        activeLyricsContext = null
                        _lyricsState.value = LyricsUiState.Idle
                    } else {
                        loadLyricsForTrack(track, forceRefresh = false)
                    }
                }
        }
        // ─────────────────────────────────────────────────────────────────────
    }

    private fun handleSessionExpired() {
        sessionGeneration.incrementAndGet()
        validateSessionJob?.cancel()
        validateSessionJob = null
        loadBackendDataJob?.cancel()
        loadBackendDataJob = null
        viewModelScope.launch {
            sessionManager.clearSession()
            NetworkClient.authInterceptor.authToken = null
            _currentUser.value = null
            _userStatsSummary.value = null
            _playlists.value = emptyList()
            _favoriteTracks.value = emptyList()
            _favoriteRadioStations.value = emptyList()
            localToRemotePlaylistIds.clear()
            _authStatusMessage.value = "Сесія закінчилась (401). Будь ласка, увійдіть знову"
        }
    }

    private fun validateSession() {
        val gen = sessionGeneration.get()
        validateSessionJob?.cancel()
        validateSessionJob = viewModelScope.launch {
            try {
                val resp = apiService.getCurrentUser()
                if (gen != sessionGeneration.get() || !sessionManager.isLoggedIn()) return@launch
                if (resp.isSuccessful && resp.body() != null) {
                    val user = resp.body()!!
                    _currentUser.value = user.username
                    sessionManager.saveSession(
                        token = sessionManager.getToken().orEmpty(),
                        userId = user.id,
                        username = user.username,
                        email = user.email
                    )
                } else if (resp.code() == 401) {
                    handleSessionExpired()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // If offline, keep local session cached
            }
        }
    }

    // ─── Autoplay: extend queue with similar tracks ───────────────────────────

    private fun buildAutoplayExclusions(
        currentTrack: AudioTrack,
        currentQueue: List<AudioTrack>
    ): Pair<Set<String>, Set<String>> {
        val recentHistory = playHistory.value.take(25)
        val existingIds = (currentQueue.map { it.id } + recentHistory.map { it.trackId } + currentTrack.id).toSet()
        val excludedSignatures = (
            currentQueue.map { com.musicplayer.android.core.audio.AutoplayService.buildTrackSignature(it.artist, it.title) } +
                recentHistory.map { com.musicplayer.android.core.audio.AutoplayService.buildTrackSignature(it.artist, it.title) } +
                com.musicplayer.android.core.audio.AutoplayService.buildTrackSignature(currentTrack.artist, currentTrack.title)
            ).filter { it.isNotBlank() }.toSet()
        return existingIds to excludedSignatures
    }

    private suspend fun pickOfflineAutoplayFallback(
        existingIds: Set<String>,
        excludedSignatures: Set<String>,
        limit: Int = 12
    ): List<AudioTrack> = withContext(Dispatchers.IO) {
        val cachedDownloaded = runCatching {
            db.cachedTrackDao().getDownloadedTracksSync()
                .filter { it.hasValidDownloadedFile() }
                .map { it.toAudioTrack() }
        }.getOrDefault(emptyList())
        val pool = (cachedDownloaded + _localTracks.value)
            .distinctBy {
                com.musicplayer.android.core.audio.AutoplayService.buildTrackSignature(it.artist, it.title).ifBlank { it.id }
            }
            .filterNot { candidate ->
                candidate.id in existingIds ||
                    com.musicplayer.android.core.audio.AutoplayService.buildTrackSignature(candidate.artist, candidate.title) in excludedSignatures
            }
        pool.shuffled().take(limit)
    }

    /**
     * Fetches similar tracks and appends them to the current queue.
     * Falls back to unplayed local/downloaded tracks if offline or no online matches.
     */
    private fun triggerAutoplay(currentTrack: AudioTrack, currentQueue: List<AudioTrack>) {
        autoplayJob?.cancel()
        autoplayJob = viewModelScope.launch {
            _isLoadingAutoplay.value = true
            try {
                val (existingIds, excludedSignatures) = buildAutoplayExclusions(currentTrack, currentQueue)
                var similar = com.musicplayer.android.core.audio.AutoplayService.fetchSimilarTracks(
                    currentTrack = currentTrack,
                    existingIds = existingIds,
                    limit = 12,
                    excludedSignatures = excludedSignatures
                )
                if (similar.isEmpty()) {
                    similar = pickOfflineAutoplayFallback(existingIds, excludedSignatures, limit = 12)
                }
                if (similar.isNotEmpty()) {
                    playerController.addTracksToQueue(similar)
                    android.util.Log.i("Autoplay", "Added ${similar.size} similar tracks to queue")
                    val st = playbackState.value
                    val effDur = st.durationMs.takeIf { it > 0L } ?: currentTrack.durationMs
                    if (st.isEnded || (!st.isPlaying && effDur > 0L && st.currentPositionMs >= (effDur - 2_000L))) {
                        delay(150)
                        playerController.playNext()
                    }
                } else {
                    android.util.Log.w("Autoplay", "No similar tracks found for ${currentTrack.title}")
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("Autoplay", "Failed to fetch autoplay tracks: ${e.message}")
                }
            } finally {
                if (autoplayJob === currentCoroutineContext()[Job]) {
                    _isLoadingAutoplay.value = false
                }
            }
        }
    }

    /**
     * Triggered when the user explicitly taps "Next" on the last song in the queue.
     * Fetches similar tracks (with offline fallback), appends them, and immediately advances playback.
     */
    fun playNextWithAutoplay(currentTrack: AudioTrack, currentQueue: List<AudioTrack>) {
        if (currentTrack.isLiveStream) return
        autoplayJob?.cancel()
        autoplayJob = viewModelScope.launch {
            _isLoadingAutoplay.value = true
            try {
                val (existingIds, excludedSignatures) = buildAutoplayExclusions(currentTrack, currentQueue)
                var similar = com.musicplayer.android.core.audio.AutoplayService.fetchSimilarTracks(
                    currentTrack = currentTrack,
                    existingIds = existingIds,
                    limit = 15,
                    excludedSignatures = excludedSignatures
                )
                if (similar.isEmpty()) {
                    similar = pickOfflineAutoplayFallback(existingIds, excludedSignatures, limit = 15)
                }
                if (similar.isNotEmpty()) {
                    playerController.addTracksToQueue(similar)
                    android.util.Log.i("Autoplay", "Explicit Next: appended ${similar.size} similar tracks")
                    playerController.playNext()
                } else if (currentQueue.size > 1) {
                    playerController.setQueue(currentQueue, startIndex = 0, autoPlay = true)
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("Autoplay", "Failed to fetch autoplay on Next: ${e.message}")
                }
            } finally {
                if (autoplayJob === currentCoroutineContext()[Job]) {
                    _isLoadingAutoplay.value = false
                }
            }
        }
    }


    /**
     * Loads or refreshes the contextual recommendations block on the HOME screen (Variant 2).
     * Automatically picks the best seed: current playing track, most recent history, or first favorite.
     */
    fun refreshHomeSimilarTracks(seedTrack: AudioTrack? = null, forceRefresh: Boolean = false) {
        val effectiveSeed = seedTrack
            ?: playbackState.value.currentTrack
            ?: playHistory.value.firstOrNull()?.toAudioTrack()
            ?: localFavorites.value.firstOrNull()?.toAudioTrack()
            ?: trendingOnlineTracks.value.firstOrNull()

        if (effectiveSeed == null) {
            _homeSimilarTracks.value = emptyList()
            _homeSimilarSeedTitle.value = null
            return
        }

        val (artist, title) = com.musicplayer.android.core.audio.AutoplayService.extractCleanMetadata(effectiveSeed)
        _homeSimilarSeedTitle.value = "$artist — $title"

        // 0ms instant cache hit on automatic navigation
        if (!forceRefresh) {
            val cached = homeSimilarCache[effectiveSeed.id]
                ?.filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
            if (!cached.isNullOrEmpty()) {
                _homeSimilarTracks.value = cached
                _isHomeSimilarLoading.value = false
                return
            }
        }

        homeSimilarJob?.cancel()
        homeSimilarJob = viewModelScope.launch {
            _isHomeSimilarLoading.value = true
            try {
                val results = com.musicplayer.android.core.audio.AutoplayService.fetchContextualSimilarTracks(
                    seedTrack = effectiveSeed,
                    apiService = apiService,
                    backendBaseUrl = sessionManager.getBaseUrl(),
                    limit = 16
                ).filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
                if (results.isNotEmpty()) {
                    homeSimilarCache[effectiveSeed.id] = results
                    _homeSimilarTracks.value = results
                    // Persist metadata to Room so stream resolvers know title & artist
                    try {
                        for (track in results) {
                            db.cachedTrackDao().insertMetadataIfAbsent(
                                CachedTrackEntity(
                                    id = track.id,
                                    title = track.title,
                                    artist = track.artist,
                                    localFilePath = null,
                                    originalUrl = track.audioUrl,
                                    artworkUrl = track.artworkUrl,
                                    durationMs = track.durationMs,
                                    cachedAtTimestamp = System.currentTimeMillis()
                                )
                            )
                        }
                    } catch (e: Exception) {
                        // ignore DB caching errors
                    }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("MainPlayerViewModel", "Error fetching home similar tracks: ${e.message}")
                }
            } finally {
                if (homeSimilarJob === currentCoroutineContext()[Job]) {
                    _isHomeSimilarLoading.value = false
                }
            }
        }
    }

    /**
     * Loads a list of similar tracks for the given seed track to display in UI.
     */
    fun loadSimilarTracks(seedTrack: AudioTrack) {
        if (_selectedSimilarSeedTrack.value?.id == seedTrack.id && _similarTracks.value.isNotEmpty()) {
            return
        }
        _selectedSimilarSeedTrack.value = seedTrack
        _similarTracks.value = emptyList()
        similarTracksJob?.cancel()
        similarTracksJob = viewModelScope.launch {
            _isLoadingSimilarTracks.value = true
            try {
                val results = com.musicplayer.android.core.audio.AutoplayService.fetchContextualSimilarTracks(
                    seedTrack = seedTrack,
                    apiService = apiService,
                    backendBaseUrl = sessionManager.getBaseUrl(),
                    existingIds = setOf(seedTrack.id),
                    limit = 20
                ).filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
                _similarTracks.value = results
                val upcomingIds = results.take(3).map { it.id }.filter { it.startsWith("youtube_") || it.contains("youtu") }
                com.musicplayer.android.core.audio.YouTubeExtractorService.prefetchNextTracks(upcomingIds)
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("Autoplay", "Failed to load similar tracks: ${e.message}")
                }
            } finally {
                if (similarTracksJob === currentCoroutineContext()[Job]) {
                    _isLoadingSimilarTracks.value = false
                }
            }
        }
    }

    /**
     * Creates an instant radio queue based on the seed track (seed + 20 similar songs)
     * and starts playback immediately.
     */
    fun playSimilarTracks(seedTrack: AudioTrack) {
        similarTracksJob?.cancel()
        similarTracksJob = viewModelScope.launch {
            _isLoadingSimilarTracks.value = true
            try {
                val results = com.musicplayer.android.core.audio.AutoplayService.fetchContextualSimilarTracks(
                    seedTrack = seedTrack,
                    apiService = apiService,
                    backendBaseUrl = sessionManager.getBaseUrl(),
                    existingIds = setOf(seedTrack.id),
                    limit = 20
                ).filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
                if (results.isNotEmpty()) {
                    val fullQueue = listOf(seedTrack) + results
                    playQueue(fullQueue, startIndex = 0)
                } else {
                    playTrack(seedTrack)
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("Autoplay", "Failed to play similar mix: ${e.message}")
                }
                playTrack(seedTrack)
            } finally {
                if (similarTracksJob === currentCoroutineContext()[Job]) {
                    _isLoadingSimilarTracks.value = false
                }
            }
        }
    }

    /**
     * Appends all currently loaded similar tracks to the current playback queue.
     */
    fun addLoadedSimilarTracksToQueue() {
        val tracks = _similarTracks.value
        if (tracks.isNotEmpty()) {
            tracks.forEach { playerController.addToQueue(it) }
        }
    }

    fun clearSimilarTracks() {
        _selectedSimilarSeedTrack.value = null
        _similarTracks.value = emptyList()
    }

    /** Toggle the Autoplay setting and persist it. */
    fun toggleAutoplay() {
        val next = !_autoplayEnabled.value
        _autoplayEnabled.value = next
        sessionManager.saveAutoplayEnabled(next)
    }

    /** Set Autoplay explicitly and persist it. */
    fun setAutoplayEnabled(enabled: Boolean) {
        _autoplayEnabled.value = enabled
        sessionManager.saveAutoplayEnabled(enabled)
    }

    // ─────────────────────────────────────────────────────────────────────────

    private fun persistQueueIfChanged(state: com.musicplayer.android.core.audio.PlaybackState, track: AudioTrack) {
        if (state.queue.isEmpty()) return
        val currentIdx = state.queue.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
        val queueSig = buildQueuePersistenceSignature(state.queue, currentIdx)
        if (queueSig != lastSavedQueueSignature) {
            lastSavedQueueSignature = queueSig
            sessionManager.savePlaybackQueue(state.queue, currentIdx)
        }
    }

    // Player Actions
    fun play() {
        if (playbackState.value.currentTrack != null) {
            playerController.play()
        } else {
            // Memory: Restore full playback queue, current index, and position from last session
            val lastSession = sessionManager.getLastPlaybackSession()
            if (lastSession != null && lastSession.queue.isNotEmpty()) {
                val targetTrack = lastSession.queue.getOrNull(lastSession.startIndex)
                val startPos = if (lastSession.positionMs > 1000L && targetTrack?.isLiveStream != true) {
                    lastSession.positionMs
                } else {
                    0L
                }
                playerController.setQueue(
                    tracks = lastSession.queue,
                    startIndex = lastSession.startIndex,
                    autoPlay = true,
                    startPositionMs = startPos
                )
            } else {
                // If nothing in memory, start playing the first local song!
                val firstTrack = _localTracks.value.firstOrNull()
                if (firstTrack != null) {
                    playLocalTrack(firstTrack)
                } else {
                    playerController.play()
                }
            }
        }
    }

    fun getLastPlayedTrack(): Pair<AudioTrack, Long>? = sessionManager.getLastPlayedTrack()

    fun pause() {
        // Immediately persist current position and queue upon pausing to never lose playback state
        val state = playbackState.value
        val track = state.currentTrack
        if (track != null) {
            persistQueueIfChanged(state, track)
            if (state.currentPositionMs > 0L) {
                sessionManager.saveLastPlayedTrack(track, state.currentPositionMs)
            }
        }
        playerController.pause()
    }

    fun playNext() {
        val current = playbackState.value.currentTrack
        val state = playbackState.value
        // When user taps "Next" on the last song in queue, trigger instant Autoplay extension
        if (!state.hasNext) {
            if (state.repeatMode == PlaybackState.REPEAT_MODE_ALL && state.queue.isNotEmpty()) {
                playerController.setQueue(state.queue, startIndex = 0, autoPlay = true)
                return
            }
            if (current != null && !current.isLiveStream) {
                playNextWithAutoplay(current, state.queue)
                return
            }
        }
        playerController.playNext()
    }

    fun playPrevious() {
        val state = playbackState.value
        if (state.currentPositionMs > 3_500L) {
            playerController.seekTo(0L)
            return
        }
        if (state.hasPrevious) {
            playerController.playPrevious()
            return
        }
        val current = state.currentTrack
        val baseQueue = state.queue.ifEmpty { listOfNotNull(current) }
        val prevFromHistory = pickPreviousHistoryTrack(
            history = playHistory.value.map { it.toAudioTrack() },
            currentTrack = current,
            currentQueue = baseQueue
        )
        if (prevFromHistory != null) {
            playerController.setQueue(listOf(prevFromHistory) + baseQueue, startIndex = 0, autoPlay = true)
        } else {
            playerController.seekTo(0L)
        }
    }

    fun seekTo(positionMs: Long) = playerController.seekTo(positionMs)

    fun loadLyricsForCurrentTrack(forceRefresh: Boolean = false) {
        val track = playbackState.value.currentTrack ?: return
        loadLyricsForTrack(track, forceRefresh)
    }

    fun seekToLyricLine(line: LyricsLine) {
        seekTo(line.timestampMs)
    }

    fun hasSeenLyricsHint(): Boolean = sessionManager.hasSeenLyricsHint()

    fun markLyricsHintSeen() {
        sessionManager.markLyricsHintSeen()
    }

    fun adjustLyricsSyncOffset(deltaMs: Long) {
        val ctx = activeLyricsContext ?: return
        val currentUserOffset = lyricsSyncPrefs.getLong(ctx.trackId, 0L)
        val newUserOffset = (currentUserOffset + deltaMs).coerceIn(-30_000L, 30_000L)
        lyricsSyncPrefs.edit().putLong(ctx.trackId, newUserOffset).apply()
        emitReadyLyricsState(ctx, newUserOffset)
    }

    fun setLyricsViewVisible(visible: Boolean) {
        isLyricsPanelVisible = visible
        if (visible) {
            triggerPendingLyricsCalibrationIfNeeded()
        }
    }

    private fun triggerPendingLyricsCalibrationIfNeeded() {
        if (!isLyricsPanelVisible) return
        val pending = pendingCalibrationData ?: return
        if (!areTrackIdsEqual(playbackState.value.currentTrack?.id, pending.track.id)) return
        if (activeLyricsContext?.isAudioCalibrated == true &&
            areTrackIdsEqual(activeLyricsContext?.trackId, pending.track.id)
        ) {
            return
        }
        lyricsCalibrationJob?.cancel()
        lyricsCalibrationJob = viewModelScope.launch {
            calibrateLyricsAgainstAudio(pending.track, pending.result, pending.durationMs)
        }
    }

    fun resetLyricsSyncOffset() {
        val ctx = activeLyricsContext ?: return
        lyricsSyncPrefs.edit().remove(ctx.trackId).apply()
        val resetCtx = ctx.copy(autoOffsetMs = 0L)
        activeLyricsContext = resetCtx
        emitReadyLyricsState(resetCtx, 0L)
    }

    private fun emitReadyLyricsState(ctx: ActiveLyricsContext, userOffsetMs: Long) {
        val totalOffsetMs = ctx.autoOffsetMs + userOffsetMs
        val transformed = LrcParser.transformLines(
            lines = ctx.baseSyncedLines,
            tempoScale = ctx.tempoScale,
            offsetMs = totalOffsetMs
        )
        _lyricsState.value = LyricsUiState.Ready(
            trackId = ctx.trackId,
            syncedLines = transformed,
            plainLyrics = ctx.plainLyrics,
            source = ctx.source,
            isInstrumental = ctx.isInstrumental,
            syncOffsetMs = totalOffsetMs,
            tempoScale = ctx.tempoScale,
            isAudioCalibrated = ctx.isAudioCalibrated
        )
    }

    fun importLyricsForCurrentTrack(lrcContent: String) {
        val track = playbackState.value.currentTrack ?: return
        val liveDur = playbackState.value.durationMs.takeIf { it > 0L } ?: track.durationMs
        val effectiveTrack = if (liveDur > 0L && liveDur != track.durationMs) track.copy(durationMs = liveDur) else track
        lyricsJob?.cancel()
        lyricsCalibrationJob?.cancel()
        pendingCalibrationData = null
        lyricsJob = viewModelScope.launch {
            activeLyricsContext = null
            _lyricsState.value = LyricsUiState.Loading(effectiveTrack.id)
            when (val result = lyricsService.saveCustomLrc(effectiveTrack, lrcContent)) {
                is LyricsFetchResult.Found -> {
                    val ctx = ActiveLyricsContext(
                        trackId = effectiveTrack.id,
                        baseSyncedLines = result.syncedLines,
                        plainLyrics = result.plainLyrics,
                        source = result.source,
                        isInstrumental = result.isInstrumental
                    )
                    activeLyricsContext = ctx
                    emitReadyLyricsState(ctx, lyricsSyncPrefs.getLong(effectiveTrack.id, 0L))
                }
                LyricsFetchResult.NotFound -> _lyricsState.value = LyricsUiState.NotFound(effectiveTrack.id)
                is LyricsFetchResult.Error -> _lyricsState.value = LyricsUiState.Error(effectiveTrack.id, result.message)
            }
        }
    }

    private fun loadLyricsForTrack(track: AudioTrack, forceRefresh: Boolean) {
        lyricsJob?.cancel()
        lyricsCalibrationJob?.cancel()
        pendingCalibrationData = null
        if (track.isLiveStream) {
            activeLyricsContext = null
            _lyricsState.value = LyricsUiState.NotFound(track.id)
            return
        }
        lyricsJob = viewModelScope.launch {
            activeLyricsContext = null
            _lyricsState.value = LyricsUiState.Loading(track.id)

            fun currentPlayerDurationMs(): Long {
                val state = playbackState.value
                return if (areTrackIdsEqual(state.currentTrack?.id, track.id) && state.durationMs > 0L) {
                    state.durationMs
                } else 0L
            }

            var usedDurationMs = when {
                currentPlayerDurationMs() > 0L -> currentPlayerDurationMs()
                track.durationMs > 0L -> track.durationMs
                else -> withTimeoutOrNull(500L) {
                    playbackState.first { state ->
                        areTrackIdsEqual(state.currentTrack?.id, track.id) && state.durationMs > 0L
                    }.durationMs
                } ?: 0L
            }

            suspend fun attemptFetch(durationMs: Long): LyricsFetchResult {
                val effectiveTrack = if (durationMs > 0L && durationMs != track.durationMs) {
                    track.copy(durationMs = durationMs)
                } else {
                    track
                }
                return lyricsService.fetchLyrics(effectiveTrack, forceRefresh = forceRefresh)
            }

            var result = attemptFetch(usedDurationMs)

            // If duration was unavailable during initial lookup and lookup missed, wait once for ExoPlayer duration
            if (result == LyricsFetchResult.NotFound && usedDurationMs <= 0L) {
                val lateState = withTimeoutOrNull(4_000L) {
                    playbackState.first { state ->
                        !areTrackIdsEqual(state.currentTrack?.id, track.id) || state.durationMs > 0L
                    }
                }
                if (lateState != null && areTrackIdsEqual(lateState.currentTrack?.id, track.id) && lateState.durationMs > 0L) {
                    usedDurationMs = lateState.durationMs
                    result = attemptFetch(usedDurationMs)
                }
            }

            when (result) {
                is LyricsFetchResult.Found -> {
                    val userOffset = lyricsSyncPrefs.getLong(track.id, 0L)
                    val initialTempoScale = computeInitialTempoScale(result, usedDurationMs)
                    val initialCtx = ActiveLyricsContext(
                        trackId = track.id,
                        baseSyncedLines = result.syncedLines,
                        plainLyrics = result.plainLyrics,
                        source = result.source,
                        isInstrumental = result.isInstrumental,
                        autoOffsetMs = 0L,
                        tempoScale = initialTempoScale,
                        isAudioCalibrated = false
                    )
                    activeLyricsContext = initialCtx
                    emitReadyLyricsState(initialCtx, userOffset)

                    if (result.syncedLines.isNotEmpty() && !track.isLiveStream && !result.isInstrumental) {
                        pendingCalibrationData = PendingLyricsCalibration(track, result, usedDurationMs)
                        triggerPendingLyricsCalibrationIfNeeded()
                    }
                }
                LyricsFetchResult.NotFound -> _lyricsState.value = LyricsUiState.NotFound(track.id)
                is LyricsFetchResult.Error -> _lyricsState.value = LyricsUiState.Error(track.id, result.message)
            }

            // Re-resolve if ExoPlayer subsequently resolves or changes duration by > 3.5s
            // (e.g., SoundCloud DRM fallback to YouTube or late stream metadata).
            playbackState
                .filter { state -> areTrackIdsEqual(state.currentTrack?.id, track.id) && state.durationMs > 0L }
                .map { it.durationMs }
                .distinctUntilChanged()
                .collect { liveDurMs ->
                    val significantChange = (usedDurationMs <= 0L) ||
                        (kotlin.math.abs(liveDurMs - usedDurationMs) > 3_500L)
                    if (!significantChange) return@collect

                    usedDurationMs = liveDurMs
                    lyricsCalibrationJob?.cancel()
                    pendingCalibrationData = null
                    val updatedResult = attemptFetch(liveDurMs)
                    if (updatedResult is LyricsFetchResult.Found) {
                        val userOffset = lyricsSyncPrefs.getLong(track.id, 0L)
                        val initialScale = computeInitialTempoScale(updatedResult, liveDurMs)
                        val updatedCtx = ActiveLyricsContext(
                            trackId = track.id,
                            baseSyncedLines = updatedResult.syncedLines,
                            plainLyrics = updatedResult.plainLyrics,
                            source = updatedResult.source,
                            isInstrumental = updatedResult.isInstrumental,
                            autoOffsetMs = 0L,
                            tempoScale = initialScale,
                            isAudioCalibrated = false
                        )
                        activeLyricsContext = updatedCtx
                        emitReadyLyricsState(updatedCtx, userOffset)

                        if (updatedResult.syncedLines.isNotEmpty() && !track.isLiveStream && !updatedResult.isInstrumental) {
                            pendingCalibrationData = PendingLyricsCalibration(track, updatedResult, liveDurMs)
                            triggerPendingLyricsCalibrationIfNeeded()
                        }
                    }
                }
        }
    }

    private fun computeInitialTempoScale(result: LyricsFetchResult.Found, durationMs: Long): Double {
        if (!result.isTempoModified || durationMs <= 0L) return 1.0
        val candDur = result.candidateDurationSec ?: return 1.0
        if (candDur <= 10.0) return 1.0
        val ratio = (durationMs / 1000.0) / candDur
        return if (ratio in 0.72..1.35 && kotlin.math.abs(ratio - 1.0) > 0.02) ratio else 1.0
    }

    private suspend fun calibrateLyricsAgainstAudio(
        track: AudioTrack,
        result: LyricsFetchResult.Found,
        knownDurationMs: Long
    ) {
        val currentDur = playbackState.value.let { st ->
            if (areTrackIdsEqual(st.currentTrack?.id, track.id) && st.durationMs > 0L) st.durationMs else knownDurationMs
        }
        val effectiveTrack = if (currentDur > 0L) track.copy(durationMs = currentDur) else track
        val envelope = AndroidAudioEnvelopeReader.readVocalEnvelope(
            context = getApplication(),
            track = effectiveTrack,
            backendBaseUrl = sessionManager.getBaseUrl()
        ) ?: return

        val stepMs = LyricsAlignmentEngine.FINE_STEP_MS
        val actualDurMs = playbackState.value.let { st ->
            if (areTrackIdsEqual(st.currentTrack?.id, track.id) && st.durationMs > 0L) st.durationMs else knownDurationMs
        }.takeIf { it > 0L } ?: (envelope.size * stepMs)

        val candidates = if (result.alternateCandidates.isNotEmpty()) {
            result.alternateCandidates
        } else {
            listOf(
                LyricsCandidate(
                    id = -1L,
                    syncedLines = result.syncedLines,
                    plainLyrics = result.plainLyrics,
                    source = result.source,
                    durationSec = result.candidateDurationSec,
                    isInstrumental = result.isInstrumental
                )
            )
        }

        val (chosen, align, refinedBaseLines) = withContext(Dispatchers.Default) {
            var bestCandidate = candidates.first()
            if (candidates.size > 1) {
                var bestCandScore = Double.NEGATIVE_INFINITY
                candidates.forEachIndexed { idx, cand ->
                    val baseBonus = if (idx == 0) 0.03 else 0.0
                    val s = LyricsAlignmentEngine.scoreCandidateMatch(
                        lines = cand.syncedLines,
                        envelope = envelope,
                        actualDurationMs = actualDurMs,
                        candidateDurationSec = cand.durationSec ?: result.candidateDurationSec,
                        isTempoModified = result.isTempoModified,
                        stepMs = stepMs
                    ) + baseBonus
                    if (s > bestCandScore) {
                        bestCandScore = s
                        bestCandidate = cand
                    }
                }
            }

            val computedAlign = LyricsAlignmentEngine.align(
                lines = bestCandidate.syncedLines,
                envelope = envelope,
                actualDurationMs = actualDurMs,
                candidateDurationSec = bestCandidate.durationSec ?: result.candidateDurationSec,
                isTempoModified = result.isTempoModified,
                stepMs = stepMs
            )
            val computedRefined = LyricsAlignmentEngine.refineLineEndings(
                lines = bestCandidate.syncedLines,
                envelope = envelope,
                tempoScale = computedAlign.tempoScale,
                offsetMs = computedAlign.offsetMs,
                stepMs = stepMs
            )
            Triple(bestCandidate, computedAlign, computedRefined)
        }

        android.util.Log.d(
            "MainPlayerViewModel",
            "Lyrics calibrated for ${track.id}: offset=${align.offsetMs}ms scale=${align.tempoScale} z=${align.zeroCorr} b=${align.bestCorr} bins=${envelope.size}"
        )

        if (areTrackIdsEqual(pendingCalibrationData?.track?.id, track.id)) {
            pendingCalibrationData = null
        }

        val ctx = ActiveLyricsContext(
            trackId = track.id,
            baseSyncedLines = refinedBaseLines,
            plainLyrics = chosen.plainLyrics ?: result.plainLyrics,
            source = chosen.source,
            isInstrumental = chosen.isInstrumental,
            autoOffsetMs = align.offsetMs,
            tempoScale = align.tempoScale,
            isAudioCalibrated = true
        )
        if (areTrackIdsEqual(playbackState.value.currentTrack?.id, track.id)) {
            activeLyricsContext = ctx
            emitReadyLyricsState(ctx, lyricsSyncPrefs.getLong(track.id, 0L))
        }
    }

    fun toggleShuffle() {
        val nextMode = !playbackState.value.shuffleModeEnabled
        playerController.setShuffleMode(nextMode)
        sessionManager.saveShuffleMode(nextMode)
    }

    fun setShuffleMode(enabled: Boolean) {
        playerController.setShuffleMode(enabled)
        sessionManager.saveShuffleMode(enabled)
    }

    fun setRepeatMode(repeatMode: Int) {
        playerController.setRepeatMode(repeatMode)
        sessionManager.saveRepeatMode(repeatMode)
    }

    fun cycleRepeatMode() {
        val nextMode = when (playbackState.value.repeatMode) {
            PlaybackState.REPEAT_MODE_OFF -> PlaybackState.REPEAT_MODE_ALL
            PlaybackState.REPEAT_MODE_ALL -> PlaybackState.REPEAT_MODE_ONE
            else -> PlaybackState.REPEAT_MODE_OFF
        }
        setRepeatMode(nextMode)
    }

    // Audio Cache Management
    fun getAudioCacheSizeBytes(): Long {
        return AudioCacheManager.getCacheSizeBytes(getApplication())
    }

    fun clearAudioCache() {
        AudioCacheManager.clearCache(getApplication())
    }

    private fun cancelPendingAutoplay() {
        autoplayJob?.cancel()
        autoplayJob = null
        _isLoadingAutoplay.value = false
    }

    // Dynamic Server Base URL Configuration
    fun setBaseUrl(newUrl: String) {
        val normalized = if (newUrl.endsWith("/")) newUrl else "$newUrl/"
        sessionManager.saveBaseUrl(normalized)
        apiService = NetworkClient.createService(normalized, getApplication())
        musicSearchUseCaseCache = null
        loadTrendingOnlineTracks()
        if (sessionManager.isLoggedIn()) {
            validateSession()
            loadBackendData()
        }
    }

    fun getBaseUrl(): String = sessionManager.getBaseUrl()

    fun playTrack(track: AudioTrack) {
        cancelPendingAutoplay()
        val currentTrack = playbackState.value.currentTrack
        if (currentTrack != null && areTrackIdsEqual(track.id, currentTrack.id)) {
            if (playbackState.value.isPlaying) {
                pause()
            } else {
                play()
            }
            return
        }

        // If the track belongs to local favorites and current queue doesn't contain it, play the favorites queue
        val favs = localFavorites.value
        val favIndex = favs.indexOfFirst { areTrackIdsEqual(it.id, track.id) }
        if (favIndex >= 0 && (playbackState.value.queue.isEmpty() || playbackState.value.queue.none { areTrackIdsEqual(it.id, track.id) })) {
            val favTracks = favs.map { it.toAudioTrack() }
            playQueue(favTracks, favIndex)
            return
        }

        // If the track is among local tracks and queue is empty, play local tracks queue
        val locals = _localTracks.value
        val localIndex = locals.indexOfFirst { areTrackIdsEqual(it.id, track.id) }
        if (localIndex >= 0 && (playbackState.value.queue.isEmpty() || playbackState.value.queue.none { areTrackIdsEqual(it.id, track.id) })) {
            playQueue(locals, localIndex)
            return
        }

        playerController.playTrack(track)
    }

    fun playLocalTrack(track: AudioTrack) {
        cancelPendingAutoplay()
        val currentTrack = playbackState.value.currentTrack
        if (currentTrack != null && areTrackIdsEqual(track.id, currentTrack.id)) {
            if (playbackState.value.isPlaying) {
                pause()
            } else {
                play()
            }
            return
        }
        val tracks = _localTracks.value
        if (tracks.isNotEmpty()) {
            val index = tracks.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
            playQueue(tracks, index)
        } else {
            playTrack(track)
        }
    }

    fun playQueue(tracks: List<AudioTrack>, startIndex: Int = 0) {
        cancelPendingAutoplay()
        playerController.setQueue(tracks, startIndex, autoPlay = true)
    }

    fun playRadioStation(station: RadioStationDto) {
        val searchStations = _radioStations.value
        val favStations = _favoriteRadioStations.value
        val countryStations = _radioStationsByCountry.value.ifEmpty { DEFAULT_UA_RADIO_STATIONS }
        val sourceList = when {
            searchStations.any { it.stationId == station.stationId } -> searchStations
            favStations.any { it.stationId == station.stationId } -> favStations
            countryStations.any { it.stationId == station.stationId } -> countryStations
            else -> listOf(station) + countryStations
        }
        val tracks = sourceList.map { AudioTrack.fromRadio(it) }
        val index = sourceList.indexOfFirst { it.stationId == station.stationId }.coerceAtLeast(0)
        playQueue(tracks, index)
    }



    fun playYouTubeTrack(track: com.musicplayer.android.core.network.YouTubeTrackDto) {
        val baseUrl = sessionManager.getBaseUrl()
        val allYouTube = _searchedYouTubeTracks.value
        if (allYouTube.isNotEmpty()) {
            val audioTracks = allYouTube.map { AudioTrack.fromYouTube(it, baseUrl) }
            val index = allYouTube.indexOfFirst { it.externalId == track.externalId }.coerceAtLeast(0)
            playQueue(audioTracks, index)
        } else {
            playTrack(AudioTrack.fromYouTube(track, baseUrl))
        }
    }

    fun playSoundCloudTrack(track: com.musicplayer.android.core.network.SoundCloudTrackDto) {
        val baseUrl = sessionManager.getBaseUrl()
        val allSoundCloud = _searchedSoundCloudTracks.value
        if (allSoundCloud.isNotEmpty()) {
            val audioTracks = allSoundCloud.map { AudioTrack.fromSoundCloud(it, baseUrl) }
            val index = allSoundCloud.indexOfFirst { it.externalId == track.externalId }.coerceAtLeast(0)
            playQueue(audioTracks, index)
        } else {
            playTrack(AudioTrack.fromSoundCloud(track, baseUrl))
        }
    }

    // Audio Effects & Equalizer Controls
    fun setEqualizerEnabled(enabled: Boolean): Boolean {
        return AudioEffectsManager.setEnabled(enabled, getApplication())
    }

    fun setEqualizerPreset(presetName: String) {
        AudioEffectsManager.setPreset(presetName, getApplication())
    }

    fun setBassBoostStrength(strength: Short) {
        AudioEffectsManager.setBassBoost(strength, getApplication())
    }

    fun setEqualizerBandLevel(band: Short, level: Short) {
        AudioEffectsManager.setBandLevel(band, level, getApplication())
    }

    fun setLoudnessEnhancerGain(gainMb: Int) {
        AudioEffectsManager.setLoudnessEnhancerGain(gainMb, getApplication())
    }

    fun resetEqualizer() {
        AudioEffectsManager.resetToFlat(getApplication())
    }

    // Queue Management
    fun addToQueue(track: AudioTrack) {
        playerController.addToQueue(track)
    }

    fun addTracksToQueue(tracks: List<AudioTrack>) {
        playerController.addTracksToQueue(tracks)
    }

    fun removeFromQueue(index: Int) {
        playerController.removeFromQueue(index)
    }

    fun skipToQueueItem(index: Int) {
        playerController.skipToQueueItem(index)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        playerController.moveQueueItem(fromIndex, toIndex)
    }

    // Sleep Timer Controls
    val sleepTimerRemainingSeconds: StateFlow<Long> = com.musicplayer.android.core.audio.SleepTimer.remainingSeconds
    val isSleepTimerActive: StateFlow<Boolean> = com.musicplayer.android.core.audio.SleepTimer.isActive

    fun startSleepTimer(minutes: Int) {
        com.musicplayer.android.core.audio.SleepTimer.start(minutes) {
            val svc = com.musicplayer.android.core.audio.MusicPlayerService.activeInstance
            if (svc != null) svc.pauseFromSleepTimer() else pause()
        }
    }

    fun cancelSleepTimer() {
        com.musicplayer.android.core.audio.SleepTimer.cancel()
    }

    // Local Favorites & History Management
    fun toggleLocalFavorite(track: AudioTrack) {
        viewModelScope.launch {
            val existingFavs = withContext(Dispatchers.IO) {
                db.favoriteTrackDao().getAllFavorites().first()
            }
            val matching = existingFavs.filter { areTrackIdsEqual(it.id, track.id) }
            if (matching.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    matching.forEach { db.favoriteTrackDao().deleteFavorite(it.id) }
                }
                syncFavoriteRemovalToBackend(track)
            } else {
                db.favoriteTrackDao().insertFavorite(
                    FavoriteTrackEntity(
                        id = track.id,
                        title = track.title,
                        artist = track.artist,
                        audioUrl = track.audioUrl,
                        artworkUrl = track.artworkUrl,
                        durationMs = track.durationMs
                    )
                )
                syncFavoriteAdditionToBackend(track)
            }
        }
    }

    private suspend fun syncFavoriteAdditionToBackend(track: AudioTrack) {
        if (!sessionManager.isLoggedIn()) return
        val ref = TrackSourceResolver.resolveTrackRef(track) ?: return
        favoriteSyncMutex.withLock {
            if (!sessionManager.isLoggedIn()) return@withLock
            try {
                val resp = apiService.addFavoriteTrack(
                    AddFavoriteTrackRequestDto(
                        source = ref.source,
                        externalId = ref.externalId,
                        title = ref.title,
                        artist = ref.artist,
                        artworkUrl = ref.artworkUrl,
                        durationMs = ref.durationMs
                    )
                )
                if (resp.isSuccessful || resp.code() == 409) {
                    val listResp = apiService.getFavoriteTracks()
                    if (listResp.isSuccessful) {
                        _favoriteTracks.value = listResp.body().orEmpty()
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                android.util.Log.w("MainPlayerViewModel", "Favorite cloud add sync skipped: ${e.message}")
            }
        }
    }

    private suspend fun syncFavoriteRemovalToBackend(track: AudioTrack) {
        if (!sessionManager.isLoggedIn()) return
        val ref = TrackSourceResolver.resolveTrackRef(track) ?: return
        favoriteSyncMutex.withLock {
            if (!sessionManager.isLoggedIn()) return@withLock
            try {
                var currentRemote = _favoriteTracks.value
                if (currentRemote.isEmpty() || currentRemote.none {
                        it.source.equals(ref.source, ignoreCase = true) && it.externalId == ref.externalId
                    }) {
                    val listResp = apiService.getFavoriteTracks()
                    if (listResp.isSuccessful) {
                        currentRemote = listResp.body().orEmpty()
                        _favoriteTracks.value = currentRemote
                    }
                }
                val remoteMatch = currentRemote.firstOrNull {
                    it.source.equals(ref.source, ignoreCase = true) && it.externalId == ref.externalId
                } ?: return@withLock
                val delResp = apiService.removeFavoriteTrack(remoteMatch.id)
                if (delResp.isSuccessful) {
                    val refreshed = apiService.getFavoriteTracks()
                    if (refreshed.isSuccessful) {
                        _favoriteTracks.value = refreshed.body().orEmpty()
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                android.util.Log.w("MainPlayerViewModel", "Favorite cloud remove sync skipped: ${e.message}")
            }
        }
    }

    fun clearPlayHistory() {
        viewModelScope.launch {
            db.playHistoryDao().clearAllHistory()
        }
    }

    // Data Loading & API Calls
    fun loadLocalTracks() {
        viewModelScope.launch {
            try {
                val scanned = localScanner.getLocalAudioTracks()
                val appCtx = getApplication<Application>()
                val cachedDownloaded = withContext(Dispatchers.IO) {
                    runCatching {
                        db.cachedTrackDao().getDownloadedTracksSync().filter { it.hasValidDownloadedFile() }
                    }.getOrDefault(emptyList())
                }
                val enriched = scanned
                    .filterNot { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id) }
                    .map { local ->
                        val (withCover, _) = com.musicplayer.android.core.audio.TrackDownloadManager
                            .enrichLocalTrackWithCachedArtwork(local, cachedDownloaded)
                        withCover
                    }
                _localTracks.value = enriched

                // Backfill missing offline covers for previously downloaded tracks in background
                val missingOfflineCovers = cachedDownloaded.filter { entity ->
                    val art = entity.artworkUrl.orEmpty()
                    val needsDownload = art.startsWith("http://") || art.startsWith("https://") ||
                        (art.isBlank() && entity.id.startsWith("youtube_"))
                    needsDownload && com.musicplayer.android.core.audio.TrackDownloadManager.findOfflineCoverFile(appCtx, entity.id) == null
                }
                if (missingOfflineCovers.isNotEmpty() && isOnline.value) {
                    coverBackfillJob?.cancel()
                    coverBackfillJob = viewModelScope.launch(Dispatchers.IO) {
                        var anyUpdated = false
                        for (entity in missingOfflineCovers.take(15)) {
                            currentCoroutineContext().ensureActive()
                            val localCoverUri = com.musicplayer.android.core.audio.TrackDownloadManager
                                .downloadArtworkToOfflineCache(appCtx, entity.id, entity.artworkUrl)
                            if (!localCoverUri.isNullOrBlank() && localCoverUri.startsWith("file://")) {
                                runCatching {
                                    // Never resurrect a row that was deleted while the cover downloaded
                                    if (db.cachedTrackDao().getTrackById(entity.id) != null) {
                                        db.cachedTrackDao().insertTrack(entity.copy(artworkUrl = localCoverUri))
                                        anyUpdated = true
                                    }
                                }
                            }
                        }
                        if (anyUpdated) {
                            com.musicplayer.android.core.audio.AudioArtworkFetcher.clearCache()
                            val refreshedCached = runCatching {
                                db.cachedTrackDao().getDownloadedTracksSync().filter { it.hasValidDownloadedFile() }
                            }.getOrDefault(emptyList())
                            val reEnriched = _localTracks.value.map { local ->
                                com.musicplayer.android.core.audio.TrackDownloadManager
                                    .enrichLocalTrackWithCachedArtwork(local, refreshedCached).first
                            }
                            _localTracks.value = reEnriched
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun loadBackendData() {
        loadBackendDataJob?.cancel()
        loadBackendDataJob = viewModelScope.launch {
            try {
                loadPlaylists()
                loadFavoriteRadio()
                loadFavoriteTracks()
                loadTrendingOnlineTracks()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /**
     * Fix #25: Debounced Jamendo search (400ms delay) to prevent hammering the network.
     */
    private fun notifyOnlineSearchError(e: Throwable) {
        if (e is CancellationException) return
        val url = sessionManager.getBaseUrl()
        _onlineSearchError.value = "Сервер недоступний ($url). Перевірте підключення до бекенду або адресу в Налаштуваннях."
    }


    fun searchYouTube(query: String, limit: Int = 20) {
        youtubeSearchJob?.cancel()
        _onlineSearchError.value = null
        if (query.isBlank()) {
            _searchedYouTubeTracks.value = emptyList()
            refreshOnlineSearchResults("")
            return
        }
        youtubeSearchJob = viewModelScope.launch(Dispatchers.Default) {
            delay(350L)
            try {
                // 1. Client-side NewPipe extractor runs concurrently on device network (~0.8s)
                val newPipeDeferred = async(Dispatchers.IO) {
                    com.musicplayer.android.core.audio.YouTubeExtractorService.search(query.trim(), limit)
                }

                // 2. Fast-timeout backend probe (fails in 2.5s if server unreachable, never hangs!)
                val backendDeferred = async(Dispatchers.IO) {
                    try {
                        withTimeoutOrNull(2500L) {
                            val response = apiService.searchYouTubeTracks(query.trim(), limit)
                            if (response.isSuccessful) response.body().orEmpty() else emptyList()
                        } ?: emptyList()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        emptyList()
                    }
                }

                val supplementalTracks = newPipeDeferred.await()
                val primaryTracks = backendDeferred.await()
                currentCoroutineContext().ensureActive()

                val tracks = mergeYouTubeSearchResults(query, primaryTracks, supplementalTracks, limit)
                currentCoroutineContext().ensureActive()

                _searchedYouTubeTracks.value = tracks
                if (tracks.isNotEmpty()) {
                    _onlineSearchError.value = null
                }
                refreshOnlineSearchResults(query.trim())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                _searchedYouTubeTracks.value = emptyList()
                notifyOnlineSearchError(e)
            }
        }
    }

    fun searchSoundCloud(query: String, limit: Int = 20) {
        soundCloudSearchJob?.cancel()
        if (query.isBlank()) {
            _searchedSoundCloudTracks.value = emptyList()
            _onlineSearchError.value = null
            return
        }
        soundCloudSearchJob = viewModelScope.launch {
            delay(400L)
            try {
                val trimmed = query.trim()
                val resp = apiService.searchSoundCloudTracks(trimmed, limit)
                if (resp.isSuccessful) {
                    var tracks = resp.body().orEmpty()
                    if (tracks.size < minOf(3, limit)) {
                        val altQuery = com.musicplayer.android.core.audio.MultilingualSearchHelper
                            .buildOnlineFallbackQueries(trimmed)
                            .firstOrNull()
                        if (!altQuery.isNullOrBlank()) {
                            val altResp = runCatching { apiService.searchSoundCloudTracks(altQuery, limit) }.getOrNull()
                            if (altResp != null && altResp.isSuccessful) {
                                tracks = (tracks + altResp.body().orEmpty())
                                    .distinctBy { it.externalId }
                                    .take(limit)
                            }
                        }
                    }
                    _searchedSoundCloudTracks.value = tracks
                    _onlineSearchError.value = null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                notifyOnlineSearchError(e)
            }
        }
    }

    fun loadTrendingOnlineTracks() {
        viewModelScope.launch {
            try {
                val baseUrl = getBaseUrl()
                val tracks = kotlinx.coroutines.coroutineScope {
                    val ytDeferred = async(Dispatchers.IO) {
                        val list = mutableListOf<AudioTrack>()
                        try {
                            var ytTracks: List<YouTubeTrackDto>? = kotlinx.coroutines.withTimeoutOrNull(2500L) {
                                try {
                                    val ytResp = apiService.searchYouTubeTracks("Ukraine Top Hits", 15)
                                    if (ytResp.isSuccessful && !ytResp.body().isNullOrEmpty()) ytResp.body() else null
                                } catch (_: Exception) {
                                    null
                                }
                            }
                            if (ytTracks.isNullOrEmpty()) {
                                ytTracks = com.musicplayer.android.core.audio.YouTubeExtractorService.search("Ukraine Top Hits", 15)
                            }
                            if (!ytTracks.isNullOrEmpty()) {
                                list.addAll(ytTracks.map { AudioTrack.fromYouTube(it, baseUrl) })
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                        list
                    }

                    val scDeferred = async(Dispatchers.IO) {
                        val list = mutableListOf<AudioTrack>()
                        kotlinx.coroutines.withTimeoutOrNull(2500L) {
                            try {
                                val scResp = apiService.searchSoundCloudTracks("Top Hits", 10)
                                if (scResp.isSuccessful && !scResp.body().isNullOrEmpty()) {
                                    list.addAll(scResp.body()!!.map { AudioTrack.fromSoundCloud(it, baseUrl) })
                                }
                            } catch (_: Exception) {
                            }
                        }
                        list
                    }

                    ytDeferred.await() + scDeferred.await()
                }

                val playableTracks = tracks.filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
                if (playableTracks.isNotEmpty()) {
                    _trendingOnlineTracks.value = playableTracks
                    val upcomingIds = playableTracks.take(8).map { it.id }.filter { it.startsWith("youtube_") || it.contains("youtu") }
                    com.musicplayer.android.core.audio.YouTubeExtractorService.prefetchNextTracks(upcomingIds)
                    if (_homeSimilarTracks.value.isEmpty() && !_isHomeSimilarLoading.value) {
                        refreshHomeSimilarTracks(seedTrack = null)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /**
     * Unified multi-source search (ТЗ Section 3).
     * Queries SoundCloud, Audius and Jamendo in parallel with 400ms debounce.
     * Merges results in order SC → Audius → Jamendo, deduplicates by source+externalId.
     * Per-source errors do NOT block other sources.
     * On offline: returns Room-cached tracks instead.
     */
    fun searchAllSources(query: String, limit: Int = 20) {
        unifiedSearchJob?.cancel()
        if (query.isBlank()) {
            _unifiedSearchResults.value = emptyList()
            _unifiedSearchErrors.value = emptyMap()
            _isUnifiedSearchOffline.value = false
            _isLoading.value = false
            refreshOnlineSearchResults("")
            return
        }
        _unifiedSearchErrors.value = emptyMap()
        _isUnifiedSearchOffline.value = false
        unifiedSearchJob = viewModelScope.launch(Dispatchers.Default) {
            delay(350L)
            _isLoading.value = true
            try {
                val result = withContext(Dispatchers.IO) {
                    getMusicSearchUseCase().search(
                        query = query,
                        limit = limit,
                        backendBaseUrl = sessionManager.getBaseUrl()
                    )
                }
                _unifiedSearchResults.value = result.tracks
                _unifiedSearchErrors.value = result.errors.mapValues { it.value.message.orEmpty() }
                _isUnifiedSearchOffline.value = result.isOfflineFallback
                refreshOnlineSearchResults(query.trim())

                if (result.allSourcesFailed) {
                    android.util.Log.w("MainPlayerViewModel", "Search sources failed for query: '$query'")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("MainPlayerViewModel", "searchAllSources error: ${e.message}", e)
                _unifiedSearchErrors.value = mapOf("all" to (e.message ?: "Unknown error"))
            } finally {
                if (unifiedSearchJob === currentCoroutineContext()[Job]) {
                    _isLoading.value = false
                }
            }
        }
    }

    /** Clear unified search results and reset state */
    fun clearUnifiedSearch() {
        unifiedSearchJob?.cancel()
        _unifiedSearchResults.value = emptyList()
        _unifiedSearchErrors.value = emptyMap()
        _isUnifiedSearchOffline.value = false
        refreshOnlineSearchResults(_searchQuery.value)
    }

    fun saveSearchToHistory(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) return
        _searchHistory.value = sessionManager.addSearchHistory(clean)
    }

    fun removeSearchHistoryItem(query: String) {
        _searchHistory.value = sessionManager.removeSearchHistoryItem(query)
    }

    fun clearSearchHistory() {
        sessionManager.clearSearchHistory()
        _searchHistory.value = emptyList()
    }

    /**
     * Updates unified search query and performs lightning-fast background filtering
     * on Dispatchers.Default. Zero UI thread work ensures 120 FPS typing.
     */
    fun updateSearchQuery(query: String) {
        val q = query.trim()
        _searchQuery.value = q
        if (q.isBlank()) {
            searchPipelineJob?.cancel()
            suggestionJob?.cancel()
            youtubeSearchJob?.cancel()
            soundCloudSearchJob?.cancel()
            unifiedSearchJob?.cancel()
            onlineMergeJob?.cancel()
            _isLoading.value = false
            _searchSuggestions.value = emptyList()
            _searchedYouTubeTracks.value = emptyList()
            _unifiedSearchResults.value = emptyList()
            _searchUiResults.value = SearchUiResults()
            return
        }

        // Clear stale online results immediately so cross-query / offline results never mix
        youtubeSearchJob?.cancel()
        unifiedSearchJob?.cancel()
        onlineMergeJob?.cancel()
        _searchedYouTubeTracks.value = emptyList()
        _unifiedSearchResults.value = emptyList()
        _searchUiResults.value = _searchUiResults.value.copy(onlineResults = emptyList())

        // Real-time suggestions from Google/YouTube Suggest API (~50ms)
        suggestionJob?.cancel()
        suggestionJob = viewModelScope.launch(Dispatchers.IO) {
            delay(100L)
            val suggestions = com.musicplayer.android.core.audio.SearchSuggestionService.getSuggestions(q)
            if (_searchQuery.value == q) {
                _searchSuggestions.value = suggestions
            }
        }

        searchPipelineJob?.cancel()
        searchPipelineJob = viewModelScope.launch(Dispatchers.Default) {
            // Instant local and cached tracks relevance filtering on Dispatchers.Default
            val loc = _localTracks.value
                .map { it to it.calculateSearchRelevanceScore(q) }
                .filter { it.second >= 0 }
                .sortedByDescending { it.second }
                .map { it.first }

            val cac = cachedTracks.value
                .filter { it.hasValidDownloadedFile() }
                .map { it.toAudioTrack() }
                .map { it to it.calculateSearchRelevanceScore(q) }
                .filter { it.second >= 0 }
                .sortedByDescending { it.second }
                .map { it.first }

            if (_searchQuery.value != q) return@launch
            _searchUiResults.value = _searchUiResults.value.copy(
                query = q,
                localTracks = loc,
                cachedTracks = cac
            )

            // Trigger debounced online searches concurrently
            if (isOnline.value) {
                searchYouTube(q)
                searchAllSources(q)
            } else {
                searchCachedTracks(q)
            }
        }
    }

    private fun refreshOnlineSearchResults(query: String) {
        onlineMergeJob?.cancel()
        if (query.isBlank()) {
            _searchUiResults.value = _searchUiResults.value.copy(onlineResults = emptyList())
            return
        }
        val currentYt = _searchedYouTubeTracks.value
        val currentUnified = _unifiedSearchResults.value
        val baseUrl = getBaseUrl()

        onlineMergeJob = viewModelScope.launch(Dispatchers.Default) {
            val rawOnline = (currentYt.map { AudioTrack.fromYouTube(it, baseUrl) } +
                currentUnified.map { it.toAudioTrack(baseUrl) })
                .filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }

            val onl = rawOnline.withIndex()
                .map { indexed ->
                    val rawScore = indexed.value.calculateSearchRelevanceScore(query)
                    // If exact/strong title/artist match, give high score.
                    // Otherwise, preserve natural YouTube AI streaming order so thematic/genre songs remain at top.
                    val effectiveScore = if (rawScore >= 250) rawScore else (150 - indexed.index.coerceAtMost(100))
                    Triple(
                        indexed.value,
                        effectiveScore,
                        indexed.index
                    )
                }
                .sortedWith(
                    compareByDescending<Triple<AudioTrack, Int, Int>> { it.second }
                        .thenBy { it.third }
                )
                .distinctBy { result ->
                    result.first.searchDeduplicationKey().ifBlank { "id:${result.first.id}" }
                }
                .map { it.first }

            if (_searchQuery.value != query) return@launch
            _searchUiResults.value = _searchUiResults.value.copy(
                onlineResults = onl
            )
            val upcomingIds = onl.take(3).map { it.id }.filter { it.startsWith("youtube_") || it.contains("youtu") }
            com.musicplayer.android.core.audio.YouTubeExtractorService.prefetchNextTracks(upcomingIds)
        }
    }

    /**
     * Plays a UnifiedTrack by resolving the stream URL and delegating to PlayerController.
     * Handles all 4 sources per ТЗ Section 4.
     */
    fun playUnifiedTrack(track: com.musicplayer.android.core.audio.UnifiedTrack) {
        if (track.source == com.musicplayer.android.core.audio.TrackSource.LOCAL) {
            playLocalTrack(track.toAudioTrack(sessionManager.getBaseUrl()))
            return
        }
        viewModelScope.launch {
            try {
                val baseUrl = sessionManager.getBaseUrl()
                val targetAudioTrack = track.toAudioTrack(baseUrl)

                // Перевіряємо, чи трек запущений зі списку уніфікованого пошуку або трендів
                val searchList = _unifiedSearchResults.value
                val trendingList = _trendingOnlineTracks.value
                val activeList = when {
                    searchList.any { areTrackIdsEqual(it.id, track.id) } -> searchList.map { it.toAudioTrack(baseUrl) }
                    trendingList.any { areTrackIdsEqual(it.id, targetAudioTrack.id) } -> trendingList
                    else -> emptyList()
                }

                if (activeList.isNotEmpty()) {
                    val startIndex = activeList.indexOfFirst { areTrackIdsEqual(it.id, targetAudioTrack.id) }
                        .coerceAtLeast(0)
                    playQueue(activeList, startIndex)
                } else {
                    playerController.playTrack(targetAudioTrack)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("MainPlayerViewModel", "playUnifiedTrack error: ${e.message}", e)
                _authStatusMessage.value = "Помилка відтворення: ${e.message}"
            }
        }
    }

    /**
     * Add unified track to favorites (backend + local Room).
     * Correctly sends source and externalId per ТЗ Section 5.
     */
    fun addUnifiedTrackToFavorites(track: com.musicplayer.android.core.audio.UnifiedTrack) {
        // Add to local Room favorites (always works offline)
        viewModelScope.launch {
            try {
                db.favoriteTrackDao().insertFavorite(
                    com.musicplayer.android.core.database.FavoriteTrackEntity(
                        id = track.id,
                        title = track.title,
                        artist = track.artist,
                        audioUrl = track.resolveStreamUrl(sessionManager.getBaseUrl()),
                        artworkUrl = track.artworkUrl,
                        durationMs = track.durationMs
                    )
                )
            } catch (e: Exception) {
                android.util.Log.e("MainPlayerViewModel", "addUnifiedTrackToFavorites Room error: ${e.message}", e)
            }
        }
        // Sync to backend if logged in
        if (sessionManager.isLoggedIn() && track.source != com.musicplayer.android.core.audio.TrackSource.LOCAL) {
            viewModelScope.launch {
                try {
                    val audioTrack = track.toAudioTrack(sessionManager.getBaseUrl())
                    val ref = TrackSourceResolver.resolveTrackRef(audioTrack) ?: return@launch
                    val resp = apiService.addFavoriteTrack(
                        com.musicplayer.android.core.network.AddFavoriteTrackRequestDto(
                            source = ref.source,
                            externalId = ref.externalId,
                            title = ref.title,
                            artist = ref.artist,
                            artworkUrl = ref.artworkUrl,
                            durationMs = ref.durationMs
                        )
                    )
                    if (resp.isSuccessful) {
                        loadFavoriteTracks()
                    } else if (resp.code() == 401) {
                        handleSessionExpired()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.e("MainPlayerViewModel", "addUnifiedTrackToFavorites backend error: ${e.message}", e)
                }
            }
        }
    }

    /**
     * Add unified track to a playlist (backend + local Room).
     * Correctly sends source and externalId per ТЗ Section 5.
     */
    fun addUnifiedTrackToPlaylist(playlistId: Long, backendPlaylistId: Int? = null, track: com.musicplayer.android.core.audio.UnifiedTrack) {
        // Add to local Room playlist
        viewModelScope.launch {
            try {
                db.localPlaylistDao().insertTracks(
                    listOf(
                        com.musicplayer.android.core.database.LocalPlaylistTrackEntity(
                            playlistId = playlistId,
                            trackId = track.id,
                            title = track.title,
                            artist = track.artist,
                            audioUrl = track.resolveStreamUrl(sessionManager.getBaseUrl()),
                            artworkUrl = track.artworkUrl,
                            durationMs = track.durationMs,
                            isLocal = track.source == com.musicplayer.android.core.audio.TrackSource.LOCAL
                        )
                    )
                )
            } catch (e: Exception) {
                android.util.Log.e("MainPlayerViewModel", "addUnifiedTrackToPlaylist Room error: ${e.message}", e)
            }
        }
        // Sync to backend if logged in and backend playlist ID is provided
        if (sessionManager.isLoggedIn() && backendPlaylistId != null &&
            track.source != com.musicplayer.android.core.audio.TrackSource.LOCAL) {
            viewModelScope.launch {
                try {
                    val audioTrack = track.toAudioTrack(sessionManager.getBaseUrl())
                    val ref = TrackSourceResolver.resolveTrackRef(audioTrack) ?: return@launch
                    val resp = apiService.addTrackToPlaylist(
                        playlistId = backendPlaylistId,
                        request = com.musicplayer.android.core.network.AddTrackToPlaylistRequestDto(
                            source = ref.source,
                            externalId = ref.externalId,
                            title = ref.title,
                            artist = ref.artist,
                            artworkUrl = ref.artworkUrl,
                            durationMs = ref.durationMs
                        )
                    )
                    if (resp.isSuccessful) {
                        loadPlaylists()
                    } else if (resp.code() == 401) {
                        handleSessionExpired()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.e("MainPlayerViewModel", "addUnifiedTrackToPlaylist backend error: ${e.message}", e)
                }
            }
        }
    }

    fun loadRadioByCountry(countryCode: String = "UA", limit: Int = 20) {
        viewModelScope.launch {
            try {
                val resp = apiService.getRadioStationsByCountry(countryCode, limit)
                if (resp.isSuccessful && !resp.body().isNullOrEmpty()) {
                    _radioStationsByCountry.value = resp.body()!!
                }
            } catch (e: Exception) {
                // Keep default stations on network/backend failure
            }
        }
    }

    fun loadRadioByGenre(genre: String, limit: Int = 20) {
        viewModelScope.launch {
            try {
                val resp = apiService.getRadioStationsByGenre(genre, limit)
                if (resp.isSuccessful) {
                    _radioStationsByCountry.value = resp.body().orEmpty()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun searchRadio(query: String? = null, countryCode: String? = null, genre: String? = null, limit: Int = 20) {
        viewModelScope.launch {
            try {
                val resp = apiService.searchRadioStations(
                    query = query?.takeIf { it.isNotBlank() },
                    countryCode = countryCode?.takeIf { it.isNotBlank() },
                    genre = genre?.takeIf { it.isNotBlank() },
                    limit = limit
                )
                if (resp.isSuccessful) {
                    _radioStations.value = resp.body().orEmpty()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun loadFavoriteRadio() {
        val gen = sessionGeneration.get()
        viewModelScope.launch {
            try {
                val resp = apiService.getFavoriteRadioStations()
                if (gen != sessionGeneration.get() || !sessionManager.isLoggedIn()) return@launch
                if (resp.isSuccessful) {
                    _favoriteRadioStations.value = resp.body().orEmpty()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun addRadioToFavorites(station: RadioStationDto) {
        viewModelScope.launch {
            try {
                val resp = apiService.addFavoriteRadioStation(AddFavoriteRadioRequestDto(stationId = station.stationId))
                if (resp.isSuccessful) {
                    loadFavoriteRadio()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun removeRadioFromFavorites(id: Int) {
        viewModelScope.launch {
            try {
                val resp = apiService.removeFavoriteRadioStation(id)
                if (resp.isSuccessful) {
                    loadFavoriteRadio()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun loadPlaylists() {
        val gen = sessionGeneration.get()
        viewModelScope.launch {
            try {
                val resp = apiService.getPlaylists()
                if (gen != sessionGeneration.get() || !sessionManager.isLoggedIn()) return@launch
                if (resp.isSuccessful) {
                    val remotePlaylists = resp.body().orEmpty()
                    _playlists.value = remotePlaylists
                    if (remotePlaylists.isNotEmpty()) {
                        syncCloudPlaylistsToLocal(remotePlaylists)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                e.printStackTrace()
            }
        }
    }

    private suspend fun syncCloudPlaylistsToLocal(remotePlaylists: List<PlaylistSummaryDto>) {
        val remoteDetails = supervisorScope {
            remotePlaylists.map { summary ->
                summary to async(Dispatchers.IO) {
                    runCatching { apiService.getPlaylist(summary.id) }.getOrNull()
                        ?.takeIf { it.isSuccessful }
                        ?.body()
                }
            }.map { (summary, deferred) -> summary to deferred.await() }
        }

        val baseUrl = sessionManager.getBaseUrl()
        withContext(Dispatchers.IO) {
            playlistSyncMutex.withLock {
                if (!sessionManager.isLoggedIn()) return@withLock
                val localList = db.localPlaylistDao().getAllPlaylists().first().toMutableList()
                for ((summary, detail) in remoteDetails) {
                    val cleanName = summary.name.trim().ifBlank { "Playlist" }
                    val mappedLocalId = localToRemotePlaylistIds.entries.firstOrNull { it.value == summary.id }?.key
                    val matchedLocal = mappedLocalId?.let { id -> localList.firstOrNull { it.id == id } }
                        ?: localList.firstOrNull { it.name.trim().equals(cleanName, ignoreCase = true) }
                    val localPlaylistId = matchedLocal?.id ?: run {
                        val created = LocalPlaylistEntity(name = cleanName)
                        val newId = db.localPlaylistDao().insertPlaylist(created)
                        localList.add(created.copy(id = newId))
                        newId
                    }
                    localToRemotePlaylistIds[localPlaylistId] = summary.id

                    val remoteTracks = detail?.tracks.orEmpty()
                    if (remoteTracks.isEmpty()) continue
                    val existingIds = db.localPlaylistDao().getTracksForPlaylistSync(localPlaylistId)
                        .map { it.trackId }
                        .toMutableList()
                    val toInsert = remoteTracks.mapNotNull { remoteTrack ->
                        val track = TrackSourceResolver.buildAudioTrackFromCloud(
                            source = remoteTrack.source,
                            externalId = remoteTrack.externalId,
                            rawTrackId = remoteTrack.trackId,
                            title = remoteTrack.title,
                            artist = remoteTrack.artist,
                            artworkUrl = remoteTrack.artworkUrl,
                            rawAudioUrl = remoteTrack.audioUrl,
                            durationMs = remoteTrack.durationMs,
                            baseUrl = baseUrl
                        ) ?: return@mapNotNull null
                        if (existingIds.any { areTrackIdsEqual(it, track.id) }) {
                            return@mapNotNull null
                        }
                        existingIds.add(track.id)
                        LocalPlaylistTrackEntity(
                            playlistId = localPlaylistId,
                            trackId = track.id,
                            title = track.title,
                            artist = track.artist,
                            audioUrl = track.audioUrl,
                            artworkUrl = track.artworkUrl,
                            durationMs = track.durationMs,
                            isLocal = false
                        )
                    }
                    if (toInsert.isNotEmpty()) {
                        db.localPlaylistDao().insertTracks(toInsert)
                    }
                }
            }
        }
    }

    fun getPlaylistTracks(playlistId: Long): Flow<List<LocalPlaylistTrackEntity>> {
        return db.localPlaylistDao().getTracksForPlaylist(playlistId)
    }

    fun createLocalPlaylist(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            try {
                val localId = db.localPlaylistDao().insertPlaylist(LocalPlaylistEntity(name = trimmed))
                if (sessionManager.isLoggedIn()) {
                    ensureRemotePlaylistId(localId, trimmed)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun deleteLocalPlaylist(playlistId: Long) {
        viewModelScope.launch {
            try {
                val playlistName = db.localPlaylistDao().getPlaylistById(playlistId)?.name
                // Fix #30: ForeignKey CASCADE deletes playlist tracks automatically
                db.localPlaylistDao().deletePlaylist(playlistId)
                db.localPlaylistDao().deleteTracksForPlaylist(playlistId)

                if (sessionManager.isLoggedIn()) {
                    syncPlaylistDeletionToBackend(playlistId, playlistName)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun addTrackToLocalPlaylist(playlistId: Long, track: AudioTrack) {
        addTracksToLocalPlaylist(playlistId, listOf(track))
    }

    fun addTracksToLocalPlaylist(playlistId: Long, tracks: List<AudioTrack>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            try {
                val entities = tracks.map { track ->
                    LocalPlaylistTrackEntity(
                        playlistId = playlistId,
                        trackId = track.id,
                        title = track.title,
                        artist = track.artist,
                        audioUrl = track.audioUrl,
                        artworkUrl = track.artworkUrl, // Fix #14: preserve artwork
                        durationMs = track.durationMs,
                        isLocal = track.isLocal
                    )
                }
                db.localPlaylistDao().insertTracks(entities)

                if (sessionManager.isLoggedIn()) {
                    val playlistName = db.localPlaylistDao().getPlaylistById(playlistId)?.name
                    if (!playlistName.isNullOrBlank()) {
                        val remoteId = ensureRemotePlaylistId(playlistId, playlistName)
                        if (remoteId != null) {
                            syncTracksToRemotePlaylist(remoteId, tracks)
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun createLocalPlaylistWithTracks(name: String, tracks: List<AudioTrack>, onCreated: ((Long) -> Unit)? = null) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            try {
                val newPl = LocalPlaylistEntity(name = trimmed)
                val plId = db.localPlaylistDao().insertPlaylist(newPl)
                if (tracks.isNotEmpty()) {
                    val entities = tracks.map { track ->
                        LocalPlaylistTrackEntity(
                            playlistId = plId,
                            trackId = track.id,
                            title = track.title,
                            artist = track.artist,
                            audioUrl = track.audioUrl,
                            artworkUrl = track.artworkUrl, // Fix #14: preserve artwork
                            durationMs = track.durationMs,
                            isLocal = track.isLocal
                        )
                    }
                    db.localPlaylistDao().insertTracks(entities)
                }
                onCreated?.invoke(plId)

                if (sessionManager.isLoggedIn()) {
                    val remoteId = ensureRemotePlaylistId(plId, trimmed)
                    if (remoteId != null && tracks.isNotEmpty()) {
                        syncTracksToRemotePlaylist(remoteId, tracks)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun removeTrackFromLocalPlaylist(playlistId: Long, trackId: String, rowId: Long = 0L) {
        viewModelScope.launch {
            try {
                val playlistName = db.localPlaylistDao().getPlaylistById(playlistId)?.name
                if (rowId > 0L) {
                    db.localPlaylistDao().removeTrackById(rowId)
                } else {
                    db.localPlaylistDao().removeTrackFromPlaylist(playlistId, trackId)
                }

                if (sessionManager.isLoggedIn()) {
                    syncPlaylistTrackRemovalToBackend(playlistId, playlistName, trackId)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun playLocalPlaylist(playlistId: Long, startIndex: Int = 0) {
        cancelPendingAutoplay()
        viewModelScope.launch {
            try {
                val tracks = db.localPlaylistDao().getTracksForPlaylistSync(playlistId).map { it.toAudioTrack() }
                if (tracks.isNotEmpty()) {
                    playerController.setQueue(tracks, startIndex)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun createPlaylist(name: String) {
        createLocalPlaylist(name)
    }

    fun deletePlaylist(playlistId: Int) {
        viewModelScope.launch {
            try {
                val mappedLocalId = localToRemotePlaylistIds.entries.firstOrNull { it.value == playlistId }?.key
                if (mappedLocalId != null) {
                    localToRemotePlaylistIds.remove(mappedLocalId)
                    db.localPlaylistDao().deletePlaylist(mappedLocalId)
                    db.localPlaylistDao().deleteTracksForPlaylist(mappedLocalId)
                }
                val deleted = playlistSyncMutex.withLock {
                    if (!sessionManager.isLoggedIn()) return@withLock false
                    val resp = apiService.deletePlaylist(playlistId)
                    resp.isSuccessful
                }
                if (deleted) {
                    loadPlaylists()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun addTrackToPlaylist(playlistId: Int, track: AudioTrack, source: String? = null) {
        viewModelScope.launch {
            try {
                val ref = TrackSourceResolver.resolveTrackRef(track, explicitSource = source) ?: return@launch
                val resp = apiService.addTrackToPlaylist(
                    playlistId = playlistId,
                    request = AddTrackToPlaylistRequestDto(
                        source = ref.source,
                        externalId = ref.externalId,
                        title = ref.title,
                        artist = ref.artist,
                        artworkUrl = ref.artworkUrl,
                        durationMs = ref.durationMs
                    )
                )
                if (resp.isSuccessful) {
                    loadPlaylists()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: Int, trackId: Int) {
        viewModelScope.launch {
            try {
                val resp = apiService.removeTrackFromPlaylist(playlistId, trackId)
                if (resp.isSuccessful) {
                    loadPlaylists()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun loadFavoriteTracks() {
        val gen = sessionGeneration.get()
        viewModelScope.launch {
            try {
                val resp = apiService.getFavoriteTracks()
                if (gen != sessionGeneration.get() || !sessionManager.isLoggedIn()) return@launch
                if (resp.isSuccessful) {
                    val remoteFavorites = resp.body().orEmpty()
                    _favoriteTracks.value = remoteFavorites
                    if (remoteFavorites.isNotEmpty()) {
                        syncCloudFavoritesToLocal(remoteFavorites)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                e.printStackTrace()
            }
        }
    }

    private suspend fun syncCloudFavoritesToLocal(remoteFavorites: List<FavoriteTrackDto>) {
        val baseUrl = sessionManager.getBaseUrl()
        withContext(Dispatchers.IO) {
            favoriteSyncMutex.withLock {
                if (!sessionManager.isLoggedIn()) return@withLock
                val existingIds = db.favoriteTrackDao().getAllFavorites().first()
                    .map { it.id }
                    .toMutableList()
                for (remoteFav in remoteFavorites) {
                    val track = TrackSourceResolver.buildAudioTrackFromCloud(
                        source = remoteFav.source,
                        externalId = remoteFav.externalId,
                        rawTrackId = remoteFav.trackId,
                        title = remoteFav.title,
                        artist = remoteFav.artist,
                        artworkUrl = remoteFav.artworkUrl,
                        rawAudioUrl = remoteFav.audioUrl,
                        durationMs = remoteFav.durationMs,
                        baseUrl = baseUrl
                    ) ?: continue
                    if (existingIds.any { areTrackIdsEqual(it, track.id) }) continue
                    existingIds.add(track.id)
                    db.favoriteTrackDao().insertFavorite(
                        FavoriteTrackEntity(
                            id = track.id,
                            title = track.title,
                            artist = track.artist,
                            audioUrl = track.audioUrl,
                            artworkUrl = track.artworkUrl,
                            durationMs = track.durationMs
                        )
                    )
                }
            }
        }
    }

    fun addTrackToFavorites(track: AudioTrack, source: String? = null) {
        viewModelScope.launch {
            try {
                val ref = TrackSourceResolver.resolveTrackRef(track, explicitSource = source) ?: return@launch
                val resp = apiService.addFavoriteTrack(
                    AddFavoriteTrackRequestDto(
                        source = ref.source,
                        externalId = ref.externalId,
                        title = ref.title,
                        artist = ref.artist,
                        artworkUrl = ref.artworkUrl,
                        durationMs = ref.durationMs
                    )
                )
                if (resp.isSuccessful) {
                    loadFavoriteTracks()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private suspend fun ensureRemotePlaylistId(localPlaylistId: Long?, playlistName: String): Int? =
        playlistSyncMutex.withLock {
            val cleanName = playlistName.trim()
            if (cleanName.isEmpty()) return@withLock null
            if (localPlaylistId != null) {
                localToRemotePlaylistIds[localPlaylistId]?.let { cachedId ->
                    return@withLock cachedId
                }
            }

            var remotePlaylists = _playlists.value
            var matched = remotePlaylists.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
            if (matched == null) {
                val fetchResp = runCatching { apiService.getPlaylists() }.getOrNull()
                if (fetchResp?.isSuccessful == true) {
                    remotePlaylists = fetchResp.body().orEmpty()
                    _playlists.value = remotePlaylists
                    matched = remotePlaylists.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
                }
            }
            if (matched != null) {
                if (localPlaylistId != null) localToRemotePlaylistIds[localPlaylistId] = matched.id
                return@withLock matched.id
            }

            val createResp = runCatching {
                apiService.createPlaylist(CreatePlaylistRequestDto(name = cleanName.take(200)))
            }.getOrNull()
            if (createResp?.isSuccessful == true) {
                val created = createResp.body()
                if (created != null) {
                    if (localPlaylistId != null) localToRemotePlaylistIds[localPlaylistId] = created.id
                    runCatching { apiService.getPlaylists() }.getOrNull()?.let { refreshResp ->
                        if (refreshResp.isSuccessful) {
                            _playlists.value = refreshResp.body().orEmpty()
                        }
                    }
                    return@withLock created.id
                }
            }
            null
        }

    private suspend fun syncTracksToRemotePlaylist(remotePlaylistId: Int, tracks: List<AudioTrack>) {
        playlistSyncMutex.withLock {
            if (!sessionManager.isLoggedIn()) return@withLock
            var syncedAny = false
            for (track in tracks) {
                val ref = TrackSourceResolver.resolveTrackRef(track) ?: continue
                try {
                    val resp = apiService.addTrackToPlaylist(
                        playlistId = remotePlaylistId,
                        request = AddTrackToPlaylistRequestDto(
                            source = ref.source,
                            externalId = ref.externalId,
                            title = ref.title,
                            artist = ref.artist,
                            artworkUrl = ref.artworkUrl,
                            durationMs = ref.durationMs
                        )
                    )
                    if (resp.isSuccessful || resp.code() == 409) {
                        syncedAny = true
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("MainPlayerViewModel", "Playlist track sync skipped: ${e.message}")
                }
            }
            if (syncedAny) {
                runCatching { apiService.getPlaylists() }.getOrNull()?.let { refreshResp ->
                    if (refreshResp.isSuccessful) {
                        _playlists.value = refreshResp.body().orEmpty()
                    }
                }
            }
        }
    }

    private suspend fun syncPlaylistTrackRemovalToBackend(
        localPlaylistId: Long,
        playlistName: String?,
        trackId: String
    ) {
        val (source, externalId) = TrackSourceResolver.resolveFromId(trackId) ?: return
        playlistSyncMutex.withLock {
            if (!sessionManager.isLoggedIn()) return@withLock
            val cleanName = playlistName?.trim()
            var remoteId = localToRemotePlaylistIds[localPlaylistId]
            if (remoteId == null && !cleanName.isNullOrBlank()) {
                remoteId = _playlists.value.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }?.id
                    ?: runCatching { apiService.getPlaylists() }.getOrNull()
                        ?.takeIf { it.isSuccessful }
                        ?.body()
                        ?.also { _playlists.value = it }
                        ?.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
                        ?.id
            }
            val targetPlaylistId = remoteId ?: return@withLock
            try {
                val detailResp = apiService.getPlaylist(targetPlaylistId)
                val remoteTrack = detailResp.body()?.tracks?.firstOrNull {
                    it.source.equals(source, ignoreCase = true) && it.externalId == externalId
                } ?: return@withLock
                val delResp = apiService.removeTrackFromPlaylist(targetPlaylistId, remoteTrack.id)
                if (delResp.isSuccessful) {
                    runCatching { apiService.getPlaylists() }.getOrNull()?.let { refreshResp ->
                        if (refreshResp.isSuccessful) _playlists.value = refreshResp.body().orEmpty()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("MainPlayerViewModel", "Playlist track removal sync skipped: ${e.message}")
            }
        }
    }

    private suspend fun syncPlaylistDeletionToBackend(localPlaylistId: Long, playlistName: String?) {
        playlistSyncMutex.withLock {
            if (!sessionManager.isLoggedIn()) return@withLock
            val cleanName = playlistName?.trim()
            var remoteId = localToRemotePlaylistIds.remove(localPlaylistId)
            if (remoteId == null && !cleanName.isNullOrBlank()) {
                remoteId = _playlists.value.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }?.id
                    ?: runCatching { apiService.getPlaylists() }.getOrNull()
                        ?.takeIf { it.isSuccessful }
                        ?.body()
                        ?.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
                        ?.id
            }
            val targetId = remoteId ?: return@withLock
            try {
                val delResp = apiService.deletePlaylist(targetId)
                if (delResp.isSuccessful) {
                    runCatching { apiService.getPlaylists() }.getOrNull()?.let { refreshResp ->
                        if (refreshResp.isSuccessful) _playlists.value = refreshResp.body().orEmpty()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("MainPlayerViewModel", "Playlist delete sync skipped: ${e.message}")
            }
        }
    }

    fun removeFavoriteTrack(id: Int) {
        viewModelScope.launch {
            try {
                val resp = apiService.removeFavoriteTrack(id)
                if (resp.isSuccessful) {
                    loadFavoriteTracks()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // Active download jobs & progress
    private val activeDownloadJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val _downloadProgress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Int>> = _downloadProgress.asStateFlow()

    // Direct Device Downloading & Room DB operations
    fun downloadTrackToDevice(track: AudioTrack) {
        // Rule 1: Never download live streams
        if (track.isLiveStream) {
            _authStatusMessage.value = "Неможливо завантажити прямий радіоефір"
            return
        }

        // Cancel previous job for the same track if any
        activeDownloadJobs[track.id]?.cancel()
        _downloadProgress.update { it + (track.id to 0) }

        val job = viewModelScope.launch {
            try {
                _authStatusMessage.value = "Завантаження: ${track.title} розпочато..."
                val downloadedFile = com.musicplayer.android.core.audio.TrackDownloadManager.downloadTrackToDevice(
                    context = getApplication(),
                    track = track,
                    backendBaseUrl = sessionManager.getBaseUrl(),
                    onProgress = { progress ->
                        _downloadProgress.update { it + (track.id to progress) }
                    }
                )

                if (downloadedFile != null && downloadedFile.exists() && downloadedFile.length() >= 51_200L) {
                    val localCoverUri = com.musicplayer.android.core.audio.TrackDownloadManager
                        .downloadArtworkToOfflineCache(getApplication(), track.id, track.artworkUrl)
                        ?: track.artworkUrl
                    db.cachedTrackDao().insertTrack(
                        CachedTrackEntity(
                            id = track.id,
                            title = track.title,
                            artist = track.artist,
                            localFilePath = downloadedFile.absolutePath,
                            originalUrl = track.audioUrl,
                            artworkUrl = localCoverUri,
                            durationMs = track.durationMs,
                            cachedAtTimestamp = System.currentTimeMillis()
                        )
                    )
                    com.musicplayer.android.core.audio.AudioArtworkFetcher.clearCache()
                    loadLocalTracks()
                    _authStatusMessage.value = "Завантажено на пристрій: ${track.artist} - ${track.title}"
                } else {
                    _authStatusMessage.value = "Не вдалося завантажити трек: помилка мережі"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("MainPlayerViewModel", "Error downloading track: ${e.message}", e)
                _authStatusMessage.value = "Помилка завантаження: ${e.message}"
            } finally {
                val selfJob = currentCoroutineContext()[Job]
                if (activeDownloadJobs[track.id] === selfJob) {
                    activeDownloadJobs.remove(track.id)
                    _downloadProgress.update { it - track.id }
                }
            }
        }
        activeDownloadJobs[track.id] = job
    }

    /** Backwards compatibility alias for caching/downloading */
    fun cacheTrack(track: AudioTrack) = downloadTrackToDevice(track)

    fun cancelDownload(trackId: String) {
        activeDownloadJobs[trackId]?.cancel()
        activeDownloadJobs.remove(trackId)
        _downloadProgress.update { it - trackId }
    }

    data class DeviceDeleteResult(
        val deletedCount: Int = 0,
        val pendingIntentSender: android.content.IntentSender? = null,
        val pendingTracks: List<AudioTrack> = emptyList()
    )

    fun removeCachedTrack(trackId: String) {
        viewModelScope.launch {
            try {
                val existing = db.cachedTrackDao().getTrackById(trackId)
                if (existing == null || !existing.hasValidDownloadedFile()) {
                    db.cachedTrackDao().deleteTrack(trackId)
                } else {
                    deleteDeviceTracks(listOf(existing.toAudioTrack()))
                }
            } catch (e: Exception) {
                android.util.Log.e("MainPlayerViewModel", "Error removing cached track: ${e.message}", e)
            }
        }
    }

    /**
     * Deletes on-device / downloaded tracks cleanly across active playback queue,
     * app-downloaded files + Room [CachedTrackEntity], and Android MediaStore.
     * Tracks requiring Android 10+ user consent are NOT detached from queue or wiped
     * from Room/private storage until consent succeeds in [completePendingDeviceTrackDeletion].
     */
    suspend fun deleteDeviceTracks(tracks: List<AudioTrack>): DeviceDeleteResult {
        if (tracks.isEmpty()) return DeviceDeleteResult()
        val appContext = getApplication<Application>()

        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val allCached = try {
                db.cachedTrackDao().getDownloadedTracksSync()
            } catch (e: Exception) {
                emptyList()
            }

            var deletedCount = 0
            val deletedTracks = mutableListOf<AudioTrack>()
            val consentUris = mutableListOf<android.net.Uri>()
            var recoverableSender: android.content.IntentSender? = null
            val pendingConsentTracks = mutableListOf<AudioTrack>()

            for (track in tracks) {
                var removedForThisTrack = false
                var needsConsentForThisTrack = false

                val matchingCached = allCached.filter {
                    com.musicplayer.android.core.audio.TrackDownloadManager.doesCachedEntityMatchLocalTrack(it, track)
                }

                // 1. Check/delete public MediaStore URIs first so consent-gated tracks stay intact on cancel
                for (entity in matchingCached) {
                    if (!track.id.startsWith("local_")) {
                        val exportedUris = com.musicplayer.android.core.audio.TrackDownloadManager
                            .findPublicMediaStoreUrisForEntity(appContext, entity)
                        for (exportedUri in exportedUris) {
                            when (val res = com.musicplayer.android.core.audio.TrackDownloadManager.tryDeleteMediaUri(appContext, exportedUri)) {
                                com.musicplayer.android.core.audio.TrackDownloadManager.UriDeleteOutcome.Deleted -> {
                                    removedForThisTrack = true
                                }
                                is com.musicplayer.android.core.audio.TrackDownloadManager.UriDeleteOutcome.NeedsConsent -> {
                                    consentUris.add(res.uri)
                                    if (recoverableSender == null) recoverableSender = res.recoverableIntentSender
                                    needsConsentForThisTrack = true
                                }
                                com.musicplayer.android.core.audio.TrackDownloadManager.UriDeleteOutcome.Failed -> Unit
                            }
                        }
                    }
                }

                val url = track.audioUrl
                if (url.startsWith("content://")) {
                    val uri = android.net.Uri.parse(url)
                    when (val res = com.musicplayer.android.core.audio.TrackDownloadManager.tryDeleteMediaUri(appContext, uri)) {
                        com.musicplayer.android.core.audio.TrackDownloadManager.UriDeleteOutcome.Deleted -> {
                            removedForThisTrack = true
                        }
                        is com.musicplayer.android.core.audio.TrackDownloadManager.UriDeleteOutcome.NeedsConsent -> {
                            consentUris.add(res.uri)
                            if (recoverableSender == null) recoverableSender = res.recoverableIntentSender
                            needsConsentForThisTrack = true
                        }
                        com.musicplayer.android.core.audio.TrackDownloadManager.UriDeleteOutcome.Failed -> Unit
                    }
                }

                if (needsConsentForThisTrack) {
                    pendingConsentTracks.add(track)
                    continue
                }

                // 2. No consent required: delete matching CachedTrackEntity & private offline files
                for (entity in matchingCached) {
                    val fileRemoved = com.musicplayer.android.core.audio.TrackDownloadManager.deleteDownloadedTrack(
                        entity.localFilePath
                    )
                    db.cachedTrackDao().deleteTrack(entity.id)
                    if (fileRemoved) removedForThisTrack = true
                }

                if (url.startsWith("file://") || url.startsWith("/")) {
                    val path = if (url.startsWith("file://")) {
                        com.musicplayer.android.core.audio.TrackDownloadManager.resolveLocalFileFromUriString(url)?.absolutePath
                    } else url
                    if (com.musicplayer.android.core.audio.TrackDownloadManager.deleteDownloadedTrack(path)) {
                        removedForThisTrack = true
                    }
                }

                if (removedForThisTrack) {
                    deletedCount++
                    deletedTracks.add(track)
                }
            }

            if (deletedTracks.isNotEmpty()) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    detachTracksFromPlaybackQueue(deletedTracks)
                }
            }

            // Refresh device scan list immediately for any directly deleted tracks
            loadLocalTracks()

            val batchIntentSender = when {
                consentUris.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R -> {
                    try {
                        android.provider.MediaStore.createDeleteRequest(
                            appContext.contentResolver,
                            consentUris.distinct()
                        ).intentSender
                    } catch (e: Exception) {
                        android.util.Log.e("MainPlayerViewModel", "createDeleteRequest failed: ${e.message}", e)
                        recoverableSender
                    }
                }
                else -> recoverableSender
            }

            DeviceDeleteResult(
                deletedCount = deletedCount,
                pendingIntentSender = batchIntentSender,
                pendingTracks = pendingConsentTracks.distinctBy { it.id }
            )
        }
    }

    suspend fun completePendingDeviceTrackDeletion(tracks: List<AudioTrack>) {
        if (tracks.isEmpty()) return
        kotlinx.coroutines.withContext(Dispatchers.Main) {
            detachTracksFromPlaybackQueue(tracks)
        }
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val allCached = try {
                db.cachedTrackDao().getDownloadedTracksSync()
            } catch (e: Exception) {
                emptyList()
            }
            for (track in tracks) {
                allCached
                    .filter { com.musicplayer.android.core.audio.TrackDownloadManager.doesCachedEntityMatchLocalTrack(it, track) }
                    .forEach { entity ->
                        com.musicplayer.android.core.audio.TrackDownloadManager.deleteDownloadedTrack(entity.localFilePath)
                        db.cachedTrackDao().deleteTrack(entity.id)
                    }
            }
            loadLocalTracks()
        }
    }

    private fun detachTracksFromPlaybackQueue(tracks: List<AudioTrack>) {
        val state = playbackState.value
        val activeId = state.currentTrack?.id
        val isDeletingActive = activeId != null && tracks.any {
            areTrackIdsEqual(it.id, activeId) || it.audioUrl == state.currentTrack.audioUrl
        }
        if (isDeletingActive && state.isPlaying) {
            playerController.pause()
        }
        val indicesToRemove = state.queue.mapIndexedNotNull { idx, qTrack ->
            val matches = tracks.any {
                areTrackIdsEqual(it.id, qTrack.id) || it.audioUrl == qTrack.audioUrl
            }
            if (matches) idx else null
        }.sortedDescending()
        indicesToRemove.forEach { idx ->
            playerController.removeFromQueue(idx)
        }
    }

    // Auth actions
    fun login(email: String, pass: String) {
        viewModelScope.launch {
            try {
                _authStatusMessage.value = "Вхід..."
                val resp = apiService.login(LoginRequestDto(email = email.trim(), password = pass))
                if (resp.isSuccessful && resp.body() != null) {
                    val authData = resp.body()!!
                    val token = authData.resolvedAccessToken()
                    if (!token.isNullOrBlank()) {
                        NetworkClient.authInterceptor.authToken = token
                        sessionManager.saveSession(
                            token = token,
                            userId = authData.userId,
                            username = authData.username,
                            email = authData.email ?: email,
                            refreshToken = authData.refreshToken
                        )
                        _currentUser.value = authData.username ?: authData.email ?: email
                        _authStatusMessage.value = "Авторизовано: ${_currentUser.value}"
                        sessionGeneration.incrementAndGet()
                        loadBackendData()
                    } else {
                        _authStatusMessage.value = "Помилка: відсутній токен авторизації"
                    }
                } else {
                    _authStatusMessage.value = "Помилка входу: HTTP ${resp.code()}"
                }
            } catch (e: Exception) {
                _authStatusMessage.value = "Сервер недоступний: ${e.message}"
            }
        }
    }

    fun register(username: String, email: String, pass: String) {
        viewModelScope.launch {
            try {
                _authStatusMessage.value = "Реєстрація..."
                val resp = apiService.register(RegisterRequestDto(username = username.trim(), email = email.trim(), password = pass))
                if (resp.isSuccessful) {
                    val user = resp.body()
                    val accessToken = user?.resolvedAccessToken()
                    if (!accessToken.isNullOrBlank()) {
                        NetworkClient.authInterceptor.authToken = accessToken
                        sessionManager.saveSession(
                            token = accessToken,
                            userId = user.id,
                            username = user.username,
                            email = user.email,
                            refreshToken = user.refreshToken
                        )
                        _currentUser.value = user.username
                        _authStatusMessage.value = "Реєстрація успішна! Авторизовано: ${user.username}"
                        sessionGeneration.incrementAndGet()
                        loadBackendData()
                    } else {
                        _authStatusMessage.value = "Реєстрація успішна! Входимо..."
                        login(email, pass)
                    }
                } else {
                    _authStatusMessage.value = "Помилка реєстрації: HTTP ${resp.code()}"
                }
            } catch (e: Exception) {
                _authStatusMessage.value = "Сервер недоступний: ${e.message}"
            }
        }
    }

    fun logout() {
        sessionGeneration.incrementAndGet()
        validateSessionJob?.cancel()
        validateSessionJob = null
        loadBackendDataJob?.cancel()
        loadBackendDataJob = null
        val currentRefresh = sessionManager.getRefreshToken()
        sessionManager.clearSession()
        NetworkClient.authInterceptor.authToken = null
        _currentUser.value = null
        _userStatsSummary.value = null
        _playlists.value = emptyList()
        _favoriteTracks.value = emptyList()
        _favoriteRadioStations.value = emptyList()
        localToRemotePlaylistIds.clear()
        _authStatusMessage.value = "Ви вийшли з акаунту"

        if (!currentRefresh.isNullOrBlank()) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    apiService.revokeToken(RefreshTokenRequestDto(refreshToken = currentRefresh))
                }
            }
        }
    }

    fun loadStats(period: String = _statsPeriod.value) {
        val normalizedPeriod = when (period.lowercase()) {
            "day", "week", "month", "all" -> period.lowercase()
            else -> "week"
        }
        _statsPeriod.value = normalizedPeriod
        statsJob?.cancel()
        statsJob = viewModelScope.launch {
            _statsLoading.value = true
            _statsError.value = null
            try {
                val (systemResp, overviewResp, userResp) = supervisorScope {
                    val systemDeferred = async(Dispatchers.IO) {
                        runCatching { apiService.getSystemReport(normalizedPeriod) }.getOrNull()
                    }
                    val overviewDeferred = async(Dispatchers.IO) {
                        runCatching { apiService.getPublicOverview() }.getOrNull()
                    }
                    val userDeferred = if (sessionManager.isLoggedIn()) {
                        async(Dispatchers.IO) {
                            runCatching { apiService.getUserStatsSummary(normalizedPeriod) }.getOrNull()
                        }
                    } else {
                        _userStatsSummary.value = null
                        null
                    }
                    Triple(
                        systemDeferred.await(),
                        overviewDeferred.await(),
                        userDeferred?.await()
                    )
                }

                var anySuccess = false
                if (systemResp?.isSuccessful == true && systemResp.body() != null) {
                    _systemReport.value = systemResp.body()
                    anySuccess = true
                }
                if (overviewResp?.isSuccessful == true && overviewResp.body() != null) {
                    _publicOverview.value = overviewResp.body()
                    anySuccess = true
                }
                if (userResp?.isSuccessful == true && userResp.body() != null) {
                    _userStatsSummary.value = userResp.body()
                    anySuccess = true
                }
                if (!anySuccess) {
                    val codeLabel = systemResp?.code()?.let { " (HTTP $it)" }.orEmpty()
                    _statsError.value = "Сервер статистики недоступний$codeLabel"
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _statsError.value = "Не вдалося завантажити статистику: ${e.message}"
            } finally {
                if (statsJob === currentCoroutineContext()[Job]) {
                    _statsLoading.value = false
                }
            }
        }
    }

    /**
     * Plays a curated playlist. If tracks are already populated, starts playback immediately.
     * Otherwise fetches tracks using YouTube search for the playlist topic and plays them.
     */
    fun playCuratedPlaylist(playlist: com.musicplayer.android.core.audio.CuratedPlaylist, startIndex: Int = 0) {
        viewModelScope.launch {
            if (playlist.tracks.isNotEmpty()) {
                playQueue(playlist.tracks, startIndex)
                return@launch
            }
            if (playlist.searchQuery.isNotBlank()) {
                _curatedTracksLoading.value = true
                try {
                    val dtoList = withContext(Dispatchers.IO) {
                        com.musicplayer.android.core.audio.YouTubeExtractorService.search(playlist.searchQuery, limit = 40)
                    }
                    val tracks = dtoList.map { it.toAudioTrack(sessionManager.getBaseUrl()) }
                    if (tracks.isNotEmpty()) {
                        // Cache tracks in memory / state
                        _curatedPlaylists.value = _curatedPlaylists.value.map {
                            if (it.id == playlist.id) it.copy(tracks = tracks) else it
                        }
                        playQueue(tracks, startIndex)
                    }
                } catch (e: Exception) {
                    android.util.Log.e("MainPlayerViewModel", "Failed to load curated playlist: ${playlist.title}", e)
                } finally {
                    _curatedTracksLoading.value = false
                }
            }
        }
    }

    /**
     * Plays tracks for a given music genre / mood category.
     */
    fun playGenre(genre: com.musicplayer.android.core.audio.MusicGenre) {
        viewModelScope.launch {
            _curatedTracksLoading.value = true
            try {
                val dtoList = withContext(Dispatchers.IO) {
                    com.musicplayer.android.core.audio.YouTubeExtractorService.search(genre.searchQuery, limit = 40)
                }
                val tracks = dtoList.map { it.toAudioTrack(sessionManager.getBaseUrl()) }
                if (tracks.isNotEmpty()) {
                    playQueue(tracks, 0)
                }
            } catch (e: Exception) {
                android.util.Log.e("MainPlayerViewModel", "Failed to load genre tracks: ${genre.name}", e)
            } finally {
                _curatedTracksLoading.value = false
            }
        }
    }

    /**
     * Plays all tracks by a specific artist.
     */
    fun playArtistTracks(artist: com.musicplayer.android.core.audio.ArtistInfo, startIndex: Int = 0) {
        if (artist.tracks.isNotEmpty()) {
            playQueue(artist.tracks, startIndex)
        }
    }

    fun loadFeaturedYouTubePlaylistsIfNeeded(force: Boolean = false) {
        if (!force && (_featuredYouTubePlaylists.value.isNotEmpty() || _isLoadingFeaturedPlaylists.value)) return
        featuredPlaylistsJob?.cancel()
        featuredPlaylistsJob = viewModelScope.launch {
            _isLoadingFeaturedPlaylists.value = true
            try {
                val results = com.musicplayer.android.core.audio.ExternalPlaylistService
                    .fetchFeaturedYouTubePlaylists(limit = 32)
                if (results.isNotEmpty()) {
                    _featuredYouTubePlaylists.value = results
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("MainPlayerViewModel", "Featured YouTube playlists load failed: ${e.message}")
            } finally {
                if (featuredPlaylistsJob === currentCoroutineContext()[Job]) {
                    _isLoadingFeaturedPlaylists.value = false
                }
            }
        }
    }

    fun setPlaylistSearchSourceFilter(filter: com.musicplayer.android.core.audio.ExternalPlaylistSource) {
        if (_playlistSearchSourceFilter.value == filter) return
        _playlistSearchSourceFilter.value = filter
        if (lastPlaylistSearchQuery.isNotBlank()) {
            searchExternalPlaylists(lastPlaylistSearchQuery, filter)
        }
    }

    fun searchExternalPlaylists(
        query: String,
        sourceFilter: com.musicplayer.android.core.audio.ExternalPlaylistSource = com.musicplayer.android.core.audio.ExternalPlaylistSource.YOUTUBE
    ) {
        val clean = query.trim()
        lastPlaylistSearchQuery = clean
        externalPlaylistSearchJob?.cancel()
        _externalPlaylistSearchError.value = null
        if (clean.isBlank()) {
            _searchedExternalPlaylists.value = emptyList()
            _isSearchingExternalPlaylists.value = false
            return
        }

        externalPlaylistSearchJob = viewModelScope.launch {
            _isSearchingExternalPlaylists.value = true
            try {
                val results = com.musicplayer.android.core.audio.ExternalPlaylistService.searchPlaylists(
                    query = clean,
                    sourceFilter = sourceFilter,
                    limitPerSource = com.musicplayer.android.core.audio.ExternalPlaylistService.DEFAULT_SEARCH_LIMIT
                )
                _searchedExternalPlaylists.value = results
                if (results.isEmpty()) {
                    _externalPlaylistSearchError.value = "Плейлисти за запитом «$clean» не знайдено"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _searchedExternalPlaylists.value = emptyList()
                _externalPlaylistSearchError.value = "Не вдалося знайти плейлисти: ${e.message ?: "помилка мережі"}"
            } finally {
                if (externalPlaylistSearchJob === currentCoroutineContext()[Job]) {
                    _isSearchingExternalPlaylists.value = false
                }
            }
        }
    }

    fun openExternalPlaylist(summary: com.musicplayer.android.core.audio.ExternalPlaylistSummary) {
        openExternalPlaylist(
            urlOrId = summary.url,
            sourceHint = summary.source,
            titleHint = summary.title,
            authorHint = summary.author,
            artworkHint = summary.artworkUrl
        )
    }

    fun openExternalPlaylist(
        urlOrId: String,
        sourceHint: String? = null,
        titleHint: String? = null,
        authorHint: String? = null,
        artworkHint: String? = null
    ) {
        val clean = urlOrId.trim()
        if (clean.isBlank()) return
        openPlaylistJob?.cancel()
        _openedPlaylistError.value = null
        _isLoadingOpenedPlaylist.value = true
        _openedPlaylistDetails.value = com.musicplayer.android.core.audio.ExternalPlaylistDetails(
            summary = com.musicplayer.android.core.audio.ExternalPlaylistSummary(
                id = clean,
                source = sourceHint
                    ?: com.musicplayer.android.core.audio.ExternalPlaylistService.parsePlaylistUrlOrId(clean)?.source
                    ?: com.musicplayer.android.core.audio.ExternalPlaylistSource.YOUTUBE.id,
                title = titleHint?.takeIf { it.isNotBlank() } ?: "Завантаження плейлиста...",
                author = authorHint?.takeIf { it.isNotBlank() } ?: "",
                url = clean,
                artworkUrl = artworkHint
            ),
            tracks = emptyList()
        )

        openPlaylistJob = viewModelScope.launch {
            try {
                val details = com.musicplayer.android.core.audio.ExternalPlaylistService.fetchPlaylistDetails(
                    playlistUrlOrId = clean,
                    sourceHint = sourceHint,
                    titleHint = titleHint,
                    authorHint = authorHint,
                    artworkHint = artworkHint
                )
                if (details != null && details.tracks.isNotEmpty()) {
                    val playableTracks = details.tracks.filter {
                        com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it)
                    }
                    if (playableTracks.isNotEmpty()) {
                        _openedPlaylistDetails.value = details.copy(tracks = playableTracks)
                        _openedPlaylistError.value = null
                        val upcomingYt = playableTracks.take(6).map { it.id }.filter { it.startsWith("youtube_") }
                        com.musicplayer.android.core.audio.YouTubeExtractorService.prefetchNextTracks(upcomingYt)
                    } else {
                        _openedPlaylistError.value = "У плейлисті немає доступних для відтворення треків"
                    }
                } else {
                    _openedPlaylistError.value = "Плейлист порожній або не підтримується"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _openedPlaylistError.value = "Помилка завантаження плейлиста: ${e.message ?: "перевірте посилання"}"
            } finally {
                if (openPlaylistJob === currentCoroutineContext()[Job]) {
                    _isLoadingOpenedPlaylist.value = false
                }
            }
        }
    }

    fun openCuratedPlaylistDetails(playlist: com.musicplayer.android.core.audio.CuratedPlaylist) {
        openPlaylistJob?.cancel()
        _openedPlaylistError.value = null
        val summary = com.musicplayer.android.core.audio.ExternalPlaylistSummary(
            id = playlist.id,
            source = com.musicplayer.android.core.audio.ExternalPlaylistSource.CURATED.id,
            title = playlist.title,
            author = playlist.description,
            url = playlist.searchQuery,
            trackCount = playlist.tracks.size
        )
        if (playlist.tracks.isNotEmpty()) {
            val playable = playlist.tracks.filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
            _openedPlaylistDetails.value = com.musicplayer.android.core.audio.ExternalPlaylistDetails(summary.copy(trackCount = playable.size), playable)
            _isLoadingOpenedPlaylist.value = false
            return
        }

        _openedPlaylistDetails.value = com.musicplayer.android.core.audio.ExternalPlaylistDetails(summary, emptyList())
        _isLoadingOpenedPlaylist.value = true
        openPlaylistJob = viewModelScope.launch {
            try {
                val dtoList = withContext(Dispatchers.IO) {
                    com.musicplayer.android.core.audio.YouTubeExtractorService.search(playlist.searchQuery, limit = 40)
                }
                val tracks = dtoList.map { it.toAudioTrack(sessionManager.getBaseUrl()) }
                    .filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
                if (tracks.isNotEmpty()) {
                    _curatedPlaylists.value = _curatedPlaylists.value.map {
                        if (it.id == playlist.id) it.copy(tracks = tracks) else it
                    }
                    _openedPlaylistDetails.value = com.musicplayer.android.core.audio.ExternalPlaylistDetails(
                        summary = summary.copy(trackCount = tracks.size, artworkUrl = tracks.firstOrNull()?.artworkUrl),
                        tracks = tracks
                    )
                    val upcomingYt = tracks.take(6).map { it.id }.filter { it.startsWith("youtube_") }
                    com.musicplayer.android.core.audio.YouTubeExtractorService.prefetchNextTracks(upcomingYt)
                } else {
                    _openedPlaylistError.value = "Не вдалося завантажити треки добірки"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _openedPlaylistError.value = "Помилка завантаження добірки: ${e.message}"
            } finally {
                if (openPlaylistJob === currentCoroutineContext()[Job]) {
                    _isLoadingOpenedPlaylist.value = false
                }
            }
        }
    }

    fun openGenrePlaylistDetails(genre: com.musicplayer.android.core.audio.MusicGenre) {
        openPlaylistJob?.cancel()
        _openedPlaylistError.value = null
        val summary = com.musicplayer.android.core.audio.ExternalPlaylistSummary(
            id = "genre_${genre.id}",
            source = com.musicplayer.android.core.audio.ExternalPlaylistSource.CURATED.id,
            title = genre.name,
            author = "Жанрова добірка",
            url = genre.searchQuery
        )
        _openedPlaylistDetails.value = com.musicplayer.android.core.audio.ExternalPlaylistDetails(summary, emptyList())
        _isLoadingOpenedPlaylist.value = true
        openPlaylistJob = viewModelScope.launch {
            try {
                val dtoList = withContext(Dispatchers.IO) {
                    com.musicplayer.android.core.audio.YouTubeExtractorService.search(genre.searchQuery, limit = 40)
                }
                val tracks = dtoList.map { it.toAudioTrack(sessionManager.getBaseUrl()) }
                    .filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
                if (tracks.isNotEmpty()) {
                    _openedPlaylistDetails.value = com.musicplayer.android.core.audio.ExternalPlaylistDetails(
                        summary = summary.copy(trackCount = tracks.size, artworkUrl = tracks.firstOrNull()?.artworkUrl),
                        tracks = tracks
                    )
                    val upcomingYt = tracks.take(6).map { it.id }.filter { it.startsWith("youtube_") }
                    com.musicplayer.android.core.audio.YouTubeExtractorService.prefetchNextTracks(upcomingYt)
                } else {
                    _openedPlaylistError.value = "Треки для жанру не знайдено"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _openedPlaylistError.value = "Помилка завантаження жанру: ${e.message}"
            } finally {
                if (openPlaylistJob === currentCoroutineContext()[Job]) {
                    _isLoadingOpenedPlaylist.value = false
                }
            }
        }
    }

    fun clearOpenedExternalPlaylist() {
        openPlaylistJob?.cancel()
        _isLoadingOpenedPlaylist.value = false
        _openedPlaylistError.value = null
        _openedPlaylistDetails.value = null
    }

    fun saveOpenedPlaylistToLibrary(customName: String? = null, onSaved: ((Long, String) -> Unit)? = null) {
        val details = _openedPlaylistDetails.value ?: return
        if (details.tracks.isEmpty()) return
        val finalName = customName?.trim()?.takeIf { it.isNotBlank() } ?: details.summary.title
        createLocalPlaylistWithTracks(finalName, details.tracks) { id ->
            onSaved?.invoke(id, finalName)
        }
    }

    override fun onCleared() {
        super.onCleared()
        com.musicplayer.android.core.audio.MusicPlayerService.isUiAutoplayObserverActive = false
        NetworkClient.authInterceptor.onUnauthorizedListener = null
        val state = playbackState.value
        val track = state.currentTrack
        if (track != null) {
            persistQueueIfChanged(state, track)
            if (state.currentPositionMs > 0L) {
                sessionManager.saveLastPlayedTrack(track, state.currentPositionMs)
            }
        }
        playerController.release()
        // Keep SleepTimer alive if background MusicPlayerService is still active
        if (com.musicplayer.android.core.audio.MusicPlayerService.activeInstance == null) {
            com.musicplayer.android.core.audio.SleepTimer.cancel()
        }
    }

    companion object {
        internal fun buildQueuePersistenceSignature(queue: List<AudioTrack>, currentIndex: Int): String {
            var hash = 1
            for (t in queue) {
                hash = 31 * hash + t.id.hashCode()
            }
            return "${queue.size}:$hash:$currentIndex"
        }

        internal fun pickPreviousHistoryTrack(
            history: List<AudioTrack>,
            currentTrack: AudioTrack?,
            currentQueue: List<AudioTrack>
        ): AudioTrack? = history.firstOrNull { entry ->
            (currentTrack == null || !areTrackIdsEqual(entry.id, currentTrack.id)) &&
                currentQueue.none { areTrackIdsEqual(it.id, entry.id) }
        }

        val DEFAULT_UA_RADIO_STATIONS = listOf(
            RadioStationDto(
                stationId = "hitfm_ua",
                name = "Хіт FM",
                streamUrl = "https://online.hitfm.ua/HitFM_HD",
                country = "Ukraine",
                countryCode = "UA",
                genre = "Хіти / Поп",
                codec = "MP3/AAC"
            ),
            RadioStationDto(
                stationId = "kissfm_ua",
                name = "Kiss FM Ukraine",
                streamUrl = "https://online.kissfm.ua/KissFM_HD",
                country = "Ukraine",
                countryCode = "UA",
                genre = "Dance / EDM",
                codec = "MP3/AAC"
            ),
            RadioStationDto(
                stationId = "radioroks_ua",
                name = "Radio ROKS",
                streamUrl = "https://online.radioroks.ua/RadioROKS_HD",
                country = "Ukraine",
                countryCode = "UA",
                genre = "Рок-класика",
                codec = "MP3/AAC"
            ),
            RadioStationDto(
                stationId = "bayraktar_ua",
                name = "Радіо Байрактар",
                streamUrl = "https://online.radiobayraktar.ua/RadioBayraktar_HD",
                country = "Ukraine",
                countryCode = "UA",
                genre = "Українська музика",
                codec = "MP3/AAC"
            ),
            RadioStationDto(
                stationId = "radiorelax_ua",
                name = "Radio Relax",
                streamUrl = "https://online.radiorelax.ua/RadioRelax_HD",
                country = "Ukraine",
                countryCode = "UA",
                genre = "Легка музика / Chill",
                codec = "MP3/AAC"
            ),
            RadioStationDto(
                stationId = "radiojazz_ua",
                name = "Radio Jazz",
                streamUrl = "https://online.radiojazz.ua/RadioJazz_HD",
                country = "Ukraine",
                countryCode = "UA",
                genre = "Джаз та Блюз",
                codec = "MP3/AAC"
            ),
            RadioStationDto(
                stationId = "melodiafm_ua",
                name = "Мелодія FM",
                streamUrl = "https://online.melodiafm.ua/MelodiaFM_HD",
                country = "Ukraine",
                countryCode = "UA",
                genre = "Ретро та Хіти",
                codec = "MP3/AAC"
            ),
            RadioStationDto(
                stationId = "nasheradio_ua",
                name = "Наше Радіо",
                streamUrl = "https://online.nasheradio.ua/NasheRadio_HD",
                country = "Ukraine",
                countryCode = "UA",
                genre = "Український Поп",
                codec = "MP3/AAC"
            ),
            RadioStationDto(
                stationId = "radiotrek_ua",
                name = "Радіо Трек",
                streamUrl = "http://online2.radiotrek.rv.ua:8000/MP3_128",
                country = "Ukraine",
                countryCode = "UA",
                genre = "Поп / Новини",
                codec = "MP3"
            )
        )
    }
}
