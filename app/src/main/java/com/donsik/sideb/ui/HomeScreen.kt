package com.donsik.sideb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.rec.Mood
import com.donsik.sideb.rec.Pick
import com.donsik.sideb.rec.RecMode
import com.donsik.sideb.rec.SimilarArtist

@Composable
fun HomeScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val recent by vm.recent.collectAsStateWithLifecycle()
    val mode by vm.recMode.collectAsStateWithLifecycle()
    val currentId by vm.now.collectAsStateWithLifecycle()

    LazyColumn(
        modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("오늘의 사이드 B", style = pixelStyle(22, Palette.Text))
                    Text("최근 취향으로 고른 테이프", style = pixelStyle(12, Palette.TextFaint))
                }
                NeonBox(color = if (mode == RecMode.AI) Palette.Cyan else Palette.Purple) {
                    Row(
                        Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PixelIcon(
                            if (mode == RecMode.AI) PixIcon.SPARKLE else PixIcon.CHART,
                            if (mode == RecMode.AI) Palette.Cyan else Palette.Purple,
                            size = 11.dp
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (mode == RecMode.AI) "AI DJ" else "통계",
                            style = pixelStyle(10, if (mode == RecMode.AI) Palette.Cyan else Palette.Purple)
                        )
                    }
                }
            }
        }

        // 이어 듣기
        if (recent.isNotEmpty()) {
            item {
                SectionHeader("이어 듣기", "얼마 전 들은 테이프 ${recent.size}개")
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(recent) { index, track ->
                        MiniTape(
                            artwork = track.thumbnailUrl,
                            title = track.title,
                            subtitle = track.artist,
                            active = track.videoId == currentId.videoId,
                            onClick = { vm.playTracks(recent, index) }
                        )
                    }
                }
            }
        }

        // ① 최근 들은 음악 기반 추천
        item {
            SectionHeader(
                "최근 들은 음악 기반 추천",
                vm.dailyUi.section?.subtitle?.takeIf { it.isNotBlank() } ?: "AI 큐레이션"
            )
            Spacer(Modifier.height(8.dp))
            SectionBody(vm.dailyUi, currentId.videoId) { picks, index ->
                vm.playPicks(picks, index)
            }
        }

        // ② 비슷한 아티스트 찾기
        item {
            SectionHeader(
                "비슷한 아티스트 찾기",
                vm.similarSeed?.let { "$it 와(과) 결이 비슷한 아티스트" } ?: "취향 아티스트에서 뻗어 나가기"
            )
            Spacer(Modifier.height(8.dp))
            when {
                vm.similarLoading -> SectionLoading()
                vm.similarArtists.isEmpty() -> SectionEmpty("아직 기록이 적어 아티스트를 못 찾았어요")
                else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(vm.similarArtists) { artist ->
                        ArtistTape(artist) { vm.playSimilarArtist(artist, 0) }
                    }
                }
            }
        }

        // ③ 음악 파고들기
        item {
            SectionHeader("음악 파고들기", "무드·장르로 한 겹 더")
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (mood in vm.moods()) {
                    PixelChip(
                        text = "${mood.emoji} ${mood.label}",
                        selected = vm.selectedMood?.key == mood.key,
                        accent = Palette.Purple,
                        onClick = {
                            if (vm.selectedMood?.key == mood.key) vm.selectMood(null) else vm.selectMood(mood)
                        }
                    )
                }
            }
            if (vm.selectedMood != null) {
                Spacer(Modifier.height(10.dp))
                SectionBody(vm.moodUi, currentId.videoId) { picks, index -> vm.playPicks(picks, index) }
            }
        }

        // ④ 이번 주 취향 신곡
        item {
            SectionHeader(
                "이번 주 취향 신곡",
                vm.tasteUi.section?.subtitle?.takeIf { it.isNotBlank() } ?: "취향은 그대로, 곡은 새로"
            )
            Spacer(Modifier.height(8.dp))
            SectionBody(vm.tasteUi, currentId.videoId) { picks, index -> vm.playPicks(picks, index) }
        }

        // ⑤ 이번 주 신곡
        item {
            SectionHeader(
                "이번 주 신곡",
                vm.newUi.section?.subtitle?.takeIf { it.isNotBlank() } ?: "애플 뮤직 공개 피드"
            )
            Spacer(Modifier.height(8.dp))
            SectionBody(vm.newUi, currentId.videoId) { picks, index -> vm.playPicks(picks, index) }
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
private fun ArtistTape(artist: SimilarArtist, onClick: () -> Unit) {
    val lead: Pick? = artist.picks.firstOrNull()
    Column(
        Modifier
            .width(120.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.Panel)
            .padding(0.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(76.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Palette.Panel2)
        ) {
            if (lead != null) {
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
