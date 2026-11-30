package com.donsik.sideb.player

import android.app.PendingIntent
import android.content.Intent
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.donsik.sideb.MainActivity
import com.donsik.sideb.SideBApp
import com.donsik.sideb.data.PlaylistWithCount
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.net.ExtractionErrors
import com.donsik.sideb.net.YouTubeClient
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Side B 재생 서비스.
 *
 * · ExoPlayer + MediaLibrarySession → 폰 UI(MediaController)와 안드로이드 오토가 같은 재생기를 봅니다.
 * · 안드로이드 오토 탐색 트리: 홈(추천) / 좋아요 / 내 플레이리스트 / 최근 재생 (+ 검색)
 * · 알림·잠금화면·차량 화면·핸들 버튼의 재생/일시정지/다음/이전은 MediaSession 이 처리합니다.
 */
class PlaybackService : MediaLibraryService() {

    private lateinit var player: ExoPlayer
    private var session: MediaLibrarySession? = null
    private var cache: Cache? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val searchResults = ConcurrentHashMap<String, List<MediaItem>>()

    @Volatile
    private var errorStreak = 0

    @Volatile
    private var lastErrorAtMs = 0L

    private val repo get() = SideBApp.instance.repo
    private val settings get() = SideBApp.instance.settings
    private val youtube get() = SideBApp.instance.youtube

    override fun onCreate() {
        super.onCreate()
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(25_000)

        val source = YouTubeDataSource.Factory(youtube, http)
        val cacheFactory = runCatching { buildCacheDataSourceFactory(source) }.getOrNull()

        val factory = DataSource.Factory {
            if (settings.cacheEnabled.value && cacheFactory != null) {
                cacheFactory.createDataSource()
            } else {
                source.createDataSource()
            }
        }

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val videoId = mediaItem?.videoIdOrNull() ?: return
                scope.launch { runCatching { repo.recordPlay(videoId) } }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // 소리가 다시 나기 시작하면 지난 실패 안내는 닫습니다.
                if (isPlaying) PlaybackErrorBus.clear()
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "재생 오류: ${error.errorCodeName} ${error.message}")
                val failure = describeFailure(error)
                PlaybackErrorBus.report(failure)

                val now = System.currentTimeMillis()
                if (now - lastErrorAtMs < 10_000) errorStreak += 1 else errorStreak = 1
                lastErrorAtMs = now

