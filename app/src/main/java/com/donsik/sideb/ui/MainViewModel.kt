package com.donsik.sideb.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.donsik.sideb.SideBApp
import com.donsik.sideb.data.GeminiUsage
import com.donsik.sideb.data.PlaylistWithCount
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.net.GeminiClient
import com.donsik.sideb.net.YouTubeClient
import com.donsik.sideb.player.PlaybackErrorBus
import com.donsik.sideb.player.PlaybackFailure
import com.donsik.sideb.player.PlayerHub
import com.donsik.sideb.rec.HomeSection
import com.donsik.sideb.rec.Mood
import com.donsik.sideb.rec.Moods
import com.donsik.sideb.rec.Pick
import com.donsik.sideb.rec.RecMode
import com.donsik.sideb.rec.SimilarArtist
import com.donsik.sideb.rec.toEntity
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
        refreshHome()
        viewModelScope.launch {
            PlaybackErrorBus.failure.collect { failure ->
                if (failure != null) showToast("재생 실패 · ${failure.reason}")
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
        viewModelScope.launch {
            val tracks = picks.map { it.track.toEntity() }
            runCatching { repo.rememberTracks(tracks) }
            hub.playQueue(tracks, startIndex)
            tab = SideBTab.DECK
        }
    }

    fun playTracks(tracks: List<TrackEntity>, startIndex: Int) {
        if (tracks.isEmpty()) return
        hub.playQueue(tracks, startIndex)
        tab = SideBTab.DECK
    }

    fun playSearchResult(track: YouTubeClient.YtTrack) {
        viewModelScope.launch {
            val entity = track.toEntity()
            runCatching { repo.rememberTracks(listOf(entity)) }
            hub.playNow(entity)
            tab = SideBTab.DECK
        }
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

    fun refreshHome() {
        if (homeRefreshing) return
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
        settings.setGeminiKey(raw)
        recommender.refreshMode()
        keyTestMessage = if (settings.hasGeminiKey()) "키를 저장했어요. '키 테스트'로 확인해 보세요." else "키가 비어 있어요."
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
    }
}
