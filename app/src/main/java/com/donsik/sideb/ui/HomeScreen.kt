package com.donsik.sideb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.rec.Mood
import com.donsik.sideb.rec.Moods
import com.donsik.sideb.rec.Pick
import com.donsik.sideb.rec.RecMode
import com.donsik.sideb.rec.SimilarArtist

data class HomeUiState(
    val recent: List<TrackEntity> = emptyList(),
    val mode: RecMode = RecMode.STATS,
    val currentVideoId: String = "",
    val favorites: List<String> = emptyList(),
    val daily: SectionUi = SectionUi(),
    val taste: SectionUi = SectionUi(),
    val newReleases: SectionUi = SectionUi(),
    val similarSeed: String? = null,
    val similar: List<SimilarArtist> = emptyList(),
    val similarLoading: Boolean = false,
    val selectedMood: Mood? = null,
    val mood: SectionUi = SectionUi(),
    val moods: List<Mood> = Moods.all
)

@Composable
fun HomeScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val recent by vm.recent.collectAsStateWithLifecycle()
    val mode by vm.recMode.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val favorites by vm.favoriteArtists.collectAsStateWithLifecycle()

    HomeScreenContent(
        state = HomeUiState(
            recent = recent,
            mode = mode,
            currentVideoId = now.videoId,
            favorites = favorites,
            daily = vm.dailyUi,
            taste = vm.tasteUi,
            newReleases = vm.newUi,
            similarSeed = vm.similarSeed,
            similar = vm.similarArtists,
            similarLoading = vm.similarLoading,
            selectedMood = vm.selectedMood,
            mood = vm.moodUi,
            moods = vm.moods()
        ),
        modifier = modifier,
        onPlayTracks = { list, index -> vm.playTracks(list, index) },
        onPlayPicks = { picks, index -> vm.playPicks(picks, index) },
        onSelectMood = { vm.selectMood(it) },
        onPlaySimilar = { vm.playSimilarArtist(it, 0) },
        onOpenSettings = { vm.showSettings = true },
        onEditTaste = { vm.openArtistEditor() }
    )
}

