package com.donsik.sideb.player

import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.donsik.sideb.data.TrackEntity
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class NowPlaying(
    val videoId: String = "",
    val title: String = "",
    val artist: String = "",
    val artwork: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val index: Int = 0,
    val queueSize: Int = 0,
    val error: String? = null,
    /** v1.0.4 — 이 곡이 왜 큐에 들어왔는지 한 줄(추천 이유). */
    val why: String = ""
) {
    val hasTrack: Boolean get() = videoId.isNotBlank()
    val progress: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

data class QueueItem(
    val videoId: String,
    val title: String,
    val artist: String,
    val artwork: String,
    val why: String = ""
)

/**
 * 폰 UI 와 재생 서비스를 잇는 얇은 연결.
 * 화면은 이 StateFlow 만 보면 되고, 명령은 MediaController 로 서비스에 전달합니다.
 */
class PlayerHub(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _now = MutableStateFlow(NowPlaying())
    val now: StateFlow<NowPlaying> = _now

    private val _queue = MutableStateFlow<List<QueueItem>>(emptyList())
    val queue: StateFlow<List<QueueItem>> = _queue

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private var controller: MediaController? = null
    private var pending: ListenableFuture<MediaController>? = null
    private var ticker: Job? = null

    /** 마지막 재생 실패 — 서비스의 실패를 받아 화면 상태로 나릅니다. */
    private var lastFailure: PlaybackFailure? = null

    /**
     * v1.0.4 — 스킵/완청 신호.
     * 곡이 바뀌는 순간 직전 곡을 얼마나 들었는지로 판단해 부르는 쪽(MainViewModel)에 알립니다.
     */
    var onSkip: ((videoId: String) -> Unit)? = null
    var onComplete: ((videoId: String) -> Unit)? = null

    init {
        scope.launch {
            PlaybackErrorBus.failure.collect { failure ->
                lastFailure = failure
                val cur = _now.value
                _now.value = when {
                    failure == null -> cur.copy(error = null)
                    failure.videoId.isBlank() || cur.videoId.isBlank() || failure.videoId == cur.videoId ->
                        cur.copy(error = failure.reason)
                    else -> cur
                }
            }
        }
    }

    fun connect() {
        if (controller != null || pending != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        pending = future
        future.addListener({
            runCatching {
                val c = future.get()
                controller = c
                c.addListener(listener)
                _connected.value = true
                sync(c)
                startTicker()
            }.onFailure {
                Log.w(TAG, "MediaController 연결 실패: ${it.message}")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun release() {
        ticker?.cancel()
        controller?.removeListener(listener)
        controller?.release()
        controller = null
        pending?.let { runCatching { MediaController.releaseFuture(it) } }
        pending = null
        scope.cancel()
    }

    private val listener = object : Player.Listener {

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            recordTasteSignal(mediaItem)
            syncCurrent(mediaItem)
        }

        override fun onEvents(player: Player, events: Player.Events) {
            sync(player)
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            _now.value = _now.value.copy(error = error.message)
        }
    }

    private fun startTicker() {
        if (ticker != null) return
        ticker = scope.launch {
            while (true) {
                delay(400)
                val c = controller ?: continue
                if (c.isPlaying) {
                    _now.value = _now.value.copy(
                        positionMs = c.currentPosition.coerceAtLeast(0L),
                        durationMs = c.duration.coerceAtLeast(0L)
                    )
                }
            }
        }
    }

    /**
     * 직전 곡을 30초 안에 넘겼으면 스킵, 곡 길이의 70% 이상 들었으면 완청으로 기록합니다.
     * 재생 실패로 멈춘 곡은 취향 신호로 세지 않습니다.
     */
    private fun recordTasteSignal(next: MediaItem?) {
        val prev = _now.value
        if (!prev.hasTrack) return
        val nextId = next?.toTrackEntity()?.videoId.orEmpty()
        if (nextId == prev.videoId) return
        if (prev.error != null) return
        val duration = prev.durationMs
        if (duration <= 0) return
        when {
            prev.positionMs < SKIP_POSITION_MS -> onSkip?.invoke(prev.videoId)
            prev.positionMs >= (duration * COMPLETE_RATIO).toLong() -> onComplete?.invoke(prev.videoId)
        }
    }

    /** 곡이 바뀔 때 큐·현재 곡 상태를 바로 맞춥니다(다음 tick 을 기다리지 않게). */
    private fun syncCurrent(item: MediaItem?) {
        val t = item?.toTrackEntity() ?: return
        _now.value = _now.value.copy(
            videoId = t.videoId,
            title = t.title,
            artist = t.artist,
            artwork = t.artwork,
            positionMs = 0L,
            why = t.why,
            error = null
        )
    }

    private fun sync(player: Player) {
        val item: MediaItem? = player.currentMediaItem
        val queue = ArrayList<QueueItem>()
        for (i in 0 until player.mediaItemCount) {
            val q = player.getMediaItemAt(i)
            val t = q.toTrackEntity()
            queue.add(QueueItem(t.videoId, t.title, t.artist, t.artwork, t.why))
        }
        _queue.value = queue

        if (item == null) {
            _now.value = _now.value.copy(
                isPlaying = player.isPlaying,
                queueSize = player.mediaItemCount
            )
            return
        }
        val t = item.toTrackEntity()
        _now.value = NowPlaying(
            videoId = t.videoId,
            title = t.title,
            artist = t.artist,
            artwork = t.artwork,
            durationMs = player.duration.coerceAtLeast(0L),
            positionMs = player.currentPosition.coerceAtLeast(0L),
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            index = player.currentMediaItemIndex.coerceAtLeast(0),
            queueSize = player.mediaItemCount,
            // 실패 사유는 그 곡에만 붙입니다(다음 곡으로 넘어가면 화면 안내는 PlaybackErrorBus 쪽이 남깁니다).
            error = lastFailure?.takeIf { it.videoId.isNotBlank() && it.videoId == t.videoId }?.reason,
            why = t.why
        )
    }

    // ── 명령 ──

    /**
     * @param whys 곡별 추천 이유(없으면 빈 목록). 재생 화면의 이유 배지로 보입니다.
     */
    fun playQueue(tracks: List<TrackEntity>, startIndex: Int, whys: List<String> = emptyList()) {
        val c = controller ?: return
        if (tracks.isEmpty()) return
        PlaybackErrorBus.clear()
        lastFailure = null
        val safe = startIndex.coerceIn(0, tracks.lastIndex)
        c.setMediaItems(tracks.mapIndexed { i, t -> t.toMediaItem(whys.getOrElse(i) { "" }) }, safe, 0L)
        c.prepare()
        c.play()
    }

    fun playNow(track: TrackEntity, why: String = "") = playQueue(listOf(track), 0, listOf(why))

    fun addToQueue(track: TrackEntity, why: String = "") {
        controller?.addMediaItem(track.toMediaItem(why))
    }

    /** 추천으로 받은 다음 곡들을 큐 맨 뒤에 이어 붙입니다(자동 큐·무한 라디오). */
    fun addToQueue(tracks: List<TrackEntity>, whys: List<String> = emptyList()) {
        val c = controller ?: return
        if (tracks.isEmpty()) return
        c.addMediaItems(tracks.mapIndexed { i, t -> t.toMediaItem(whys.getOrElse(i) { "" }) })
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            // 멈춤·오류 상태에서 다시 누르면 그 자리에서 재시도합니다.
            if (c.playbackState == Player.STATE_IDLE || c.playerError != null) c.prepare()
            PlaybackErrorBus.clear()
            c.play()
        }
    }

    /** 실패한 곡을 주소부터 다시 받아 재생합니다. */
    fun retry() {
        val c = controller ?: return
        PlaybackErrorBus.clear()
        lastFailure = null
        c.prepare()
        c.play()
    }

    fun next() {
        val c = controller ?: return
        if (c.hasNextMediaItem()) c.seekToNextMediaItem()
    }

    fun previous() {
        val c = controller ?: return
        c.seekToPreviousMediaItem()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun seekToIndex(index: Int) {
        val c = controller ?: return
        c.seekToDefaultPosition(index.coerceIn(0, (c.mediaItemCount - 1).coerceAtLeast(0)))
        c.play()
    }

    companion object {
        private const val TAG = "SideB/Hub"

        /** 이 시간 안에 다음 곡으로 넘기면 '스킵'으로 봅니다(v1.0.4). */
        internal const val SKIP_POSITION_MS = 30_000L

        /** 곡 길이의 이 비율 이상 들으면 '완청'으로 봅니다(v1.0.4). */
        internal const val COMPLETE_RATIO = 0.7f
    }
}