                // 네트워크/봇 확인처럼 모든 곡에 걸리는 이유면 다음 곡으로 넘겨 봐야 똑같이 실패합니다.
                // 그럴 때는 큐를 순삭하지 않고 그 자리에서 멈추고 사유를 보여 줍니다.
                if (failure.reason.isGlobalFailure() || errorStreak >= 3) {
                    Log.w(TAG, "재생을 멈춥니다: ${failure.reason}")
                    player.pause()
                    return
                }
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                } else {
                    player.pause()
                }
            }
        })

        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(sessionActivity)
            .build()
    }

    private fun buildCacheDataSourceFactory(upstream: YouTubeDataSource.Factory): CacheDataSource.Factory {
        val dir = File(cacheDir, "sideb_media")
        val simpleCache = SimpleCache(
            dir,
            LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
            StandaloneDatabaseProvider(this)
        )
        cache = simpleCache
        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** ExoPlayer 오류 사슬에서 우리가 만든 한국어 사유를 찾아 꺼냅니다. */
    private fun describeFailure(error: PlaybackException): PlaybackFailure {
        val chain = generateSequence(error as Throwable) { it.cause }.toList()
        val stream = chain.filterIsInstance<YouTubeClient.StreamException>().firstOrNull()
        val reason = stream?.message
            ?: ExtractionErrors.reasonFor(chain.lastOrNull() ?: error)
        val item = player.currentMediaItem
        val details = buildList {
            add(error.errorCodeName.removePrefix("ERROR_CODE_"))
            stream?.details?.forEach { add(it) }
        }
        return PlaybackFailure(
            title = item?.mediaMetadata?.title?.toString().orEmpty(),
            videoId = item?.videoIdOrNull().orEmpty(),
            reason = reason,
            details = details
        )
    }

    /** 모든 곡에 걸리는 사유(네트워크·봇 확인)면 다음 곡으로 넘기지 않습니다. */
    private fun String.isGlobalFailure(): Boolean =
        contains("봇 확인") || contains("네트워크") || contains("시간 초과") ||
            contains("연결") || contains("차단")

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        runCatching { cache?.release() }
        cache = null
        scope.cancel()
        super.onDestroy()
    }

    private fun TrackEntity.asMediaItem(): MediaItem = toMediaItem()

    // ────────────────────── 안드로이드 오토 탐색 트리 ──────────────────────

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = browsableItem(
                mediaId = ROOT,
                title = "Side B",
                subtitle = "광고 없는 유튜브 카세트"
            )
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val items = when {
                parentId == ROOT -> listOf(
                    browsableItem(HOME, "홈 · 오늘의 추천", "최근 취향으로 고른 곡"),
                    browsableItem(LIKES, "좋아요", "하트 누른 곡"),
                    browsableItem(PLAYLISTS, "내 플레이리스트", "직접 만든 테이프"),
                    browsableItem(RECENT, "최근 재생", "얼마 전 들은 곡")
                )

                parentId == HOME -> SideBApp.instance.home.autoHomeTracks().map { it.toMediaItem() }

                parentId == LIKES -> repo.likedTracksNow(100).map { it.toMediaItem() }

                parentId == RECENT -> repo.recentTracksNow(40).map { it.toMediaItem() }

                parentId == PLAYLISTS -> playlistChildren()

                parentId.startsWith(PLAYLIST_PREFIX) ->
                    playlistTracks(parentId.removePrefix(PLAYLIST_PREFIX).toLongOrNull() ?: -1L)

                else -> emptyList()
            }
            LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
        }

        private suspend fun playlistChildren(): List<MediaItem> {
            val lists: List<PlaylistWithCount> =
                runCatching { repo.playlists.first() }.getOrDefault(emptyList())
            return lists.map {
                browsableItem(
                    mediaId = "$PLAYLIST_PREFIX${it.id}",
                    title = it.name,
                    subtitle = "${it.itemCount}곡"
                )
            }
        }

        private suspend fun playlistTracks(playlistId: Long): List<MediaItem> {
            if (playlistId < 0) return emptyList()
            return repo.playlistTracksNow(playlistId).map { it.toMediaItem() }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            val converted = mediaItems.map { item ->
                val videoId = item.videoIdOrNull()
                if (videoId == null) {
                    item
                } else {
                    TrackEntity(
                        videoId = videoId,
                        title = item.mediaMetadata.title?.toString().orEmpty(),
                        artist = item.mediaMetadata.artist?.toString().orEmpty(),
                        thumbnailUrl = item.mediaMetadata.artworkUri?.toString().orEmpty()
                    ).toMediaItem()
                }
            }
            return Futures.immediateFuture(converted.toMutableList())
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val recent = repo.recentTracksNow(30)
            if (recent.isEmpty()) {
                throw UnsupportedOperationException("최근 재생 기록 없음")
            }
            MediaSession.MediaItemsWithStartPosition(
                recent.map { it.toMediaItem() },
                0,
                0L
            )
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> = scope.future {
            val results = runCatching { youtube.search(query, 20) }.getOrDefault(emptyList())
            if (results.isEmpty()) {
                LibraryResult.ofVoid(params)
            } else {
                val tracks = results.map {
                    TrackEntity(
                        videoId = it.videoId,
                        title = it.title,
                        artist = it.artist,
                        durationMs = it.durationMs,
                        thumbnailUrl = it.thumbnailUrl
                    )
                }
                runCatching { repo.rememberTracks(tracks) }
                searchResults[query] = tracks.map { it.toMediaItem() }
                session.notifySearchResultChanged(browser, query, tracks.size, params)
                LibraryResult.ofVoid(params)
            }
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val items = searchResults[query] ?: emptyList()
            return Futures.immediateFuture(
                LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
            )
        }
    }

    companion object {
        private const val TAG = "SideB/Service"
        private const val MAX_CACHE_BYTES = 256L * 1024 * 1024
        private const val USER_AGENT =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L) gzip"

        const val ROOT = "sideb_root"
        const val HOME = "sideb_home"
        const val LIKES = "sideb_likes"
        const val PLAYLISTS = "sideb_playlists"
        const val RECENT = "sideb_recent"
        const val PLAYLIST_PREFIX = "sideb_playlist:"
    }
}