@Composable
fun HomeScreenContent(
    state: HomeUiState,
    modifier: Modifier = Modifier,
    previewArtwork: ImageBitmap? = null,
    onPlayTracks: (List<TrackEntity>, Int) -> Unit = { _, _ -> },
    onPlayPicks: (List<Pick>, Int) -> Unit = { _, _ -> },
    onSelectMood: (Mood?) -> Unit = {},
    onPlaySimilar: (SimilarArtist) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onEditTaste: () -> Unit = {}
) {
    LazyColumn(
        modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("오늘의 사이드 B", style = pixelStyle(22, Palette.Text))
                    Text("최근 취향으로 고른 테이프", style = pixelStyle(12, Palette.TextFaint))
                }
                NeonBox(color = if (state.mode == RecMode.AI) Palette.Cyan else Palette.Purple) {
                    Row(
                        Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PixelIcon(
                            if (state.mode == RecMode.AI) PixIcon.SPARKLE else PixIcon.CHART,
                            if (state.mode == RecMode.AI) Palette.Cyan else Palette.Purple,
                            size = 11.dp
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (state.mode == RecMode.AI) "AI DJ" else "통계",
                            style = pixelStyle(10, if (state.mode == RecMode.AI) Palette.Cyan else Palette.Purple)
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                BevelButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.size(30.dp),
                    corner = 6.dp,
                    accent = Palette.TextDim
                ) {
                    PixelIcon(PixIcon.GEAR, Palette.TextDim, size = 14.dp)
                }
            }
        }

        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Palette.Panel.copy(alpha = 0.7f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PixelIcon(PixIcon.NOTE, Palette.Purple, size = 13.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (state.favorites.isEmpty()) {
                        "좋아하는 가수를 고르면 첫 추천부터 취향에 맞춰요"
                    } else {
                        "취향 가수 · ${state.favorites.joinToString(" · ")}"
                    },
                    style = pixelStyle(10, Palette.TextDim),
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                PixelChip(
                    text = if (state.favorites.isEmpty()) "고르기" else "편집",
                    accent = Palette.Purple,
                    onClick = onEditTaste
                )
            }
        }

        if (state.recent.isNotEmpty()) {
            item {
                SectionHeader("이어 듣기", "얼마 전 들은 테이프 ${state.recent.size}개")
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(state.recent) { index, track ->
                        MiniTape(
                            artwork = track.thumbnailUrl,
                            title = track.title,
                            subtitle = track.artist,
                            active = track.videoId == state.currentVideoId,
                            previewArtwork = previewArtwork,
                            onClick = { onPlayTracks(state.recent, index) }
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(
                "최근 들은 음악 기반 추천",
                state.daily.section?.subtitle?.takeIf { it.isNotBlank() } ?: "AI 큐레이션"
            )
            Spacer(Modifier.height(8.dp))
            SectionBody(state.daily, state.currentVideoId, previewArtwork, onPlayPicks)
        }

        item {
            SectionHeader(
                "비슷한 아티스트 찾기",
                state.similarSeed?.let { "$it 와(과) 결이 비슷한 아티스트" } ?: "취향 아티스트에서 뻗어 나가기"
            )
            Spacer(Modifier.height(8.dp))
            when {
                state.similarLoading -> SectionLoading()
                state.similar.isEmpty() -> SectionEmpty("아직 기록이 적어 아티스트를 못 찾았어요")
                else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(state.similar) { artist ->
                        ArtistTape(artist, previewArtwork) { onPlaySimilar(artist) }
                    }
                }
            }
        }

        item {
            SectionHeader("음악 파고들기", "무드·장르로 한 겹 더")
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (mood in state.moods) {
                    PixelChip(
                        text = "${mood.emoji} ${mood.label}",
                        selected = state.selectedMood?.key == mood.key,
                        accent = Palette.Purple,
                        onClick = {
                            if (state.selectedMood?.key == mood.key) onSelectMood(null) else onSelectMood(mood)
                        }
                    )
                }
            }
            if (state.selectedMood != null) {
                Spacer(Modifier.height(10.dp))
                SectionBody(state.mood, state.currentVideoId, previewArtwork, onPlayPicks)
            }
        }

        item {
            SectionHeader(
                "이번 주 취향 신곡",
                state.taste.section?.subtitle?.takeIf { it.isNotBlank() } ?: "취향은 그대로, 곡은 새로"
            )
            Spacer(Modifier.height(8.dp))
            SectionBody(state.taste, state.currentVideoId, previewArtwork, onPlayPicks)
        }

        item {
            SectionHeader(
                "이번 주 신곡",
                state.newReleases.section?.subtitle?.takeIf { it.isNotBlank() } ?: "애플 뮤직 공개 피드"
            )
            Spacer(Modifier.height(8.dp))
            SectionBody(state.newReleases, state.currentVideoId, previewArtwork, onPlayPicks)
        }

        item {
            Spacer(Modifier.height(6.dp))
            Text(
                "추천은 모두 무료 소스(유튜브 검색 · 애플 뮤직 공개 피드 · Gemini 무료 키)로 만듭니다",
                style = pixelStyle(10, Palette.TextFaint),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column {
        Text(title, style = pixelStyle(17, Palette.Text))
        Text(subtitle, style = pixelStyle(11, Palette.TextFaint), maxLines = 1)
    }
}

@Composable
private fun SectionBody(
    ui: SectionUi,
    currentVideoId: String,
    previewArtwork: ImageBitmap?,
    onPlay: (List<Pick>, Int) -> Unit
) {
    when {
        ui.loading -> SectionLoading()
        ui.section == null || ui.section.picks.isEmpty() ->
            SectionEmpty(ui.error ?: "표시할 곡이 없어요")
        else -> {
            val picks = ui.section.picks
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(picks) { index, pick ->
                    MiniTape(
                        artwork = pick.track.thumbnailUrl,
                        title = pick.track.title,
                        subtitle = pick.track.artist,
                        active = pick.track.videoId == currentVideoId,
                        previewArtwork = previewArtwork,
                        onClick = { onPlay(picks, index) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLoading() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LoadingDots()
        Spacer(Modifier.width(8.dp))
        Text("테이프 불러오는 중…", style = pixelStyle(11, Palette.TextFaint))
    }
}

@Composable
private fun SectionEmpty(message: String) {
    PixelPanel(Modifier.fillMaxWidth(), fill = Palette.Panel.copy(alpha = 0.6f)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PixelIcon(PixIcon.NOTE, Palette.TextFaint, size = 16.dp)
            Spacer(Modifier.width(8.dp))
            Text(message, style = pixelStyle(11, Palette.TextDim))
        }
    }
}

@Composable
private fun ArtistTape(artist: SimilarArtist, previewArtwork: ImageBitmap?, onClick: () -> Unit) {
    val lead: Pick? = artist.picks.firstOrNull()
    Column(
        Modifier
            .width(120.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.Panel)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(76.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Palette.Panel2)
        ) {
            if (previewArtwork != null) {
                androidx.compose.foundation.Image(
                    bitmap = previewArtwork,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (lead != null) {
                AsyncImage(
                    model = lead.track.thumbnailUrl,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Palette.BgDeep.copy(alpha = 0.45f))
            )
            Text(
                artist.name,
                style = pixelStyle(12, Palette.Text),
                maxLines = 2,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(7.dp)
            )
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
            PixelChip(text = "▶ ${artist.picks.size}곡", accent = Palette.Cyan, onClick = onClick)
        }
    }
}

@Composable
fun TrackRow(
    track: TrackEntity,
    active: Boolean,
    onPlay: () -> Unit,
    onLike: () -> Unit,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) Palette.Panel2 else Palette.Panel.copy(alpha = 0.5f))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Palette.Panel3)
        ) {
            if (track.thumbnailUrl.isNotBlank()) {
                AsyncImage(model = track.thumbnailUrl, contentDescription = null, modifier = Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = pixelStyle(13, if (active) Palette.Cyan else Palette.Text),
                maxLines = 1
            )
            Text(track.artist, style = pixelStyle(10, Palette.TextFaint), maxLines = 1)
        }
        Spacer(Modifier.width(6.dp))
        BevelButton(
            onClick = onLike,
            modifier = Modifier.size(30.dp),
            accent = Palette.Pink,
            corner = 5.dp,
            fill = Palette.Panel
        ) {
            PixelIcon(PixIcon.HEART, Palette.Pink.copy(alpha = 0.8f), size = 13.dp)
        }
        Spacer(Modifier.width(6.dp))
        BevelButton(
            onClick = onPlay,
            modifier = Modifier.size(30.dp),
            accent = Palette.Cyan,
            corner = 5.dp,
            fill = Palette.Panel
        ) {
            TransportGlyph(TransportIcon.PLAY, Palette.Cyan, size = 13.dp)
        }
        if (trailing != null) {
            Spacer(Modifier.width(6.dp))
            trailing()
        }
    }
}
