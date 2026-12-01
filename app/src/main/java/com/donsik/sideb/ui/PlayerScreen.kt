package com.donsik.sideb.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.donsik.sideb.data.GeminiUsage
import com.donsik.sideb.data.SettingsStore
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.player.NowPlaying
import com.donsik.sideb.player.PlaybackFailure
import com.donsik.sideb.rec.RecMode

@Composable
fun PlayerScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val now by vm.now.collectAsStateWithLifecycle()
    val liked by vm.currentLiked.collectAsStateWithLifecycle()
    val mode by vm.recMode.collectAsStateWithLifecycle()
    val usage by vm.usage.collectAsStateWithLifecycle()
    val why by vm.lastWhy.collectAsStateWithLifecycle()
    val key by vm.geminiKey.collectAsStateWithLifecycle()
    val failure by vm.playbackError.collectAsStateWithLifecycle()

    PlayerScreenContent(
        now = now,
        liked = liked,
        mode = mode,
        usage = usage,
        why = why,
        hasKey = key.isNotBlank(),
        playbackError = failure,
        modifier = modifier,
        onSettings = { vm.showSettings = true },
        onPlayPause = { vm.togglePlay() },
        onPrevious = { vm.previous() },
        onNext = { vm.next() },
        onSeek = { vm.seekTo(it) },
        onLike = { vm.toggleLike() },
        onOpenQueue = { vm.showQueue = true },
        onRefresh = { vm.refreshHome() },
        onRetry = { vm.retryPlayback() },
        onDismissError = { vm.dismissPlaybackError() },
        onAddToPlaylist = { current ->
            if (current.videoId.isNotBlank()) {
                vm.pendingTrack = TrackEntity(
                    videoId = current.videoId,
                    title = current.title,
                    artist = current.artist,
                    durationMs = current.durationMs,
                    thumbnailUrl = current.artwork
                )
                vm.showPlaylistPicker = true
            }
        }
    )
}

/**
 * 재생 화면 — 상태를 인자로만 받는 순수 컴포저블(미리보기/스크린샷 검증에도 같은 코드를 씁니다).
 */
