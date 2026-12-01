package com.donsik.sideb.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.donsik.sideb.SideBApp
import com.donsik.sideb.data.GeminiUsage
import com.donsik.sideb.data.LibraryCleaner
import com.donsik.sideb.data.PlaylistWithCount
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.net.GeminiClient
import com.donsik.sideb.net.YouTubeClient
import com.donsik.sideb.player.PlaybackErrorBus
import com.donsik.sideb.player.PlaybackFailure
import com.donsik.sideb.player.NowPlaying
import com.donsik.sideb.player.PlayerHub
import com.donsik.sideb.rec.HomeSection
import com.donsik.sideb.rec.Mood
import com.donsik.sideb.rec.Moods
import com.donsik.sideb.rec.Pick
import com.donsik.sideb.rec.RecMode
import com.donsik.sideb.rec.SimilarArtist
import com.donsik.sideb.rec.toEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class SideBTab(val label: String) {
    DECK("DECK"), HOME("HOME"), SEARCH("SEARCH"), LIBRARY("LIBRARY")
}

data class SectionUi(
    val section: HomeSection? = null,
    val loading: Boolean = false,
    val error: String? = null
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val graph = app as SideBApp
    private val repo get() = graph.repo
    private val settings get() = graph.settings
    private val youtube get() = graph.youtube
    private val homeRepo get() = graph.home
    private val recommender get() = graph.recommender
    private val gemini get() = graph.gemini

    val hub = PlayerHub(app)
    val now = hub.now
    val queue = hub.queue
    val connected = hub.connected

    // ── 자동 큐(이어 재생) ──
    /** 검색에서 1곡을 틀었을 때 다음 곡을 받아 오는 작업. 다른 곡을 틀면 취소합니다. */
    private var autoQueueJob: Job? = null
    private var autoQueueSeed: String? = null

    /** 재생 명령 세대 — 새 곡을 틀 때마다 올려, 늦게 도착한 추천이 엉뚱한 큐에 붙지 않게 합니다. */
    private var playSession = 0

    /** 큐 끝에 닿았을 때 다음 곡을 받아 오는 무한 라디오 작업. */
    private var radioJob: Job? = null
    private var radioSeed: String? = null
    private val radioAttempts = HashMap<String, RadioAttempt>()

    private data class RadioAttempt(var count: Int = 0, var at: Long = 0L)

    // ── 화면 상태 ──
    var tab by mutableStateOf(SideBTab.DECK)
    var showSettings by mutableStateOf(false)
    var showQueue by mutableStateOf(false)
    var showPlaylistPicker by mutableStateOf(false)
    var pendingTrack by mutableStateOf<TrackEntity?>(null)
    var openPlaylist by mutableStateOf<PlaylistWithCount?>(null)
    var openPlaylistTracks by mutableStateOf<List<TrackEntity>>(emptyList())
    var toast by mutableStateOf<String?>(null)
    var creatingPlaylist by mutableStateOf(false)
    var confirmDelete by mutableStateOf<PlaylistWithCount?>(null)
    var renameTarget by mutableStateOf<PlaylistWithCount?>(null)

    // ── 취향 온보딩 ──
    var showArtistOnboarding by mutableStateOf(false)
        private set
    /** Gemini 키를 처음 저장해 띄운 온보딩인지(문구가 달라집니다). */
    var artistOnboardingAfterKey by mutableStateOf(false)
        private set

    // ── 온보딩 '가수 검색' (유튜브 뮤직 아티스트 프로필) ──
    var artistResults by mutableStateOf<List<YouTubeClient.YtArtist>>(emptyList())
        private set
    var artistSearching by mutableStateOf(false)
        private set
    var artistSearchError by mutableStateOf<String?>(null)
        private set
    private var artistSearchJob: Job? = null

    // ── 홈 섹션 ──
    var dailyUi by mutableStateOf(SectionUi())
        private set
    var tasteUi by mutableStateOf(SectionUi())
        private set
    var newUi by mutableStateOf(SectionUi())
        private set
    var similarSeed by mutableStateOf<String?>(null)
        private set
    var similarArtists by mutableStateOf<List<SimilarArtist>>(emptyList())
        private set
    var similarLoading by mutableStateOf(false)
        private set
    var selectedMood by mutableStateOf<Mood?>(null)
        private set
    var moodUi by mutableStateOf(SectionUi())
        private set
    var homeRefreshing by mutableStateOf(false)
        private set

    /** v1.0.4 첫 실행 정리(기존 유튜버 영상 기록 → 유튜브 뮤직 정식 곡) 진행 중. */
    var musicMigrating by mutableStateOf(false)
        private set

    // ── 검색 ──
    var query by mutableStateOf("")
    var results by mutableStateOf<List<YouTubeClient.YtTrack>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    var recentQueries by mutableStateOf<List<String>>(emptyList())
        private set

    // ── 보관함 ──
    val liked: StateFlow<List<TrackEntity>> =
        repo.likedTracks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(4000), emptyList())

    val playlists: StateFlow<List<PlaylistWithCount>> =
        repo.playlists.stateIn(viewModelScope, SharingStarted.WhileSubscribed(4000), emptyList())

    val recent: StateFlow<List<TrackEntity>> =
        repo.recentTracks(40).stateIn(viewModelScope, SharingStarted.WhileSubscribed(4000), emptyList())

    val currentLiked: StateFlow<Boolean> = now
        .map { it.videoId }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id.isBlank()) flowOf(false) else repo.isLiked(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(4000), false)

    // ── 설정 ──
    val geminiKey: StateFlow<String> = settings.geminiKey
    val aiDjEnabled: StateFlow<Boolean> = settings.aiDjEnabled
    val cacheEnabled: StateFlow<Boolean> = settings.cacheEnabled
    val favoriteArtists: StateFlow<List<String>> = settings.favoriteArtists
    val artistOnboardingDone: StateFlow<Boolean> = settings.artistOnboardingDone
    val usage: StateFlow<GeminiUsage> = settings.usage
    val recMode: StateFlow<RecMode> = recommender.mode
    val lastWhy: StateFlow<String?> = recommender.lastWhy
    var keyTestMessage by mutableStateOf<String?>(null)
        private set
    var keyTesting by mutableStateOf(false)
        private set

    // ── 재생 실패 안내 ──
    val playbackError: StateFlow<PlaybackFailure?> = PlaybackErrorBus.failure

    // ── 재생 진단 ──
    var diagnosticLines by mutableStateOf<List<String>>(emptyList())
        private set
    var diagnosing by mutableStateOf(false)
        private set

    init {
        hub.connect()
        // v1.0.4 — 스킵/완청 신호를 취향 기록으로 남깁니다(30초 미만 = 스킵, 70% 이상 = 완청).
        hub.onSkip = { videoId ->
            viewModelScope.launch {
                runCatching { repo.recordSkip(videoId) }
                recommender.invalidateTaste()
            }
        }
        hub.onComplete = { videoId ->
            viewModelScope.launch {
                runCatching { repo.recordComplete(videoId) }
                recommender.invalidateTaste()
            }
        }
        if (settings.needsArtistOnboarding()) showArtistOnboarding = true
        watchRadioTail()
        viewModelScope.launch {
            PlaybackErrorBus.failure.collect { failure ->
                if (failure != null) showToast("재생 실패 · ${failure.reason}")
            }
        }
        // v1.0.4 — 첫 실행에서만 기존 일반 유튜브 기록을 정리한 뒤 홈을 새로 그립니다.
        // (정리 전 기록으로 홈을 그리면 옛 유튜버 이름이 한 번 더 보입니다)
        if (settings.needsYtMusicMigration()) migrateThenRefresh() else refreshHome()
    }

    /**
     * v1.0.4 첫 실행 — DB 의 일반 유튜브 기록을 유튜브 뮤직 정식 곡으로 다시 맞춥니다.
     * 검색이 막혀 판단하지 못한 곡이 있으면 완료 표시를 미루고 다음 실행에서 이어서 합니다.
     */
    private fun migrateThenRefresh() {
        musicMigrating = true
        viewModelScope.launch {
            val result = runCatching { graph.libraryCleaner.run() }
                .getOrElse { LibraryCleaner.Result(unknown = 1) }
            runCatching { repo.clearCache() }
            if (!result.aborted) {
                settings.markYtMusicMigrated()
            }
            musicMigrating = false
            // 옛 추천(유튜버 기준)을 한 화면도 보여 주지 않도록 무조건 강제 새로고침합니다.
            refreshHome(force = true)
            if (result.changed) {
                val what = buildString {
                    if (result.refreshed > 0) append("${result.refreshed}곡을 유튜브 뮤직 정식 곡으로 맞추고")
                    if (result.removed > 0) {
                        if (isNotEmpty()) append(" ")
                        append("${result.removed}곡을 기록에서 정리했어요")
                    } else {
                        append(" 정리했어요")
                    }
                }
                showToast("음악 기록 정리 · $what")
            }
        }
    }

    override fun onCleared() {
        hub.release()
        super.onCleared()
    }

    // ────────────────────────── 재생 ──────────────────────────

    fun playPicks(picks: List<Pick>, startIndex: Int) {
        if (picks.isEmpty()) return
        cancelAutoQueue()
        viewModelScope.launch {
            val tracks = picks.map { it.track.toEntity() }
            runCatching { repo.rememberTracks(tracks) }
            hub.playQueue(tracks, startIndex, picks.map { it.why })
            tab = SideBTab.DECK
        }
    }

    fun playTracks(tracks: List<TrackEntity>, startIndex: Int) {
        if (tracks.isEmpty()) return
        cancelAutoQueue()
        hub.playQueue(tracks, startIndex)
        tab = SideBTab.DECK
    }

    /**
     * 검색 결과 한 곡 재생 — 그 곡은 바로 틀고, 다음 곡은 백그라운드에서 받아 큐 뒤에 붙입니다.
     * (예전에는 1곡짜리 큐가 그대로 끝나 다음 곡이 재생되지 않았습니다.)
     */
    fun playSearchResult(track: YouTubeClient.YtTrack) {
        val entity = track.toEntity()
        cancelAutoQueue()
        val session = playSession
        // 지연 없이 바로 재생을 시작하고, 다음 곡은 백그라운드에서 받아 붙입니다.
        hub.playNow(entity)
        tab = SideBTab.DECK
        viewModelScope.launch { runCatching { repo.rememberTracks(listOf(entity)) } }
        autoQueueSeed = entity.videoId
        autoQueueJob = viewModelScope.launch {
            val picks = runCatching {
                recommender.nextUpFor(entity, excludeIds = setOf(entity.videoId), count = AUTO_QUEUE_SIZE)
            }.getOrDefault(emptyList())
            if (picks.isEmpty()) return@launch
            // 그사이 사용자가 다른 곡을 새로 틀었으면 엉뚱한 곡을 섞지 않습니다.
            if (session != playSession || autoQueueSeed != entity.videoId) return@launch
            val next = picks.map { it.track.toEntity() }
            runCatching { repo.rememberTracks(next) }
            hub.addToQueue(next, picks.map { it.why })
            showToast("다음 곡 ${next.size}개를 이어 붙였어요")
        }
    }

    /** 새 곡/큐를 틀면 이전 자동 큐 작업을 취소해 엉뚱한 곡이 섞이지 않게 합니다. */
    private fun cancelAutoQueue() {
        autoQueueJob?.cancel()
        autoQueueJob = null
        autoQueueSeed = null
        playSession += 1
    }

    fun addSearchResultToQueue(track: YouTubeClient.YtTrack) {
        viewModelScope.launch {
            val entity = track.toEntity()
            runCatching { repo.rememberTracks(listOf(entity)) }
            hub.addToQueue(entity)
            showToast("큐에 추가했어요")
        }
    }

    fun togglePlay() = hub.togglePlay()
    fun next() = hub.next()
    fun previous() = hub.previous()
    fun seekTo(ms: Long) = hub.seekTo(ms)

    fun retryPlayback() = hub.retry()

    fun dismissPlaybackError() = PlaybackErrorBus.clear()

    /** 폰에서 어디가 막히는지 한 번에 확인하는 진단 (검색 → 추출 → 스트림 접속). */
    fun runDiagnostics() {
        if (diagnosing) return
        diagnosing = true
        diagnosticLines = emptyList()
        viewModelScope.launch {
            val target = now.value.videoId.ifBlank { DIAGNOSTIC_VIDEO_ID }
            diagnosticLines = runCatching { youtube.diagnose(target) }
                .getOrElse { listOf("진단 실패 · ${it.message}") }
            diagnosing = false
        }
    }

    fun toggleLike() {
        val id = now.value.videoId
        if (id.isBlank()) return
        viewModelScope.launch {
            val likedNow = runCatching { repo.toggleLike(id) }.getOrDefault(false)
            showToast(if (likedNow) "좋아요에 담았어요" else "좋아요에서 뺐어요")
        }
    }

    fun toggleLike(track: TrackEntity) {
        viewModelScope.launch {
            val likedNow = runCatching { repo.toggleLike(track.videoId) }.getOrDefault(false)
            showToast(if (likedNow) "좋아요에 담았어요" else "좋아요에서 뺐어요")
        }
    }

    // ────────────────────────── 홈 ──────────────────────────

    fun refreshHome(force: Boolean = false) {
        if (homeRefreshing && !force) return
        homeRefreshing = true
        recommender.refreshMode()

        viewModelScope.launch {
            dailyUi = SectionUi(loading = true)
            dailyUi = runCatching { SectionUi(section = homeRepo.daily()) }
                .getOrElse { SectionUi(error = it.message ?: "추천을 불러오지 못했습니다") }
        }
        viewModelScope.launch {
            tasteUi = SectionUi(loading = true)
            tasteUi = runCatching { SectionUi(section = homeRepo.taste()) }
                .getOrElse { SectionUi(error = it.message ?: "추천을 불러오지 못했습니다") }
        }
        viewModelScope.launch {
            newUi = SectionUi(loading = true)
            newUi = runCatching { SectionUi(section = homeRepo.newReleases()) }
                .getOrElse { SectionUi(error = it.message ?: "신곡 피드를 불러오지 못했습니다") }
        }
        viewModelScope.launch {
            similarLoading = true
            runCatching { homeRepo.similars() }
                .onSuccess { (seed, list) ->
                    similarSeed = seed
                    similarArtists = list
                }
            similarLoading = false
        }
        viewModelScope.launch {
            kotlinx.coroutines.delay(2500)
            homeRefreshing = false
        }
    }

    fun selectMood(mood: Mood?) {
        if (mood == null) {
            selectedMood = null
            moodUi = SectionUi()
            return
        }
        selectedMood = mood
        moodUi = SectionUi(loading = true)
        viewModelScope.launch {
            moodUi = runCatching { SectionUi(section = homeRepo.mood(mood)) }
                .getOrElse { SectionUi(error = it.message ?: "무드 추천을 불러오지 못했습니다") }
        }
    }

    fun playSimilarArtist(artist: SimilarArtist, startIndex: Int) =
        playPicks(artist.picks, startIndex)

    // ────────────────────────── 검색 ──────────────────────────

    fun runSearch(text: String = query) {
        val q = text.trim()
        if (q.isEmpty()) return
        query = q
        searching = true
        if (q !in recentQueries) recentQueries = (listOf(q) + recentQueries).take(8)
        viewModelScope.launch {
            val found = runCatching { youtube.search(q, 25) }.getOrDefault(emptyList())
            results = found
            searching = false
            if (found.isEmpty()) showToast("검색 결과가 없어요. 다른 키워드로 해볼까요?")
        }
    }

    fun clearSearch() {
        query = ""
        results = emptyList()
    }

    // ────────────────────────── 보관함 ──────────────────────────

    fun createPlaylist(name: String, addTrack: TrackEntity? = null) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val id = runCatching { repo.createPlaylist(trimmed) }.getOrNull() ?: return@launch
            if (addTrack != null) {
                runCatching { repo.addToPlaylist(id, addTrack.videoId) }
            }
            showToast("'$trimmed' 테이프를 만들었어요")
            creatingPlaylist = false
        }
    }

    fun addToPlaylist(playlistId: Long, track: TrackEntity) {
        viewModelScope.launch {
            runCatching { repo.addToPlaylist(playlistId, track.videoId) }
            showPlaylistPicker = false
            showToast("플레이리스트에 담았어요")
        }
    }

    fun removeFromOpenPlaylist(track: TrackEntity) {
        val playlist = openPlaylist ?: return
        viewModelScope.launch {
            runCatching { repo.removeFromPlaylist(playlist.id, track.videoId) }
            openPlaylistTracks = runCatching { repo.playlistTracksNow(playlist.id) }.getOrDefault(emptyList())
            showToast("곡을 뺐어요")
        }
    }

    fun playPlaylistNow(playlist: PlaylistWithCount) {
        cancelAutoQueue()
        viewModelScope.launch {
            val tracks = runCatching { repo.playlistTracksNow(playlist.id) }.getOrDefault(emptyList())
            if (tracks.isEmpty()) {
                showToast("빈 플레이리스트예요")
                return@launch
            }
            hub.playQueue(tracks, 0)
            tab = SideBTab.DECK
        }
    }

    fun openPlaylistDetail(playlist: PlaylistWithCount) {
        openPlaylist = playlist
        viewModelScope.launch {
            openPlaylistTracks = runCatching { repo.playlistTracksNow(playlist.id) }
                .getOrDefault(emptyList())
        }
    }

    fun closePlaylistDetail() {
        openPlaylist = null
        openPlaylistTracks = emptyList()
    }

    fun renamePlaylist(playlist: PlaylistWithCount, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            runCatching { repo.renamePlaylist(playlist.id, trimmed) }
            if (openPlaylist?.id == playlist.id) {
                openPlaylist = playlist.copy(name = trimmed)
            }
            showToast("이름을 바꿨어요")
        }
    }

    fun deletePlaylist(playlist: PlaylistWithCount) {
        viewModelScope.launch {
            runCatching { repo.deletePlaylist(playlist.id) }
            if (openPlaylist?.id == playlist.id) closePlaylistDetail()
            showToast("플레이리스트를 지웠어요")
        }
    }

    // ────────────────────────── 설정 ──────────────────────────

    fun saveGeminiKey(raw: String) {
        val hadKey = settings.hasGeminiKey()
        settings.setGeminiKey(raw)
        recommender.refreshMode()
        keyTestMessage = if (settings.hasGeminiKey()) "키를 저장했어요. '키 테스트'로 확인해 보세요." else "키가 비어 있어요."
        // 처음으로 유효한 키가 들어왔고 아직 취향 가수가 없으면 가수 선택을 한 번 권합니다.
        val firstValidKey = !hadKey && settings.hasGeminiKey()
        if (firstValidKey && settings.favoriteArtists.value.isEmpty() && !showArtistOnboarding) {
            artistOnboardingAfterKey = true
            showArtistOnboarding = true
        }
    }

    fun testGeminiKey() {
        if (keyTesting) return
        keyTesting = true
        keyTestMessage = "확인 중…"
        viewModelScope.launch {
            val reply = gemini.testKey()
            keyTestMessage = if (reply.ok) {
                "연결됨 · ${reply.model}"
            } else {
                "실패 · ${reply.error ?: "알 수 없는 오류"}"
            }
            keyTesting = false
            recommender.refreshMode()
        }
    }

    fun setAiDj(enabled: Boolean) {
        settings.setAiDjEnabled(enabled)
        recommender.refreshMode()
    }

    fun setCacheEnabled(enabled: Boolean) {
        settings.setCacheEnabled(enabled)
        showToast(if (enabled) "오프라인 캐시를 켰어요" else "오프라인 캐시를 껐어요")
    }

    fun clearKeyTest() {
        keyTestMessage = null
    }

    // ────────────────────────── 취향 온보딩 ──────────────────────────

    /**
     * v1.0.4 — 온보딩 '가수 검색': 유튜브 뮤직에서 실제 아티스트 프로필(사진 + 공식 이름)을 찾습니다.
     * 빈 문자열을 넣으면 결과를 지웁니다.
     */
    fun searchArtistProfiles(query: String) {
        artistSearchJob?.cancel()
        val q = query.trim()
        if (q.isEmpty()) {
            artistResults = emptyList()
            artistSearching = false
            artistSearchError = null
            return
        }
        artistSearching = true
        artistSearchError = null
        artistSearchJob = viewModelScope.launch {
            val found = runCatching { youtube.searchArtists(q, 8) }
            if (found.isSuccess) {
                artistResults = found.getOrDefault(emptyList())
                artistSearchError = null
            } else {
                artistResults = emptyList()
                artistSearchError = found.exceptionOrNull()?.message ?: "네트워크 오류"
            }
            artistSearching = false
        }
    }

    /** 설정 화면에서 언제든 다시 고르기. */
    fun openArtistEditor() {
        artistOnboardingAfterKey = false
        showArtistOnboarding = true
    }

    /** 고른 가수를 저장하고 홈 추천을 즉시 다시 돌립니다. */
    fun saveFavoriteArtists(artists: List<String>) {
        artistResults = emptyList()
        settings.setFavoriteArtists(artists)
        settings.setArtistOnboardingDone(true)
        showArtistOnboarding = false
        artistOnboardingAfterKey = false
        recommender.refreshMode()
        refreshHome(force = true)
        val saved = settings.favoriteArtists.value
        showToast(
            if (saved.isEmpty()) "취향을 비웠어요" else "취향 가수 ${saved.size}명으로 추천을 다시 맞췄어요"
        )
    }

    /** '나중에 하기' — 다시 묻지 않으려고 완료로 표시합니다. */
    fun dismissArtistOnboarding() {
        settings.setArtistOnboardingDone(true)
        showArtistOnboarding = false
        artistOnboardingAfterKey = false
    }

    // ────────────────────────── 무한 라디오 ──────────────────────────

    /**
     * 큐의 마지막 곡에 닿으면 같은 곡에 대해 중복 실행하지 않으면서 다음 추천 5곡을 뒤에 붙입니다.
     * AI DJ 가 켜져 있으면 AI 가 지금 곡 분위기에 맞는 다음 곡을 고르고, 아니면 통계/연관으로 폴백합니다.
     */
    private fun watchRadioTail() {
        viewModelScope.launch {
            hub.now.collect { state -> extendRadio(state) }
        }
    }

    private fun extendRadio(state: NowPlaying) {
        if (!state.hasTrack || state.queueSize <= 0) return
        if (state.index < state.queueSize - 1) return
        val seedId = state.videoId
        if (seedId.isBlank()) return

        // 검색에서 방금 튼 곡은 자동 큐가 먼저 붙이므로 라디오는 쉬어 갑니다.
        if (autoQueueJob?.isActive == true && autoQueueSeed == seedId) return
        if (radioJob?.isActive == true && radioSeed == seedId) return

        val attempt = radioAttempts[seedId] ?: RadioAttempt()
        val nowMs = System.currentTimeMillis()
        if (attempt.count >= RADIO_MAX_ATTEMPTS) return
        if (nowMs - attempt.at < RADIO_RETRY_MS) return
        radioAttempts[seedId] = RadioAttempt(attempt.count + 1, nowMs)

        val seed = TrackEntity(
            videoId = state.videoId,
            title = state.title,
            artist = state.artist,
            durationMs = state.durationMs,
            thumbnailUrl = state.artwork
        )
        val queueBefore = state.queueSize
        val exclude = hub.queue.value.map { it.videoId }.toSet()
        val session = playSession
        radioSeed = seedId
        radioJob = viewModelScope.launch {
            val picks = runCatching {
                recommender.nextUpFor(seed, excludeIds = exclude, count = RADIO_QUEUE_SIZE)
            }.getOrDefault(emptyList())
            if (picks.isEmpty()) return@launch
            // 그사이 곡이나 큐가 바뀌었으면 붙이지 않습니다.
            if (session != playSession) return@launch
            val latest = hub.now.value
            if (latest.videoId != seedId) return@launch
            if (latest.queueSize != queueBefore) return@launch
            val next = picks.map { it.track.toEntity() }
            runCatching { repo.rememberTracks(next) }
            hub.addToQueue(next, picks.map { it.why })
        }
    }

    // ────────────────────────── 공용 ──────────────────────────

    fun showToast(message: String) {
        toast = message
    }

    fun clearToast() {
        toast = null
    }

    fun geminiModels(): List<String> = GeminiClient.MODELS

    fun moods(): List<Mood> = Moods.all

    companion object {
        /** 진단용 표본 곡 (아이유 - 밤편지, 공개 영상) */
        const val DIAGNOSTIC_VIDEO_ID = "EjMTw4xLcBI"

        /** 검색에서 1곡을 재생했을 때 이어 붙이는 다음 곡 수 */
        const val AUTO_QUEUE_SIZE = 8

        /** 무한 라디오가 큐 끝에서 붙이는 다음 곡 수 */
        const val RADIO_QUEUE_SIZE = 5

        /** 실패한 라디오 시도는 너무 자주 반복하지 않습니다. */
        private const val RADIO_RETRY_MS = 15_000L
        private const val RADIO_MAX_ATTEMPTS = 2
    }
}