@Composable
fun PlayerScreenContent(
    now: NowPlaying,
    liked: Boolean,
    mode: RecMode,
    usage: GeminiUsage,
    why: String?,
    hasKey: Boolean,
    modifier: Modifier = Modifier,
    previewArtwork: ImageBitmap? = null,
    previewSlide: Float? = null,
    playbackError: PlaybackFailure? = null,
    onSettings: () -> Unit = {},
    onPlayPause: () -> Unit = {},
    onPrevious: () -> Unit = {},
    onNext: () -> Unit = {},
    onSeek: (Long) -> Unit = {},
    onLike: () -> Unit = {},
    onOpenQueue: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onRetry: () -> Unit = {},
    onDismissError: () -> Unit = {},
    onAddToPlaylist: (NowPlaying) -> Unit = {}
) {
    // 테이프 교체 애니메이션
    val slide = remember { Animatable(0f) }
    var shownId by remember { mutableStateOf("") }
    var glow by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current

    LaunchedEffect(now.videoId) {
        val id = now.videoId
        if (id.isEmpty() || id == shownId) return@LaunchedEffect
        if (shownId.isNotEmpty()) {
            slide.animateTo(1f, tween(durationMillis = 240, easing = FastOutLinearInEasing))
        }
        shownId = id
        slide.snapTo(-1f)
        slide.animateTo(0f, spring(dampingRatio = 0.52f, stiffness = 380f))
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        animate(initialValue = 1f, targetValue = 0f, animationSpec = tween(460)) { value, _ ->
            glow = value
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
    ) {
        Spacer(Modifier.height(6.dp))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("SIDE B", style = terminalStyle(13, Palette.Cyan))
            Text("  ·  광고 없는 카세트", style = pixelStyle(11, Palette.TextFaint))
            Spacer(Modifier.weight(1f))
            BevelButton(
                onClick = onSettings,
                modifier = Modifier.size(34.dp),
                corner = 6.dp,
                accent = Palette.TextDim
            ) {
                PixelIcon(PixIcon.GEAR, Palette.TextDim, size = 16.dp)
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            NeonBox(
                color = if (mode == RecMode.AI) Palette.Cyan else Palette.Purple,
                corner = 8.dp
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PixelIcon(
                        if (mode == RecMode.AI) PixIcon.SPARKLE else PixIcon.CHART,
                        if (mode == RecMode.AI) Palette.Cyan else Palette.Purple,
                        size = 14.dp
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        if (mode == RecMode.AI) "AI DJ" else "통계 추천",
                        style = terminalStyle(11, if (mode == RecMode.AI) Palette.Cyan else Palette.Purple)
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Text(
            text = why ?: if (mode == RecMode.AI) "Gemini가 최근 재생을 듣고 고릅니다" else "기기 안 기록만으로 고릅니다",
            style = pixelStyle(11, Palette.TextFaint),
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )

        // v1.0.4 — 지금 이 곡이 왜 큐에 들어왔는지(추천 이유)를 곡 아래에 조용한 배지로 보입니다.
        if (now.why.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                NeonBox(color = Palette.Amber.copy(alpha = 0.85f), fill = Palette.Amber.copy(alpha = 0.08f), corner = 6.dp) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("♫", style = pixelStyle(11, Palette.Amber))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = now.why,
                            style = pixelStyle(10, Palette.Amber),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        GeminiMeters(usage, hasKey = hasKey)
        Spacer(Modifier.height(10.dp))

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val deckWidth = if (maxWidth > 460.dp) 420.dp else maxWidth
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CassetteDeck(
                    artwork = now.artwork,
                    isPlaying = now.isPlaying,
                    progress = now.progress,
                    slide = previewSlide ?: slide.value,
                    glow = glow,
                    previewArtwork = previewArtwork,
                    modifier = Modifier.width(deckWidth)
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = now.title.ifBlank { "테이프를 골라 주세요" },
                    style = pixelStyle(22, if (now.hasTrack) Palette.Cyan else Palette.TextDim),
                    maxLines = 2
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = now.artist.ifBlank { "검색에서 곡을 찾아 재생할 수 있어요" },
                    style = pixelStyle(14, Palette.Purple),
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(8.dp))
            BevelButton(
                onClick = { if (now.hasTrack) onLike() },
                modifier = Modifier.size(46.dp),
                accent = Palette.Pink,
                active = liked
            ) {
                PixelIcon(
                    if (liked) PixIcon.HEART_FILLED else PixIcon.HEART,
                    if (liked) Palette.Pink else Palette.TextDim,
                    size = 22.dp
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        val duration = now.durationMs.coerceAtLeast(1L)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(formatTime(now.positionMs), style = terminalStyle(9, Palette.Cyan))
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .weight(1f)
                    .height(24.dp)
                    .pointerInput(duration, now.hasTrack) {
                        detectTapGestures { offset ->
                            if (!now.hasTrack) return@detectTapGestures
                            val frac = (offset.x / size.width).coerceIn(0f, 1f)
                            onSeek((duration * frac).toLong())
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                TapeProgressStrip(now.progress, now.hasTrack)
            }
            Spacer(Modifier.width(8.dp))
            Text(formatTime(now.durationMs), style = terminalStyle(9, Palette.Purple))
        }

        if (playbackError != null || now.error != null) {
            Spacer(Modifier.height(8.dp))
            PlaybackErrorPanel(
                reason = playbackError?.reason ?: now.error.orEmpty(),
                title = playbackError?.title ?: now.title,
                details = playbackError?.detailText ?: "",
                onRetry = onRetry,
                onDismiss = onDismissError
            )
        }

        Spacer(Modifier.height(14.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BevelButton(
                onClick = onPrevious,
                modifier = Modifier.weight(1f).height(58.dp),
                accent = Palette.Purple
            ) {
                TransportGlyph(TransportIcon.PREV, Palette.Purple, size = 24.dp)
            }
            BevelButton(
                onClick = onPlayPause,
                modifier = Modifier.weight(1.35f).height(72.dp),
                accent = Palette.Cyan,
                active = now.isPlaying,
                fill = Color(0xFF2A1E48)
            ) {
                TransportGlyph(
                    if (now.isPlaying) TransportIcon.PAUSE else TransportIcon.PLAY,
                    Palette.Cyan,
                    size = 30.dp
                )
            }
            BevelButton(
                onClick = onNext,
                modifier = Modifier.weight(1f).height(58.dp),
                accent = Palette.Purple
            ) {
                TransportGlyph(TransportIcon.NEXT, Palette.Purple, size = 24.dp)
            }
            BevelButton(
                onClick = onOpenQueue,
                modifier = Modifier.weight(1f).height(58.dp),
                accent = Palette.Cyan
            ) {
                PixelIcon(PixIcon.LIST, Palette.Cyan, size = 20.dp)
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BevelButton(
                onClick = onRefresh,
                modifier = Modifier.weight(1f).height(42.dp),
                accent = Palette.Cyan
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PixelIcon(PixIcon.SPARKLE, Palette.Cyan, size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("새 큐 만들기", style = pixelStyle(12, Palette.TextDim))
                }
            }
            BevelButton(
                onClick = { onAddToPlaylist(now) },
                modifier = Modifier.weight(1f).height(42.dp),
                accent = Palette.Purple
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PixelIcon(PixIcon.PLUS, Palette.Purple, size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("플레이리스트", style = pixelStyle(12, Palette.TextDim))
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Text(
            "큐 ${now.index + 1}/${now.queueSize.coerceAtLeast(0)} · 볼륨은 기기 버튼으로",
            style = pixelStyle(10, Palette.TextFaint),
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PlaybackErrorPanel(
    reason: String,
    title: String,
    details: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    PixelPanel(
        Modifier.fillMaxWidth(),
        fill = Palette.Pink.copy(alpha = 0.12f),
        border = Palette.Pink,
        corner = 8.dp
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PixelIcon(PixIcon.CLOSE, Palette.Pink, size = 12.dp)
                Spacer(Modifier.width(6.dp))
                Text("재생 실패", style = pixelStyle(13, Palette.Pink))
                Spacer(Modifier.weight(1f))
                BevelButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(24.dp),
                    corner = 4.dp,
                    accent = Palette.TextDim
                ) {
                    PixelIcon(PixIcon.CLOSE, Palette.TextDim, size = 9.dp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(reason, style = pixelStyle(12, Palette.Text))
            if (title.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text("· $title", style = pixelStyle(10, Palette.TextFaint), maxLines = 1)
            }
            if (details.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(details, style = pixelStyle(9, Palette.TextFaint), maxLines = 3)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BevelButton(
                    onClick = onRetry,
                    modifier = Modifier.weight(1f).height(32.dp),
                    accent = Palette.Cyan,
                    corner = 5.dp
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PixelIcon(PixIcon.SPARKLE, Palette.Cyan, size = 11.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("다시 시도", style = pixelStyle(11, Palette.Cyan))
                    }
                }
                BevelButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).height(32.dp),
                    accent = Palette.TextDim,
                    corner = 5.dp
                ) {
                    Text("닫기", style = pixelStyle(11, Palette.TextDim))
                }
            }
        }
    }
}

@Composable
private fun TapeProgressStrip(fraction: Float, hasTrack: Boolean) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(18.dp)) {
        val width = maxWidth
        val progress = fraction.coerceIn(0f, 1f)
        // 트랙
        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .align(Alignment.Center)
                .background(Palette.Panel3)
                .border(1.dp, Palette.BorderDim)
        )
        if (hasTrack) {
            Box(
                Modifier
                    .width(width * progress)
                    .height(8.dp)
                    .align(Alignment.CenterStart)
                    .background(Palette.Cyan.copy(alpha = 0.85f))
            )
            // 놉
            Box(
                Modifier
                    .offset(x = (width * progress - 5.dp).coerceAtLeast(0.dp))
                    .size(width = 10.dp, height = 18.dp)
                    .background(Palette.BgDeep)
                    .border(1.dp, Palette.Cyan),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(width = 4.dp, height = 10.dp).background(Palette.Text))
            }
        }
        // 눈금
        Row(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            repeat(24) {
                Box(Modifier.size(2.dp).background(Palette.Border))
            }
        }
    }
}

@Composable
fun GeminiMeters(usage: GeminiUsage, hasKey: Boolean) {
    PixelPanel(Modifier.fillMaxWidth(), fill = Palette.Panel.copy(alpha = 0.7f)) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.width(66.dp)) {
                Text("GEMINI", style = terminalStyle(6, if (hasKey) Palette.Cyan else Palette.TextFaint))
                Text(
                    if (hasKey) "무료 한도" else "키 없음",
                    style = pixelStyle(9, if (hasKey) Palette.TextFaint else Palette.Amber)
                )
            }
            Column(Modifier.weight(1f)) {
                SegmentGauge(
                    fraction = usage.minuteCount / SettingsStore.FREE_RPM.toFloat(),
                    segments = 15,
                    height = 5.dp,
                    onColor = Palette.Cyan,
                    offColor = Palette.Panel3
                )
                Spacer(Modifier.height(3.dp))
                Text("분당 ${usage.minuteCount}/${SettingsStore.FREE_RPM}", style = pixelStyle(9, Palette.TextFaint))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                SegmentGauge(
                    fraction = usage.dayCount / SettingsStore.FREE_RPD.toFloat(),
                    segments = 15,
                    height = 5.dp,
                    onColor = Palette.Purple,
                    offColor = Palette.Panel3
                )
                Spacer(Modifier.height(3.dp))
                Text("일일 ${usage.dayCount}/${SettingsStore.FREE_RPD}", style = pixelStyle(9, Palette.TextFaint))
            }
            if (usage.isBlocked()) {
                Spacer(Modifier.width(8.dp))
                Text("한도", style = pixelStyle(9, Palette.Amber))
            }
        }
    }
}

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}
